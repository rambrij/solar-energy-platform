package com.saumya.pos;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

final class QuotationAcceptanceScenario {
 private QuotationAcceptanceScenario() {}

 static void verify(PosTest fixture) throws Exception {
  fixture.customers();
  fixture.update("UPDATE users SET username='quote-owner@example.test' WHERE id=100");
  var customer=fixture.bearer("quote-owner@example.test","CustomerPassword");
  var vendor=fixture.bearer("alice","StaffPasswordForTests");
  var json=new com.fasterxml.jackson.databind.ObjectMapper();
  var receipt=fixture.mvc.perform(post("/api/v1/marketplace/vendors/vendor-1/enquiries").with(customer).with(csrf())
      .contentType("application/json").content("""
       {"contactName":"Buyer","contactEmail":"quote-owner@example.test","productId":1,
        "message":"Get a Quotation","consent":true,"linkToAccount":true}
       """)).andExpect(status().isCreated()).andReturn().getResponse();
  long leadId=json.readTree(receipt.getContentAsString()).path("id").asLong();
  var foreign=fixture.bearer("bob","StaffPasswordForTests");
  fixture.mvc.perform(get("/api/v1/vendor/leads").param("request",Long.toString(leadId)).with(foreign))
      .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
  fixture.employee("quote-assignee",1,1);
  fixture.employee("quote-peer",1,1);
  for(String name:List.of("quote-assignee","quote-peer"))
   fixture.setEmployeeRolePermissions(name,List.of("LEAD_VIEW","LEAD_UPDATE"));
  String assignment=fixture.json.writeValueAsString(Map.of("employeeUsername","quote-assignee","expectedVersion",0,"reason","Assign customer request"));
  fixture.mvc.perform(put("/api/v1/vendor/leads/"+leadId+"/assignment").with(vendor).with(csrf())
      .contentType("application/json").content(assignment)).andExpect(status().isOk());
  var assignee=fixture.bearer("quote-assignee","StaffPasswordForTests");
  var peer=fixture.bearer("quote-peer","StaffPasswordForTests");
  fixture.mvc.perform(get("/api/v1/vendor/leads").param("request",Long.toString(leadId)).with(assignee))
      .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(leadId));
  fixture.mvc.perform(get("/api/v1/vendor/leads").param("request",Long.toString(leadId)).with(peer))
      .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
  var offer=fixture.mvc.perform(post("/api/v1/vendor/quotations").with(vendor).contentType("application/json")
      .content("""
       {"enquiryId":%d,"items":[{"productId":1,"quantity":1}],"validityDays":10,"reason":"Customer request"}
       """.formatted(leadId))).andExpect(status().isOk()).andReturn().getResponse();
  long quoteId=json.readTree(offer.getContentAsString()).path("id").asLong();
  fixture.mvc.perform(get("/api/v1/vendor/quotations").with(peer)).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
  fixture.mvc.perform(get("/api/v1/vendor/quotations").with(assignee)).andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(quoteId));
  fixture.mvc.perform(get("/api/v1/vendor/quotations/"+quoteId+"/revisions/1/document").with(foreign)).andExpect(status().isNotFound());
  String decisions="/api/v1/customer/quotations/"+quoteId+"/revisions/1/decision";
  fixture.mvc.perform(post(decisions).with(fixture.bearer("other-customer","OtherPassword")).contentType("application/json")
      .content("{\"accept\":true}")).andExpect(status().isNotFound());
  fixture.mvc.perform(post(decisions).with(customer).contentType("application/json")
      .content("{\"accept\":false,\"reason\":\"Please revise the terms\"}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.quotation.revisions[0].status").value("REJECTED"));
  fixture.mvc.perform(post("/api/v1/vendor/quotations/"+quoteId+"/revisions").with(vendor).contentType("application/json")
      .content("""
       {"items":[{"productId":1,"quantity":1}],"validityDays":10,"reason":"Revised terms"}
       """)).andExpect(status().isOk()).andExpect(jsonPath("$.revisions[1].status").value("SENT"));
  fixture.mvc.perform(post(decisions).with(customer).contentType("application/json").content("{\"accept\":true}"))
   .andExpect(status().isConflict());
  decisions="/api/v1/customer/quotations/"+quoteId+"/revisions/2/decision";
  fixture.update("UPDATE products SET price=125,tax_rate=18 WHERE tenant_id=1 AND id=1");
  String latestDecision=decisions;
  String acceptance=fixture.json.writeValueAsString(Map.of("accept",true,"deliveryAddress","12 Solar Park\n411001"));
  var ready=new CountDownLatch(2);
  Callable<String> accept=()->{
   ready.countDown();
   assertThat(ready.await(10,TimeUnit.SECONDS)).isTrue();
   var response=fixture.mvc.perform(post(latestDecision).with(customer).contentType("application/json").content(acceptance))
       .andExpect(status().isOk()).andExpect(jsonPath("$.quotation.status").value("CONVERTED"))
       .andExpect(jsonPath("$.order.status").value("DRAFT")).andExpect(jsonPath("$.order.items.length()").value(1))
       .andExpect(jsonPath("$.order.total").value(110)).andReturn().getResponse();
   return json.readTree(response.getContentAsString()).path("order").path("id").asText();
  };
  String orderId;
  try(var pool=Executors.newFixedThreadPool(2)){
   var results=pool.invokeAll(List.of(accept,accept));
   orderId=results.get(0).get();
   assertThat(results.get(1).get()).isEqualTo(orderId);
  }
  assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM orders WHERE tenant_id=1 AND customer_id=100",Integer.class)).isEqualTo(1);
  assertThat(fixture.db.queryForObject("SELECT reserved FROM inventory WHERE tenant_id=1 AND branch_id=1 AND product_id=1",Integer.class)).isEqualTo(1);
  assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM quotation_audit_events WHERE tenant_id=1 AND quotation_id=? AND action='QUOTATION_ACCEPTED_AND_CONVERTED'",Integer.class,quoteId)).isEqualTo(1);
  fixture.mvc.perform(post(decisions).with(customer).contentType("application/json").content("{\"accept\":true}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.order.id").value(orderId));
  fixture.mvc.perform(post(decisions).with(customer).contentType("application/json")
      .content("{\"accept\":false,\"reason\":\"Changed my mind\"}")).andExpect(status().isConflict());
  fixture.mvc.perform(get("/api/v1/vendor/quotations").with(vendor)).andExpect(status().isOk())
   .andExpect(jsonPath("$[0].convertedOrderId").value(orderId))
   .andExpect(jsonPath("$[0].revisions[1].status").value("ACCEPTED"));
  assertThat(fixture.db.queryForObject("SELECT address FROM order_buyer_snapshots WHERE tenant_id=1 AND order_id=?",
      String.class,orderId)).isEqualTo("12 Solar Park\n411001");
  String payment="/api/v1/customer/checkout/drafts/"+orderId+"/payment";
  fixture.mvc.perform(post(payment).with(customer).contentType("application/json")
      .content("{\"method\":\"UPI\"}")).andExpect(status().isConflict());
  assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM vendor_payment_attempts WHERE tenant_id=1",Integer.class)).isZero();
  fixture.update("UPDATE products SET price=100,tax_rate=10 WHERE tenant_id=1 AND id=1");
  var started=fixture.mvc.perform(post(payment).with(customer).contentType("application/json")
      .content("{\"method\":\"UPI\"}")).andExpect(status().isOk()).andReturn().getResponse();
  String attemptId=json.readTree(started.getContentAsString()).path("attemptId").asText();
  fixture.mvc.perform(post(payment+"/mock-confirm").with(customer).contentType("application/json")
      .content("{\"attemptId\":\""+attemptId+"\"}")).andExpect(status().isOk())
   .andExpect(jsonPath("$.state").value("CONFIRMED"));
  fixture.mvc.perform(get("/api/v1/customer/orders/"+orderId).with(customer)).andExpect(status().isOk())
   .andExpect(jsonPath("$.order.status").value("PAID"));
 }
}
