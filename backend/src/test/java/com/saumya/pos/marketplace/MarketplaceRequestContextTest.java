package com.saumya.pos.marketplace;

import com.saumya.pos.catalog.CatalogService;
import com.saumya.pos.catalog.SolarPackageService;
import com.saumya.pos.customer.VendorAccessAuditService;
import com.saumya.pos.customer.VendorCustomerService;
import com.saumya.pos.identity.CustomerAccess;
import com.saumya.pos.marketplace.internal.MarketplaceEnquiry;
import com.saumya.pos.marketplace.internal.MarketplaceEnquiryRepository;
import com.saumya.pos.security.AuthorizationContext;
import com.saumya.pos.tenant.TenantLifecycleService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class MarketplaceRequestContextTest {
    private final CatalogService catalogue=mock(CatalogService.class);
    private final SolarPackageService packages=mock(SolarPackageService.class);
    private final MarketplaceEnquiryRepository enquiries=mock(MarketplaceEnquiryRepository.class);
    private final CustomerAccess customers=mock(CustomerAccess.class);
    private final AuthorizationContext authorization=mock(AuthorizationContext.class);
    private final TenantLifecycleService tenants=mock(TenantLifecycleService.class);
    private final ApplicationEventPublisher notices=mock(ApplicationEventPublisher.class);
    private final MarketplaceEnquiryService service=new MarketplaceEnquiryService(catalogue,enquiries,
        customers,mock(VendorCustomerService.class),authorization,mock(VendorAccessAuditService.class),
        tenants,mock(JdbcTemplate.class),Clock.systemUTC());

    @BeforeEach void setUp() {
        ReflectionTestUtils.setField(service,"solarPackages",packages);
        ReflectionTestUtils.setField(service,"noticeEvents",notices);
        when(catalogue.activeVendor("seller")).thenReturn(new CatalogService.VendorInfo(71,"seller","Solar Seller",true));
        when(tenants.lockActive(71)).thenReturn(true);
        when(enquiries.saveAndFlush(any())).thenAnswer(call->{
            MarketplaceEnquiry lead=call.getArgument(0);
            ReflectionTestUtils.setField(lead,"id",42L);
            return lead;
        });
    }

    static Stream<Arguments> requests() {
        return Stream.of(MarketplaceEnquiryService.RequestType.values())
            .flatMap(type->Stream.of("direct","product","package").map(kind->Arguments.of(type,kind)));
    }

    @ParameterizedTest @MethodSource("requests")
    void snapshotsAuthorizedCatalogueContextAndPublishesBothNotices(MarketplaceEnquiryService.RequestType type,String kind) {
        Long productId="product".equals(kind)?7L:null;
        Long packageId="package".equals(kind)?8L:null;
        if(productId!=null) {
            var product=new CatalogService.ProductInfo(7,"P7",null,"Mono panel",BigDecimal.TEN,
                BigDecimal.ZERO,true,true,BigDecimal.TEN,BigDecimal.ZERO,2L,"Panels",null,null);
            when(catalogue.published(71,7)).thenReturn(product);
        }
        if(packageId!=null) {
            var solarPackage=new SolarPackageService.View(8,"PK8","Home bundle",null,"ON_GRID",false,
                null,null,"Household installation",BigDecimal.valueOf(3),BigDecimal.TEN,
                BigDecimal.ZERO,true,true,0,null,List.of());
            when(packages.publicPackage("seller",8,1)).thenReturn(solarPackage);
        }
        var receipt=service.submit("seller",new MarketplaceEnquiryService.Submission(
            "Buyer","buyer@example.test",null,"Please call tomorrow.",productId,true,false,packageId,type),"192.0.2.10",null);
        assertThat(receipt.status()).isEqualTo("NEW");
        var saved=ArgumentCaptor.forClass(MarketplaceEnquiry.class);
        verify(enquiries).saveAndFlush(saved.capture());
        assertThat(saved.getValue().tenantId()).isEqualTo(71);
        assertThat(saved.getValue().message()).contains("Request: "+type.label(),"Vendor: Solar Seller","Please call tomorrow.");
        if(productId!=null)assertThat(saved.getValue().message()).contains("Product: Mono panel","P7","Panels");
        if(packageId!=null)assertThat(saved.getValue().message()).contains("Package: Home bundle","PK8","3 kW","Household installation");
        var event=ArgumentCaptor.forClass(CustomerRequestNotice.class);
        verify(notices,times(2)).publishEvent(event.capture());
        assertThat(event.getAllValues()).extracting(CustomerRequestNotice::vendorAudience).containsExactly(false,true);
    }

    @Test void unavailableOrForeignPackageCannotCreateAnEnquiry() {
        when(packages.publicPackage("seller",8,1)).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND));
        var request=new MarketplaceEnquiryService.Submission("Buyer","buyer@example.test",null,"Please call tomorrow.",
            null,true,false,8L,MarketplaceEnquiryService.RequestType.QUOTATION);
        assertThatThrownBy(()->service.submit("seller",request,"192.0.2.10",null))
            .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        verify(enquiries,never()).saveAndFlush(any());
        verifyNoInteractions(notices);
    }

    @Test void targetedCustomerRequestOnlyQueriesTheAuthenticatedOwner() {
        when(customers.resolve("buyer@example.test")).thenReturn(55L);
        when(enquiries.findByCustomerIdAndId(55,42)).thenReturn(Optional.empty());
        assertThat(service.customerRequests("buyer@example.test",42L)).isEmpty();
        verify(enquiries).findByCustomerIdAndId(55,42);
        verifyNoMoreInteractions(enquiries);
    }

    @Test void targetedVendorRequestCannotBypassStaffAssignment() {
        when(authorization.current()).thenReturn(new AuthorizationContext.Context("staff@example.test",
            71L,5L,"71:staff@example.test",Set.of("LEAD_VIEW"),false,false,true));
        var lead=new MarketplaceEnquiry(71,null,null,null,"Buyer","buyer@example.test",null,"Question",
            Instant.EPOCH,"hash",Instant.EPOCH);
        lead.assignTo("other@example.test","manager@example.test",Instant.EPOCH);
        when(enquiries.findByTenantIdAndIdForUpdate(71,42)).thenReturn(Optional.of(lead));
        assertThat(service.leads(42L)).isEmpty();
        verify(enquiries).findByTenantIdAndIdForUpdate(71,42);
        verifyNoMoreInteractions(enquiries);
    }
}
