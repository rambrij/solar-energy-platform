package com.saumya.pos;

import java.util.List;
import java.util.Map;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

final class PosDocumentPolicyScenario {
    private static final String POS="/api/v1/vendor/pos";

    private PosDocumentPolicyScenario() {}

    static void verify(PosTest f) throws Exception {
        f.enableTerminal();
        f.enableReturns();
        f.update("UPDATE branches SET cash_refunds_enabled=TRUE WHERE id=1");
        f.update("INSERT INTO registers VALUES(3,1,1)");
        f.assignRegister("manager",1,1,3);
        var cashier=f.bearer("alice","StaffPasswordForTests");
        var manager=f.bearer("manager","StaffPasswordForTests");
        var basket=List.of(Map.of("productId",1,"quantity",1));
        var draft=send(f,cashier,"/drafts","document-policy-old",Map.of("sessionId",f.session,"items",basket));
        String old=draft.path("id").asText();

        f.update("UPDATE branches SET invoice_required=TRUE,buyer_details_required=TRUE WHERE id=1");
        for(var path:List.of("/drafts/"+old+"/finalize-cash","/sales/"+old+"/tenders")){
            var payment=path.endsWith("/tenders")?Map.of("method","CARD","appliedAmount",110):Map.of("cashReceived",120);
            f.mvc.perform(post(POS+path).with(csrf()).with(cashier)
                .header("Idempotency-Key","document-policy-rejected").contentType("application/json")
                .content(f.json.writeValueAsString(payment)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BUYER_DETAILS_REQUIRED"));
        }
        assertThat(f.db.queryForObject("SELECT COUNT(*) FROM vendor_payment_attempts",Integer.class)).isZero();
        assertThat(f.db.queryForObject("SELECT COUNT(*) FROM vendor_invoices",Integer.class)).isZero();
        assertThat(f.db.queryForObject("SELECT status FROM orders WHERE id=?",String.class,old)).isEqualTo("DRAFT");
        assertThat(f.db.queryForObject("SELECT state FROM stock_reservations WHERE order_id=?",String.class,old)).isEqualTo("HELD");
        send(f,cashier,"/drafts/"+old+"/cancel",null,Map.of("reason","Recreate with invoice details"));

        var corrected=send(f,cashier,"/drafts","document-policy-corrected",Map.of("sessionId",f.session,"items",basket,
            "buyer",Map.of("name","Guest buyer","address","Buyer street")));
        String sale=corrected.path("id").asText();
        var paid=send(f,cashier,"/drafts/"+sale+"/finalize-cash",null,Map.of("cashReceived",120));
        assertThat(paid.path("receipt_number").asLong()).isEqualTo(1);
        assertThat(paid.path("tax_invoice").asBoolean()).isTrue();
        assertThat(paid.at("/invoices/0/invoice_number").asText()).isEqualTo("INV-1-1");
        var copy=send(f,cashier,"/receipts/"+sale+"/reprint",null,Map.of("reason","Customer copy"));
        assertThat(copy.path("copy").asBoolean()).isTrue();
        assertThat(copy.path("receipt_number")).isEqualTo(paid.path("receipt_number"));
        assertThat(copy.path("invoices")).isEqualTo(paid.path("invoices"));
        assertThat(f.db.queryForObject("SELECT COUNT(*) FROM vendor_invoices",Integer.class)).isEqualTo(1);

        String paying=send(f,manager,"/sessions",null,Map.of("registerId",3,"openingFloat",200)).path("id").asText();
        String returned=send(f,cashier,"/returns","document-policy-return",f.returnRequest(sale,1)).path("id").asText();
        send(f,manager,"/returns/"+returned+"/review",null,f.approveReturn());
        send(f,manager,"/returns/"+returned+"/inspect",null,f.inspectReturn("DAMAGED","QUARANTINE"));
        f.mvc.perform(get(POS+"/refunds/quote/"+returned).param("sessionId",paying).with(manager))
            .andExpect(status().isConflict());
        assertThat(f.db.queryForObject("SELECT COUNT(*) FROM pos_cash_refunds",Integer.class)).isZero();
        assertThat(f.db.queryForObject("SELECT COUNT(*) FROM pos_credit_notes",Integer.class)).isZero();
        f.mvc.perform(get(POS+"/sessions/"+paying+"/reconciliation").with(manager))
            .andExpect(status().isOk()).andExpect(jsonPath("$.expectedCash").value(200));
    }

    private static com.fasterxml.jackson.databind.JsonNode send(PosTest f,RequestPostProcessor actor,String path,
            String key,Object data) throws Exception {
        var request=post(POS+path).with(actor).with(csrf()).contentType("application/json")
            .content(f.json.writeValueAsString(data));
        if(key!=null)request.header("Idempotency-Key",key);
        var response=f.mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse();
        return f.json.readTree(response.getContentAsString());
    }
}
