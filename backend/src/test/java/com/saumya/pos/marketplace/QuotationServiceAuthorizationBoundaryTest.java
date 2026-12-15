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
    private QuotationService service(AuthorizationContext authorization,
            QuotationRepository quotations, QuotationRevisionRepository revisions,
            QuotationLineRepository lines, QuotationAuditRepository audit,
            MarketplaceEnquiryRepository enquiries, com.saumya.pos.catalog.CatalogService catalogue,
            CheckoutService checkout, CustomerAccess customers, VendorAccessAuditService vendorAudit) {
        return new QuotationService(quotations,revisions,lines,audit,enquiries,catalogue,checkout,
            customers,authorization,vendorAudit,Clock.systemUTC(),mock(Pricing.class));
    }

    @Test
    void everyVendorQuotationEntryPointRejectsMissingMethodPermissionBeforeRepositories() {
        var quotations=mock(QuotationRepository.class);
        var revisions=mock(QuotationRevisionRepository.class);
        var lines=mock(QuotationLineRepository.class);
        var audit=mock(QuotationAuditRepository.class);
        var enquiries=mock(MarketplaceEnquiryRepository.class);
        var catalogue=mock(com.saumya.pos.catalog.CatalogService.class);
        var checkout=mock(CheckoutService.class);
        var customers=mock(CustomerAccess.class);
        var vendorAudit=mock(VendorAccessAuditService.class);

        var viewOnly=mock(AuthorizationContext.class);
        when(viewOnly.current()).thenReturn(new AuthorizationContext.Context(
            "sales@vendor.test",7L,11L,"7:sales@vendor.test",
            Set.of("LEAD_VIEW"),false,false,true));
        var updateOnly=mock(AuthorizationContext.class);
        when(updateOnly.current()).thenReturn(new AuthorizationContext.Context(
            "sales@vendor.test",7L,11L,"7:sales@vendor.test",
            Set.of("LEAD_UPDATE"),false,false,true));

        var viewService=service(viewOnly,quotations,revisions,lines,audit,enquiries,catalogue,
            checkout,customers,vendorAudit);
        var updateService=service(updateOnly,quotations,revisions,lines,audit,enquiries,catalogue,
            checkout,customers,vendorAudit);

        assertThatThrownBy(()->viewService.create(null))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error->org.assertj.core.api.Assertions.assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(()->viewService.revise(1L,null))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error->org.assertj.core.api.Assertions.assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(()->updateService.vendorDocument(1L,1))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error->org.assertj.core.api.Assertions.assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(updateService::vendorList)
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error->org.assertj.core.api.Assertions.assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

        verifyNoInteractions(quotations,revisions,lines,audit,enquiries,catalogue,checkout,customers,vendorAudit);
    }

    @Test
    void customerQuotationEntryPointsRejectVendorIdentityBeforeQuotationPersistence() {
        var quotations=mock(QuotationRepository.class);
        var revisions=mock(QuotationRevisionRepository.class);
        var lines=mock(QuotationLineRepository.class);
        var audit=mock(QuotationAuditRepository.class);
        var enquiries=mock(MarketplaceEnquiryRepository.class);
        var catalogue=mock(com.saumya.pos.catalog.CatalogService.class);
        var checkout=mock(CheckoutService.class);
        var customers=mock(CustomerAccess.class);
        var vendorAudit=mock(VendorAccessAuditService.class);
        when(customers.resolve("vendor@vendor.test")).thenThrow(
            new ResponseStatusException(HttpStatus.FORBIDDEN,"Customer actor required"));

        var service=service(mock(AuthorizationContext.class),quotations,revisions,lines,audit,
            enquiries,catalogue,checkout,customers,vendorAudit);

        assertThatThrownBy(()->service.customerList("vendor@vendor.test"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error->org.assertj.core.api.Assertions.assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(()->service.customerGet("vendor@vendor.test",1L))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error->org.assertj.core.api.Assertions.assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(()->service.customerDocument("vendor@vendor.test",1L,1))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error->org.assertj.core.api.Assertions.assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(()->service.decide("vendor@vendor.test",1L,1,false,"Reason",null))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error->org.assertj.core.api.Assertions.assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

        verify(customers,times(4)).resolve("vendor@vendor.test");
        verifyNoInteractions(quotations,revisions,lines,audit,enquiries,catalogue,checkout,vendorAudit);
    }


    @Test
    void customerActorWithForgedLeadGrantsCannotInvokeAnyVendorQuotationEntryPoint() {
        var quotations=mock(QuotationRepository.class);
        var revisions=mock(QuotationRevisionRepository.class);
        var lines=mock(QuotationLineRepository.class);
        var audit=mock(QuotationAuditRepository.class);
        var enquiries=mock(MarketplaceEnquiryRepository.class);
        var catalogue=mock(com.saumya.pos.catalog.CatalogService.class);
        var checkout=mock(CheckoutService.class);
        var customers=mock(CustomerAccess.class);
        var vendorAudit=mock(VendorAccessAuditService.class);
        var authorization=mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "customer@global.test",null,null,null,
            Set.of("LEAD_UPDATE","LEAD_VIEW"),false,true,false));

        var service=service(authorization,quotations,revisions,lines,audit,enquiries,
            catalogue,checkout,customers,vendorAudit);

        assertThatThrownBy(()->service.create(null))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error->org.assertj.core.api.Assertions.assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(()->service.revise(1L,null))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error->org.assertj.core.api.Assertions.assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(service::vendorCatalogue)
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error->org.assertj.core.api.Assertions.assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(service::vendorList)
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error->org.assertj.core.api.Assertions.assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(()->service.vendorDocument(1L,1))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error->org.assertj.core.api.Assertions.assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

        verify(authorization,times(5)).current();
        verifyNoInteractions(quotations,revisions,lines,audit,enquiries,catalogue,checkout,customers,vendorAudit);
    }


}
