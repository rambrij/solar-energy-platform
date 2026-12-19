package com.saumya.pos;

import com.fasterxml.jackson.databind.JsonNode;
import com.saumya.pos.returns.CashRefundService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

final class PosCommercialWorkflowScenario {
    private static final String POS="/api/v1/vendor/pos";
    private final PosTest fixture;

    private PosCommercialWorkflowScenario(PosTest fixture) {
        this.fixture=fixture;
    }

    static void verify(PosTest fixture) throws Exception {
        new PosCommercialWorkflowScenario(fixture).run();
    }

    private void run() throws Exception {
        fixture.customers();
        fixture.enableTerminal();
        fixture.enableReturns();
        fixture.update("UPDATE branches SET cash_refunds_enabled=TRUE WHERE id=1");
        fixture.update("UPDATE inventory SET quantity=3 WHERE tenant_id=1 AND product_id=1");
        fixture.update("INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published) VALUES(3,1,'MVP-REPLACE','Replacement panel',120,10,TRUE)");
        fixture.update("INSERT INTO inventory(tenant_id,branch_id,product_id,quantity) VALUES(1,1,3,1)");
        fixture.update("INSERT INTO registers VALUES(3,1,1)");
        fixture.assignRegister("manager",1,1,3);
        var cashier=fixture.bearer("alice","StaffPasswordForTests");
        var supervisor=fixture.bearer("manager","StaffPasswordForTests");
        var buyer=fixture.bearer("customer","CustomerPassword");
        String shift=fixture.session;
        String payingShift=send(supervisor,POS+"/sessions",null,Map.of("registerId",3,"openingFloat",200)).path("id").asText();
        fixture.mvc.perform(get(POS+"/catalogue/scan").param("code","123").with(cashier))
            .andExpect(status().isOk()).andExpect(jsonPath("$.sku").value("P1"));
        send(cashier,POS+"/sessions/"+shift+"/cash-movements","mvp-opening-cash",
            Map.of("type","CASH_IN","amount",5,"reason","Extra change float"));

        String cashId=reserve(cashier,"mvp-cash-draft",false);
        assertThat(reserve(cashier,"mvp-cash-draft",false)).isEqualTo(cashId);
        assertThat(fixture.db.queryForObject("SELECT reserved FROM inventory WHERE tenant_id=1 AND product_id=1",Integer.class)).isEqualTo(1);
        var cash=send(cashier,POS+"/drafts/"+cashId+"/finalize-cash",null,Map.of("cashReceived",120));
        assertThat(cash.path("receipt_number").asInt()).isEqualTo(1);
        assertThat(cash.path("change_given").asInt()).isEqualTo(10);
        assertThat(cash.path("invoices").isEmpty()).isTrue();
        assertThat(cash.path("customer_id").isNull()).isTrue();

        String upiId=reserve(cashier,"mvp-upi-draft",true);
        String token=send(cashier,POS+"/sales/"+upiId+"/customer-association",null,
            Map.of("customerRequested",true)).path("token").asText();
        send(buyer,"/api/v1/customer/pos-association/approve",null,Map.of("token",token,"consent",true));
        verifyTerminal(upiId,"UPI",cashier,supervisor);
        fixture.mvc.perform(get("/api/v1/customer/orders/"+upiId+"/receipt").with(buyer))
            .andExpect(status().isOk()).andExpect(jsonPath("$.orderId").value(upiId))
            .andExpect(jsonPath("$.paymentMethod").value("UPI")).andExpect(jsonPath("$.invoices[0].number").value("INV-1-2"));
        String cardId=reserve(cashier,"mvp-card-draft",false);
        verifyTerminal(cardId,"CARD",cashier,supervisor);
        fixture.mvc.perform(get(POS+"/receipts/"+cardId).with(cashier))
            .andExpect(status().isOk()).andExpect(jsonPath("$.receipt_number").value(3));

        String returned=inspect(cashId,"mvp-cash-return",cashier,supervisor);
        String refunds=POS+"/refunds";
        String refundQuote=quote(supervisor,returned,payingShift,false).path("quoteHash").asText();
        var refund=new CashRefundService.Pay(returned,payingShift,"Cash returned",refundQuote,"CASH_HANDED_TO_BUYER");
        String refundId=send(supervisor,refunds,"mvp-cash-refund",refund).path("id").asText();
        assertThat(send(supervisor,refunds,"mvp-cash-refund",refund).path("id").asText()).isEqualTo(refundId);
        assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM pos_cash_refunds WHERE id=?",Integer.class,refundId)).isEqualTo(1);

        String exchangeReturn=inspect(cardId,"mvp-card-return",cashier,supervisor);
        String exchangeQuote=quote(supervisor,exchangeReturn,payingShift,true).path("quoteHash").asText();
        var hold=new CashRefundService.Pay(exchangeReturn,payingShift,"Hold replacement",exchangeQuote,"RESERVE_EXCHANGE",
            new CashRefundService.ExchangeReservation("MVP-REPLACE",1,true,new BigDecimal("132.00")));
        String replacement=send(supervisor,refunds,"mvp-exchange-hold",hold).path("id").asText();
        var settle=new CashRefundService.Pay(exchangeReturn,payingShift,"Mock difference",exchangeQuote,"SETTLE_EXCHANGE_MOCK",
            null,new CashRefundService.ExchangeSettlement(replacement,new BigDecimal("22.00"),true));
        assertThat(send(supervisor,refunds,"mvp-exchange-settle",settle).path("payment_mode").asText()).isEqualTo("MOCK");
        fixture.mvc.perform(get(POS+"/receipts/"+replacement).with(supervisor))
            .andExpect(status().isOk()).andExpect(jsonPath("$.exchange_difference").value(22));

        close(cashier,shift,165);
        close(supervisor,payingShift,90);
        fixture.mvc.perform(get(POS+"/reports/sales").with(supervisor).param("channel","IN_STORE"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totals.paidOrders").value(3))
            .andExpect(jsonPath("$.totals.sales").value(330));
        assertThat(fixture.db.queryForObject("SELECT SUM(reserved) FROM inventory WHERE tenant_id=1",Integer.class)).isZero();
        assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM inventory_ledger WHERE order_id=?",Integer.class,replacement)).isEqualTo(1);
    }

    private String reserve(RequestPostProcessor actor,String key,boolean invoice) throws Exception {
        return send(actor,POS+"/drafts",key,Map.of("sessionId",fixture.session,"invoiceRequested",invoice,
            "items",List.of(Map.of("productId",1,"quantity",1)))).path("id").asText();
    }

    private void verifyTerminal(String order,String method,RequestPostProcessor cashier,RequestPostProcessor supervisor) throws Exception {
        var started=send(cashier,POS+"/sales/"+order+"/tenders","mvp-tender-"+method,
            Map.of("method",method,"appliedAmount",110)).at("/tenders/0");
        assertThat(started.path("state").asText()).isEqualTo("PENDING_VERIFICATION");
        var review=send(supervisor,POS+"/payments/review/"+order,null,Map.of("attemptId",started.path("attemptId").asText(),
            "decision","CONFIRM","reference","mock-"+method+"-041","evidence","proof-"+method+"-041","reason","Verified mock terminal"));
        assertThat(review.path("state").asText()).isEqualTo("CONFIRMED");
        assertThat(review.path("orderStatus").asText()).isEqualTo("PAID");
    }

    private String inspect(String order,String key,RequestPostProcessor cashier,RequestPostProcessor supervisor) throws Exception {
        String id=send(cashier,POS+"/returns",key,fixture.returnRequest(order,1)).path("id").asText();
        send(supervisor,POS+"/returns/"+id+"/review",null,fixture.approveReturn());
        send(supervisor,POS+"/returns/"+id+"/inspect",null,fixture.inspectReturn("DAMAGED","QUARANTINE"));
        return id;
    }

    private JsonNode quote(RequestPostProcessor actor,String returned,String session,boolean simulated) throws Exception {
        var result=fixture.mvc.perform(get(POS+"/refunds/quote/"+returned).with(actor)
            .param("sessionId",session).param("simulated",Boolean.toString(simulated))).andExpect(status().isOk()).andReturn();
        return fixture.json.readTree(result.getResponse().getContentAsString());
    }

    private void close(RequestPostProcessor actor,String session,int expected) throws Exception {
        var closed=send(actor,POS+"/sessions/"+session+"/close",null,Map.of("countedCash",expected));
        assertThat(closed.path("expectedCash").asInt()).isEqualTo(expected);
        assertThat(closed.path("state").asText()).isEqualTo("CLOSED");
    }

    private JsonNode send(RequestPostProcessor actor,String path,String key,Object body) throws Exception {
        var request=post(path).with(csrf()).with(actor).contentType("application/json")
            .content(fixture.json.writeValueAsString(body));
        if(key!=null) request.header("Idempotency-Key",key);
        var result=fixture.mvc.perform(request).andExpect(status().isOk()).andReturn();
        return fixture.json.readTree(result.getResponse().getContentAsString());
    }
}
