package com.saumya.pos;

import com.saumya.pos.catalog.CatalogService;
import com.saumya.pos.catalog.PosCatalogService;
import com.saumya.pos.catalog.internal.PosCatalogRepository;
import com.saumya.pos.inventory.InventoryService;
import com.saumya.pos.security.AuthorizationContext;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

/** Direct application-service authorization tests for POS catalogue selectors. */
class PosCatalogServiceAuthorizationBoundaryTest {
    private static AuthorizationContext authorization(long tenant, long branch, Set<String> grants) {
        AuthorizationContext auth = mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context(
            "cashier", tenant, branch, tenant + ":cashier", grants, false, false, true));
        return auth;
    }

    @Test
    void searchAndExactScanRejectMissingPosViewBeforeAnyCatalogueOrStockRead() {
        PosCatalogRepository products = mock(PosCatalogRepository.class);
        CatalogService catalogue = mock(CatalogService.class);
        InventoryService stock = mock(InventoryService.class);
        PosCatalogService service = new PosCatalogService(
            products, catalogue, authorization(7L, 12L, Set.of("PRODUCT_VIEW")), stock);

        assertThatThrownBy(() -> service.search(7L, 12L, "", "all", "", "name", false, 0, 20))
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("status", HttpStatus.FORBIDDEN);
        assertThatThrownBy(() -> service.scan(7L, 12L, "SKU-1"))
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("status", HttpStatus.FORBIDDEN);

        verifyNoInteractions(products, catalogue, stock);
    }

    @Test
    void searchAndExactScanRejectForeignTenantOrBranchBeforeAnyCatalogueOrStockRead() {
        PosCatalogRepository products = mock(PosCatalogRepository.class);
        CatalogService catalogue = mock(CatalogService.class);
        InventoryService stock = mock(InventoryService.class);
        PosCatalogService service = new PosCatalogService(
            products, catalogue, authorization(7L, 12L, Set.of("POS_VIEW")), stock);

        assertThatThrownBy(() -> service.search(8L, 12L, "", "all", "", "name", false, 0, 20))
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("status", HttpStatus.NOT_FOUND);
        assertThatThrownBy(() -> service.scan(7L, 13L, "SKU-1"))
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("status", HttpStatus.NOT_FOUND);

        verifyNoInteractions(products, catalogue, stock);
    }

    @Test
    void assignedPosStockScopeIsRevalidatedBeforeRepositoryAccess() {
        PosCatalogRepository products = mock(PosCatalogRepository.class);
        CatalogService catalogue = mock(CatalogService.class);
        InventoryService stock = mock(InventoryService.class);
        PosCatalogService service = new PosCatalogService(
            products, catalogue, authorization(7L, 12L, Set.of("POS_VIEW")), stock);
        doThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Assigned POS scope unavailable"))
            .when(stock).requirePosStockScope(7L, 12L);

        assertThatThrownBy(() -> service.search(7L, 12L, "", "all", "", "name", false, 0, 20))
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("status", HttpStatus.NOT_FOUND);
        assertThatThrownBy(() -> service.scan(7L, 12L, "SKU-1"))
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("status", HttpStatus.NOT_FOUND);

        verify(stock, times(2)).requirePosStockScope(7L, 12L);
        verifyNoInteractions(products, catalogue);
    }
    @Test
    void customerActorWithForgedPosViewCannotInvokeSearchOrScanBeforeAnyDataAccess() {
        AuthorizationContext auth = mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context(
            "customer", null, null, null,
            Set.of("CUSTOMER", "POS_VIEW", "INVENTORY_VIEW"), false, true, false));
        PosCatalogRepository products = mock(PosCatalogRepository.class);
        CatalogService catalogue = mock(CatalogService.class);
        InventoryService stock = mock(InventoryService.class);
        PosCatalogService service = new PosCatalogService(products, catalogue, auth, stock);

        assertThatThrownBy(() -> service.search(7L, 12L, "", "all", "", "name", false, 0, 20))
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("status", HttpStatus.FORBIDDEN);
        assertThatThrownBy(() -> service.scan(7L, 12L, "SKU-1"))
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("status", HttpStatus.FORBIDDEN);

        verifyNoInteractions(products, catalogue, stock);
    }
}
