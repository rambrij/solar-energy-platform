package com.saumya.pos.catalog;

import com.saumya.pos.catalog.internal.CatalogChangeEventRepository;
import com.saumya.pos.catalog.ObjectStoragePort;
import com.saumya.pos.catalog.internal.ProductImageRepository;
import com.saumya.pos.catalog.internal.ProductRepository;
import com.saumya.pos.catalog.internal.Product;
import com.saumya.pos.security.AuthorizationContext;
import java.time.Clock;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class ProductImageServiceAuthorizationBoundaryTest {
    @Test
    void everyVendorImageOperationRequiresItsOwnPermissionBeforeRepositoryOrObjectStorageAccess() {
        var products = mock(ProductRepository.class);
        var images = mock(ProductImageRepository.class);
        var storage = mock(ObjectStoragePort.class);
        var events = mock(CatalogChangeEventRepository.class);
        var authorization = mock(AuthorizationContext.class);
        var catalog = mock(CatalogService.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "employee@vendor.test", 7L, 11L, "7:employee@vendor.test",
            Set.of("INVENTORY_VIEW"), false, false, true
        ));

        var service = new ProductImageService(products, images, storage, events,
            authorization, catalog, Clock.systemUTC());

        assertForbidden(() -> service.listVendor(101L));
        assertForbidden(() -> service.upload(101L, new byte[] {1, 2, 3},
            "application/octet-stream", "Product image", "Upload reason"));
        assertForbidden(() -> service.deactivate(101L, "image-1", "Removal reason"));
        assertForbidden(() -> service.vendorImage(101L, "image-1"));

        verifyNoInteractions(products, images, storage, events, catalog);
    }

    @Test
    void publicImageRoutesRejectAnUnselectedSellerBeforeImageRepositoryOrStorageAccess() {
        var products = mock(ProductRepository.class);
        var images = mock(ProductImageRepository.class);
        var storage = mock(ObjectStoragePort.class);
        var events = mock(CatalogChangeEventRepository.class);
        var authorization = mock(AuthorizationContext.class);
        var catalog = mock(CatalogService.class);
        when(catalog.requireSelectedOnlineVendor("former-seller"))
            .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Marketplace seller unavailable"));

        var service = new ProductImageService(products, images, storage, events,
            authorization, catalog, Clock.systemUTC());

        assertNotFound(() -> service.publicList("former-seller", 101L));
        assertNotFound(() -> service.publicImage("former-seller", 101L, "image-1"));

        verify(catalog, times(2)).requireSelectedOnlineVendor("former-seller");
        verifyNoInteractions(products, images, storage, events);
    }

    @Test
    void vendorImageRejectsForeignImageIdBeforeObjectStorageRead() {
        var products = mock(ProductRepository.class);
        var images = mock(ProductImageRepository.class);
        var storage = mock(ObjectStoragePort.class);
        var events = mock(CatalogChangeEventRepository.class);
        var authorization = mock(AuthorizationContext.class);
        var catalog = mock(CatalogService.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "employee@vendor.test", 7L, 11L, "7:employee@vendor.test",
            Set.of("PRODUCT_VIEW"), false, false, true));
        when(products.findByTenantIdAndId(7L, 101L)).thenReturn(java.util.Optional.of(new Product(101L, 7L)));
        when(images.findByTenantIdAndProductIdAndIdAndDeletedAtIsNull(7L, 101L, "foreign-image-id"))
            .thenReturn(java.util.Optional.empty());

        var service = new ProductImageService(products, images, storage, events,
            authorization, catalog, Clock.systemUTC());

        assertNotFound(() -> service.vendorImage(101L, "foreign-image-id"));
        verify(products).findByTenantIdAndId(7L, 101L);
        verify(images).findByTenantIdAndProductIdAndIdAndDeletedAtIsNull(7L, 101L, "foreign-image-id");
        verifyNoInteractions(storage, events, catalog);
    }

    @Test
    void customerActorCannotInvokeVendorImageOperationsEvenWithForgedProductPermissions() {
        var products = mock(ProductRepository.class);
        var images = mock(ProductImageRepository.class);
        var storage = mock(ObjectStoragePort.class);
        var events = mock(CatalogChangeEventRepository.class);
        var authorization = mock(AuthorizationContext.class);
        var catalog = mock(CatalogService.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "customer@global.test", null, null, null,
            Set.of("PRODUCT_VIEW", "PRODUCT_UPDATE"), false, true, false));

        var service = new ProductImageService(products, images, storage, events,
            authorization, catalog, Clock.systemUTC());

        assertForbidden(() -> service.listVendor(101L));
        assertForbidden(() -> service.upload(101L, new byte[] {1, 2, 3},
            "application/octet-stream", "Product image", "Customer actor probe"));
        assertForbidden(() -> service.deactivate(101L, "image-1", "Customer actor probe"));
        assertForbidden(() -> service.vendorImage(101L, "image-1"));

        verify(authorization, times(4)).current();
        verifyNoInteractions(products, images, storage, events, catalog);
    }


    @Test
    void publicImageMethodsRequirePublishedProductBeforeImageMetadataOrStorage() {
        var products = mock(ProductRepository.class);
        var images = mock(ProductImageRepository.class);
        var storage = mock(ObjectStoragePort.class);
        var events = mock(CatalogChangeEventRepository.class);
        var authorization = mock(AuthorizationContext.class);
        var catalog = mock(CatalogService.class);
        when(catalog.requireSelectedOnlineVendor("selected-seller"))
            .thenReturn(new CatalogService.VendorInfo(7L, "selected-seller", "Selected Seller", true));
        when(catalog.published(7L, 101L))
            .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Catalogue resource unavailable"));
        var service = new ProductImageService(products, images, storage, events,
            authorization, catalog, Clock.systemUTC());
        assertNotFound(() -> service.publicList("selected-seller", 101L));
        assertNotFound(() -> service.publicImage("selected-seller", 101L, "image-1"));
        verify(catalog, times(2)).requireSelectedOnlineVendor("selected-seller");
        verify(catalog, times(2)).published(7L, 101L);
        verifyNoInteractions(products, images, storage, events);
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
