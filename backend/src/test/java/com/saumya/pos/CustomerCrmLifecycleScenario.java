package com.saumya.pos;

import java.util.Map;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

final class CustomerCrmLifecycleScenario {
 private static final String CRM="/api/v1/vendor/customers";
 private static final String CART="/api/v1/customer/cart/items";
 private static final String DRAFTS="/api/v1/customer/checkout/drafts";
 private static final String ORDERS="/api/v1/customer/orders";
 private static final String MARKET="/api/v1/marketplace/vendors/";

 private CustomerCrmLifecycleScenario() {}

 static void verify(PosTest fixture) throws Exception {
  fixture.configureOnline();
  String email="crm-buyer@example.test",otherEmail="crm-other@example.test";
  fixture.update("UPDATE users SET username=? WHERE id=100",email);
  fixture.update("UPDATE users SET username=? WHERE id=101",otherEmail);
  var buyer=fixture.bearer(email,"CustomerPassword");
  var otherBuyer=fixture.bearer(otherEmail,"OtherPassword");
  var vendorA=fixture.bearer("alice","StaffPasswordForTests");
  var vendorB=fixture.bearer("bob","StaffPasswordForTests");
  fixture.mvc.perform(get(CRM).with(vendorA)).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
  enquiry(fixture,buyer,email,"vendor-1",1);
  enquiry(fixture,buyer,email,"vendor-1",1);
  String a=relationship(fixture,1);
  assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM tenant_customers WHERE tenant_id=1 AND customer_id=100",Integer.class)).isEqualTo(1);
  fixture.mvc.perform(get(CRM).with(vendorB)).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
  long noteA=note(fixture,vendorA,a,"Vendor A pricing discussion");
  String order=buy(fixture,buyer);

  fixture.update("UPDATE platform_configuration SET plain_value='vendor-2' WHERE config_key='MARKETPLACE.ONLINE_VENDOR'");
  fixture.em.flush();
  fixture.em.clear();
  fixture.mvc.perform(get(MARKET+"vendor-1/catalogue")).andExpect(status().isNotFound());
  fixture.mvc.perform(get(MARKET+"vendor-2/catalogue")).andExpect(status().isOk());
  fixture.mvc.perform(post(CART).with(buyer).with(csrf()).contentType("application/json").content("{\"productId\":1,\"quantity\":1}"))
      .andExpect(status().isNotFound());
  enquiry(fixture,buyer,email,"vendor-2",2);
  enquiry(fixture,otherBuyer,otherEmail,"vendor-2",2);
  String b=relationship(fixture,2);
  assertThat(b).isNotEqualTo(a);
  note(fixture,vendorB,b,"Vendor B private discussion");
  fixture.mvc.perform(get(CRM).with(vendorA)).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
      .andExpect(jsonPath("$[0].relationshipId").value(a));
  fixture.mvc.perform(get(CRM).with(vendorB)).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
  fixture.mvc.perform(get(CRM+"/"+a+"/crm-notes").with(vendorB).header("X-Tenant-Id","1")).andExpect(status().isNotFound());
  fixture.mvc.perform(get(CRM+"/"+b+"/crm-notes").with(vendorA)).andExpect(status().isNotFound());
  fixture.mvc.perform(put(CRM+"/"+b+"/crm-notes/"+noteA).with(vendorB).with(csrf()).contentType("application/json")
      .content("{\"expectedVersion\":0,\"note\":\"Cross-vendor edit\",\"reason\":\"Should fail\"}")).andExpect(status().isNotFound());
  fixture.mvc.perform(get(CRM+"/"+a+"/purchase-history").with(vendorB)).andExpect(status().isNotFound());
  fixture.mvc.perform(get(CRM+"/"+b+"/purchase-history").with(vendorB)).andExpect(status().isOk())
      .andExpect(jsonPath("$.length()").value(0));
  fixture.mvc.perform(get(CRM+"/"+a+"/purchase-history").with(vendorA)).andExpect(status().isOk())
      .andExpect(jsonPath("$[0].orderId").value(order));
  fixture.mvc.perform(get(ORDERS+"/"+order+"/receipt").with(buyer)).andExpect(status().isOk());
  fixture.mvc.perform(get(ORDERS+"/"+order+"/receipt").with(otherBuyer)).andExpect(status().isNotFound());
  fixture.mvc.perform(get(CRM+"/"+a+"/crm-notes").with(buyer)).andExpect(status().isForbidden());

  fixture.update("UPDATE users SET enabled=FALSE WHERE id=100");
  fixture.em.clear();
  fixture.mvc.perform(get(CRM).with(vendorA)).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
  fixture.mvc.perform(get(CRM).with(vendorB)).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
  fixture.mvc.perform(get(CRM+"/"+a+"/crm-notes").with(vendorA)).andExpect(status().isNotFound());
  fixture.mvc.perform(get(CRM+"/"+a+"/purchase-history").with(vendorA)).andExpect(status().isNotFound());
  fixture.mvc.perform(post(CRM+"/"+a+"/crm-notes").with(vendorA).with(csrf()).contentType("application/json")
      .content("{\"note\":\"Disabled customer\",\"reason\":\"Should fail\"}")).andExpect(status().isNotFound());
  assertThat(fixture.db.queryForObject("SELECT note_text FROM vendor_customer_crm_notes WHERE tenant_id=1 AND id=?",String.class,noteA))
      .isEqualTo("Vendor A pricing discussion");
  assertThat(fixture.db.queryForObject("SELECT status FROM orders WHERE tenant_id=1 AND id=?",String.class,order)).isEqualTo("PAID");
 }

 private static String relationship(PosTest fixture,long tenant) {
  return fixture.db.queryForObject("SELECT id FROM tenant_customers WHERE tenant_id=? AND customer_id=100",String.class,tenant);
 }

 private static void enquiry(PosTest fixture,RequestPostProcessor buyer,String email,String seller,long product) throws Exception {
  var input=Map.of("contactName","CRM buyer","contactEmail",email,"message","Please send product information",
      "consent",true,"linkToAccount",true,"productId",product);
  fixture.mvc.perform(post(MARKET+seller+"/enquiries").with(buyer).with(csrf()).contentType("application/json")
      .content(fixture.json.writeValueAsString(input))).andExpect(status().isCreated());
 }

 private static long note(PosTest fixture,RequestPostProcessor vendor,String relationship,String note) throws Exception {
  var response=fixture.mvc.perform(post(CRM+"/"+relationship+"/crm-notes").with(vendor).with(csrf()).contentType("application/json")
      .content(fixture.json.writeValueAsString(Map.of("note",note,"reason","Customer follow-up"))))
      .andExpect(status().isCreated()).andReturn().getResponse();
  return fixture.json.readTree(response.getContentAsString()).path("id").asLong();
 }

 private static String buy(PosTest fixture,RequestPostProcessor buyer) throws Exception {
  var added=fixture.mvc.perform(post(CART).with(buyer).with(csrf()).contentType("application/json").content("{\"productId\":1,\"quantity\":1}"))
      .andExpect(status().isOk()).andReturn().getResponse();
  String cart=fixture.json.readTree(added.getContentAsString()).path("id").asText();
  var draft=fixture.mvc.perform(post(DRAFTS).with(buyer).with(csrf()).header("Idempotency-Key","crm-historical-order")
      .contentType("application/json").content(fixture.json.writeValueAsString(Map.of("expectedCartId",cart))))
      .andExpect(status().isOk()).andReturn().getResponse();
  String order=fixture.json.readTree(draft.getContentAsString()).path("id").asText();
  String payment=DRAFTS+"/"+order+"/payment";
  var started=fixture.mvc.perform(post(payment).with(buyer).with(csrf()).contentType("application/json").content("{\"method\":\"UPI\"}"))
      .andExpect(status().isOk()).andReturn().getResponse();
  String attempt=fixture.json.readTree(started.getContentAsString()).path("attemptId").asText();
  fixture.mvc.perform(post(payment+"/mock-confirm").with(buyer).with(csrf()).contentType("application/json")
      .content(fixture.json.writeValueAsString(Map.of("attemptId",attempt))))
      .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("CONFIRMED"));
  return order;
 }
}
