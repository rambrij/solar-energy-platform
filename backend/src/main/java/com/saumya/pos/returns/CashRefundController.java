package com.saumya.pos.returns;

import com.saumya.pos.catalog.PosCatalogService;
import com.saumya.pos.retail.PosService;
import com.saumya.pos.shared.Pricing;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/v1/vendor/pos/refunds")
@PreAuthorize("hasAuthority('POS_VIEW') and hasAuthority('POS_REFUND_VIEW')")
public class CashRefundController {
    private final CashRefundService service;
    private final PosService retail;
    private final PosCatalogService catalogue;
    private final Pricing pricing;

    record ExchangeEstimate(String replacementName, int quantity, BigDecimal replacementTotal,
            BigDecimal returnValue, BigDecimal difference) {}
    
    public CashRefundController(CashRefundService service, PosService retail,
            PosCatalogService catalogue, Pricing pricing) {
        this.service = service;
        this.retail = retail;
        this.catalogue = catalogue;
        this.pricing = pricing;
    }
    
    @GetMapping
    Object list() {
        return service.list();
    }
    
    @GetMapping("/{id}")
    Object get(@PathVariable String id) {
        return service.get(id);
    }
    
    @GetMapping("/return/{id}")
    Object byReturn(@PathVariable String id) {
        return service.byReturn(id);
    }
    
    @GetMapping("/quote/{returnId}")
    @PreAuthorize(
            "hasAuthority('POS_VIEW') and hasAuthority('POS_REFUND_VIEW') and hasAuthority('POS_REFUND_APPROVE') and hasAuthority('POS_REFUND_CASH_RECORD')"
    )
    Object quote(@PathVariable String returnId, @RequestParam String sessionId,
            @RequestParam(defaultValue = "false") boolean simulated,
            @RequestParam(required = false) String replacementCode,
            @RequestParam(required = false) Integer replacementQuantity) {
        if (replacementCode == null && replacementQuantity == null) {
            return service.quote(returnId, sessionId, simulated);
        }
        var scope = retail.scope();
        retail.authorize(scope, scope.cashier(), "POS_SALE_CREATE");
        if (replacementCode == null || replacementCode.isBlank() || replacementCode.length() > 80
                || replacementQuantity == null || replacementQuantity < 1 || replacementQuantity > 10_000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a replacement code and quantity");
        }
        var original = service.quote(returnId, sessionId, simulated);
        var replacement = catalogue.scan(scope.tenant(), scope.branch(), replacementCode);
        if (replacementQuantity > replacement.quantity()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Replacement stock is unavailable");
        }
        var amount = pricing.line(replacement.price(), replacement.tax_rate(), replacementQuantity).total();
        return new ExchangeEstimate(replacement.name(), replacementQuantity, amount,
                original.amount(), amount.subtract(original.amount()));
    }
    
    @PostMapping
    @PreAuthorize(
            "hasAuthority('POS_VIEW') and hasAuthority('POS_REFUND_VIEW') and hasAuthority('POS_REFUND_APPROVE') and hasAuthority('POS_REFUND_CASH_RECORD')"
    )
    Object pay(@RequestHeader("Idempotency-Key") String key, @Valid @RequestBody CashRefundService.Pay request) {
        return service.pay(key, request);
    }
    
    @PostMapping("/{id}/copy")
    @PreAuthorize("hasAuthority('POS_VIEW') and hasAuthority('POS_REFUND_VIEW') and hasAuthority('POS_REFUND_PRINT')")
    Object copy(@PathVariable String id) {
        return service.copy(id);
    }
}
