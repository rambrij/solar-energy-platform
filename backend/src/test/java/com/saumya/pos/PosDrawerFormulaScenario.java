package com.saumya.pos;

import com.fasterxml.jackson.databind.JsonNode;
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

final class PosDrawerFormulaScenario {
    private static final String POS="/api/v1/vendor/pos";
    private final PosTest fixture;

    private PosDrawerFormulaScenario(PosTest fixture) {
        this.fixture=fixture;
    }

    static void verify(PosTest fixture) throws Exception {
        new PosDrawerFormulaScenario(fixture).run();
    }

    private void run() throws Exception {
        fixture.enableTerminal();
        fixture.enableReturns();
        fixture.update("UPDATE branches SET cash_refunds_enabled=TRUE,split_tender_enabled=TRUE WHERE id=1");
        fixture.update("UPDATE inventory SET quantity=2 WHERE tenant_id=1 AND product_id=1");
        fixture.update("INSERT INTO registers VALUES(3,1,1)");
        fixture.assignRegister("manager",1,1,3);
        fixture.assignRegister("alice",1,1,3);
        var cashier=fixture.bearer("alice","StaffPasswordForTests");
        var manager=fixture.bearer("manager","StaffPasswordForTests");
        String drawer=send(manager,"/sessions",null,Map.of("registerId",3,"openingFloat",200)).path("id").asText();

        String original=send(cashier,"/sales","formula-original",Map.of("sessionId",fixture.session,
            "items",List.of(Map.of("productId",1,"quantity",1)),"cashReceived",120)).path("id").asText();
        String draft=send(manager,"/drafts","formula-split",Map.of("sessionId",drawer,
            "items",List.of(Map.of("productId",1,"quantity",1)))).path("id").asText();
        String tenders="/sales/"+draft+"/tenders";
        for(int retry=0;retry<2;retry++){
            var accepted=send(manager,tenders,"formula-cash",Map.of("method","CASH","appliedAmount",40,"cashReceived",50));
            assertThat(accepted.path("orderStatus").asText()).isEqualTo("DRAFT");
        }
        assertDrawer(manager,drawer,240);
        var recorded=send(manager,tenders,"formula-card",Map.of("method","CARD","appliedAmount",70));
        String attempt=java.util.stream.StreamSupport.stream(recorded.path("tenders").spliterator(),false)
            .filter(tender->"CARD".equals(tender.path("method").asText())).findFirst().orElseThrow()
            .path("attemptId").asText();
        var verified=send(cashier,"/payments/review/"+draft,null,Map.of("attemptId",attempt,"decision","CONFIRM",
            "reference","mock-terminal-044","evidence","mock-proof-044","reason","Checked mock terminal"));
        assertThat(verified.path("orderStatus").asText()).isEqualTo("PAID");
        assertDrawer(manager,drawer,240);

        movement(manager,drawer,"CASH_IN","15.55","formula-cashin");
        movement(manager,drawer,"CASH_IN","15.55","formula-cashin");
        movement(manager,drawer,"CASH_OUT","5.25","formula-cashout");
        movement(manager,drawer,"SAFE_DROP","20.30","formula-safe");
        assertDrawer(manager,drawer,230);

        String returned=send(cashier,"/returns","formula-return",fixture.returnRequest(original,1)).path("id").asText();
        send(manager,"/returns/"+returned+"/review",null,fixture.approveReturn());
        send(manager,"/returns/"+returned+"/inspect",null,fixture.inspectReturn("DAMAGED","QUARANTINE"));
        var quote=fixture.mvc.perform(get(POS+"/refunds/quote/"+returned).param("sessionId",drawer).with(manager))
            .andExpect(status().isOk()).andReturn();
        String hash=fixture.json.readTree(quote.getResponse().getContentAsString()).path("quoteHash").asText();
        var refund=Map.of("returnId",returned,"sessionId",drawer,"reason","Returned cash to buyer",
            "quoteHash",hash,"confirmation","CASH_HANDED_TO_BUYER");
        String id=send(manager,"/refunds","formula-refund",refund).path("id").asText();
        assertThat(send(manager,"/refunds","formula-refund",refund).path("id").asText()).isEqualTo(id);

        fixture.mvc.perform(get(POS+"/sessions/"+drawer+"/reconciliation").with(manager))
            .andExpect(status().isOk()).andExpect(jsonPath("$.openingFloat").value(200))
            .andExpect(jsonPath("$.cashReceived").value(50)).andExpect(jsonPath("$.changeGiven").value(10))
            .andExpect(jsonPath("$.cashApplied").value(40)).andExpect(jsonPath("$.cashIn").value(15.55))
            .andExpect(jsonPath("$.cashOut").value(5.25)).andExpect(jsonPath("$.safeDrops").value(20.30))
            .andExpect(jsonPath("$.cashRefunds").value(110)).andExpect(jsonPath("$.expectedCash").value(120));
        assertDrawer(cashier,fixture.session,160);
        var closed=send(manager,"/sessions/"+drawer+"/close",null,Map.of("countedCash",120));
        assertThat(closed.path("state").asText()).isEqualTo("CLOSED");
        assertThat(closed.path("variance").decimalValue()).isEqualByComparingTo(BigDecimal.ZERO);
        assertDrawer(manager,drawer,120);
    }

    private void movement(RequestPostProcessor actor,String drawer,String type,String amount,String key) throws Exception {
        send(actor,"/sessions/"+drawer+"/cash-movements",key,
            Map.of("type",type,"amount",new BigDecimal(amount),"reason","Drawer adjustment"));
    }

    private void assertDrawer(RequestPostProcessor actor,String drawer,int expected) throws Exception {
        fixture.mvc.perform(get(POS+"/sessions/"+drawer+"/reconciliation").with(actor))
            .andExpect(status().isOk()).andExpect(jsonPath("$.expectedCash").value(expected));
    }

    private JsonNode send(RequestPostProcessor actor,String path,String key,Object data) throws Exception {
        var request=post(POS+path).with(csrf()).with(actor).contentType("application/json")
            .content(fixture.json.writeValueAsString(data));
        if(key!=null)request.header("Idempotency-Key",key);
        var response=fixture.mvc.perform(request).andExpect(status().isOk()).andReturn();
        return fixture.json.readTree(response.getResponse().getContentAsString());
    }
}
