package com.saumya.pos.returns;

import com.saumya.pos.catalog.PosCatalogService;
import com.saumya.pos.checkout.CheckoutService;
import java.util.List;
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
    private final CheckoutService checkout;

    record ExchangeEstimate(String replacementName, int quantity, BigDecimal replacementTotal,
            BigDecimal returnValue, BigDecimal difference, String returnQuoteHash) {}
    
    public CashRefundController(CashRefundService service, PosService retail,
            PosCatalogService catalogue, Pricing pricing, CheckoutService checkout) {
        this.service = service;
        this.retail = retail;
        this.catalogue = catalogue;
        this.pricing = pricing;
        this.checkout = checkout;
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
                original.amount(), amount.subtract(original.amount()), original.quoteHash());
    }
    
    @PostMapping
    @org.springframework.transaction.annotation.Transactional
    @PreAuthorize(
            "hasAuthority('POS_VIEW') and hasAuthority('POS_REFUND_VIEW') and hasAuthority('POS_REFUND_APPROVE') and hasAuthority('POS_REFUND_CASH_RECORD')"
    )
    Object pay(@RequestHeader("Idempotency-Key") String key, @Valid @RequestBody CashRefundService.Pay request) {
        if (request.exchangeSettlement() != null) {
            if (request.exchangeReservation() != null || !"SETTLE_EXCHANGE_MOCK".equals(request.confirmation()))
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Explicit mock exchange settlement confirmation required");

            var scope = retail.scope();
            var command = request.exchangeSettlement();
            var settlement = new CheckoutService.ExchangeSettlement(command.replacementOrderId(), request.returnId(),
                    command.difference(), () -> {
                        var current = service.quote(request.returnId(), request.sessionId(), command.originalTerminal());
                        if (!current.quoteHash().equals(request.quoteHash()))
                            throw new ResponseStatusException(HttpStatus.CONFLICT, "Return value changed; refresh the exchange estimate");
                        return current.amount();
                    });
            return checkout.cashSale(scope.cashier(), key,
                    new CheckoutService.CashSale(request.sessionId(), List.of(), BigDecimal.ZERO, false, null, null, settlement));
        }
        if (request.exchangeReservation() == null) return service.pay(key, request);
        if (!"RESERVE_EXCHANGE".equals(request.confirmation())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Explicit exchange reservation confirmation required");
        }

        var scope = retail.scope();
        retail.authorize(scope, scope.cashier(), "POS_SALE_CREATE", "POS_SALE_CANCEL");
        var replacement = request.exchangeReservation();
        var original = service.quote(request.returnId(), request.sessionId(), replacement.simulated());
        if (!original.quoteHash().equals(request.quoteHash())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Return value changed; refresh the exchange estimate");
        }
        var item = catalogue.scan(scope.tenant(), scope.branch(), replacement.code());
        var hold = new CheckoutService.ExchangeHold(request.returnId(), original.amount(), replacement.replacementTotal());
        return checkout.pos(scope.cashier(), key, new CheckoutService.PosDraft(request.sessionId(),
                List.of(new CheckoutService.Item(item.id(), replacement.quantity())), false, null, null, hold));
    }
    
    @PostMapping("/{id}/copy")
    @PreAuthorize("hasAuthority('POS_VIEW') and hasAuthority('POS_REFUND_VIEW') and hasAuthority('POS_REFUND_PRINT')")
    Object copy(@PathVariable String id) {
        return service.copy(id);
    }
}
