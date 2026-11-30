package com.saumya.pos.checkout;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Local/test-only adapter. It never contacts a bank, merchant account or payment
 * network. Its state is persisted as payment_mode=MOCK before confirmation.
 */
@Component
@ConditionalOnProperty(prefix = "payments", name = "mock-payment-enabled", havingValue = "true")
public class MockVendorPaymentAdapter implements VendorPaymentAdapter {
    private final PaymentPolicy policy;

    public MockVendorPaymentAdapter(PaymentPolicy policy) {
        this.policy = policy;
    }

    @Override
    public String paymentMode() {
        return "MOCK";
    }

    @Override
    public boolean available() {
        return policy.enabled();
    }

    @Override
    public Result initiate(Request request) {
        policy.requireMockEnabled();
        validateMockRequest(request);
        return new Result(Outcome.PENDING, request.merchantAccount(), request.attemptId(),
            request.amount(), "MOCK-" + request.attemptId(), null);
    }

    @Override
    public Result resolve(Request request) {
        policy.requireMockEnabled();
        validateMockRequest(request);
        Outcome outcome = policy.mockOutcome();
        return new Result(outcome, request.merchantAccount(), request.attemptId(),
            request.amount(), "MOCK-" + outcome.name() + "-" + request.attemptId(), null);
    }

    private void validateMockRequest(Request request) {
        if (request == null || request.tenantId() <= 0 || request.attemptId() == null
                || request.amount() == null || request.amount().signum() < 0
                || !"MOCK".equals(request.providerKey())
                || !("mock-vendor-" + request.tenantId()).equals(request.merchantAccount())) {
            throw new IllegalArgumentException("Mock payment context is invalid");
        }
    }
}
