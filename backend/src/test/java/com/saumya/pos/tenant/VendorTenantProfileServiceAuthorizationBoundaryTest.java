package com.saumya.pos.tenant;

import com.saumya.pos.security.AuthorizationContext;
import com.saumya.pos.tenant.internal.TenantProfileAuditRepository;
import com.saumya.pos.tenant.internal.TenantRepository;
import java.time.Clock;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class VendorTenantProfileServiceAuthorizationBoundaryTest {
    @Test
    void readRequiresTenantProfileViewBeforeTenantRepositoryRead() {
        var tenants = mock(TenantRepository.class);
        var audit = mock(TenantProfileAuditRepository.class);
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "employee@vendor.test", 7L, 11L, "7:employee@vendor.test",
            Set.of("TENANT_PROFILE_UPDATE"), false, false, true));
        var service = new VendorTenantProfileService(tenants, audit, authorization, Clock.systemUTC());
        assertForbidden(service::read);
        verify(authorization).current();
        verifyNoInteractions(tenants, audit);
    }

    @Test
    void updateRequiresTenantProfileUpdateBeforeLockingOrAuditing() {
        var tenants = mock(TenantRepository.class);
        var audit = mock(TenantProfileAuditRepository.class);
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "employee@vendor.test", 7L, 11L, "7:employee@vendor.test",
            Set.of("TENANT_PROFILE_VIEW"), false, false, true));
        var service = new VendorTenantProfileService(tenants, audit, authorization, Clock.systemUTC());
        var request = new VendorTenantProfileService.Update(0, "Vendor", "Vendor Legal",
            "contact@vendor.test", "1234567890", "TAX-123", "Vendor address");
        assertForbidden(() -> service.update(request));
        verify(authorization).current();
        verifyNoInteractions(tenants, audit);
    }

    @Test
    void customerActorCannotReadOrUpdateVendorProfileWithForgedProfileGrants() {
        var tenants = mock(TenantRepository.class);
        var audit = mock(TenantProfileAuditRepository.class);
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "customer@example.test", null, null, null,
            Set.of("TENANT_PROFILE_VIEW", "TENANT_PROFILE_UPDATE"), false, true, false));
        var service = new VendorTenantProfileService(tenants, audit, authorization, Clock.systemUTC());
        var request = new VendorTenantProfileService.Update(0, "Vendor", "Vendor Legal",
            "contact@vendor.test", "1234567890", "TAX-123", "Vendor address");
        assertForbidden(service::read);
        assertForbidden(() -> service.update(request));
        verify(authorization, times(2)).current();
        verifyNoInteractions(tenants, audit);
    }

    private static void assertForbidden(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(ResponseStatusException.class,
            error -> org.assertj.core.api.Assertions.assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }
}
