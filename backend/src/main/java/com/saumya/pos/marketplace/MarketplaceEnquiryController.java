package com.saumya.pos.marketplace;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.security.Principal;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
public class MarketplaceEnquiryController {
    private final MarketplaceEnquiryService service;
    public MarketplaceEnquiryController(MarketplaceEnquiryService service){this.service=service;}

    public record Request(@NotBlank @Size(max=120) String contactName,
            @NotBlank @Email @Size(max=254) String contactEmail,
            @Size(max=30) @Pattern(regexp="[+0-9() .-]*") String contactPhone,
            @NotBlank @Size(max=2000) String message,
            @Positive Long productId,@AssertTrue boolean consent,boolean linkToAccount,
            @Positive Long packageId,MarketplaceEnquiryService.RequestType requestType) {}

    @GetMapping("/api/v1/marketplace/csrf")
    @PreAuthorize("permitAll()")
    public Map<String,String> csrf(CsrfToken token){return Map.of("token",token.getToken());}

    @GetMapping("/api/v1/customer/requests")
    @PreAuthorize("hasAuthority('CUSTOMER')")
    public org.springframework.http.ResponseEntity<java.util.List<MarketplaceEnquiryService.CustomerRequest>> customerRequests(Principal actor,@RequestParam(required=false) @Positive Long request) {
        return org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
            .body(service.customerRequests(actor.getName(),request));
    }

    public record SurveyConfirmation(@NotNull @Min(0) Long expectedVersion) {}

    @PostMapping("/api/v1/customer/site-surveys/{id}/confirmation")
    @PreAuthorize("hasAuthority('CUSTOMER')")
    public Map<String,Boolean> confirmSurvey(Principal actor,@PathVariable long id,@Valid @RequestBody SurveyConfirmation request) {
        service.confirmSurvey(actor.getName(),id,request.expectedVersion());
        return Map.of("confirmed",true);
    }

    @PostMapping("/api/v1/marketplace/vendors/{slug}/enquiries")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("permitAll()")
    public MarketplaceEnquiryService.Receipt submit(@PathVariable String slug,@Valid @RequestBody Request request,
            Principal actor,HttpServletRequest servletRequest) {
        return service.submit(slug,new MarketplaceEnquiryService.Submission(request.contactName(),
            request.contactEmail(),request.contactPhone(),request.message(),request.productId(),
            request.consent(),request.linkToAccount(),request.packageId(),request.requestType()),servletRequest.getRemoteAddr(),
            actor==null?null:actor.getName());
    }
}
