package com.saumya.pos.procurement;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.saumya.pos.catalog.CatalogService;
import com.saumya.pos.inventory.StockReceivingService;
import com.saumya.pos.retail.PosService;
import com.saumya.pos.security.AuthorizationContext;
import java.time.Clock;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

/** Direct-service checks prove authorization denial precedes persistence and stock adapters. */
class ProcurementServiceAuthorizationBoundaryTest {
    private record Fixture(ProcurementService service,JdbcTemplate jdbc,CatalogService catalog,
        StockReceivingService receiving,PosService pos) {}

    private static Fixture fixture(AuthorizationContext.Context actor) {
        var jdbc=mock(JdbcTemplate.class);
        var auth=mock(AuthorizationContext.class);
        var catalog=mock(CatalogService.class);
        var receiving=mock(StockReceivingService.class);
        var pos=mock(PosService.class);
        when(auth.current()).thenReturn(actor);
        return new Fixture(new ProcurementService(jdbc,auth,catalog,receiving,pos,
            new ObjectMapper(),Clock.systemUTC()),jdbc,catalog,receiving,pos);
    }

    @Test
    void supplierMutationRejectsMissingPersistedPermissionBeforeAnyCollaboratorAccess() {
        var actor=new AuthorizationContext.Context("maker",7L,12L,"7:maker",
            Set.of("SUPPLIER_VIEW"),false,false,true);
        Fixture fixture=fixture(actor);
        assertDenied(()->fixture.service().createSupplier(null));
        verifyNoInteractions(fixture.jdbc(),fixture.catalog(),fixture.receiving(),fixture.pos());
    }

    @Test
    void customerActorWithForgedSupplierAndPurchaseOrderPermissionsIsRejectedBeforePersistence() {
        var actor=new AuthorizationContext.Context("customer",null,null,null,
            Set.of("SUPPLIER_VIEW","SUPPLIER_MANAGE","PURCHASE_ORDER_VIEW","PURCHASE_ORDER_CREATE"),
            false,true,false);
        Fixture fixture=fixture(actor);
        assertDenied(()->fixture.service().suppliers(null,null,0,20));
        assertDenied(()->fixture.service().createSupplier(null));
        assertDenied(()->fixture.service().purchaseOrders(null,null,0,20));
        verifyNoInteractions(fixture.jdbc(),fixture.catalog(),fixture.receiving(),fixture.pos());
    }

    @Test
    void receiptRequiresBothProcurementAndInventoryPermissionsBeforePurchaseOrderOrStockLookup() {
        var actor=new AuthorizationContext.Context("checker",7L,12L,"7:checker",
            Set.of("PURCHASE_ORDER_RECEIVE"),false,false,true);
        Fixture fixture=fixture(actor);
        var request=new ProcurementController.PurchaseOrderReceiptRequest(
            1,101,2,"Accepted delivery",java.util.List.of());
        assertDenied(()->fixture.service().receivePurchaseOrder("po-id","receipt-key-001",request));
        verifyNoInteractions(fixture.jdbc(),fixture.catalog(),fixture.receiving(),fixture.pos());
    }

    private static void assertDenied(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ResponseStatusException.class,
            error->org.assertj.core.api.Assertions.assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }
}
