package com.saumya.pos.identity;

import com.saumya.pos.identity.internal.CustomerRepository;
import com.saumya.pos.security.AuthorizationContext;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CustomerProfileServiceAuthorizationBoundaryTest {

    @Test
    void mismatchedAuthenticatedCustomerCannotReadOrUpdateAnotherUsernameBeforeRepositoryAccess() {
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "verified-buyer", null, null, null, Set.of("CUSTOMER"), false, true, false));
        var customers = mock(CustomerRepository.class);
        var access = new CustomerAccess(customers, authorization);
        var profiles = new CustomerProfileService(access, customers);

        assertForbidden(() -> profiles.read("attacker"));
        assertForbidden(() -> profiles.update(
            "attacker", new CustomerProfileService.Update("Changed display name")));

        verify(authorization, org.mockito.Mockito.times(2)).current();
        verifyNoInteractions(customers);
    }

    @Test
    void vendorActorCannotReadOrUpdateCustomerProfileBeforeRepositoryAccess() {
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "vendor-operator", 91001L, 91001L, "vendor-membership",
            Set.of("PRODUCT_VIEW"), false, false, true));
        var customers = mock(CustomerRepository.class);
        var access = new CustomerAccess(customers, authorization);
        var profiles = new CustomerProfileService(access, customers);

        assertForbidden(() -> profiles.read("vendor-operator"));
        assertForbidden(() -> profiles.update(
            "vendor-operator", new CustomerProfileService.Update("Forged vendor profile")));

        verify(authorization, org.mockito.Mockito.times(2)).current();
        verifyNoInteractions(customers);
    }

    private static void assertForbidden(
            org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        assertThatThrownBy(operation)
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> org.assertj.core.api.Assertions.assertThat(error.getStatusCode().value()).isEqualTo(403));
    }
}
