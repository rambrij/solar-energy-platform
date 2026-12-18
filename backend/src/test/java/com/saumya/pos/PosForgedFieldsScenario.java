package com.saumya.pos;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

final class PosForgedFieldsScenario {
    private PosForgedFieldsScenario() {}

    static void verify(PosTest fixture) throws Exception {
        String pos="/api/v1/vendor/pos";
        var cashier=fixture.bearer("alice","StaffPasswordForTests");
        var foreignSession=(String)fixture.asScope(fixture.b,()->fixture.service.open(
            fixture.b,new com.saumya.pos.retail.PosService.OpenSession(2,BigDecimal.ZERO))).get("id");
        String scope="\"sessionId\":\""+fixture.session+"\"";
        String items="\"items\":[{\"productId\":1,\"quantity\":1}]";
        String body="{"+scope+","+items+",\"cashReceived\":120}";
        List<String> forged=List.of(
            "\"tenant_id\":2", "\"tenantId\":2", "\"branch_id\":2", "\"branchId\":2",
            "\"cashier_user_id\":\"bob\"", "\"cashier\":\"bob\"", "\"pos_session_id\":\""+foreignSession+"\"",
            "\"payment_status\":\"PAID\"", "\"status\":\"PAID\"", "\"username\":\"bob\"", "\"customerId\":999",
            "\"price\":1", "\"total\":1");
        for(String field:forged){
            fixture.mvc.perform(post(pos+"/sales").with(csrf()).with(cashier).header("Idempotency-Key","forged-sale-input")
                .contentType("application/json").content(body.substring(0,body.length()-1)+","+field+"}"))
                .andExpect(status().isBadRequest());
        }
        for(String invalid:List.of(
                body.replace("\"quantity\":1","\"quantity\":1,\"unitPrice\":1"),
                body.replace(scope,scope+",\"sessionId\":\""+foreignSession+"\""),
                body.replace("\"quantity\":1","\"quantity\":1,\"quantity\":2"),
                body+" {\"status\":\"PAID\"}")){
            fixture.mvc.perform(post(pos+"/sales").with(csrf()).with(cashier).header("Idempotency-Key","forged-sale-shape")
                .contentType("application/json").content(invalid)).andExpect(status().isBadRequest());
        }
        fixture.mvc.perform(post(pos+"/sales").with(csrf()).with(cashier).header("Idempotency-Key","foreign-sale-session")
            .contentType("application/json").content(body.replace(fixture.session,foreignSession)))
            .andExpect(status().isNotFound());
        assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM orders",Integer.class)).isZero();
        assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM stock_reservations",Integer.class)).isZero();
        assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM vendor_payment_attempts",Integer.class)).isZero();

        String draftBody="{"+scope+","+items+"}";
        var created=fixture.mvc.perform(post(pos+"/drafts").with(csrf()).with(cashier).header("Idempotency-Key","trusted-sale-draft")
            .header("X-Tenant-Id","2").header("X-Branch-Id","2").header("X-Cashier","bob").header("X-User-Id","bob")
            .contentType("application/json").content(draftBody))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(110)).andReturn();
        String id=fixture.json.readTree(created.getResponse().getContentAsString()).get("id").asText();
        String tender="{\"method\":\"CASH\",\"appliedAmount\":110,\"cashReceived\":120";
        for(String field:List.of("\"status\":\"CONFIRMED\"","\"paymentStatus\":\"PAID\"","\"confirmedBy\":\"bob\"")){
            fixture.mvc.perform(post(pos+"/sales/"+id+"/tenders").with(csrf()).with(cashier).header("Idempotency-Key","forged-tender")
                .contentType("application/json").content(tender+","+field+"}")).andExpect(status().isBadRequest());
        }
        assertThat(fixture.db.queryForObject("SELECT status FROM orders WHERE id=?",String.class,id)).isEqualTo("DRAFT");
        assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM vendor_payment_attempts WHERE order_id=?",Integer.class,id)).isZero();
        fixture.mvc.perform(post(pos+"/drafts/"+id+"/finalize-cash").with(csrf()).with(cashier)
            .contentType("application/json").content("{\"cashReceived\":120}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(110))
            .andExpect(jsonPath("$.branch_id").value(1)).andExpect(jsonPath("$.items[0].price").value(100));
        Map<String,Object> saved=fixture.db.queryForMap("SELECT cashier,session_id,status FROM orders WHERE tenant_id=1 AND branch_id=1 AND id=?",id);
        assertThat(saved).containsEntry("cashier","alice").containsEntry("session_id",fixture.session).containsEntry("status","PAID");
        assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM inventory_ledger WHERE tenant_id=1 AND order_id=?",Integer.class,id)).isEqualTo(1);
        assertThat(fixture.db.queryForObject("SELECT quantity FROM inventory WHERE tenant_id=2 AND branch_id=2 AND product_id=2",Integer.class)).isEqualTo(1);
    }
}
