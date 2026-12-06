package com.saumya.pos.checkout;

import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Exposes only the active vendor's own linked-customer order and payment facts. */
@RestController
@RequestMapping("/api/v1/vendor/customers")
public class VendorCustomerPurchaseHistoryController {
    private final VendorCustomerPurchaseHistoryService history;

    public VendorCustomerPurchaseHistoryController(VendorCustomerPurchaseHistoryService history) {
        this.history = history;
    }

    @GetMapping("/{relationshipId}/purchase-history")
    @PreAuthorize("hasAuthority('CUSTOMER_RELATION_VIEW') and hasAuthority('POS_REPORT_VIEW')")
    public List<VendorCustomerPurchaseHistoryService.Purchase> history(@PathVariable String relationshipId) {
        return history.forRelationship(relationshipId);
    }
}
