package com.saumya.pos.checkout;

import com.saumya.pos.checkout.internal.PaymentAttempt;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PosTerminalPaymentVerifierTest {
    private static final Instant NOW = Instant.parse("2026-12-15T10:15:30Z");

    @Test
    void matchingProviderStatusMustBindMerchantOrderAttemptAmountCurrencyReferenceAndEvidence() {
        var gateway = mock(PosTerminalPaymentGateway.class);
        when(gateway.providerKey()).thenReturn("VENDOR_TERMINAL");
        var attempt = terminalAttempt();
        attempt.recordTerminalReference("terminal-ref-2026-001");
        when(gateway.query(any())).thenReturn(new PosTerminalPaymentGateway.Status(
            PosTerminalPaymentGateway.State.CONFIRMED,
            "VENDOR_TERMINAL",
            "order-1",
            attempt.id(),
            "merchant-17",
            new BigDecimal("125.00"),
            "INR",
            "terminal-ref-2026-001",
            "signed-terminal-evidence-1"
        ));

        var verifier = new PosTerminalPaymentVerifier(provider(gateway));
        var status = verifier.verify(attempt, "order-1");

        assertThat(status.state()).isEqualTo(PosTerminalPaymentGateway.State.CONFIRMED);
        assertThat(status.providerKey()).isEqualTo("VENDOR_TERMINAL");
        assertThat(status.evidenceReference()).isEqualTo("signed-terminal-evidence-1");
        verify(gateway).query(new PosTerminalPaymentGateway.StatusRequest(
            17L, "order-1", attempt.id(), "UPI", new BigDecimal("125.00"),
            "INR", "merchant-17", "terminal-ref-2026-001"
        ));
        // Verification returns evidence; the caller, not this adapter, owns order finalization.
        assertThat(attempt.state()).isEqualTo("PENDING_VERIFICATION");
    }

    @Test
    void mismatchedProviderStatusIsRejectedWithoutReturningConfirmation() {
        var gateway = mock(PosTerminalPaymentGateway.class);
        when(gateway.providerKey()).thenReturn("VENDOR_TERMINAL");
        var attempt = terminalAttempt();
        attempt.recordTerminalReference("terminal-ref-2026-002");
        when(gateway.query(any())).thenReturn(new PosTerminalPaymentGateway.Status(
            PosTerminalPaymentGateway.State.CONFIRMED,
            "OTHER_PROVIDER",
            "order-1",
            attempt.id(),
            "merchant-17",
            new BigDecimal("125.00"),
            "INR",
            "terminal-ref-2026-002",
            "signed-terminal-evidence-2"
        ));

        assertThatThrownBy(() -> new PosTerminalPaymentVerifier(provider(gateway)).verify(attempt, "order-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                assertThat(error.getStatusCode().value()).isEqualTo(HttpStatus.CONFLICT.value()));
        assertThat(attempt.state()).isEqualTo("PENDING_VERIFICATION");
    }

    @Test
    void nonTerminalOrResolvedAttemptIsRejectedBeforeProviderLookup() {
        var gateway = mock(PosTerminalPaymentGateway.class);
        var online = PaymentAttempt.online(17L, "order-1", "UPI",
            new BigDecimal("125.00"), new BigDecimal("125.00"),
            "MOCK", "MOCK", "merchant-17", NOW);
        var confirmed = terminalAttempt();
        confirmed.review("system:test", "CONFIRM", "terminal-ref", "evidence", "test approval", NOW);

        var verifier = new PosTerminalPaymentVerifier(provider(gateway));
        assertThatThrownBy(() -> verifier.verify(online, "order-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                assertThat(error.getStatusCode().value()).isEqualTo(HttpStatus.CONFLICT.value()));
        assertThatThrownBy(() -> verifier.verify(confirmed, "order-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                assertThat(error.getStatusCode().value()).isEqualTo(HttpStatus.CONFLICT.value()));
        verifyNoInteractions(gateway);
    }

    @Test
    void missingProviderAndMissingReferenceFailClosed() {
        var noProvider = new PosTerminalPaymentVerifier(provider(null));
        var validReferenceAttempt = terminalAttempt();
        validReferenceAttempt.recordTerminalReference("terminal-ref-no-provider");
        assertThatThrownBy(() -> noProvider.verify(validReferenceAttempt, "order-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                assertThat(error.getStatusCode().value()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE.value()));

        var gateway = mock(PosTerminalPaymentGateway.class);
        when(gateway.providerKey()).thenReturn("VENDOR_TERMINAL");
        var noReference = terminalAttempt();
        assertThatThrownBy(() -> new PosTerminalPaymentVerifier(provider(gateway)).verify(noReference, "order-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                assertThat(error.getStatusCode().value()).isEqualTo(HttpStatus.CONFLICT.value()));
        verifyNoInteractions(gateway);
    }

    @Test
    void terminalReferenceIsIdempotentImmutableMetadataAndNeverConfirmsTheTender() {
        var attempt = terminalAttempt();
        attempt.recordTerminalReference("terminal-ref-2026-003");
        attempt.recordTerminalReference("terminal-ref-2026-003");

        assertThat(attempt.reference()).isEqualTo("terminal-ref-2026-003");
        assertThat(attempt.state()).isEqualTo("PENDING_VERIFICATION");
        assertThatThrownBy(() -> attempt.recordTerminalReference("different-reference"))
            .isInstanceOf(IllegalStateException.class);
        assertThat(attempt.state()).isEqualTo("PENDING_VERIFICATION");
    }

    private static PaymentAttempt terminalAttempt() {
        return PaymentAttempt.terminal(17L, "order-1", "UPI", "merchant-17",
            new BigDecimal("125.00"), new BigDecimal("125.00"), "INR", NOW);
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<PosTerminalPaymentGateway> provider(PosTerminalPaymentGateway gateway) {
        ObjectProvider<PosTerminalPaymentGateway> provider = mock(ObjectProvider.class);
        when(provider.orderedStream()).thenReturn(gateway == null ? Stream.empty() : Stream.of(gateway));
        return provider;
    }
}
