package com.saumya.pos.catalog;

import com.saumya.pos.catalog.internal.ProductRepository;
import com.saumya.pos.catalog.internal.PromotionAuditRepository;
import com.saumya.pos.security.AuthorizationContext;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class PromotionHistoryServiceAuthorizationBoundaryTest {

    @Test
    void historyRequiresAllPromotionReadGrantsBeforeProductOrAuditQueries() {
        var audit = mock(PromotionAuditRepository.class);
        var products = mock(ProductRepository.class);
        var authorization = authorization(Set.of("POS_VIEW"));
        var service = service(audit, products, authorization);

        assertForbidden(() -> service.history(7L, 101L, 0, 20));

        verify(authorization).current();
        verifyNoInteractions(products, audit);
    }

    @Test
    void historyRejectsForeignTenantBeforeProductOrAuditQueries() {
        var audit = mock(PromotionAuditRepository.class);
        var products = mock(ProductRepository.class);
        var authorization = authorization(Set.of(
            "POS_VIEW", "CATALOG_PROMOTION_MANAGE", "POS_DISCOUNT_APPROVE"));
        var service = service(audit, products, authorization);

        assertForbidden(() -> service.history(8L, 101L, 0, 20));

        verify(authorization).current();
        verifyNoInteractions(products, audit);
    }


    @Test
    void everyRequiredPromotionHistoryPermissionIsIndependentlyMandatoryBeforeProductOrAuditQueries() {
        List<String> requiredPermissions = List.of(
            "POS_VIEW", "CATALOG_PROMOTION_MANAGE", "POS_DISCOUNT_APPROVE");
        for (String missingPermission : requiredPermissions) {
            var grants = new java.util.HashSet<>(requiredPermissions);
            grants.remove(missingPermission);

            var audit = mock(PromotionAuditRepository.class);
            var products = mock(ProductRepository.class);
            var authorization = authorization(Set.copyOf(grants));
            var service = service(audit, products, authorization);

            assertForbidden(() -> service.history(7L, 101L, 0, 20));

            verify(authorization).current();
            verifyNoInteractions(products, audit);
        }
    }

    @Test
    void customerActorWithForgedPromotionReadGrantsIsDeniedBeforeProductOrAuditQueries() {
        var audit = mock(PromotionAuditRepository.class);
        var products = mock(ProductRepository.class);
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "customer@example.test", null, null, null,
            Set.of("POS_VIEW", "CATALOG_PROMOTION_MANAGE", "POS_DISCOUNT_APPROVE"),
            false, true, false));
        var service = service(audit, products, authorization);

        assertForbidden(() -> service.history(7L, 101L, 0, 20));

        verify(authorization).current();
        verifyNoInteractions(products, audit);
    }

    private static PromotionHistoryService service(
        PromotionAuditRepository audit, ProductRepository products, AuthorizationContext authorization) {
        var service = new PromotionHistoryService(audit, products);
        ReflectionTestUtils.setField(service, "authorization", authorization);
        return service;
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
