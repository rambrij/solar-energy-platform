package com.saumya.pos.catalog;

import com.saumya.pos.catalog.internal.ProductRepository;
import com.saumya.pos.security.AuthorizationContext;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class CatalogProductSerialTrackingPolicyAuthorizationBoundaryTest {

    private static final long TENANT = 7L;
    private static final long BRANCH = 11L;
    private static final String ACTOR = "stock.receiver@vendor.test";
    private static final long PRODUCT = 101L;

    @Test
    void missingInventoryReceivePermissionIsDeniedBeforeProductLock() {
        assertDeniedBeforeProductRead(
            new AuthorizationContext.Context(
                ACTOR, TENANT, BRANCH, "7:" + ACTOR,
                Set.of("INVENTORY_VIEW"), false, false, true),
            TENANT, BRANCH, ACTOR);
    }

    @Test
    void foreignTenantIsDeniedBeforeProductLock() {
        assertDeniedBeforeProductRead(
            authorizedContext(),
            TENANT + 1, BRANCH, ACTOR);
    }

    @Test
    void foreignBranchIsDeniedBeforeProductLock() {
        assertDeniedBeforeProductRead(
            authorizedContext(),
            TENANT, BRANCH + 1, ACTOR);
    }

    @Test
    void mismatchedActorIsDeniedBeforeProductLock() {
        assertDeniedBeforeProductRead(
            authorizedContext(),
            TENANT, BRANCH, "another.employee@vendor.test");
    }

    @Test
    void nonVendorActorIsDeniedBeforeProductLockEvenWhenPermissionIsForged() {
        assertDeniedBeforeProductRead(
            new AuthorizationContext.Context(
                ACTOR, null, null, null,
                Set.of("INVENTORY_RECEIVE"), false, true, false),
            TENANT, BRANCH, ACTOR);
    }

    private static AuthorizationContext.Context authorizedContext() {
        return new AuthorizationContext.Context(
            ACTOR, TENANT, BRANCH, "7:" + ACTOR,
            Set.of("INVENTORY_RECEIVE"), false, false, true);
    }

    private static void assertDeniedBeforeProductRead(
            AuthorizationContext.Context context,
            long tenant,
            long branch,
            String actor) {
        var products = mock(ProductRepository.class);
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(context);
        var service = new CatalogProductSerialTrackingPolicy(products, authorization);

        assertThatThrownBy(() -> service.serialTrackingRequired(tenant, branch, actor, PRODUCT))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                    .isEqualTo(HttpStatus.FORBIDDEN));

        verify(authorization).current();
        verifyNoInteractions(products);
    }
}
