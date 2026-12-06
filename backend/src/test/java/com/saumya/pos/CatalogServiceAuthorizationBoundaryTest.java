package com.saumya.pos;

import com.saumya.pos.catalog.CatalogService;
import com.saumya.pos.catalog.PromotionService;
import com.saumya.pos.catalog.internal.CategoryRepository;
import com.saumya.pos.catalog.internal.ProductRepository;
import com.saumya.pos.inventory.InventoryService;
import com.saumya.pos.security.AuthorizationContext;
import com.saumya.pos.tenant.TenantLifecycleService;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

/** Direct service-level checks for CatalogService's guarded POS and quotation ports. */
class CatalogServiceAuthorizationBoundaryTest {
    private record Fixture(CatalogService service, ProductRepository products,
            InventoryService stock, CategoryRepository categories, PromotionService promotions) {}

    private Fixture fixture(long tenant, long branch, Set<String> grants) {
        TenantLifecycleService tenants = mock(TenantLifecycleService.class);
        ProductRepository products = mock(ProductRepository.class);
        InventoryService stock = mock(InventoryService.class);
        CategoryRepository categories = mock(CategoryRepository.class);
        PromotionService promotions = mock(PromotionService.class);
        AuthorizationContext auth = mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context(
            "vendor-user", tenant, branch, tenant + ":vendor-user", grants, false, false, true));
        CatalogService service = new CatalogService(tenants, products, stock, categories, promotions);
        ReflectionTestUtils.setField(service, "authorization", auth);
        return new Fixture(service, products, stock, categories, promotions);
    }

    @Test
    void quotationAndSaleLocksRequireTheirOwnGrantBeforeProductOrPricingReads() {
        Fixture f = fixture(7L, 12L, Set.of("POS_VIEW"));

        denied(() -> f.service().lockForQuotation(7L, 101L));
        denied(() -> f.service().quotationCatalogue());
        denied(() -> f.service().lockForSale(7L, 101L));
        denied(() -> f.service().lockForSaleForPaymentReview(7L, 101L));

        verifyNoInteractions(f.products(), f.stock(), f.categories(), f.promotions());
    }

    @Test
    void posCatalogueOperationsRequirePosViewAndExactTenantBranchBeforeStockOrProductReads() {
        Fixture f = fixture(7L, 12L, Set.of("LEAD_VIEW"));

        denied(() -> f.service().requirePosStockScope(7L, 12L));
        denied(() -> f.service().posProducts(7L, 12L));
        notFound(() -> f.service().requirePosStockLocation(8L, 12L));
        notFound(() -> f.service().requirePosStockScope(7L, 13L));

        verifyNoInteractions(f.products(), f.stock(), f.categories(), f.promotions());
    }

    private static void denied(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("status", HttpStatus.FORBIDDEN);
    }

    private static void notFound(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("status", HttpStatus.NOT_FOUND);
    }
}
