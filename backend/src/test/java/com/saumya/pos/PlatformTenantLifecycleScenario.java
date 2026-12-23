package com.saumya.pos;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

final class PlatformTenantLifecycleScenario {
 private PlatformTenantLifecycleScenario() {}

 static void verify(PosTest fixture) throws Exception {
  String path="/api/v1/platform/tenants";
  // The shared POS fixture inserts explicit IDs without advancing these allocators.
  fixture.update("UPDATE tenant_sequences SET next_id=GREATEST(next_id,74010) WHERE id=1");
  fixture.update("UPDATE retail_sequences SET next_id=GREATEST(next_id,74010) WHERE name='BRANCH'");
  fixture.update("UPDATE identity_sequence SET next_id=GREATEST(next_id,74010) WHERE id=1");
  String actor="tenant-lifecycle-operator@example.test";
  fixture.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(74001,?,'unused',TRUE)",actor);
  var provisioner=user(actor).authorities(()->"ACTOR_CONTEXT_PLATFORM",()->"PLATFORM_TENANT_CREATE");
  var operator=user(actor).authorities(()->"ACTOR_CONTEXT_PLATFORM",()->"PLATFORM_TENANT_UPDATE",
      ()->"PLATFORM_TENANT_REACTIVATE",()->"PLATFORM_TENANT_SUSPEND",()->"PLATFORM_TENANT_CLOSE");
  String initialAdmin="saumya-lifecycle-admin@example.test";
  String profile=fixture.json.writeValueAsString(Map.of("name","Saumya Solar", "legalName","Saumya Solar Test Ltd",
      "contactEmail","saumya-lifecycle-contact@example.test","contactPhone","+910000000000","taxIdentifier","TEST-TAX",
      "address","Test outlet address","termsAccepted",true));
  String create=profile.substring(0,profile.length()-1)+",\"slug\":\"saumya-lifecycle\",\"initialVendorAdminUsername\":\""+initialAdmin+"\"}";
  var onboarded=fixture.mvc.perform(post(path).with(csrf()).with(provisioner).contentType("application/json").content(create))
      .andExpect(result -> assertThat(result.getResponse().getStatus())
          .as(result.getResponse().getContentAsString()).isEqualTo(201))
      .andExpect(jsonPath("$.tenant.lifecycleStatus").value("PENDING"))
      .andExpect(jsonPath("$.tenant.legalName").value("Saumya Solar Test Ltd"))
      .andExpect(jsonPath("$.tenant.contactEmail").value("saumya-lifecycle-contact@example.test"))
      .andExpect(jsonPath("$.tenant.contactPhone").value("+910000000000"))
      .andExpect(jsonPath("$.tenant.taxIdentifier").value("TEST-TAX"))
      .andExpect(jsonPath("$.tenant.address").value("Test outlet address"))
      .andExpect(jsonPath("$.tenant.termsAcceptedAt").exists()).andReturn().getResponse();
  var onboarding=fixture.json.readTree(onboarded.getContentAsString());
  long tenant=onboarding.path("tenant").path("id").asLong();
  long branch=onboarding.path("initialBranchId").asLong();
  assertThat(onboarding.path("tenant").path("onlineBranchId").asLong()).isEqualTo(branch);
  assertThat(fixture.db.queryForObject("SELECT tenant_id FROM branches WHERE id=?",Long.class,branch)).isEqualTo(tenant);
  assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM employee_role_assignments WHERE tenant_id=? AND username=? AND active=TRUE",
      Integer.class,tenant,initialAdmin)).isPositive();
  String invitation=fixture.json.writeValueAsString(Map.of("token",onboarding.path("invitationToken").asText(),"password","LifecycleTestPassword"));
  fixture.mvc.perform(post("/api/v1/auth/invitations/accept").with(csrf()).contentType("application/json").content(invitation))
      .andExpect(status().isOk());

  String review=fixture.json.writeValueAsString(Map.of("status","UNDER_REVIEW","reason","Profile checked"));
  fixture.mvc.perform(post(path+"/"+tenant+"/lifecycle").with(csrf()).with(provisioner).contentType("application/json").content(review))
      .andExpect(status().isForbidden());
  fixture.mvc.perform(post(path+"/"+tenant+"/lifecycle").with(csrf()).with(operator).contentType("application/json").content(review))
      .andExpect(status().isOk()).andExpect(jsonPath("$.lifecycleStatus").value("UNDER_REVIEW"));
  String activate=fixture.json.writeValueAsString(Map.of("status","ACTIVE","reason","Onboarding verified"));
  fixture.mvc.perform(post(path+"/"+tenant+"/lifecycle").with(csrf()).with(operator).contentType("application/json").content(activate))
      .andExpect(status().isOk()).andExpect(jsonPath("$.lifecycleStatus").value("ACTIVE"));
  var newVendor=fixture.bearer(initialAdmin,"LifecycleTestPassword");
  fixture.mvc.perform(get("/api/v1/auth/me").with(newVendor)).andExpect(status().isOk())
      .andExpect(jsonPath("$.tenantId").value(tenant)).andExpect(jsonPath("$.actorType").value("VENDOR"));
  fixture.mvc.perform(get(path).with(newVendor)).andExpect(status().isForbidden());

  fixture.configureOnline();
  var cashier=fixture.bearer("alice","StaffPasswordForTests");
  String body=fixture.json.writeValueAsString(Map.of("sessionId",fixture.session,"items",List.of(Map.of("productId",1,"quantity",1)),
      "cashReceived",120,"invoiceRequested",true));
  var paid=fixture.mvc.perform(post("/api/v1/vendor/pos/sales").with(csrf()).with(cashier).header("Idempotency-Key","tenant-close-sale")
      .contentType("application/json").content(body)).andExpect(status().isOk()).andReturn().getResponse();
  String order=fixture.json.readTree(paid.getContentAsString()).path("id").asText();
  String storefront="/api/v1/marketplace/storefront";
  fixture.mvc.perform(get(storefront)).andExpect(status().isOk()).andExpect(jsonPath("$.slug").value("vendor-1"));
  String lifecycle=path+"/1/lifecycle";
  String suspend=fixture.json.writeValueAsString(Map.of("status","SUSPENDED","reason","Trading suspended"));
  fixture.mvc.perform(post(lifecycle).with(csrf()).with(operator).contentType("application/json").content(suspend))
      .andExpect(status().isOk()).andExpect(jsonPath("$.lifecycleStatus").value("SUSPENDED"));
  fixture.mvc.perform(get(storefront)).andExpect(status().isNotFound());
  fixture.mvc.perform(get("/api/v1/vendor/products").with(cashier)).andExpect(status().isUnauthorized());
  fixture.mvc.perform(post(lifecycle).with(csrf()).with(operator).contentType("application/json").content(activate))
      .andExpect(status().isOk()).andExpect(jsonPath("$.lifecycleStatus").value("ACTIVE"));
  fixture.mvc.perform(get(storefront)).andExpect(status().isOk());
  String close=fixture.json.writeValueAsString(Map.of("status","CLOSED","reason","Approved permanent closure"));
  for(int i=0;i<2;i++){
   fixture.mvc.perform(post(lifecycle).with(csrf()).with(operator).header("X-Correlation-ID","tenant-close-"+i)
       .contentType("application/json").content(close)).andExpect(status().isOk())
       .andExpect(jsonPath("$.lifecycleStatus").value("CLOSED"));
  }
  fixture.mvc.perform(get(storefront)).andExpect(status().isNotFound());
  fixture.mvc.perform(get("/api/v1/marketplace/vendors/vendor-2/catalogue")).andExpect(status().isNotFound());
  fixture.mvc.perform(get("/api/v1/vendor/products").with(cashier)).andExpect(status().isUnauthorized());
  fixture.mvc.perform(get("/api/v1/auth/me").with(newVendor)).andExpect(status().isOk())
      .andExpect(jsonPath("$.tenantId").value(tenant)).andExpect(jsonPath("$.actorType").value("VENDOR"));
  assertThat(fixture.db.queryForObject("SELECT status FROM orders WHERE tenant_id=1 AND id=?",String.class,order)).isEqualTo("PAID");
  assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM vendor_invoices WHERE tenant_id=1",Integer.class)).isEqualTo(1);
  assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM inventory_ledger WHERE tenant_id=1",Integer.class)).isEqualTo(1);
  assertThat(fixture.db.queryForList("SELECT action FROM platform_audit_events WHERE tenant_id=1 ORDER BY id",String.class))
      .containsExactly("TENANT_ACTIVE_TO_SUSPENDED","TENANT_SUSPENDED_TO_ACTIVE","TENANT_ACTIVE_TO_CLOSED");
  assertThat(fixture.db.queryForObject("SELECT correlation_id FROM platform_audit_events WHERE tenant_id=1 AND action='TENANT_ACTIVE_TO_CLOSED'",String.class))
      .isEqualTo("tenant-close-0");

  fixture.mvc.perform(post(lifecycle).with(csrf()).with(operator).contentType("application/json").content(activate))
      .andExpect(status().isConflict());
  fixture.mvc.perform(patch(path+"/1").with(csrf()).with(operator).contentType("application/json").content(profile))
      .andExpect(status().isConflict());
  fixture.mvc.perform(post(path).with(csrf()).with(provisioner).contentType("application/json").content(create))
      .andExpect(status().isConflict());
 }
}
