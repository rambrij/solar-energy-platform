package com.saumya.pos.documents;
import com.saumya.pos.retail.PosService;
import java.security.Principal;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/v1/vendor/pos/receipts")
public class SaleReceiptController {
    private final PosService retail;
    private final com.saumya.pos.checkout.CheckoutReceiptService receipts;
    
    public SaleReceiptController(PosService retail, com.saumya.pos.checkout.CheckoutReceiptService receipts) {
        this.retail = retail;
        this.receipts = receipts;
    }
    
    public record CopyRequest(String reason) {}
    
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('POS_RECEIPT_VIEW')")
    public Object receipt(Principal actor, @PathVariable String id) {
        var scope = retail.scope();
        return receipts.receipt(scope, id);
    }
 @PostMapping("/{id}/reprint") @PreAuthorize("hasAuthority('POS_RECEIPT_REPRINT')") public Object reprint(@PathVariable String id,@RequestBody CopyRequest request){
     var scope = retail.scope();
     return receipts.reprint(scope, id, request.reason());
 }
}
