package com.saumya.pos.checkout;

/**
 * Provider-specific integration SPI. A live connector (for example, a configured
 * PSP client) implements these operations and is injected into LiveVendorPaymentAdapter.
 * It must use the persisted attempt ID as its idempotency key and authenticate status
 * responses/callbacks before returning SUCCESS.
 */
public interface LiveVendorPaymentGateway {
    VendorPaymentAdapter.Result initiate(VendorPaymentAdapter.Request request);
    VendorPaymentAdapter.Result resolve(VendorPaymentAdapter.Request request);
}
