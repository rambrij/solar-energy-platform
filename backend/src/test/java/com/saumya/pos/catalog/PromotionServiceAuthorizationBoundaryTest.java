package com.saumya.pos.catalog;

import com.saumya.pos.catalog.internal.ProductRepository;
import com.saumya.pos.catalog.internal.PromotionAuditRepository;
import com.saumya.pos.catalog.internal.PromotionRepository;
import com.saumya.pos.security.AuthorizationContext;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class PromotionServiceAuthorizationBoundaryTest {

    @Test
    void approveRequiresBothPromotionGrantsBeforeProductOrPersistenceAccess() {
        var products = mock(ProductRepository.class);
        var promotions = mock(PromotionRepository.class);
        var audit = mock(PromotionAuditRepository.class);
        var authorization = authorization(Set.of("CATALOG_PROMOTION_MANAGE"));
        var service = service(products, promotions, audit, authorization);

        assertForbidden(() -> service.approve(71L, "employee@vendor.test", 9L,
            new PromotionService.Change(new BigDecimal("10.00"), "Approved promotion")));

        verify(authorization).current();
        verifyNoInteractions(products, promotions, audit);
    }

    @Test
    void approveRejectsForeignTenantAndMismatchedActorBeforeProductOrPersistenceAccess() {
        var products = mock(ProductRepository.class);
        var promotions = mock(PromotionRepository.class);
        var audit = mock(PromotionAuditRepository.class);
        var authorization = authorization(Set.of("CATALOG_PROMOTION_MANAGE", "POS_DISCOUNT_APPROVE"));
        var service = service(products, promotions, audit, authorization);

        assertForbidden(() -> service.approve(72L, "employee@vendor.test", 9L,
            new PromotionService.Change(new BigDecimal("10.00"), "Approved promotion")));
        assertForbidden(() -> service.approve(71L, "another@vendor.test", 9L,
            new PromotionService.Change(new BigDecimal("10.00"), "Approved promotion")));

        verify(authorization, times(2)).current();
        verifyNoInteractions(products, promotions, audit);
    }

    @Test
    void approveRejectsCustomerActorEvenWhenPromotionGrantsAreForged() {
        var products = mock(ProductRepository.class);
        var promotions = mock(PromotionRepository.class);
        var audit = mock(PromotionAuditRepository.class);
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "customer@example.test", null, null, null,
            Set.of("CATALOG_PROMOTION_MANAGE", "POS_DISCOUNT_APPROVE"), false, true, false));
        var service = service(products, promotions, audit, authorization);

        assertForbidden(() -> service.approve(71L, "customer@example.test", 9L,
            new PromotionService.Change(new BigDecimal("10.00"), "Approved promotion")));

        verify(authorization).current();
        verifyNoInteractions(products, promotions, audit);
    }

    private static PromotionService service(ProductRepository products,
            PromotionRepository promotions, PromotionAuditRepository audit,
            AuthorizationContext authorization) {
        var service = new PromotionService(promotions, audit, products,
            new com.saumya.pos.shared.PromotionPricing(), Clock.systemUTC());
        ReflectionTestUtils.setField(service, "authorization", authorization);
        return service;
    }

    private static AuthorizationContext authorization(Set<String> permissions) {
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "employee@vendor.test", 71L, 5L, "71:employee@vendor.test",
            permissions, false, false, true));
        return authorization;
    }

    private static void assertForbidden(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(ResponseStatusException.class,
            error -> org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN));
    }
}
