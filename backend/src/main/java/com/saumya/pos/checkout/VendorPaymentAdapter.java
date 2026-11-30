package com.saumya.pos.checkout;

import java.math.BigDecimal;

/**
 * Provider-neutral online payment boundary. Marketplace business logic depends on
 * this contract, never on a mock or provider SDK. Provider connectors must return
 * the original merchant, attempt and amount so the service can verify the result.
 */
public interface VendorPaymentAdapter {
    enum Outcome { SUCCESS, FAILURE, PENDING }

    record Request(
        long tenantId,
        String orderId,
        String attemptId,
        String method,
        BigDecimal amount,
        String currency,
        String providerKey,
        String merchantAccount
    ) {}

    record Result(
        Outcome outcome,
        String merchantAccount,
        String attemptId,
        BigDecimal amount,
        String reference,
        String checkoutUrl
    ) {}

    /** MOCK or LIVE. Persisted with every payment attempt. */
    String paymentMode();

    /** True only when this adapter can currently initiate and query payments. */
    boolean available();

    /** Creates an idempotent provider-side payment intent for this persisted attempt. */
    Result initiate(Request request);

    /** Resolves the current state of the same provider-side attempt. */
    Result resolve(Request request);
}
