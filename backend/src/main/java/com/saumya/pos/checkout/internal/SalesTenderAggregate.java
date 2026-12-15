package com.saumya.pos.checkout.internal;

import java.math.BigDecimal;

public record SalesTenderAggregate(String method, long tenders, BigDecimal appliedAmount) {}
