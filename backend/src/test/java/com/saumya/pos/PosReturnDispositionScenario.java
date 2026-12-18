package com.saumya.pos;

import com.saumya.pos.checkout.CheckoutService;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

final class PosReturnDispositionScenario {
 private PosReturnDispositionScenario() {}

 static void verify(PosTest fixture, RequestPostProcessor manager) throws Exception {
  fixture.enableReturns();fixture.configureOnline();fixture.supervisor("manager");
  fixture.update("INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published) VALUES(3,1,'RETURN-CABLE','Cable',20,0,TRUE)");
  fixture.update("INSERT INTO inventory(tenant_id,branch_id,product_id,quantity) VALUES(1,1,3,1)");
  var receipt=fixture.as("alice",()->fixture.checkout.cashSale("alice","disposition-sale",new CheckoutService.CashSale(fixture.session,
      List.of(new CheckoutService.Item(1,1),new CheckoutService.Item(3,1)),new BigDecimal("130"),false,null,null)));
  String order=(String)receipt.get("id");
  var command=new com.saumya.pos.returns.ReturnService.Create(order,fixture.session,
      List.of(new com.saumya.pos.returns.ReturnService.Item(1,1),new com.saumya.pos.returns.ReturnService.Item(3,1)),
      "Returned both items","ORIGINAL_RECEIPT","Checked original receipt and both items");
  var returned=fixture.as("alice",()->fixture.returns.create("disposition-intake",command));
  String path="/api/v1/vendor/pos/returns/"+returned.id()+"/inspect";
  String body="""
      {"items":[{"productId":1,"condition":"SELLABLE","disposition":"RESTOCK","note":"Tested"},
                {"productId":3,"condition":"DAMAGED","disposition":"QUARANTINE","note":"Insulation damaged"}]}
      """;
  fixture.mvc.perform(post(path).with(csrf()).with(manager).contentType("application/json").content(body)).andExpect(status().isConflict());
  fixture.as("manager",()->fixture.returns.review(returned.id(),fixture.approveReturn()));
  assertThat(fixture.db.queryForObject("SELECT SUM(available) FROM catalog_stock WHERE tenant_id=1 AND branch_id=1",Integer.class)).isZero();
  assertThatThrownBy(()->fixture.as("manager",()->{
   fixture.stock.inspectReturn(1,1,returned.id(),1,2,"RESTOCK","SELLABLE","manager",java.time.Instant.now());
   return null;
  })).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(409));
  assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM inventory_return_dispositions WHERE return_id=?",Integer.class,returned.id())).isZero();

  for(int i=0;i<2;i++)
   fixture.mvc.perform(post(path).with(csrf()).with(manager).contentType("application/json").content(body))
       .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("INSPECTED"));
  var rows=fixture.db.queryForList("""
      SELECT product_id,quantity,disposition,received_condition,actor
      FROM inventory_return_dispositions WHERE tenant_id=1 AND branch_id=1 AND return_id=? ORDER BY product_id
      """,returned.id());
  assertThat(rows).hasSize(2);
  assertThat(rows.get(0)).containsEntry("quantity",1).containsEntry("disposition","RESTOCK").containsEntry("actor","manager");
  assertThat(rows.get(1)).containsEntry("quantity",1).containsEntry("disposition","QUARANTINE").containsEntry("received_condition","DAMAGED");
  assertThat(fixture.as("alice",()->fixture.stock.available(1,1))).isEqualTo(1);
  assertThat(fixture.as("alice",()->fixture.stock.available(1,3))).isZero();
  assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM inventory_ledger WHERE tenant_id=1 AND order_id=?",Integer.class,order)).isEqualTo(2);
  assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM pos_return_events WHERE return_id=? AND action='INSPECTED'",Integer.class,returned.id())).isEqualTo(1);
  assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM pos_cash_refunds WHERE return_id=?",Integer.class,returned.id())).isZero();
 }

}
