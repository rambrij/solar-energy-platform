package com.saumya.pos.marketplace;

import com.saumya.pos.checkout.CheckoutService;
import com.saumya.pos.customer.VendorAccessAuditService;
import com.saumya.pos.identity.CustomerAccess;
import com.saumya.pos.marketplace.internal.*;
import com.saumya.pos.security.AuthorizationContext;
import com.saumya.pos.shared.Pricing;
import java.time.Clock;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class QuotationServiceAuthorizationBoundaryTest {
    @Test
    void vendorCatalogueRequiresLeadViewBeforeDelegatingToCatalogue() {
        var catalogue = mock(com.saumya.pos.catalog.CatalogService.class);
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "sales@vendor.test", 7L, 11L, "7:sales@vendor.test",
            Set.of("LEAD_UPDATE"), false, false, true
        ));

        var service = new QuotationService(
            mock(QuotationRepository.class),
            mock(QuotationRevisionRepository.class),
            mock(QuotationLineRepository.class),
            mock(QuotationAuditRepository.class),
            mock(MarketplaceEnquiryRepository.class),
            catalogue,
            mock(CheckoutService.class),
            mock(CustomerAccess.class),
            authorization,
            mock(VendorAccessAuditService.class),
            Clock.systemUTC(),
            mock(Pricing.class)
        );

        assertThatThrownBy(service::vendorCatalogue)
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                    .isEqualTo(HttpStatus.FORBIDDEN));
        verify(authorization).current();
        verifyNoInteractions(catalogue);
    }

    @Test
    void nonVendorActorCannotInvokeVendorQuotationCatalogue() {
        var catalogue = mock(com.saumya.pos.catalog.CatalogService.class);
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "customer@example.test", null, null, null,
            Set.of("LEAD_VIEW"), false, true, false
        ));

        var service = new QuotationService(
            mock(QuotationRepository.class),
            mock(QuotationRevisionRepository.class),
            mock(QuotationLineRepository.class),
            mock(QuotationAuditRepository.class),
            mock(MarketplaceEnquiryRepository.class),
            catalogue,
            mock(CheckoutService.class),
            mock(CustomerAccess.class),
            authorization,
            mock(VendorAccessAuditService.class),
            Clock.systemUTC(),
            mock(Pricing.class)
        );

        assertThatThrownBy(service::vendorCatalogue)
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                    .isEqualTo(HttpStatus.FORBIDDEN));
        verify(authorization).current();
        verifyNoInteractions(catalogue);
    }
}
