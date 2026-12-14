package com.saumya.pos.checkout;

import com.saumya.pos.checkout.internal.PaymentAttempt;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Validates authenticated provider status before a terminal tender can move out
 * of reconciliation. No cashier-entered reference is accepted as proof.
 */
@Service
public class PosTerminalPaymentVerifier {
    private final ObjectProvider<PosTerminalPaymentGateway> gateways;

    public PosTerminalPaymentVerifier(ObjectProvider<PosTerminalPaymentGateway> gateways) {
        this.gateways = gateways;
    }

    public PosTerminalPaymentGateway.Status verify(PaymentAttempt attempt, String orderId) {
        if (attempt == null || !attempt.terminal() || !attempt.unresolved()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only an unresolved terminal tender can be reconciled");
        }
        String reference = attempt.reference();
        if (reference == null || reference.isBlank()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A provider reference is required for status reconciliation");
        }
        var gateway = gateways.orderedStream().findFirst().orElseThrow(() ->
            new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "No authenticated terminal provider is configured; use the supervised evidence workflow"));
        String providerKey = gateway.providerKey();
        if (providerKey == null || providerKey.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "The terminal provider identity is not configured");
        }
        var status = gateway.query(new PosTerminalPaymentGateway.StatusRequest(
            attempt.tenantId(), orderId, attempt.id(), attempt.method(), attempt.amount(),
            Objects.requireNonNullElse(attempt.currency(), "INR"), attempt.merchant(), reference));
        if (status == null || status.state() == null
            || status.amount() == null
            || !providerKey.equals(status.providerKey())
            || !orderId.equals(status.orderId())
            || !attempt.id().equals(status.attemptId())
            || !attempt.merchant().equals(status.merchantAccount())
            || attempt.amount().compareTo(status.amount()) != 0
            || !Objects.equals(Objects.requireNonNullElse(attempt.currency(), "INR"), status.currency())
            || !reference.equals(status.providerReference())
            || status.evidenceReference() == null || status.evidenceReference().isBlank()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Terminal provider status failed merchant, order, amount, currency, reference or evidence validation");
        }
        return status;
    }
}
