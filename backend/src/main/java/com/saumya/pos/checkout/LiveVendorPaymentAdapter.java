package com.saumya.pos.checkout;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Production/staging adapter selector. This delegates only to a real provider
 * connector; if none is installed it fails closed and never manufactures success.
 */
@Component
@ConditionalOnProperty(prefix = "payments", name = "mock-payment-enabled", havingValue = "false", matchIfMissing = true)
public class LiveVendorPaymentAdapter implements VendorPaymentAdapter {
    private final ObjectProvider<LiveVendorPaymentGateway> gateways;

    public LiveVendorPaymentAdapter(ObjectProvider<LiveVendorPaymentGateway> gateways) {
        this.gateways = gateways;
    }

    @Override
    public String paymentMode() {
        return "LIVE";
    }

    @Override
    public boolean available() {
        return gateways.getIfAvailable() != null;
    }

    @Override
    public Result initiate(Request request) {
        return gateway().initiate(request);
    }

    @Override
    public Result resolve(Request request) {
        return gateway().resolve(request);
    }

    private LiveVendorPaymentGateway gateway() {
        LiveVendorPaymentGateway gateway = gateways.getIfAvailable();
        if (gateway == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "No live payment-provider connector is configured. Mock payments remain disabled.");
        }
        return gateway;
    }
}
