package com.saumya.pos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

final class PosDiagnosticPrivacyScenario {
    private PosDiagnosticPrivacyScenario() {}

    static void verify(PosTest fixture, org.springframework.boot.test.system.CapturedOutput logs) throws Exception {
        fixture.enableTerminal();
        var cashier=fixture.bearer("alice","StaffPasswordForTests");
        var manager=fixture.bearer("manager","StaffPasswordForTests");
        String pos="/api/v1/vendor/pos";
        String email="buyer-pos039@example.test";
        String tax="22ABCDE1234F1Z5";
        String number="+91 98765 43210";
        String card="4111111111111111";
        String reason="Verified with "+email+" at "+number+" using tax ID: "+tax;
        String shift=pos+"/sessions/"+fixture.session;
        var movement=fixture.mvc.perform(post(shift+"/cash-movements").with(csrf()).with(cashier)
            .header("Idempotency-Key","privacy-drawer-039").contentType("application/json")
            .content(fixture.json.writeValueAsString(java.util.Map.of("type","CASH_IN","amount",5,"reason",reason))))
            .andExpect(status().isOk()).andReturn();
        assertThat(movement.getResponse().getContentAsString()).contains("Verified with", "[redacted]")
            .doesNotContain(email,tax,number);

        var support=fixture.mvc.perform(get(shift+"/drawer-review").with(manager))
            .andExpect(status().isOk()).andReturn();
        assertThat(support.getResponse().getContentAsString()).contains("Verified with","[redacted]")
            .doesNotContain(email,tax,number);
        assertThat(fixture.db.queryForObject(
            "SELECT reason FROM pos_audit WHERE correlation_id='privacy-drawer-039'",String.class))
            .contains("Verified with","[redacted]").doesNotContain(email,tax,number);

        var draft=fixture.mvc.perform(post(pos+"/drafts").with(csrf()).with(cashier)
            .header("Idempotency-Key","privacy-tender-039").contentType("application/json").content("""
                {"sessionId":"%s","items":[{"productId":1,"quantity":1}]}
                """.formatted(fixture.session)))
            .andExpect(status().isOk()).andReturn();
        String order=fixture.json.readTree(draft.getResponse().getContentAsString()).get("id").asText();
        var tender=fixture.mvc.perform(post(pos+"/sales/"+order+"/tenders").with(csrf()).with(cashier)
            .header("Idempotency-Key","privacy-tender-attempt-039").contentType("application/json")
            .content("{\"method\":\"CARD\",\"appliedAmount\":110}"))
            .andExpect(status().isOk()).andReturn();
        String attempt=fixture.json.readTree(tender.getResponse().getContentAsString()).at("/tenders/0/attemptId").asText();

        String review=pos+"/payments/review/"+order;
        var rejected=fixture.mvc.perform(post(review).with(csrf()).with(manager).contentType("application/json")
            .content(fixture.json.writeValueAsString(java.util.Map.of("attemptId",attempt,"decision","CONFIRM",
                "reference",card,"evidence","mock-evidence-039","reason","Confirmed terminal result"))))
            .andExpect(status().isBadRequest()).andReturn();
        assertThat(rejected.getResponse().getContentAsString()).doesNotContain(card);

        fixture.mvc.perform(post(review).with(csrf()).with(manager).contentType("application/json")
            .content(fixture.json.writeValueAsString(java.util.Map.of("attemptId",attempt,"decision","CONFIRM",
                "reference","terminal-039","evidence","mock-evidence-039","reason",reason))))
            .andExpect(status().isOk());
        var diagnostics=fixture.mvc.perform(get(review).with(manager))
            .andExpect(status().isOk()).andReturn();
        assertThat(diagnostics.getResponse().getContentAsString()).contains("Verified with","[redacted]","terminal-039")
            .doesNotContain(email,tax,number,card);
        assertThat(fixture.db.queryForObject(
            "SELECT reason FROM pos_audit WHERE correlation_id=? AND action='TERMINAL_TENDER_CONFIRM'",String.class,attempt))
            .contains("Verified with","[redacted]").doesNotContain(email,tax,number,card);

        var metrics=fixture.mvc.perform(get("/actuator/prometheus").with(user("test-metrics-reader")
            .authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("PLATFORM_ANALYTICS_VIEW"))))
            .andExpect(status().isOk()).andReturn();
        assertThat(metrics.getResponse().getContentAsString()).contains("http_server_requests_seconds")
            .doesNotContain(email,tax,number,card);
        assertThat(logs.getAll()).doesNotContain(email,tax,number,card);
    }
}
