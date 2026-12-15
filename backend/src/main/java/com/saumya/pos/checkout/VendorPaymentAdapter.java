package com.saumya.pos.checkout;

import java.math.BigDecimal;

/** Provider-neutral payment boundary shared by local simulation and live PSP connectors. */
public interface VendorPaymentAdapter {
    enum Outcome { SUCCESS, FAILURE, PENDING }

    record Request(long orderTenantId, String orderId, String attemptId, String method, BigDecimal amount,
            String currency, String providerKey, String merchantAccount) {}

    record Result(Outcome outcome, String providerKey, String orderId, String merchantAccount,
            String attemptId, BigDecimal amount, String currency, String reference, String checkoutUrl) {}

    /** MOCK or LIVE. */
    String paymentMode();

    /** Stable provider identifier, e.g. MOCK or a configured PSP key. */
    String providerKey();

    /** True only when the selected adapter can initiate and resolve payments. */
    boolean available();

    /** Whether this adapter's provider-specific host allowlist accepts the redirect URL. */
    boolean allowsCheckoutUrl(String checkoutUrl);

    Result initiate(Request request);
    Result resolve(Request request);
}
