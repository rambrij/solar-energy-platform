package com.saumya.pos;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

final class PosDrawerAuditScenario {
    private PosDrawerAuditScenario() {}

    static void verify(PosTest fixture) throws Exception {
        fixture.supervisor("audit-manager");
        var cashier = fixture.bearer("alice", "StaffPasswordForTests");
        var supervisor = fixture.bearer("audit-manager", "StaffPasswordForTests");
        String shift = "/api/v1/vendor/pos/sessions/" + fixture.session;
        String movementKey = "audit-drawer-safe-drop";
        String movement = """
            {"type":"SAFE_DROP","amount":15,"reason":"Move excess cash to safe"}
            """;
        for (int n = 0; n < 2; n++) {
            fixture.mvc.perform(post(shift + "/cash-movements").with(csrf()).with(cashier)
                .header("Idempotency-Key", movementKey).contentType("application/json").content(movement))
                .andExpect(status().isOk());
        }
        var drawer = fixture.db.queryForMap("""
            SELECT tenant_id,branch_id,actor,session_id,terminal_reference,amount,reason,
                   resource_id,before_state,after_state,created_at
            FROM pos_audit WHERE action='SAFE_DROP' AND correlation_id=?
            """, movementKey);
        assertThat(drawer).containsEntry("actor", "alice").containsEntry("session_id", fixture.session)
            .containsEntry("terminal_reference", "1").containsEntry("reason", "Move excess cash to safe");
        assertThat(((Number)drawer.get("tenant_id")).longValue()).isEqualTo(1);
        assertThat(((Number)drawer.get("branch_id")).longValue()).isEqualTo(1);
        assertThat((BigDecimal)drawer.get("amount")).isEqualByComparingTo("15");
        assertThat(new BigDecimal((String)drawer.get("before_state"))).isEqualByComparingTo("50");
        assertThat(new BigDecimal((String)drawer.get("after_state"))).isEqualByComparingTo("35");
        assertThat(drawer.get("created_at")).isNotNull();
        assertThat(drawer.get("resource_id")).isEqualTo(fixture.db.queryForObject(
            "SELECT id FROM pos_cash_movements WHERE session_id=? AND idempotency_key=?", String.class, fixture.session, movementKey));

        String closeKey = UUID.randomUUID().toString();
        fixture.mvc.perform(post(shift + "/close").with(csrf()).with(cashier)
            .contentType("application/json").content("""
                {"countedCash":34,"reason":"Drawer shortage","requestId":"%s"}
                """.formatted(closeKey))).andExpect(status().isOk());
        String review = """
            {"reason":"Reviewed cash count","requestId":"%s"}
            """.formatted(closeKey);
        fixture.mvc.perform(post(shift + "/approve-variance").with(csrf()).with(cashier)
            .contentType("application/json").content(review)).andExpect(status().isForbidden());
        for (int n = 0; n < 2; n++) {
            fixture.mvc.perform(post(shift + "/approve-variance").with(csrf()).with(supervisor)
                .contentType("application/json").content(review)).andExpect(status().isOk());
        }
        var audit = fixture.db.queryForList("""
            SELECT actor,reason,before_state,after_state,session_id,terminal_reference,resource_id,amount,created_at
            FROM pos_audit WHERE tenant_id=1 AND branch_id=1 AND correlation_id=? ORDER BY action
            """, closeKey);
        assertThat(audit).hasSize(2);
        assertThat(audit.getFirst()).containsEntry("actor", "audit-manager").containsEntry("reason", "Reviewed cash count")
            .containsEntry("before_state", "CLOSING").containsEntry("after_state", "CLOSED");
        assertThat(audit.getLast()).containsEntry("actor", "alice").containsEntry("reason", "Drawer shortage")
            .containsEntry("before_state", "OPEN").containsEntry("after_state", "CLOSING");
        for (var event : audit) {
            assertThat(event).containsEntry("session_id", fixture.session).containsEntry("terminal_reference", "1")
                .containsEntry("resource_id", fixture.session);
            assertThat((BigDecimal)event.get("amount")).isEqualByComparingTo("34");
            assertThat(event.get("created_at")).isNotNull();
        }
    }
}
