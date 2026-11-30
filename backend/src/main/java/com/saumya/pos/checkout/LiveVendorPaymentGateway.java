package com.saumya.pos.checkout;

import java.util.Set;

/**
 * Provider-specific connector SPI. Implementations must authenticate provider responses,
 * use attemptId as the idempotency key, verify order/merchant/amount/currency before returning
 * SUCCESS, and support status reconciliation.
 */
public interface LiveVendorPaymentGateway {
    String providerKey();
    Set<String> allowedCheckoutHosts();
    VendorPaymentAdapter.Result initiate(VendorPaymentAdapter.Request request);
    VendorPaymentAdapter.Result resolve(VendorPaymentAdapter.Request request);
}
