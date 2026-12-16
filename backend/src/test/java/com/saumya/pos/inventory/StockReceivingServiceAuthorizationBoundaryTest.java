package com.saumya.pos.inventory;

import com.saumya.pos.inventory.internal.InventoryReceiptSerialAssetRepository;
import com.saumya.pos.inventory.internal.StockReceiptRepository;
import com.saumya.pos.security.AuthorizationContext;
import java.time.Clock;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Proves StockReceivingService binds direct invocations to the active vendor,
 * tenant, branch and actor before accessing stock-receipt collaborators.
 */
class StockReceivingServiceAuthorizationBoundaryTest {

    private record Fixture(
        StockReceiptRepository receipts,
        InventoryService stock,
        WarehouseInventoryService warehouseInventory,
        ProductSerialTrackingPolicy trackingPolicy,
        InventoryReceiptSerialAssetRepository serialAssets,
        JdbcTemplate jdbc,
        StockReceivingService service
    ) {}

    @Test
    void receiveRejectsCustomerActorsAndForgedTenantBranchOrActorBeforeAnyCollaboratorAccess() {
        assertReceiveDenied(
            new AuthorizationContext.Context(
                "customer", null, null, null, Set.of("CUSTOMER", "INVENTORY_VIEW", "INVENTORY_RECEIVE"), false, true, false),
            1L, 2L, "customer");
        assertReceiveDenied(
            new AuthorizationContext.Context(
                "actor", 1L, 2L, "1:actor", Set.of("INVENTORY_VIEW"), false, false, true),
            1L, 2L, "actor");
        assertReceiveDenied(vendor(), 9L, 2L, "actor");
        assertReceiveDenied(vendor(), 1L, 9L, "actor");
        assertReceiveDenied(vendor(), 1L, 2L, "different-actor");
    }

    @Test
    void listRejectsCustomerActorsAndForgedTenantOrBranchBeforeRepositoryRead() {
        assertListDenied(
            new AuthorizationContext.Context(
                "customer", null, null, null, Set.of("CUSTOMER", "INVENTORY_VIEW", "INVENTORY_RECEIVE"), false, true, false),
            1L, 2L);
        assertListDenied(vendor(), 9L, 2L);
        assertListDenied(vendor(), 1L, 9L);
        assertListDenied(new AuthorizationContext.Context(
            "actor", 1L, 2L, "1:actor", Set.of("POS_VIEW"), false, false, true), 1L, 2L);
    }

    @Test
    void receiveAtWarehouseRejectsMissingInventoryPermissionBeforeAnyCollaboratorAccess() {
        var actor=new AuthorizationContext.Context("actor",1L,2L,"1:actor",
            Set.of("INVENTORY_VIEW"),false,false,true);
        Fixture fixture=fixture(actor);
        assertDenied(()->fixture.service().receiveAtWarehouse(1L,2L,3L,"actor","warehouse-key-01",
            new StockReceivingService.Input(7L,1,"Delivery")));
        verifyNoCollaboratorInteractions(fixture);
    }

    @Test
    void receiveAtWarehouseRejectsCustomerActorsAndForgedTenantBranchOrActorBeforeAnyCollaboratorAccess() {
        assertWarehouseReceiveDenied(
            new AuthorizationContext.Context(
                "customer", null, null, null, Set.of("CUSTOMER", "INVENTORY_RECEIVE"), false, true, false),
            1L, 2L, "customer");
        assertWarehouseReceiveDenied(vendor(), 9L, 2L, "actor");
        assertWarehouseReceiveDenied(vendor(), 1L, 9L, "actor");
        assertWarehouseReceiveDenied(vendor(), 1L, 2L, "different-actor");
    }

    private static AuthorizationContext.Context vendor() {
        return new AuthorizationContext.Context(
            "actor", 1L, 2L, "1:actor",
            Set.of("INVENTORY_RECEIVE", "INVENTORY_VIEW"),
            false, false, true);
    }

    private static void assertReceiveDenied(
            AuthorizationContext.Context actor, long tenant, long branch, String requestedActor) {
        Fixture fixture = fixture(actor);

        assertDenied(() -> fixture.service().receive(
            tenant, branch, requestedActor, "receipt-key-01",
            new StockReceivingService.Input(7L, 1, "Delivery")));

        verifyNoCollaboratorInteractions(fixture);
    }

    private static void assertWarehouseReceiveDenied(
            AuthorizationContext.Context actor, long tenant, long branch, String requestedActor) {
        Fixture fixture = fixture(actor);
        assertDenied(() -> fixture.service().receiveAtWarehouse(
            tenant, branch, 3L, requestedActor, "warehouse-key-01",
            new StockReceivingService.Input(7L, 1, "Delivery")));
        verifyNoCollaboratorInteractions(fixture);
    }

    private static void assertListDenied(
            AuthorizationContext.Context actor, long tenant, long branch) {
        Fixture fixture = fixture(actor);

        assertDenied(() -> fixture.service().list(tenant, branch, 0, 20, null));

        verifyNoCollaboratorInteractions(fixture);
    }

    private static void assertDenied(org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        assertThatThrownBy(operation)
            .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                assertThat(error.getStatusCode().value()).isEqualTo(403));
    }

    private static Fixture fixture(AuthorizationContext.Context actor) {
        StockReceiptRepository receipts = mock(StockReceiptRepository.class);
        InventoryService stock = mock(InventoryService.class);
        ProductSerialTrackingPolicy trackingPolicy = mock(ProductSerialTrackingPolicy.class);
        InventoryReceiptSerialAssetRepository serialAssets = mock(InventoryReceiptSerialAssetRepository.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        WarehouseInventoryService warehouseInventory = mock(WarehouseInventoryService.class);
        AuthorizationContext authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(actor);

        StockReceivingService service = new StockReceivingService(
            receipts, stock, Clock.systemUTC(), trackingPolicy, serialAssets, jdbc, warehouseInventory);
        ReflectionTestUtils.setField(service, "authorization", authorization);

        return new Fixture(receipts, stock, warehouseInventory, trackingPolicy, serialAssets, jdbc, service);
    }

    private static void verifyNoCollaboratorInteractions(Fixture fixture) {
        verifyNoInteractions(
            fixture.receipts(), fixture.stock(), fixture.warehouseInventory(),
            fixture.trackingPolicy(), fixture.serialAssets(), fixture.jdbc());
    }
}
