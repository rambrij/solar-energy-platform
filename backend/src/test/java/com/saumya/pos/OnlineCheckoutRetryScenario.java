package com.saumya.pos;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

final class OnlineCheckoutRetryScenario {
 private static final String CART="/api/v1/customer/cart/items";
 private static final String DRAFTS="/api/v1/customer/checkout/drafts";

 private OnlineCheckoutRetryScenario() {}

 static void verify(PosTest fixture) throws Exception {
  fixture.configureOnline();
  var buyer=fixture.bearer("customer","CustomerPassword");
  var other=fixture.bearer("other-customer","OtherPassword");
  String cart=cart(fixture,buyer);
  String otherCart=cart(fixture,other);
  assertThat(cart).isNotEqualTo(otherCart);
  String key="online-retry-same-cart";
  String request=fixture.json.writeValueAsString(Map.of("expectedCartId",cart,"deliveryAddress","12 Solar Park\n411001"));
  String otherRequest=fixture.json.writeValueAsString(Map.of("expectedCartId",otherCart));
  var ready=new CountDownLatch(2);
  Callable<String> reserve=()->{
   ready.countDown();
   assertThat(ready.await(10,TimeUnit.SECONDS)).isTrue();
   var response=fixture.mvc.perform(post(DRAFTS).with(csrf()).with(buyer).header("Idempotency-Key",key)
       .contentType("application/json").content(request)).andExpect(status().isOk())
       .andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.total").value(110))
       .andExpect(jsonPath("$.paymentAvailable").value(true)).andReturn().getResponse();
   return fixture.json.readTree(response.getContentAsString()).path("id").asText();
  };
  String order;
  try(var executor=Executors.newFixedThreadPool(2)){
   var results=executor.invokeAll(List.of(reserve,reserve));
   order=results.get(0).get();
   assertThat(results.get(1).get()).isEqualTo(order);
  }
  assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM orders WHERE tenant_id=1 AND customer_id=100",Integer.class)).isEqualTo(1);
  assertThat(fixture.db.queryForObject("SELECT address FROM order_buyer_snapshots WHERE tenant_id=1 AND order_id=?",String.class,order))
      .isEqualTo("12 Solar Park\n411001");
  assertThat(fixture.db.queryForObject("SELECT reserved FROM inventory WHERE tenant_id=1 AND branch_id=1 AND product_id=1",Integer.class))
      .isEqualTo(1);
  String changed=fixture.json.writeValueAsString(Map.of("expectedCartId",cart,"deliveryAddress","Different address"));
  fixture.mvc.perform(post(DRAFTS).with(csrf()).with(buyer).header("Idempotency-Key",key)
      .contentType("application/json").content(changed)).andExpect(status().isConflict());
  fixture.mvc.perform(post(DRAFTS).with(csrf()).with(other).header("Idempotency-Key",key)
      .contentType("application/json").content(otherRequest)).andExpect(status().isConflict());
  assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM orders WHERE customer_id=101",Integer.class)).isZero();
  assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM stock_reservations WHERE tenant_id=1",Integer.class)).isEqualTo(1);
  String cancel=DRAFTS+"/"+order+"/cancel";
  for(int i=0;i<2;i++){
   fixture.mvc.perform(post(cancel).with(csrf()).with(buyer).contentType("application/json")
       .content("{\"reason\":\"Released following basket review\"}"))
       .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
  }
  fixture.mvc.perform(post(DRAFTS).with(csrf()).with(buyer).header("Idempotency-Key",key)
      .contentType("application/json").content(request)).andExpect(status().isOk())
      .andExpect(jsonPath("$.id").value(order)).andExpect(jsonPath("$.status").value("CANCELLED"));
  assertThat(fixture.db.queryForObject("SELECT reserved FROM inventory WHERE tenant_id=1 AND branch_id=1 AND product_id=1",Integer.class)).isZero();
  fixture.mvc.perform(post(DRAFTS).with(csrf()).with(other).header("Idempotency-Key",key)
      .contentType("application/json").content(otherRequest)).andExpect(status().isOk())
      .andExpect(jsonPath("$.status").value("DRAFT")).andExpect(jsonPath("$.id").value(org.hamcrest.Matchers.not(order)));
  assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM inventory_ledger WHERE tenant_id=1",Integer.class)).isZero();
  assertThat(fixture.db.queryForObject("SELECT reserved FROM inventory WHERE tenant_id=1 AND branch_id=1 AND product_id=1",Integer.class))
      .isEqualTo(1);
 }

 private static String cart(PosTest fixture,RequestPostProcessor buyer) throws Exception {
  var response=fixture.mvc.perform(post(CART).with(csrf()).with(buyer).contentType("application/json")
      .content("{\"productId\":1,\"quantity\":1}")).andExpect(status().isOk()).andReturn().getResponse();
  return fixture.json.readTree(response.getContentAsString()).path("id").asText();
 }
}
