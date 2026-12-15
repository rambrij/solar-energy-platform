package com.saumya.pos.catalog;

import com.saumya.pos.catalog.internal.CatalogChangeEventRepository;
import com.saumya.pos.catalog.internal.CatalogSequenceRepository;
import com.saumya.pos.catalog.internal.ProductRepository;
import com.saumya.pos.catalog.internal.SolarPackageItemRepository;
import com.saumya.pos.catalog.internal.SolarPackageRepository;
import com.saumya.pos.security.AuthorizationContext;
import java.time.Clock;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class SolarPackageServiceAuthorizationBoundaryTest {
    @Test
    void vendorPackageListCreateAndUpdateRequireTheirOwnPermissionBeforePersistence() {
        var packages = mock(SolarPackageRepository.class);
        var items = mock(SolarPackageItemRepository.class);
        var products = mock(ProductRepository.class);
        var sequences = mock(CatalogSequenceRepository.class);
        var events = mock(CatalogChangeEventRepository.class);
        var authorization = mock(AuthorizationContext.class);
        var catalog = mock(CatalogService.class);
        var images = mock(ProductImageService.class);

        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "employee@vendor.test", 7L, 11L, "7:employee@vendor.test",
            Set.of("INVENTORY_VIEW"), false, false, true
        ));

        var service = new SolarPackageService(packages, items, products, sequences, events,
            authorization, catalog, images, Clock.systemUTC());

        assertForbidden(() -> service.list(0, 20));
        assertForbidden(() -> service.create(null));
        assertForbidden(() -> service.update(101L, null));

        verify(authorization, times(3)).current();
        verifyNoInteractions(packages, items, products, sequences, events, catalog, images);
    }

    @Test
    void publicPackageReadsRejectAnUnselectedSellerBeforePackageOrComponentReads() {
        var packages = mock(SolarPackageRepository.class);
        var items = mock(SolarPackageItemRepository.class);
        var products = mock(ProductRepository.class);
        var sequences = mock(CatalogSequenceRepository.class);
        var events = mock(CatalogChangeEventRepository.class);
        var authorization = mock(AuthorizationContext.class);
        var catalog = mock(CatalogService.class);
        var images = mock(ProductImageService.class);
        when(catalog.requireSelectedOnlineVendor("former-seller"))
            .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Marketplace seller unavailable"));

        var service = new SolarPackageService(packages, items, products, sequences, events,
            authorization, catalog, images, Clock.systemUTC());

        assertNotFound(() -> service.publicList("former-seller"));
        assertNotFound(() -> service.publicPackage("former-seller", 101L, 1));
        assertNotFound(() -> service.publicPackageForCheckout("former-seller", 101L, 1));

        verify(catalog, times(3)).requireSelectedOnlineVendor("former-seller");
        verifyNoInteractions(packages, items, products, sequences, events, authorization, images);
    }

    private static void assertForbidden(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(ResponseStatusException.class,
            error -> org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN));
    }

    private static void assertNotFound(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(ResponseStatusException.class,
            error -> org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND));
    }
}
