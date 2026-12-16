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

    @Test
    void everySupplierAndPurchaseOrderServiceOperationRejectsMissingPersistedGrantBeforeAnyDataPlaneAccess() {
        Fixture fixture=fixture(new AuthorizationContext.Context(
            "maker",7L,12L,"7:maker",Set.of(),false,false,true));
        ProcurementService service=fixture.service();

        // Supplier operations (view, manage, product-map and audit) must all guard
        // before querying supplier/product rows, appending audit or touching stock.
        assertDenied(()->service.suppliers(null,null,0,20));
        assertDenied(()->service.supplier("supplier-id"));
        assertDenied(()->service.createSupplier(null));
        assertDenied(()->service.updateSupplier("supplier-id",null));
        assertDenied(()->service.setSupplierStatus("supplier-id",null));
        assertDenied(()->service.supplierProducts("supplier-id"));
        assertDenied(()->service.mapSupplierProduct("supplier-id",null));
        assertDenied(()->service.supplierAuditHistory("supplier-id"));

        // Purchase-order reads and every lifecycle command must apply their
        // persisted operation grant before looking up an order or stock resource.
        assertDenied(()->service.purchaseOrders(null,null,0,20));
        assertDenied(()->service.purchaseOrder("po-id"));
        assertDenied(()->service.createPurchaseOrder(null));
        assertDenied(()->service.updatePurchaseOrder("po-id",null));
        assertDenied(()->service.submitPurchaseOrder("po-id",null));
        assertDenied(()->service.approvePurchaseOrder("po-id",null));
        assertDenied(()->service.markPurchaseOrderOrdered("po-id",null));
        assertDenied(()->service.cancelPurchaseOrder("po-id",null));
        var receipt=new ProcurementController.PurchaseOrderReceiptRequest(
            0,101,1,"Valid receipt command shape",java.util.List.of());
        assertDenied(()->service.receivePurchaseOrder("po-id","receipt-key-001",receipt));

        verifyNoInteractions(fixture.jdbc(),fixture.catalog(),fixture.receiving(),fixture.pos());
    }

    @Test
    void supplierAndPurchaseOrderCommandsRequireEveryPersistedPermissionBeforeDataPlaneAccess() {
        Fixture supplierProducts=fixture(new AuthorizationContext.Context(
            "reader",7L,12L,"7:reader",Set.of("SUPPLIER_VIEW"),false,false,true));
        assertDeniedBeforeCollaborators(supplierProducts,
            ()->supplierProducts.service().supplierProducts("supplier-id"));

        Fixture supplierMapping=fixture(new AuthorizationContext.Context(
            "manager",7L,12L,"7:manager",Set.of("SUPPLIER_MANAGE"),false,false,true));
        assertDeniedBeforeCollaborators(supplierMapping,
            ()->supplierMapping.service().mapSupplierProduct("supplier-id",null));

        Fixture createWithoutProductView=fixture(new AuthorizationContext.Context(
            "maker",7L,12L,"7:maker",Set.of("PURCHASE_ORDER_CREATE","SUPPLIER_VIEW"),
            false,false,true));
        assertDeniedBeforeCollaborators(createWithoutProductView,
            ()->createWithoutProductView.service().createPurchaseOrder(null));

        Fixture createWithoutSupplierView=fixture(new AuthorizationContext.Context(
            "maker",7L,12L,"7:maker",Set.of("PURCHASE_ORDER_CREATE","PRODUCT_VIEW"),
            false,false,true));
        assertDeniedBeforeCollaborators(createWithoutSupplierView,
            ()->createWithoutSupplierView.service().createPurchaseOrder(null));

        Fixture updateWithoutProductView=fixture(new AuthorizationContext.Context(
            "maker",7L,12L,"7:maker",Set.of("PURCHASE_ORDER_UPDATE","SUPPLIER_VIEW"),
            false,false,true));
        assertDeniedBeforeCollaborators(updateWithoutProductView,
            ()->updateWithoutProductView.service().updatePurchaseOrder("po-id",null));

        Fixture updateWithoutSupplierView=fixture(new AuthorizationContext.Context(
            "maker",7L,12L,"7:maker",Set.of("PURCHASE_ORDER_UPDATE","PRODUCT_VIEW"),
            false,false,true));
        assertDeniedBeforeCollaborators(updateWithoutSupplierView,
            ()->updateWithoutSupplierView.service().updatePurchaseOrder("po-id",null));

        var receipt=new ProcurementController.PurchaseOrderReceiptRequest(
            0,101,1,"Valid receipt command shape",java.util.List.of());
        Fixture receiveWithoutProcurementPermission=fixture(new AuthorizationContext.Context(
            "receiver",7L,12L,"7:receiver",Set.of("INVENTORY_RECEIVE"),false,false,true));
        assertDeniedBeforeCollaborators(receiveWithoutProcurementPermission,
            ()->receiveWithoutProcurementPermission.service()
                .receivePurchaseOrder("po-id","receipt-key-001",receipt));

        Fixture receiveWithoutInventoryPermission=fixture(new AuthorizationContext.Context(
            "receiver",7L,12L,"7:receiver",Set.of("PURCHASE_ORDER_RECEIVE"),false,false,true));
        assertDeniedBeforeCollaborators(receiveWithoutInventoryPermission,
            ()->receiveWithoutInventoryPermission.service()
                .receivePurchaseOrder("po-id","receipt-key-001",receipt));
    }

    private static void assertDeniedBeforeCollaborators(Fixture fixture,
            org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertDenied(call);
        verifyNoInteractions(fixture.jdbc(),fixture.catalog(),fixture.receiving(),fixture.pos());
    }

    private static void assertDenied(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ResponseStatusException.class,
            error->org.assertj.core.api.Assertions.assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }
}
