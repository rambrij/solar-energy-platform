package com.saumya.pos.catalog;

import com.saumya.pos.catalog.internal.*;
import com.saumya.pos.security.AuthorizationContext;
import java.time.Clock;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class CategoryAdminServiceAuthorizationBoundaryTest {
    @Test
    void listCreateAndUpdateRequireProductPermissionsBeforeCategoryOrAssignmentAccess() {
        var categories = mock(CategoryRepository.class);
        var assignments = mock(ProductCategoryRepository.class);
        var sequence = mock(CatalogSequenceRepository.class);
        var events = mock(CatalogChangeEventRepository.class);
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "employee@vendor.test", 7L, 11L, "7:employee@vendor.test",
            Set.of("INVENTORY_VIEW"), false, false, true));
        var service = new CategoryAdminService(categories, assignments, sequence, events, Clock.systemUTC());
        ReflectionTestUtils.setField(service, "authorization", authorization);
        var input = new CategoryAdminService.Input("P008 category", "p008-category", 0, true,
            "P0-02 direct denial probe");
        assertForbidden(() -> service.list(7L, 0, 20));
        assertForbidden(() -> service.create(7L, "employee@vendor.test", input));
        assertForbidden(() -> service.update(7L, "employee@vendor.test", 1001L, input));
        verify(authorization, times(3)).current();
        verifyNoInteractions(categories, assignments, sequence, events);
    }

    @Test
    void categoryMethodsRejectForeignTenantBeforeRepositoryReads() {
        var categories = mock(CategoryRepository.class);
        var assignments = mock(ProductCategoryRepository.class);
        var sequence = mock(CatalogSequenceRepository.class);
        var events = mock(CatalogChangeEventRepository.class);
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "employee@vendor.test", 7L, 11L, "7:employee@vendor.test",
            Set.of("PRODUCT_VIEW"), false, false, true));
        var service = new CategoryAdminService(categories, assignments, sequence, events, Clock.systemUTC());
        ReflectionTestUtils.setField(service, "authorization", authorization);
        assertForbidden(() -> service.list(8L, 0, 20));
        verify(authorization).current();
        verifyNoInteractions(categories, assignments, sequence, events);
    }

    private static void assertForbidden(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(ResponseStatusException.class,
            error -> org.assertj.core.api.Assertions.assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }
}
