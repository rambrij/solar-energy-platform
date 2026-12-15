package com.saumya.pos.checkout;

import java.math.BigDecimal;

/** Provider-neutral terminal/UPI status connector. Implementations must verify provider signatures. */
public interface PosTerminalPaymentGateway {
    String providerKey();

    Status query(StatusRequest request);

    record StatusRequest(long tenantId, String orderId, String attemptId, String method,
                         BigDecimal amount, String currency, String merchantAccount,
                         String providerReference) {}

    record Status(State state, String providerKey, String orderId, String attemptId,
                  String merchantAccount, BigDecimal amount, String currency,
                  String providerReference, String evidenceReference) {}

    enum State { CONFIRMED, FAILED, UNKNOWN }
}
