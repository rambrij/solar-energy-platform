package com.saumya.pos.catalog;

import com.saumya.pos.tenant.TenantLifecycleService;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CatalogSelectedVendorTest {
    private static TenantLifecycleService.TenantSummary vendor(long id,String slug) {
        return new TenantLifecycleService.TenantSummary(id,slug,slug,"","","","","","ACTIVE",id,
            "admin",Instant.EPOCH,Instant.EPOCH,0,Instant.EPOCH);
    }
    @Test void allowsTheSelectedActiveOnlineVendor() {
        var tenants=mock(TenantLifecycleService.class);
        var selected=vendor(910001,"saumya-rooftops");
        when(tenants.selectedOnlineVendor()).thenReturn(Optional.of(selected));
        when(tenants.activeVendor("saumya-rooftops")).thenReturn(selected);
        when(tenants.allowsOnline("saumya-rooftops")).thenReturn(true);
        var service=new CatalogService(tenants,null,null);
        assertThat(service.requireSelectedOnlineVendor("saumya-rooftops").id()).isEqualTo(910001);
    }
    @Test void hidesASecondActiveTenantEvenWhenItsSlugIsValid() {
        var tenants=mock(TenantLifecycleService.class);
        when(tenants.selectedOnlineVendor()).thenReturn(Optional.of(vendor(910001,"saumya-rooftops")));
        when(tenants.activeVendor("another-active-vendor")).thenReturn(vendor(920001,"another-active-vendor"));
        when(tenants.allowsOnline("another-active-vendor")).thenReturn(true);
        var service=new CatalogService(tenants,null,null);
        assertThatThrownBy(()->service.requireSelectedOnlineVendor("another-active-vendor"))
            .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                ex->assertThat(ex.getStatusCode().value()).isEqualTo(404));
    }
}
