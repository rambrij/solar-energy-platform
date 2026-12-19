package com.saumya.pos.checkout;

import com.saumya.pos.checkout.internal.VendorPaymentAccountEventRepository;
import com.saumya.pos.checkout.internal.VendorPaymentAccountRepository;
import com.saumya.pos.security.AuthorizationContext;
import java.time.Clock;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class VendorPaymentAccountServiceAuthorizationBoundaryTest {
    @Test
    void customerActorCannotListEvenWithForgedProfileViewPermission() {
        var accounts = mock(VendorPaymentAccountRepository.class);
        var events = mock(VendorPaymentAccountEventRepository.class);
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "customer@example.test", null, null, null,
            Set.of("CUSTOMER", "TENANT_PROFILE_VIEW"), false, true, false
        ));
        var service = new VendorPaymentAccountService(accounts, events, authorization, Clock.systemUTC());

        assertForbidden(service::list);
        verify(authorization).current();
        verifyNoInteractions(accounts, events);
    }

    @Test
    void listRequiresTenantProfileViewBeforeReadingAccountRecords() {
        var accounts = mock(VendorPaymentAccountRepository.class);
        var events = mock(VendorPaymentAccountEventRepository.class);
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "employee@vendor.test", 7L, 11L, "7:employee@vendor.test",
            Set.of("TENANT_PROFILE_UPDATE"), false, false, true
        ));
        var service = new VendorPaymentAccountService(accounts, events, authorization, Clock.systemUTC());

        assertForbidden(service::list);
        verify(authorization).current();
        verifyNoInteractions(accounts, events);
    }

    @Test
    void submitRequiresTenantProfileUpdateBeforeLockingOrWritingAccountAndEvents() {
        var accounts = mock(VendorPaymentAccountRepository.class);
        var events = mock(VendorPaymentAccountEventRepository.class);
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "employee@vendor.test", 7L, 11L, "7:employee@vendor.test",
            Set.of("TENANT_PROFILE_VIEW"), false, false, true
        ));
        var service = new VendorPaymentAccountService(accounts, events, authorization, Clock.systemUTC());

        var request = new VendorPaymentAccountService.Submit(
            "STRIPE", "merchant-reference-123", 0L, "P0-02 direct denial probe");

        assertForbidden(() -> service.submit(request));
        verify(authorization).current();
        verifyNoInteractions(accounts, events);
    }

    @Test
    void customerActorCannotSubmitVendorAccountEvenWithForgedProfilePermission() {
        var accounts = mock(VendorPaymentAccountRepository.class);
        var events = mock(VendorPaymentAccountEventRepository.class);
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "customer@example.test", null, null, null,
            Set.of("TENANT_PROFILE_UPDATE"), false, true, false
        ));
        var service = new VendorPaymentAccountService(accounts, events, authorization, Clock.systemUTC());

        var request = new VendorPaymentAccountService.Submit(
            "STRIPE", "merchant-reference-123", 0L, "P0-02 actor-domain probe");

        assertForbidden(() -> service.submit(request));
        verify(authorization).current();
        verifyNoInteractions(accounts, events);
    }

    private static void assertForbidden(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(ResponseStatusException.class,
            error -> org.assertj.core.api.Assertions.assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }
}
