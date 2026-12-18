package com.saumya.pos;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

final class PosServerBillScenario {
    private static final String POS = "/api/v1/vendor/pos";

    private PosServerBillScenario() {}

    static void verify(PosTest fixture) throws Exception {
        var cashier = fixture.bearer("alice", "StaffPasswordForTests");
        fixture.update("INSERT INTO catalog_discount_policy VALUES(1,20)");
        String draftBody = """
            {"sessionId":"%s","items":[{"productId":1,"quantity":1}],
             "discounts":{"linePercent":{"1":10},"billPercent":10,"reason":"Approved sale"}}
            """.formatted(fixture.session);

        fixture.mvc.perform(post(POS + "/drafts").with(csrf()).with(cashier)
            .header("Idempotency-Key", "server-bill-stock").contentType("application/json")
            .content(draftBody.replace("\"quantity\":1", "\"quantity\":2")))
            .andExpect(status().isConflict());
        assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM orders", Integer.class)).isZero();
        assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM stock_reservations", Integer.class)).isZero();

        fixture.mvc.perform(post(POS + "/drafts").with(csrf()).with(cashier)
            .header("Idempotency-Key", "server-bill-discount").contentType("application/json")
            .content(draftBody.replace("\"billPercent\":10", "\"billPercent\":20")))
            .andExpect(status().isConflict());

        var draft = fixture.mvc.perform(post(POS + "/drafts").with(csrf()).with(cashier)
            .header("Idempotency-Key", "server-bill-draft").contentType("application/json")
            .content(draftBody))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].unitPrice").value(100))
            .andExpect(jsonPath("$.items[0].discount").value(19))
            .andExpect(jsonPath("$.items[0].tax").value(8.10))
            .andExpect(jsonPath("$.total").value(89.10)).andReturn();
        String id = fixture.json.readTree(draft.getResponse().getContentAsString()).get("id").asText();
        assertThat(fixture.db.queryForObject("SELECT reserved FROM inventory WHERE tenant_id=1 AND product_id=1", Integer.class)).isEqualTo(1);

        String finalize = POS + "/drafts/" + id + "/finalize-cash";
        fixture.mvc.perform(post(finalize).with(csrf()).with(cashier)
            .contentType("application/json").content("{\"cashReceived\":89.09}"))
            .andExpect(status().isConflict());
        fixture.mvc.perform(post(finalize).with(csrf()).with(cashier)
            .contentType("application/json").content("{\"cashReceived\":100,\"changeGiven\":50}"))
            .andExpect(status().isBadRequest());
        for (String catalogue : new String[]{"price=101", "price=100,tax_rate=11"}) {
            fixture.update("UPDATE products SET " + catalogue + " WHERE tenant_id=1 AND id=1");
            fixture.mvc.perform(post(finalize).with(csrf()).with(cashier)
                .contentType("application/json").content("{\"cashReceived\":100}"))
                .andExpect(status().isConflict());
        }
        assertThat(fixture.db.queryForObject("SELECT status FROM orders WHERE id=?", String.class, id)).isEqualTo("DRAFT");
        assertThat(fixture.db.queryForObject("SELECT state FROM stock_reservations WHERE order_id=?", String.class, id)).isEqualTo("HELD");
        assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM vendor_payment_attempts WHERE order_id=?", Integer.class, id)).isZero();
        assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM inventory_ledger WHERE order_id=?", Integer.class, id)).isZero();

        fixture.update("UPDATE products SET tax_rate=10 WHERE tenant_id=1 AND id=1");
        fixture.mvc.perform(post(finalize).with(csrf()).with(cashier)
            .contentType("application/json").content("{\"cashReceived\":100}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.change_given").value(10.90));
        fixture.update("UPDATE products SET price=200,tax_rate=18 WHERE tenant_id=1 AND id=1");
        fixture.mvc.perform(get(POS + "/receipts/" + id).with(cashier))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].price").value(100))
            .andExpect(jsonPath("$.items[0].discount").value(19))
            .andExpect(jsonPath("$.items[0].tax").value(8.10))
            .andExpect(jsonPath("$.total").value(89.10))
            .andExpect(jsonPath("$.change_given").value(10.90));
        assertThat(fixture.db.queryForObject("SELECT change_given FROM orders WHERE id=?", BigDecimal.class, id)).isEqualByComparingTo("10.90");
        assertThat(fixture.db.queryForObject("SELECT quantity FROM inventory WHERE tenant_id=1 AND product_id=1", Integer.class)).isZero();
        assertThat(fixture.db.queryForObject("SELECT state FROM stock_reservations WHERE order_id=?", String.class, id)).isEqualTo("CONSUMED");
        assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM inventory_ledger WHERE order_id=?", Integer.class, id)).isEqualTo(1);
    }
}
