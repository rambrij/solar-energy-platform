package com.saumya.pos;

import com.saumya.pos.catalog.CatalogService;
import com.saumya.pos.customer.VendorAccessAuditService;
import com.saumya.pos.customer.VendorCustomerService;
import com.saumya.pos.identity.CustomerAccess;
import com.saumya.pos.marketplace.MarketplaceEnquiryService;
import com.saumya.pos.marketplace.internal.MarketplaceEnquiryRepository;
import com.saumya.pos.marketplace.internal.MarketplaceEnquiry;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import com.saumya.pos.security.AuthorizationContext;
import com.saumya.pos.tenant.TenantLifecycleService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class MarketplaceEnquiryServiceAuthorizationBoundaryTest {
    private MarketplaceEnquiryService service(AuthorizationContext authorization,
            MarketplaceEnquiryRepository enquiries,VendorAccessAuditService audit) {
        return new MarketplaceEnquiryService(mock(CatalogService.class),enquiries,mock(CustomerAccess.class),
            mock(VendorCustomerService.class),authorization,audit,mock(TenantLifecycleService.class),mock(JdbcTemplate.class),
            Clock.fixed(Instant.parse("2026-11-26T10:00:00Z"),ZoneOffset.UTC));
    }

    @Test void vendorInboxRejectsCustomerBeforeAnyPersistenceAccess() {
        var authorization=mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "customer@example.test",null,null,null,Set.of("CUSTOMER"),false,true,false));
        var enquiries=mock(MarketplaceEnquiryRepository.class);
        var audit=mock(VendorAccessAuditService.class);
        var service=service(authorization,enquiries,audit);
        assertThatThrownBy(service::leads).isInstanceOfSatisfying(ResponseStatusException.class,
            e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(()->service.leads(44L)).isInstanceOfSatisfying(ResponseStatusException.class,
            e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(enquiries,audit);
    }

    @Test void vendorInboxRequiresDedicatedLeadPermissionBeforeQuerying() {
        var authorization=mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "employee@vendor.test",71L,5L,"71:employee@vendor.test",Set.of("CUSTOMER_RELATION_VIEW"),false,false,true));
        var enquiries=mock(MarketplaceEnquiryRepository.class);
        var audit=mock(VendorAccessAuditService.class);
        var service=service(authorization,enquiries,audit);
        assertThatThrownBy(service::leads).isInstanceOfSatisfying(ResponseStatusException.class,
            e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(enquiries,audit);
    }

    @Test void vendorInboxUsesOnlyAuthenticatedTenantAndAuditsTheRead() {
        var authorization=mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "sales@vendor.test",71L,5L,"71:sales@vendor.test",Set.of("LEAD_VIEW","LEAD_ASSIGN"),false,false,true));
        var enquiries=mock(MarketplaceEnquiryRepository.class);
        var audit=mock(VendorAccessAuditService.class);
        when(enquiries.findAllByTenantIdOrderByCreatedAtDescIdDesc(71L,PageRequest.of(0,100)))
            .thenReturn(new PageImpl<>(List.of()));
        var service=service(authorization,enquiries,audit);
        assertThat(service.leads()).isEmpty();
        verify(enquiries).findAllByTenantIdOrderByCreatedAtDescIdDesc(71L,PageRequest.of(0,100));
        verify(audit).recordLeadInboxRead();
        verifyNoMoreInteractions(enquiries);
    }

    @Test void publicSubmissionRequiresExplicitSharingConsentBeforeTenantLookup() {
        var catalogue=mock(CatalogService.class);
        var enquiries=mock(MarketplaceEnquiryRepository.class);
        var customers=mock(CustomerAccess.class);
        var relationships=mock(VendorCustomerService.class);
        var authorization=mock(AuthorizationContext.class);
        var audit=mock(VendorAccessAuditService.class);
        var tenants=mock(TenantLifecycleService.class);
        var service=new MarketplaceEnquiryService(catalogue,enquiries,customers,relationships,authorization,audit,tenants,mock(JdbcTemplate.class),
            Clock.systemUTC());
        var request=new MarketplaceEnquiryService.Submission("Customer","customer@example.test",null,
            "Please share installation details",null,false,false);
        assertThatThrownBy(()->service.submit("vendor",request,"192.0.2.1",null))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        verifyNoInteractions(catalogue,enquiries,customers,relationships,tenants);
    }
    @Test void leadAssigneeAndMutationMethodsRejectMissingSpecificGrantsBeforeJdbcOrRepositoryAccess() {
        var authorization=mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "employee@vendor.test",71L,5L,"71:employee@vendor.test",
            Set.of("LEAD_VIEW"),false,false,true));
        var enquiries=mock(MarketplaceEnquiryRepository.class);
        var audit=mock(VendorAccessAuditService.class);
        var jdbc=mock(JdbcTemplate.class);
        var service=new MarketplaceEnquiryService(mock(CatalogService.class),enquiries,mock(CustomerAccess.class),
            mock(VendorCustomerService.class),authorization,audit,mock(TenantLifecycleService.class),jdbc,
            Clock.systemUTC());

        assertThatThrownBy(service::leadAssignees).isInstanceOfSatisfying(ResponseStatusException.class,
            e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(()->service.updateLeadStatus(44L,"CONTACTED",0L,"Status review"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(()->service.assignLead(44L,"other@vendor.test",0L,"Assignment review"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

        verifyNoInteractions(enquiries,audit,jdbc);
    }

    @Test void customerHistoryAndSurveyConfirmationRejectVendorBeforeCustomerOwnedQueries() {
        var customers=mock(CustomerAccess.class);
        when(customers.resolve("vendor@vendor.test")).thenThrow(
            new ResponseStatusException(HttpStatus.FORBIDDEN,"Customer actor required"));
        var enquiries=mock(MarketplaceEnquiryRepository.class);
        var service=new MarketplaceEnquiryService(mock(CatalogService.class),enquiries,customers,
            mock(VendorCustomerService.class),mock(AuthorizationContext.class),
            mock(VendorAccessAuditService.class),mock(TenantLifecycleService.class),mock(JdbcTemplate.class),
            Clock.systemUTC());

        assertThatThrownBy(()->service.customerRequests("vendor@vendor.test",null))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(()->service.confirmSurvey("vendor@vendor.test",9L,0L))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

        verify(customers,times(2)).resolve("vendor@vendor.test");
        verifyNoInteractions(enquiries);
    }

    @Test
    void linkedEnquiryUsesExactDelegatedConsentAndRestoresCustomerContext() {
        var catalogue = mock(CatalogService.class);
        var enquiries = mock(MarketplaceEnquiryRepository.class);
        var customers = mock(CustomerAccess.class);
        var relationships = mock(VendorCustomerService.class);
        var authorization = mock(AuthorizationContext.class);
        var audit = mock(VendorAccessAuditService.class);
        var tenants = mock(TenantLifecycleService.class);
        var jdbc = mock(JdbcTemplate.class);
        var events = mock(org.springframework.context.ApplicationEventPublisher.class);
        var service = new MarketplaceEnquiryService(
            catalogue, enquiries, customers, relationships, authorization, audit, tenants, jdbc,
            Clock.fixed(Instant.parse("2026-12-09T10:00:00Z"), ZoneOffset.UTC));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "noticeEvents", events);

        when(catalogue.activeVendor("vendor"))
            .thenReturn(new CatalogService.VendorInfo(71L, "vendor", "Vendor", true));
        when(tenants.lockActive(71L)).thenReturn(true);
        when(enquiries.countByTenantIdAndRequesterHashAndCreatedAtAfter(
            eq(71L), anyString(), any(Instant.class))).thenReturn(0L);
        when(customers.resolve("buyer@example.test")).thenReturn(919L);
        when(enquiries.saveAndFlush(any(MarketplaceEnquiry.class)))
            .thenAnswer(invocation -> {
                MarketplaceEnquiry saved = invocation.getArgument(0);
                org.springframework.test.util.ReflectionTestUtils.setField(saved, "id", 919900L);
                return saved;
            });

        doAnswer(invocation -> {
            var delegated = SecurityContextHolder.getContext().getAuthentication();
            assertThat(delegated.getName()).isEqualTo(VendorCustomerService.APPROVAL_PRINCIPAL);
            assertThat(delegated.getAuthorities())
                .extracting("authority")
                .containsExactly(VendorCustomerService.APPROVAL_AUTHORITY);
            assertThat((Long) invocation.getArgument(0)).isEqualTo(71L);
            assertThat((Long) invocation.getArgument(1)).isEqualTo(919L);
            assertThat((String) invocation.getArgument(3))
                .isEqualTo(VendorCustomerService.MARKETPLACE_ENQUIRY_CONSENT);
            return null;
        }).when(relationships).associate(
            eq(71L), eq(919L), any(Instant.class),
            eq(VendorCustomerService.MARKETPLACE_ENQUIRY_CONSENT));

        var original = SecurityContextHolder.createEmptyContext();
        original.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
            "buyer@example.test", null, List.of(new SimpleGrantedAuthority("CUSTOMER"))));
        SecurityContextHolder.setContext(original);
        try {
            var request = new MarketplaceEnquiryService.Submission(
                "Buyer", "buyer@example.test", null, "Please contact me", null,
                true, true, null, null);
            var receipt = service.submit("vendor", request, "192.0.2.10", "buyer@example.test");

            assertThat(receipt.status()).isEqualTo("NEW");
            verify(customers).resolve("buyer@example.test");
            verify(customers).lock(919L);
            verify(relationships).associate(
                eq(71L), eq(919L), any(Instant.class),
                eq(VendorCustomerService.MARKETPLACE_ENQUIRY_CONSENT));
            verify(enquiries).saveAndFlush(any(MarketplaceEnquiry.class));
            assertThat(SecurityContextHolder.getContext()).isSameAs(original);
            assertThat(SecurityContextHolder.getContext().getAuthentication().getName())
                .isEqualTo("buyer@example.test");
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
