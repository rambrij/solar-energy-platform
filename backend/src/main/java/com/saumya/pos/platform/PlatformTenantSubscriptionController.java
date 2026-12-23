package com.saumya.pos.platform;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.saumya.pos.documents.MockSubscriptionInvoicePdf;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import com.saumya.pos.security.AuthorizationContext;
import com.saumya.pos.subscription.TenantSubscriptionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;

@RestController @RequestMapping("/api/v1/platform")
public class PlatformTenantSubscriptionController {
    private final TenantSubscriptionService subscriptions;private final AuthorizationContext auth;
    public PlatformTenantSubscriptionController(TenantSubscriptionService subscriptions,AuthorizationContext auth){this.subscriptions=subscriptions;this.auth=auth;}
    public record CreateSubscription(@Positive long planId,@NotNull LocalDate periodStart,LocalDate periodEnd,
        @NotBlank @Size(max=500) String reason,boolean usePlanInterval,@Positive Integer expectedPlanVersion){
        @AssertTrue(message="Provide a period end only for manual billing dates")
        @JsonIgnore
        public boolean isPeriodSelectionValid(){return usePlanInterval==(periodEnd==null);}
    }
    public record ChangeStatus(@NotBlank String status,@NotBlank @Size(max=500) String reason,@PositiveOrZero Long expectedVersion){}
    private String actor(String permission){var c=auth.current();if(!c.isPlatformUser())throw new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN);c.requirePermission(permission);return c.username();}
    private static String auditCorrelation(String value) {
        if(value==null||value.isBlank())return null;
        String correlation=value.strip();
        if(correlation.length()>100 || correlation.contains("\n") || correlation.contains("\r"))
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST,
                "Correlation ID must be at most 100 characters and single-line");
        return correlation;
    }
    @GetMapping("/subscriptions") @PreAuthorize("hasAuthority('PLATFORM_SUBSCRIPTION_VIEW')") public Object list(@RequestParam(required=false) Long tenantId){
        actor("PLATFORM_SUBSCRIPTION_VIEW");return tenantId==null?subscriptions.all():subscriptions.forTenant(tenantId);
    }
    @PostMapping("/tenants/{tenantId}/subscription") @PreAuthorize("hasAuthority('PLATFORM_SUBSCRIPTION_ADJUST')") public Object create(@PathVariable long tenantId,@Valid @RequestBody CreateSubscription body,
        @RequestHeader(value="X-Correlation-ID",required=false) String correlation){
        String user=actor("PLATFORM_SUBSCRIPTION_ADJUST");
        return subscriptions.create(new TenantSubscriptionService.SubscriptionInput(
            tenantId,body.planId(),body.periodStart(),body.periodEnd(),body.reason(),body.usePlanInterval(),body.expectedPlanVersion()),user,auditCorrelation(correlation));
    }
    @PostMapping("/subscriptions/{id}/status") @PreAuthorize("hasAuthority('PLATFORM_SUBSCRIPTION_ADJUST')") public Object change(@PathVariable long id,@Valid @RequestBody ChangeStatus body,
        @RequestHeader(value="X-Correlation-ID",required=false) String correlation){
        String user=actor("PLATFORM_SUBSCRIPTION_ADJUST");
        return subscriptions.transition(id,body.status(),body.reason(),user,body.expectedVersion(),auditCorrelation(correlation));
    }
    @GetMapping("/subscriptions/{id}/events") @PreAuthorize("hasAuthority('PLATFORM_SUBSCRIPTION_VIEW')") public Object events(@PathVariable long id){actor("PLATFORM_SUBSCRIPTION_VIEW");return subscriptions.events(id);}
    @GetMapping("/subscriptions/{id}/billing-history") @PreAuthorize("hasAuthority('PLATFORM_SUBSCRIPTION_VIEW')") public Object billing(@PathVariable long id){actor("PLATFORM_SUBSCRIPTION_VIEW");return subscriptions.billingHistory(id);}
    @GetMapping("/subscriptions/{id}/invoices/{invoiceId}/document")
    @PreAuthorize("hasAuthority('PLATFORM_SUBSCRIPTION_VIEW')")
    public ResponseEntity<byte[]> invoiceDocument(@PathVariable long id,@PathVariable long invoiceId){
        actor("PLATFORM_SUBSCRIPTION_VIEW");var invoice=subscriptions.mockInvoice(id,invoiceId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF)
            .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment()
                .filename("mock-subscription-invoice-"+invoice.id()+".pdf").build().toString())
            .body(MockSubscriptionInvoicePdf.render(invoice));
    }
}
