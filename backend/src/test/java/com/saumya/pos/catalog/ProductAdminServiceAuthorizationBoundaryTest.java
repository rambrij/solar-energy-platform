package com.saumya.pos.catalog;

import com.saumya.pos.catalog.internal.*;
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

class ProductAdminServiceAuthorizationBoundaryTest {
    @Test
    void listSearchCreateAndUpdateRequireTheirOwnProductPermissionsBeforePersistence() {
        var products = mock(ProductRepository.class);
        var categories = mock(CategoryRepository.class);
        var assignments = mock(ProductCategoryRepository.class);
        var sequences = mock(CatalogSequenceRepository.class);
        var events = mock(CatalogChangeEventRepository.class);
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "employee@vendor.test", 7L, 11L, "7:employee@vendor.test",
            Set.of("INVENTORY_VIEW"), false, false, true));
        var service = new ProductAdminService(products, categories, assignments, sequences, events, Clock.systemUTC());
        ReflectionTestUtils.setField(service, "authorization", authorization);
        var input = new ProductAdminService.Input("P008-SKU", null, "P008 product",
            new BigDecimal("100.00"), new BigDecimal("5.00"), true, null, false, 0,
            "P0-02 direct denial probe", null);
        assertForbidden(() -> service.list(7L, 0, 20));
        assertForbidden(() -> service.search(7L, 0, 20, "panel", true, null, null));
        assertForbidden(() -> service.create(7L, "employee@vendor.test", input));
        assertForbidden(() -> service.update(7L, "employee@vendor.test", 1001L, input));
        verify(authorization, times(4)).current();
        verifyNoInteractions(products, categories, assignments, sequences, events);
    }

    @Test
    void productMethodsRejectAClientSelectedForeignTenantBeforeRepositoryReads() {
        var products = mock(ProductRepository.class);
        var categories = mock(CategoryRepository.class);
        var assignments = mock(ProductCategoryRepository.class);
        var sequences = mock(CatalogSequenceRepository.class);
        var events = mock(CatalogChangeEventRepository.class);
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "employee@vendor.test", 7L, 11L, "7:employee@vendor.test",
            Set.of("PRODUCT_VIEW"), false, false, true));
        var service = new ProductAdminService(products, categories, assignments, sequences, events, Clock.systemUTC());
        ReflectionTestUtils.setField(service, "authorization", authorization);
        assertForbidden(() -> service.list(8L, 0, 20));
        verify(authorization).current();
        verifyNoInteractions(products, categories, assignments, sequences, events);
    }

    private static void assertForbidden(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(ResponseStatusException.class,
            error -> org.assertj.core.api.Assertions.assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }
}
