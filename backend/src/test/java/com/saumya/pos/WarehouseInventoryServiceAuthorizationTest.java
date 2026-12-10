package com.saumya.pos;

import com.saumya.pos.inventory.WarehouseInventoryService;
import com.saumya.pos.security.AuthorizationContext;
import java.time.Clock;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class WarehouseInventoryServiceAuthorizationTest {
    @Test
    void transferMutationWithoutTransferGrantIsDeniedBeforeAnyPersistenceOrStockChange() {
        JdbcTemplate jdbc=mock(JdbcTemplate.class);
        AuthorizationContext authorization=mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "alice",1L,10L,"1:alice",Set.of("INVENTORY_VIEW"),false,false,true));
        WarehouseInventoryService service=new WarehouseInventoryService(jdbc,authorization,
            Clock.systemUTC(),mock(org.springframework.context.ApplicationEventPublisher.class));

        assertThatThrownBy(()->service.createWarehouse("MAIN","Main Warehouse","approved setup"))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
            .satisfies(error->assertThat(((org.springframework.web.server.ResponseStatusException)error)
                .getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.createTransfer("command-key-1","BRANCH",null,
            "BRANCH",null,20,7,3,"replenishment"))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
            .satisfies(error->assertThat(((org.springframework.web.server.ResponseStatusException)error)
                .getStatusCode().value()).isEqualTo(403));
        verifyNoInteractions(jdbc);
    }

    @Test
    void warehouseReadsRequireInventoryViewBeforeTenantWarehouseQueries() {
        JdbcTemplate jdbc=mock(JdbcTemplate.class);
        AuthorizationContext authorization=mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "alice",1L,10L,"1:alice",Set.of("INVENTORY_TRANSFER"),false,false,true));
        WarehouseInventoryService service=new WarehouseInventoryService(jdbc,authorization,
            Clock.systemUTC(),mock(org.springframework.context.ApplicationEventPublisher.class));

        assertThatThrownBy(service::warehouses)
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThatThrownBy(()->service.warehouseStock(7))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        verifyNoInteractions(jdbc);
    }

    @Test
    void everyWarehouseReadEntryPointDeniesBeforeAnyJdbcOrEventAccess() {
        JdbcTemplate jdbc=mock(JdbcTemplate.class);
        AuthorizationContext authorization=mock(AuthorizationContext.class);
        org.springframework.context.ApplicationEventPublisher events =
            mock(org.springframework.context.ApplicationEventPublisher.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "alice",1L,10L,"1:alice",Set.of("INVENTORY_TRANSFER"),false,false,true));
        WarehouseInventoryService service=new WarehouseInventoryService(jdbc,authorization,Clock.systemUTC(),events);

        assertForbidden(service::warehouses);
        assertForbidden(()->service.warehouseStock(7));
        assertForbidden(service::transfers);
        assertForbidden(()->service.transfer("transfer-1"));

        verifyNoInteractions(jdbc,events);
    }

    @Test
    void everyWarehouseMutationOverloadDeniesBeforeAnyJdbcOrEventAccess() {
        JdbcTemplate jdbc=mock(JdbcTemplate.class);
        AuthorizationContext authorization=mock(AuthorizationContext.class);
        org.springframework.context.ApplicationEventPublisher events =
            mock(org.springframework.context.ApplicationEventPublisher.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "alice",1L,10L,"1:alice",Set.of("INVENTORY_VIEW"),false,false,true));
        WarehouseInventoryService service=new WarehouseInventoryService(jdbc,authorization,Clock.systemUTC(),events);

        assertForbidden(()->service.createWarehouse("MAIN","Main Warehouse","reason"));
        assertForbidden(()->service.updateWarehouse(7,0,"Main Warehouse",true,"reason"));
        assertForbidden(()->service.createTransfer("command-key-01","BRANCH",null,
            "BRANCH",null,20,7,3,"reason"));
        assertForbidden(()->service.createTransfer("command-key-02","BRANCH",null,
            "BRANCH",null,20,7,3,"reason",java.util.List.of("SERIAL-1")));
        assertForbidden(()->service.approve("transfer-1",0,"reason"));
        assertForbidden(()->service.cancel("transfer-1",0,"reason"));
        assertForbidden(()->service.dispatch("transfer-1",0,"reason"));
        assertForbidden(()->service.receive("transfer-1",0,1,true,"receipt-key-01","reason"));
        assertForbidden(()->service.receive("transfer-1",0,1,true,"receipt-key-02","reason",
            java.util.List.of("SERIAL-1")));

        verifyNoInteractions(jdbc,events);
    }

    @Test
    void customerActorWithForgedInventoryPermissionsIsDeniedBeforeAnyWarehouseReadOrMutation() {
        JdbcTemplate jdbc=mock(JdbcTemplate.class);
        AuthorizationContext authorization=mock(AuthorizationContext.class);
        org.springframework.context.ApplicationEventPublisher events =
            mock(org.springframework.context.ApplicationEventPublisher.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "customer",null,null,null,
            Set.of("CUSTOMER","INVENTORY_VIEW","INVENTORY_TRANSFER"),false,true,false));
        WarehouseInventoryService service=new WarehouseInventoryService(
            jdbc,authorization,Clock.systemUTC(),events);

        assertForbidden(service::warehouses);
        assertForbidden(()->service.warehouseStock(7));
        assertForbidden(service::transfers);
        assertForbidden(()->service.transfer("transfer-1"));
        assertForbidden(()->service.createWarehouse("MAIN","Main Warehouse","reason"));
        assertForbidden(()->service.updateWarehouse(7,0,"Main Warehouse",true,"reason"));
        assertForbidden(()->service.createTransfer("command-key-03","BRANCH",null,
            "BRANCH",null,20,7,3,"reason"));
        assertForbidden(()->service.createTransfer("command-key-04","BRANCH",null,
            "BRANCH",null,20,7,3,"reason",java.util.List.of("SERIAL-1")));
        assertForbidden(()->service.approve("transfer-1",0,"reason"));
        assertForbidden(()->service.cancel("transfer-1",0,"reason"));
        assertForbidden(()->service.dispatch("transfer-1",0,"reason"));
        assertForbidden(()->service.receive("transfer-1",0,1,true,"receipt-key-03","reason"));
        assertForbidden(()->service.receive("transfer-1",0,1,true,"receipt-key-04","reason",
            java.util.List.of("SERIAL-1")));

        verifyNoInteractions(jdbc,events);
    }

    @Test
    void warehouseStockLookupCannotResolveSameTenantWarehouseFromAnotherBranch() {
        JdbcTemplate jdbc=mock(JdbcTemplate.class);
        AuthorizationContext authorization=mock(AuthorizationContext.class);
        org.springframework.context.ApplicationEventPublisher events =
            mock(org.springframework.context.ApplicationEventPublisher.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "alice",1L,10L,"1:alice",Set.of("INVENTORY_VIEW"),false,false,true));
        doReturn(java.util.List.of()).when(jdbc).query(
            contains("FROM warehouses WHERE tenant_id=? AND branch_id=? AND id=?"),
            any(org.springframework.jdbc.core.RowMapper.class),eq(1L),eq(10L),eq(77L));
        WarehouseInventoryService service=new WarehouseInventoryService(jdbc,authorization,Clock.systemUTC(),events);

        assertThatThrownBy(()->service.warehouseStock(77))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
            .satisfies(error->assertThat(((org.springframework.web.server.ResponseStatusException)error)
                .getStatusCode().value()).isEqualTo(404));

        verify(jdbc).query(contains("FROM warehouses WHERE tenant_id=? AND branch_id=? AND id=?"),
            any(org.springframework.jdbc.core.RowMapper.class),eq(1L),eq(10L),eq(77L));
        verifyNoMoreInteractions(jdbc);
        verifyNoInteractions(events);
    }

    private static void assertForbidden(org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        assertThatThrownBy(operation)
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
            .satisfies(error->assertThat(((org.springframework.web.server.ResponseStatusException)error)
                .getStatusCode().value()).isEqualTo(403));
    }

    @Test
    void inventoryTransferIsNotImpliedByInventoryViewOrReceipt() {
        JdbcTemplate jdbc=mock(JdbcTemplate.class);
        AuthorizationContext authorization=mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "alice",1L,10L,"1:alice",Set.of("INVENTORY_VIEW","INVENTORY_RECEIVE"),false,false,true));
        WarehouseInventoryService service=new WarehouseInventoryService(jdbc,authorization,
            Clock.systemUTC(),mock(org.springframework.context.ApplicationEventPublisher.class));

        assertThatThrownBy(()->service.createWarehouse("MAIN","Main Warehouse","approved setup"))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        verifyNoInteractions(jdbc);
    }
}
