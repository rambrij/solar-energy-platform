package com.saumya.pos.catalog;

import com.saumya.pos.catalog.internal.DiscountPolicyRepository;
import com.saumya.pos.security.AuthorizationContext;
import com.saumya.pos.shared.BillPricing;
import java.math.BigDecimal;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class DiscountPolicyServiceAuthorizationBoundaryTest {

    @Test
    void maximumRequiresPosViewBeforeReadingPolicy() {
        var policies = mock(DiscountPolicyRepository.class);
        var pricing = mock(BillPricing.class);
        var authorization = authorization(Set.of("POS_DISCOUNT_OVERRIDE"));
        var service = new DiscountPolicyService(policies, pricing, authorization);

        assertForbidden(() -> service.maximum(7L));

        verify(authorization).current();
        verifyNoInteractions(policies, pricing);
    }

    @Test
    void configureRequiresDiscountOverrideBeforePricingOrPersistence() {
        var policies = mock(DiscountPolicyRepository.class);
        var pricing = mock(BillPricing.class);
        var authorization = authorization(Set.of("POS_VIEW"));
        var service = new DiscountPolicyService(policies, pricing, authorization);

        assertForbidden(() -> service.configure(7L, new BigDecimal("5.00")));

        verify(authorization).current();
        verifyNoInteractions(policies, pricing);
    }

    @Test
    void bothEntryPointsRejectTenantSubstitutionBeforeRepositoryOrPricingAccess() {
        var policies = mock(DiscountPolicyRepository.class);
        var pricing = mock(BillPricing.class);
        var authorization = authorization(Set.of("POS_VIEW", "POS_DISCOUNT_OVERRIDE"));
        var service = new DiscountPolicyService(policies, pricing, authorization);

        assertForbidden(() -> service.maximum(8L));
        assertForbidden(() -> service.configure(8L, new BigDecimal("5.00")));

        verify(authorization, times(2)).current();
        verifyNoInteractions(policies, pricing);
    }

    private static AuthorizationContext authorization(Set<String> permissions) {
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "employee@vendor.test", 7L, 11L, "7:employee@vendor.test",
            permissions, false, false, true));
        return authorization;
    }

    private static void assertForbidden(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(ResponseStatusException.class,
            error -> org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN));
    }
}
