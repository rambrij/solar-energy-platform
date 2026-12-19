package com.saumya.pos.checkout;

import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
public class GuestReceiptController {
    private final CheckoutReceiptService receipts;

    public GuestReceiptController(CheckoutReceiptService receipts){this.receipts=receipts;}

    public record ReceiptProof(String code){}

    @PostMapping("/api/v1/vendor/pos/receipts/{id}/guest-code")
    @PreAuthorize("hasAuthority('POS_RECEIPT_VIEW') and hasAuthority('POS_RECEIPT_REPRINT')")
    public ResponseEntity<Map<String,String>> issue(@PathVariable String id){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("code",receipts.issueGuestCode(id)));
    }

    @PostMapping("/api/v1/marketplace/guest-receipts/access")
    @PreAuthorize("permitAll()")
    public ResponseEntity<Map<String,Object>> access(@RequestBody ReceiptProof proof){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(receipts.guestReceipt(proof.code()));
    }
}
