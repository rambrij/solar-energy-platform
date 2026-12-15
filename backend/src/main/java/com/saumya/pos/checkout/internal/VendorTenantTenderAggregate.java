package com.saumya.pos.checkout.internal;

import java.math.BigDecimal;

public record VendorTenantTenderAggregate(
    String channel, String method, String paymentMode, long tenders, BigDecimal confirmedAmount
) { }
