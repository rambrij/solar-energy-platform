package com.saumya.pos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

final class PosDiscountPermissionScenario {
    private static final String POS = "/api/v1/vendor/pos";

    private PosDiscountPermissionScenario() {}

    static void verify(PosTest fixture) throws Exception {
        fixture.update("INSERT INTO catalog_discount_policy VALUES(1,20)");
        var cashier = fixture.bearer("alice", "StaffPasswordForTests");
        var draft = fixture.mvc.perform(post(POS + "/drafts").with(csrf()).with(cashier)
            .header("Idempotency-Key", "discount-permission-draft").contentType("application/json")
            .content("""
                {"sessionId":"%s","items":[{"productId":1,"quantity":1}],
                 "discounts":{"billPercent":10,"reason":"Approved sale"}}
                """.formatted(fixture.session)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(99)).andReturn();
        String id = fixture.json.readTree(draft.getResponse().getContentAsString()).get("id").asText();

        fixture.removeAssignedRolePermission("alice", "POS_DISCOUNT_APPLY");
        String finalizeCash = POS + "/drafts/" + id + "/finalize-cash";
        fixture.mvc.perform(post(finalizeCash).with(csrf()).with(cashier)
            .contentType("application/json").content("{\"cashReceived\":100}"))
            .andExpect(status().isForbidden());

        for (String tender : new String[]{
            "{\"method\":\"CASH\",\"appliedAmount\":99,\"cashReceived\":100}",
            "{\"method\":\"UPI\",\"appliedAmount\":99}",
            "{\"method\":\"CARD\",\"appliedAmount\":99}"}) {
            fixture.mvc.perform(post(POS + "/sales/" + id + "/tenders").with(csrf()).with(cashier)
                .header("Idempotency-Key", "discount-permission-tender")
                .contentType("application/json").content(tender))
                .andExpect(status().isForbidden());
        }
        assertThat(fixture.db.queryForObject("SELECT status FROM orders WHERE id=?", String.class, id)).isEqualTo("DRAFT");
        assertThat(fixture.db.queryForObject("SELECT discount_reason FROM orders WHERE id=?", String.class, id)).isEqualTo("Approved sale");
        assertThat(fixture.db.queryForObject("SELECT state FROM stock_reservations WHERE order_id=?", String.class, id)).isEqualTo("HELD");
        assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM vendor_payment_attempts WHERE order_id=?", Integer.class, id)).isZero();

        fixture.addAssignedRolePermission("alice", "POS_DISCOUNT_APPLY");
        fixture.mvc.perform(post(finalizeCash).with(csrf()).with(cashier)
            .contentType("application/json").content("{\"cashReceived\":100}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(99));
    }
}
