package com.saumya.pos;

import com.saumya.pos.cart.CartService;
import com.saumya.pos.cart.internal.CartItemRepository;
import com.saumya.pos.cart.internal.CartRepository;
import com.saumya.pos.catalog.CatalogService;
import com.saumya.pos.identity.CustomerAccess;
import com.saumya.pos.inventory.InventoryService;
import com.saumya.pos.security.AuthorizationContext;
import com.saumya.pos.shared.Pricing;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CartServiceAuthorizationBoundaryTest {
    @Test
    void everyPublicCartMethodRejectsVendorBeforeCustomerOrCartDataAccess() {
        var carts=mock(CartRepository.class);
        var items=mock(CartItemRepository.class);
        var customers=mock(CustomerAccess.class);
        var catalogue=mock(CatalogService.class);
        var stock=mock(InventoryService.class);
        var pricing=mock(Pricing.class);
        var authorization=mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context("vendor", 7L, 12L, String.valueOf(7L) + ":" + ("vendor"), Set.of("POS_VIEW"), false, false, true));
        var service=new CartService(carts,items,customers,catalogue,stock,pricing);
        ReflectionTestUtils.setField(service,"authorization",authorization);

        denied(()->service.cart(101L));
        denied(()->service.put(101L,new CartService.Item(11L,1)));
        denied(()->service.putPackage(101L,new CartService.PackageItem(961013L,1)));
        denied(()->service.remove(101L,11L));
        denied(()->service.removePackage(101L,961013L));
        denied(()->service.packageItemsForCheckout(101L,"cart-id"));
        denied(()->service.quote(101L));
        denied(()->service.archivePurchased(101L,7L,Map.of(11L,1)));
        denied(()->service.archivePurchased(101L,7L,Map.of(11L,1),Map.of(961013L,1)));
        denied(()->service.history(101L));
        denied(()->service.restore(101L,new CartService.Restore("archived-cart",null)));

        verify(authorization,times(11)).current();
        verifyNoInteractions(carts,items,customers,catalogue,stock,pricing);
    }

    private static void denied(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("status",HttpStatus.FORBIDDEN);
    }
    @Test
    void everyPublicCartMethodBindsCustomerIdToAuthenticatedCustomerBeforeAnyCartAccess() {
        var carts=mock(CartRepository.class);
        var items=mock(CartItemRepository.class);
        var customers=mock(CustomerAccess.class);
        var catalogue=mock(CatalogService.class);
        var stock=mock(InventoryService.class);
        var pricing=mock(Pricing.class);
        var packageItems=mock(com.saumya.pos.cart.internal.CartPackageItemRepository.class);
        var solarPackages=mock(com.saumya.pos.catalog.SolarPackageService.class);
        var entitlements=mock(com.saumya.pos.membership.TenantEntitlementPolicy.class);
        var authorization=mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "verified-customer",null,null,null,Set.of("CUSTOMER"),false,true,false));
        when(customers.resolve("verified-customer")).thenReturn(101L);

        var service=new CartService(carts,items,customers,catalogue,stock,pricing);
        ReflectionTestUtils.setField(service,"authorization",authorization);
        ReflectionTestUtils.setField(service,"packageItems",packageItems);
        ReflectionTestUtils.setField(service,"solarPackages",solarPackages);
        ReflectionTestUtils.setField(service,"entitlements",entitlements);

        unavailable(()->service.cart(202L));
        unavailable(()->service.put(202L,new CartService.Item(11L,1)));
        unavailable(()->service.putPackage(202L,new CartService.PackageItem(961013L,1)));
        unavailable(()->service.remove(202L,11L));
        unavailable(()->service.removePackage(202L,961013L));
        unavailable(()->service.packageItemsForCheckout(202L,"cart-id"));
        unavailable(()->service.quote(202L));
        unavailable(()->service.archivePurchased(202L,7L,Map.of(11L,1)));
        unavailable(()->service.archivePurchased(202L,7L,Map.of(11L,1),Map.of(961013L,1)));
        unavailable(()->service.history(202L));
        unavailable(()->service.restore(202L,new CartService.Restore("archived-cart",null)));

        verify(authorization,times(11)).current();
        verify(customers,times(11)).resolve("verified-customer");
        verifyNoMoreInteractions(customers);
        verifyNoInteractions(carts,items,catalogue,stock,pricing,packageItems,solarPackages,entitlements);
    }

    private static void unavailable(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
            .isInstanceOfSatisfying(ResponseStatusException.class,e->
                assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

}
