package com.saumya.pos;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

final class PosTerminalAuditScenario {
    private static final String POS = "/api/v1/vendor/pos";

    private PosTerminalAuditScenario() {}

    static void verifyCancelledDraft(PosTest fixture) throws Exception {
        var cashier=fixture.bearer("alice","StaffPasswordForTests");
        var open=fixture.db.queryForMap("""
            SELECT actor,session_id,terminal_reference,amount,after_state FROM pos_audit
            WHERE tenant_id=1 AND branch_id=1 AND action='SESSION_OPEN' AND resource_id=?
            """, fixture.session);
        assertThat(open).containsEntry("actor","alice").containsEntry("session_id",fixture.session)
            .containsEntry("terminal_reference","1").containsEntry("after_state","OPEN");
        assertThat((BigDecimal)open.get("amount")).isEqualByComparingTo("50");

        var draft=fixture.mvc.perform(post(POS+"/drafts").with(csrf()).with(cashier)
            .header("Idempotency-Key","audit-cancel-draft").contentType("application/json")
            .content("""
                {"sessionId":"%s","items":[{"productId":1,"quantity":1}]}
                """.formatted(fixture.session))).andExpect(status().isOk()).andReturn();
        String id=fixture.json.readTree(draft.getResponse().getContentAsString()).get("id").asText();
        for(int retry=0;retry<2;retry++){
            fixture.mvc.perform(post(POS+"/drafts/"+id+"/cancel").with(csrf()).with(cashier)
                .contentType("application/json").content("{\"reason\":\"Buyer cancelled before payment\"}"))
                .andExpect(status().isOk());
        }
        var cancelled=fixture.db.queryForMap("""
            SELECT actor,session_id,terminal_reference,amount,before_state,after_state,reason,correlation_id,created_at
            FROM pos_audit WHERE tenant_id=1 AND branch_id=1 AND resource_id=? AND action='DRAFT_CANCEL'
            """,id);
        assertThat(cancelled).containsEntry("actor","alice").containsEntry("session_id",fixture.session)
            .containsEntry("terminal_reference","1").containsEntry("before_state","DRAFT")
            .containsEntry("after_state","CANCELLED").containsEntry("reason","Buyer cancelled before payment");
        assertThat((BigDecimal)cancelled.get("amount")).isEqualByComparingTo("110");
        assertThat(cancelled.get("correlation_id")).isNotNull();
        assertThat(cancelled.get("created_at")).isNotNull();
    }

    static void verify(PosTest fixture, String method, String decision) throws Exception {
        fixture.enableTerminal();
        fixture.supervisor("backup-reviewer");
        var cashier = fixture.bearer("alice", "StaffPasswordForTests");
        var manager = fixture.bearer("manager", "StaffPasswordForTests");
        var draft = fixture.mvc.perform(post(POS + "/drafts").with(csrf()).with(cashier)
            .header("Idempotency-Key", "audit-terminal-draft").contentType("application/json")
            .content("""
                {"sessionId":"%s","items":[{"productId":1,"quantity":1}],"invoiceRequested":true}
                """.formatted(fixture.session)))
            .andExpect(status().isOk()).andReturn();
        String id = fixture.json.readTree(draft.getResponse().getContentAsString()).get("id").asText();
        String tenders = POS + "/sales/" + id + "/tenders";
        fixture.mvc.perform(post(tenders).with(csrf()).with(cashier)
            .header("Idempotency-Key", "reject-card-like-reference").contentType("application/json")
            .content("""
                {"method":"%s","appliedAmount":110,"providerReference":"4111111111111111"}
                """.formatted(method)))
            .andExpect(status().isBadRequest());
        assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM vendor_payment_attempts WHERE order_id=?",Integer.class,id))
            .isZero();
        var tender = fixture.mvc.perform(post(tenders).with(csrf()).with(cashier)
            .header("Idempotency-Key", "audit-tender-record").contentType("application/json")
            .content("""
                {"method":"%s","appliedAmount":110,"providerReference":"mock-terminal-237"}
                """.formatted(method)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.tenders[0].state").value("PENDING_VERIFICATION"))
            .andExpect(jsonPath("$.tenders[0].reference").value("mock-terminal-237")).andReturn();
        fixture.mvc.perform(post(tenders).with(csrf()).with(cashier)
            .header("Idempotency-Key", "forged-terminal-confirmation").contentType("application/json")
            .content("""
                {"method":"%s","appliedAmount":110,"reference":"cashier-entered","state":"CONFIRMED"}
                """.formatted(method)))
            .andExpect(status().isBadRequest());
        String attemptId = fixture.json.readTree(tender.getResponse().getContentAsString())
            .at("/tenders/0/attemptId").asText();
        for (int retry=0; retry<2; retry++) {
            fixture.mvc.perform(post(tenders + "/" + attemptId + "/unknown").with(csrf()).with(cashier))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("UNKNOWN_RECONCILIATION_REQUIRED"));
        }

        fixture.mvc.perform(post(POS + "/sales/" + id + "/finalize").with(csrf()).with(cashier)
            .header("Idempotency-Key", "unknown-finalize")).andExpect(status().isConflict());
        fixture.mvc.perform(post(tenders).with(csrf()).with(cashier)
            .header("Idempotency-Key", "unknown-second-charge").contentType("application/json")
            .content("""
                {"method":"%s","appliedAmount":110}
                """.formatted(method))).andExpect(status().isConflict());
        assertThat(fixture.db.queryForObject("SELECT COUNT(*) FROM vendor_payment_attempts WHERE order_id=?",Integer.class,id))
            .isEqualTo(1);
        assertThat(fixture.db.queryForObject("SELECT state FROM stock_reservations WHERE order_id=?",String.class,id))
            .isEqualTo("HELD");
        assertThatThrownBy(()->fixture.as("manager",()->fixture.payments.finalizeVerified("manager",id,attemptId)))
            .hasMessageContaining("confirmed terminal attempt");

        String review = POS + "/payments/review/" + id;
        String body = """
            {"attemptId":"%s","decision":"%s","reference":"mock-terminal-237",
             "evidence":"mock-reconciliation-237","reason":"Checked the mock terminal record"}
            """.formatted(attemptId,decision);
        fixture.mvc.perform(post(review).with(csrf()).with(cashier)
            .contentType("application/json").content(body)).andExpect(status().isForbidden());
        boolean confirmed = "CONFIRM".equals(decision);
        String finalState = confirmed ? "CONFIRMED" : "FAILED";
        for (int retry=0; retry<2; retry++) {
            fixture.mvc.perform(post(review).with(csrf()).with(manager)
                .contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value(finalState));
        }

        fixture.mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(review).with(manager))
            .andExpect(status().isOk()).andExpect(jsonPath("$.state").value(finalState))
            .andExpect(jsonPath("$.reviewedBy").value("manager"))
            .andExpect(jsonPath("$.evidenceReference").value("mock-reconciliation-237"))
            .andExpect(jsonPath("$.reviewReason").value("Checked the mock terminal record"))
            .andExpect(jsonPath("$.reviewedAt").isNotEmpty());
        if (confirmed) {
            assertThatThrownBy(()->fixture.as("alice",()->fixture.payments.finalizeVerified("alice",id,attemptId)))
                .hasMessageContaining("different authorized supervisor");
            assertThatThrownBy(()->fixture.as("backup-reviewer",()->fixture.payments.finalizeVerified("backup-reviewer",id,attemptId)))
                .hasMessageContaining("supervisor who verified");
        }

        var rows = fixture.db.queryForList("""
            SELECT action,actor,terminal_reference,amount,reason,before_state,after_state,created_at,
                   session_id,resource_id FROM pos_audit WHERE tenant_id=1 AND branch_id=1 AND correlation_id=?
            """, attemptId);
        assertThat(rows).hasSize(3).allSatisfy(row -> {
            assertThat(row).containsEntry("session_id",fixture.session).containsEntry("resource_id",id);
            assertThat((BigDecimal)row.get("amount")).isEqualByComparingTo("110");
            assertThat(row.get("created_at")).isNotNull();
        });
        assertThat(rows).anySatisfy(row -> assertThat(row).containsEntry("action","TENDER_RECORD")
            .containsEntry("actor","alice").containsEntry("before_state","NOT_RECORDED")
            .containsEntry("after_state","PENDING_VERIFICATION"));
        assertThat(rows).anySatisfy(row -> assertThat(row).containsEntry("action","TERMINAL_TENDER_UNKNOWN")
            .containsEntry("actor","alice").containsEntry("before_state","PENDING_VERIFICATION")
            .containsEntry("after_state","UNKNOWN_RECONCILIATION_REQUIRED"));
        assertThat(rows).anySatisfy(row -> assertThat(row)
            .containsEntry("action",confirmed?"TERMINAL_TENDER_CONFIRM":"TERMINAL_TENDER_FAIL")
            .containsEntry("actor","manager").containsEntry("terminal_reference","mock-terminal-237")
            .containsEntry("reason","Checked the mock terminal record").containsEntry("before_state","UNKNOWN_RECONCILIATION_REQUIRED")
            .containsEntry("after_state",finalState));

        var documents = fixture.db.queryForList("""
            SELECT action,actor,before_state,after_state FROM pos_audit WHERE tenant_id=1 AND branch_id=1
              AND resource_id=? AND action IN ('SALE_COMPLETE','INVOICE_ISSUE')
            """, id);
        if (confirmed) {
            assertThat(documents).hasSize(2).allSatisfy(row -> assertThat(row)
                .containsEntry("actor","manager").containsEntry("after_state","PAID"));
            assertThat(fixture.db.queryForObject("SELECT receipt_number FROM orders WHERE id=?",Long.class,id)).isNotNull();
        } else {
            assertThat(documents).isEmpty();
        }
    }
}
