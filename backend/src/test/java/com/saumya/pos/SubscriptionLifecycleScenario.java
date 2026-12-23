package com.saumya.pos;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

final class SubscriptionLifecycleScenario {
 private static final String PLANS="/api/v1/platform/subscription-plans";
 private static final String ASSIGN="/api/v1/platform/tenants/1/subscription";

 private SubscriptionLifecycleScenario() {}

 static void verifyPlanHistory(PosTest fixture) throws Exception {
  String planKey="subscription-lifecycle-test";
  var platform=user("alice").authorities(()->"ACTOR_CONTEXT_PLATFORM",()->"PLATFORM_PLAN_MANAGE",
      ()->"PLATFORM_SUBSCRIPTION_VIEW",()->"PLATFORM_SUBSCRIPTION_ADJUST");
  var planManager=user("alice").authorities(()->"ACTOR_CONTEXT_PLATFORM",()->"PLATFORM_PLAN_MANAGE");
  var cashier=fixture.bearer("alice","StaffPasswordForTests");
  fixture.mvc.perform(get(PLANS).with(cashier)).andExpect(status().isForbidden());
  var data=new LinkedHashMap<String,Object>(Map.of(
      "planKey",planKey,"displayName","Lifecycle plan","price",120,"currency","INR","billingInterval","MONTHLY",
      "maxUsers",4,"maxStorageMb",256,"maxBranches",1,"maxWarehouses",1,"graceDays",7));
  data.put("taxMetadata",fixture.json.writeValueAsString(Map.of("gstRatePercent",0)));
  data.put("entitlements",fixture.json.writeValueAsString(Map.of("features",Map.of("POS",true))));
  data.put("invoiceDescription","Platform SaaS test plan");
  var created=fixture.mvc.perform(post(PLANS).with(csrf()).with(planManager).contentType("application/json")
      .content(fixture.json.writeValueAsString(data))).andExpect(status().isCreated())
      .andExpect(jsonPath("$.versions[0].billingInterval").value("MONTHLY")).andReturn().getResponse();
  long plan=fixture.json.readTree(created.getContentAsString()).path("id").asLong();
  fixture.mvc.perform(get(PLANS).with(planManager)).andExpect(status().isOk());
  fixture.update("UPDATE tenant_subscriptions SET status='CANCELLED' WHERE tenant_id=1");
  String assign=fixture.json.writeValueAsString(Map.of("planId",plan,"periodStart","2026-11-22",
      "usePlanInterval",true,"expectedPlanVersion",1,"reason","Agreed monthly terms"));
  var subscribed=fixture.mvc.perform(post(ASSIGN).with(csrf()).with(platform).contentType("application/json").content(assign))
      .andExpect(status().isOk()).andExpect(jsonPath("$.planVersion").value(1))
      .andExpect(jsonPath("$.status").value("PENDING")).andReturn().getResponse();
  var subscription=fixture.json.readTree(subscribed.getContentAsString());
  long id=subscription.path("id").asLong();
  String terms=subscription.path("termsSnapshot").asText();
  assertThat(fixture.json.readTree(terms).path("price").decimalValue()).isEqualByComparingTo("120");
  for(String interval:new String[]{"QUARTERLY","YEARLY"}){
   data.put("price",240);
   data.put("billingInterval",interval);
   fixture.mvc.perform(put(PLANS+"/"+plan+"/versions").with(csrf()).with(planManager).contentType("application/json")
       .content(fixture.json.writeValueAsString(data))).andExpect(status().isOk())
       .andExpect(jsonPath("$.versions[0].billingInterval").value(interval));
  }
  var history=fixture.mvc.perform(get("/api/v1/platform/subscriptions").param("tenantId","1").with(platform))
      .andExpect(status().isOk()).andReturn().getResponse();
  assertThat(fixture.json.readTree(history.getContentAsString()).findValuesAsText("termsSnapshot")).contains(terms);
  assertThat(fixture.db.queryForList("SELECT action FROM platform_audit_events WHERE resource_type='SUBSCRIPTION_PLAN' AND resource_id=? ORDER BY id",
      String.class,Long.toString(plan))).containsExactly("SUBSCRIPTION_PLAN_CREATED","SUBSCRIPTION_PLAN_VERSION_CREATED","SUBSCRIPTION_PLAN_VERSION_CREATED");
  assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM subscription_plan_versions WHERE plan_id=?",Integer.class,plan)).isEqualTo(3);
  assertThat(fixture.db.queryForObject("SELECT plain_value FROM platform_configuration WHERE config_key='MARKETPLACE.ONLINE_VENDOR'",String.class))
      .isEqualTo("vendor-1");
  String status="/api/v1/platform/subscriptions/"+id+"/status";
  String cancel=fixture.json.writeValueAsString(Map.of("status","CANCELLED","reason","Approved administrative cancellation"));
  fixture.mvc.perform(post(status).with(csrf()).with(platform).contentType("application/json").content(cancel))
      .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
  assertThat(fixture.db.queryForList("SELECT new_status FROM subscription_events WHERE tenant_id=1 AND subscription_id=? ORDER BY id",String.class,id))
      .containsExactly("PENDING","CANCELLED");
  assertThat(fixture.db.queryForList("SELECT action FROM platform_audit_events WHERE tenant_id=1 AND resource_type='TENANT_SUBSCRIPTION' AND resource_id=? ORDER BY id",
      String.class,Long.toString(id))).containsExactly("TENANT_SUBSCRIPTION_CREATED","TENANT_SUBSCRIPTION_STATUS_CHANGED");
  data.put("price",0);
  data.put("trialEligible",true);
  data.put("entitlements",fixture.json.writeValueAsString(Map.of("features",Map.of("INVENTORY",true))));
  fixture.mvc.perform(put(PLANS+"/"+plan+"/versions").with(csrf()).with(planManager).contentType("application/json")
      .content(fixture.json.writeValueAsString(data))).andExpect(status().isOk());
  var now=java.time.LocalDate.now(fixture.applicationContext.getBean(java.time.Clock.class));
  var trial=Map.of("planId",plan,"periodStart",now.toString(),"usePlanInterval",true,"expectedPlanVersion",4,"reason","Capacity trial");
  fixture.mvc.perform(post(ASSIGN).with(csrf()).with(platform).contentType("application/json")
      .content(fixture.json.writeValueAsString(trial))).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));

  String warehouses="/api/v1/vendor/inventory/warehouses";
  var operator=fixture.bearer("alice","StaffPasswordForTests");
  String first=fixture.json.writeValueAsString(Map.of("code","SUB-WH-1","name","First warehouse","reason","Approved setup"));
  String excess=fixture.json.writeValueAsString(Map.of("code","SUB-WH-2","name","Second warehouse","reason","Needs more space"));
  fixture.mvc.perform(post(warehouses).with(csrf()).with(operator).contentType("application/json").content(first))
      .andExpect(status().isCreated());
  fixture.mvc.perform(post(warehouses).with(csrf()).with(planManager).contentType("application/json").content(excess))
      .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
  fixture.mvc.perform(post(warehouses).with(csrf()).with(operator).header("X-Tenant-Id","2")
      .contentType("application/json").content(excess)).andExpect(status().isForbidden())
      .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
      .andExpect(jsonPath("$.code").value("PLAN_LIMIT_REACHED"))
      .andExpect(jsonPath("$.detail").value("Upgrade to unlock more warehouses."));
  assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM warehouses WHERE tenant_id=1",Integer.class)).isEqualTo(1);
  assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM warehouses WHERE tenant_id=2",Integer.class)).isZero();
 }

 static void verifyInvalidAuditMetadata(PosTest fixture) throws Exception {
  var platform=user("alice").authorities(()->"ACTOR_CONTEXT_PLATFORM",()->"PLATFORM_SUBSCRIPTION_ADJUST");
  long existing=fixture.db.queryForObject("SELECT id FROM tenant_subscriptions WHERE tenant_id=1",Long.class);
  long plan=fixture.db.queryForObject("SELECT plan_id FROM tenant_subscriptions WHERE id=?",Long.class,existing);
  String status="/api/v1/platform/subscriptions/"+existing+"/status";
  String correlation="x".repeat(101);
  String cancel=fixture.json.writeValueAsString(Map.of("status","CANCELLED","reason","Audit must accept cancellation"));
  var eventsBefore=fixture.db.queryForObject("SELECT COUNT(*) FROM subscription_events WHERE tenant_id=1",Integer.class);
  fixture.mvc.perform(post(status).with(csrf()).with(platform).header("X-Correlation-ID",correlation)
      .contentType("application/json").content(cancel)).andExpect(status().isBadRequest())
      .andExpect(jsonPath("$.detail").value("Correlation ID must be at most 100 characters and single-line"));
  assertThat(fixture.db.queryForObject("SELECT status FROM tenant_subscriptions WHERE id=?",String.class,existing)).isEqualTo("ACTIVE");
  assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM subscription_events WHERE tenant_id=1",Integer.class)).isEqualTo(eventsBefore);

  fixture.update("UPDATE tenant_subscriptions SET status='CANCELLED' WHERE id=?",existing);
  String assign=fixture.json.writeValueAsString(Map.of("planId",plan,"periodStart","2026-11-22",
      "usePlanInterval",true,"reason","Audit must accept creation"));
  fixture.mvc.perform(post(ASSIGN).with(csrf()).with(platform).header("X-Correlation-ID",correlation)
      .contentType("application/json").content(assign)).andExpect(status().isBadRequest())
      .andExpect(jsonPath("$.detail").value("Correlation ID must be at most 100 characters and single-line"));
  assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM tenant_subscriptions WHERE tenant_id=1",Integer.class)).isEqualTo(1);
  assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM subscription_events WHERE tenant_id=1",Integer.class)).isEqualTo(eventsBefore);
 }
}
