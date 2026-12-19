package com.saumya.pos;

import com.saumya.pos.identity.CustomerAccess;
import com.saumya.pos.inventory.InventoryService;
import com.saumya.pos.inventory.internal.*;
import com.saumya.pos.security.AuthorizationContext;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class InventoryServiceAuthorizationBoundaryTest {

    @Test
    void vendorWithoutInventoryOrPosGrantsIsDeniedBeforeEveryProtectedDataPlaneAccess() {
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "inventory-viewer", 92001L, 92002L, "inventory-viewer-membership",
            Set.of("PRODUCT_VIEW"), false, false, true));

        var balances = mock(InventoryRepository.class);
        var reservations = mock(ReservationRepository.class);
        var dispositions = mock(ReturnDispositionRepository.class);
        var issues = mock(InventoryIssueRepository.class);
        var events = mock(ApplicationEventPublisher.class);
        var customers = mock(CustomerAccess.class);
        var orders = mock(InventoryOrderRepository.class);
        var approvedReturns = mock(InventoryApprovedReturnRepository.class);

        var service = new InventoryService(
            balances, reservations, dispositions, issues, events,
            authorization, customers, orders, approvedReturns);

        denied(() -> service.available(92001L, 92003L));
        denied(() -> service.atBranch(92001L, 92002L, 92003L));
        denied(() -> service.atBranchForPos(92001L, 92002L, 92003L));
        denied(() -> service.requirePosStockScope(92001L, 92002L));
        denied(() -> service.issue(92001L, 92002L, 92003L, 1));
        denied(() -> service.receive(92001L, 92002L, 92003L, 1));
        denied(() -> service.reserve(92001L, 92002L, 92003L, 1,
            "foreign-order", Instant.parse("2026-12-07T00:00:00Z")));
        denied(() -> service.release(92001L, "foreign-order"));
        denied(() -> service.consume(92001L, "foreign-order"));
        denied(() -> service.inspectReturn(92001L, 92002L, "foreign-return",
            92003L, 1, "RESTOCK", "SELLABLE", "inventory-viewer", Instant.now()));

        verifyNoInteractions(
            balances, reservations, dispositions, issues, events,
            customers, orders, approvedReturns);
    }

    @Test
    void posStockLocationRejectsCustomerAndForgedTenantOrBranchBeforeLocationRepositoryAccess() {
        var authorization = mock(AuthorizationContext.class);
        var balances = mock(InventoryRepository.class);
        var service = new InventoryService(
            balances, null, null, null, null,
            authorization, null, null, null);

        var vendor = new AuthorizationContext.Context(
            "inventory-viewer", 92001L, 92002L, "inventory-viewer-membership",
            Set.of("PRODUCT_VIEW"), false, false, true);
        var customer = new AuthorizationContext.Context(
            "customer", null, null, null, Set.of("CUSTOMER"), false, true, false);
        when(authorization.current()).thenReturn(vendor, vendor, customer);

        // The tenant and branch comparisons must reject before the designated
        // POS_DEFAULT location is resolved from the inventory repository.
        denied(() -> service.requirePosStockLocation(92003L, 92002L));
        denied(() -> service.requirePosStockLocation(92001L, 92003L));
        denied(() -> service.requirePosStockLocation(92001L, 92002L));

        verifyNoInteractions(balances);
    }

    @Test
    void customerActorWithForgedInventoryAndPosGrantsIsDeniedBeforeAnyProtectedDataPlaneAccess() {
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "customer", null, null, null,
            Set.of("CUSTOMER", "INVENTORY_VIEW", "POS_VIEW", "INVENTORY_ADJUST",
                "INVENTORY_RECEIVE", "POS_RETURN_INSPECT"), false, true, false));

        var balances = mock(InventoryRepository.class);
        var reservations = mock(ReservationRepository.class);
        var dispositions = mock(ReturnDispositionRepository.class);
        var issues = mock(InventoryIssueRepository.class);
        var events = mock(ApplicationEventPublisher.class);
        var customers = mock(CustomerAccess.class);
        var orders = mock(InventoryOrderRepository.class);
        var approvedReturns = mock(InventoryApprovedReturnRepository.class);
        var service = new InventoryService(
            balances, reservations, dispositions, issues, events,
            authorization, customers, orders, approvedReturns);

        // Forged permission strings never turn a customer into a vendor member.
        // Customer-owned reserve/release/consume paths remain governed by their order-owner checks.
        denied(() -> service.available(92001L, 92003L));
        denied(() -> service.atBranch(92001L, 92002L, 92003L));
        denied(() -> service.atBranchForPos(92001L, 92002L, 92003L));
        denied(() -> service.requirePosStockLocation(92001L, 92002L));
        denied(() -> service.requirePosStockScope(92001L, 92002L));
        denied(() -> service.issue(92001L, 92002L, 92003L, 1));
        denied(() -> service.receive(92001L, 92002L, 92003L, 1));
        denied(() -> service.inspectReturn(92001L, 92002L, "foreign-return",
            92003L, 1, "RESTOCK", "SELLABLE", "customer", Instant.now()));

        verifyNoInteractions(
            balances, reservations, dispositions, issues, events,
            customers, orders, approvedReturns);
    }

    @Test
    void customerReserveReleaseAndConsumeRejectForeignOrderOwnerBeforeStockAccess() {
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "buyer", null, null, null, Set.of("CUSTOMER"), false, true, false));

        var balances = mock(InventoryRepository.class);
        var reservations = mock(ReservationRepository.class);
        var dispositions = mock(ReturnDispositionRepository.class);
        var issues = mock(InventoryIssueRepository.class);
        var events = mock(ApplicationEventPublisher.class);
        var customers = mock(CustomerAccess.class);
        var orders = mock(InventoryOrderRepository.class);
        var approvedReturns = mock(InventoryApprovedReturnRepository.class);
        when(customers.resolve("buyer")).thenReturn(101L);

        var foreignOrder = mock(InventoryOrder.class);
        when(foreignOrder.tenantId()).thenReturn(92001L);
        when(foreignOrder.branchId()).thenReturn(92002L);
        when(foreignOrder.stockBranchId()).thenReturn(92002L);
        when(foreignOrder.cashier()).thenReturn("another-cashier");
        when(foreignOrder.sessionId()).thenReturn("foreign-customer-session");
        when(foreignOrder.customerId()).thenReturn(202L);
        when(foreignOrder.channel()).thenReturn("ONLINE");
        when(foreignOrder.status()).thenReturn("DRAFT");
        when(orders.findByTenantIdAndId(92001L, "foreign-online-order"))
            .thenReturn(java.util.Optional.of(foreignOrder));

        var service = new InventoryService(
            balances, reservations, dispositions, issues, events,
            authorization, customers, orders, approvedReturns);

        assertThatThrownBy(() -> service.reserve(92001L, 92002L, 92003L, 1,
                "foreign-online-order", Instant.parse("2026-12-09T00:00:00Z")))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(404));
        assertThatThrownBy(() -> service.release(92001L, "foreign-online-order"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(404));
        assertThatThrownBy(() -> service.consume(92001L, "foreign-online-order"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(404));

        verify(customers, times(3)).resolve("buyer");
        verify(orders, times(3)).findByTenantIdAndId(92001L, "foreign-online-order");
        verifyNoInteractions(
            balances, reservations, dispositions, issues, events, approvedReturns);
    }

    private static void denied(org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        assertThatThrownBy(operation)
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> org.assertj.core.api.Assertions.assertThat(error.getStatusCode().value()).isEqualTo(403));
    }
    @Test
    void tenantAndBranchInventoryReadsRequireInventoryViewBeforeAnyStockRead() {
        var authorization = vendorWithPermissions("INVENTORY_ADJUST", "INVENTORY_RECEIVE",
            "POS_VIEW", "POS_RETURN_INSPECT");
        var balances = mock(InventoryRepository.class);
        var service = new InventoryService(balances, null, null, null, null,
            authorization, null, null, null);

        denied(() -> service.available(92001L, 92003L));
        denied(() -> service.atBranch(92001L, 92002L, 92003L));

        verifyNoInteractions(balances);
    }

    @Test
    void posStockQueriesRequirePosViewBeforeAssignmentOrSessionLookup() {
        var authorization = vendorWithPermissions("INVENTORY_VIEW", "INVENTORY_ADJUST",
            "INVENTORY_RECEIVE", "POS_RETURN_INSPECT");
        var balances = mock(InventoryRepository.class);
        var service = new InventoryService(balances, null, null, null, null,
            authorization, null, null, null);

        denied(() -> service.atBranchForPos(92001L, 92002L, 92003L));
        denied(() -> service.requirePosStockScope(92001L, 92002L));

        verifyNoInteractions(balances);
    }

    @Test
    void stockAdjustmentAndReceiptRequireTheirSpecificGrantsBeforeMutation() {
        var balances = mock(InventoryRepository.class);
        var events = mock(ApplicationEventPublisher.class);
        var issues = mock(InventoryIssueRepository.class);

        var adjustmentService = new InventoryService(balances, null, null, issues, events,
            vendorWithPermissions("INVENTORY_VIEW", "INVENTORY_RECEIVE", "POS_VIEW"),
            null, null, null);
        denied(() -> adjustmentService.issue(92001L, 92002L, 92003L, 1));

        var receivingService = new InventoryService(balances, null, null, issues, events,
            vendorWithPermissions("INVENTORY_VIEW", "INVENTORY_ADJUST", "POS_VIEW"),
            null, null, null);
        denied(() -> receivingService.receive(92001L, 92002L, 92003L, 1));

        verifyNoInteractions(balances, issues, events);
    }

    @Test
    void returnInspectionRequiresItsSpecificGrantBeforeReturnOrStockAccess() {
        var balances = mock(InventoryRepository.class);
        var dispositions = mock(ReturnDispositionRepository.class);
        var approvedReturns = mock(InventoryApprovedReturnRepository.class);
        var events = mock(ApplicationEventPublisher.class);
        var service = new InventoryService(balances, null, dispositions, null, events,
            vendorWithPermissions("INVENTORY_VIEW", "INVENTORY_ADJUST", "INVENTORY_RECEIVE", "POS_VIEW"),
            null, null, approvedReturns);

        denied(() -> service.inspectReturn(92001L, 92002L, "return-92004",
            92003L, 1, "RESTOCK", "SELLABLE", "inventory-viewer",
            Instant.parse("2026-12-08T00:00:00Z")));

        verifyNoInteractions(balances, dispositions, approvedReturns, events);
    }

    @Test
    void reservationLifecycleRequiresItsOperationPermissionBeforeOrderLookup() {
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
        var balances = mock(InventoryRepository.class);
        var reservations = mock(ReservationRepository.class);
        var dispositions = mock(ReturnDispositionRepository.class);
        var issues = mock(InventoryIssueRepository.class);
        var events = mock(ApplicationEventPublisher.class);
        var customers = mock(CustomerAccess.class);
        var orders = mock(InventoryOrderRepository.class);
        var approvedReturns = mock(InventoryApprovedReturnRepository.class);
        var service = new InventoryService(balances, reservations, dispositions, issues, events,
            vendorWithPermissions("INVENTORY_VIEW"), customers, orders, approvedReturns);

        denied(() -> service.reserve(92001L, 92002L, 92003L, 1,
            "order-92005", Instant.parse("2026-12-09T00:00:00Z")));
        denied(() -> service.release(92001L, "order-92005"));
        denied(() -> service.consume(92001L, "order-92005"));

        verifyNoInteractions(balances, reservations, dispositions, issues, events,
            customers, orders, approvedReturns);
    }

    @Test
    void posCatalogueStockScopeAllowsMultipleAssignedOpenRegisterSessions() {
        var balances = mock(InventoryRepository.class);
        var authorization = vendorWithPermissions("POS_VIEW");
        when(balances.activePosStockLocations(92001L, 92002L)).thenReturn(java.util.List.of(92002L));
        when(balances.activeBranchRegisterAssignmentCount(92001L, 92002L, "inventory-viewer"))
            .thenReturn(2L);
        when(balances.assignedOpenSessions(92001L, 92002L, "inventory-viewer"))
            .thenReturn(java.util.List.of("session-one", "session-two"));
        when(balances.activeAvailableAtBranch(92001L, 92002L, 92003L)).thenReturn(7L);

        var service = new InventoryService(balances, null, null, null, null,
            authorization, null, null, null);

        service.requirePosStockScope(92001L, 92002L);
        assertThat(service.atBranchForPos(92001L, 92002L, 92003L)).isEqualTo(7L);

        verify(balances, times(3)).activePosStockLocations(92001L, 92002L);
        verify(balances, times(2)).activeBranchRegisterAssignmentCount(92001L, 92002L, "inventory-viewer");
        verify(balances, times(2)).assignedOpenSessions(92001L, 92002L, "inventory-viewer");
    }

    @Test
    void posCatalogueStockScopeStillRejectsWhenNoAssignedOpenSessionExists() {
        var balances = mock(InventoryRepository.class);
        var authorization = vendorWithPermissions("POS_VIEW");
        when(balances.activePosStockLocations(92001L, 92002L)).thenReturn(java.util.List.of(92002L));
        when(balances.activeBranchRegisterAssignmentCount(92001L, 92002L, "inventory-viewer"))
            .thenReturn(1L);
        when(balances.assignedOpenSessions(92001L, 92002L, "inventory-viewer"))
            .thenReturn(java.util.List.of());

        var service = new InventoryService(balances, null, null, null, null,
            authorization, null, null, null);

        denied(() -> service.requirePosStockScope(92001L, 92002L));
        denied(() -> service.atBranchForPos(92001L, 92002L, 92003L));
        verify(balances, never()).activeAvailableAtBranch(92001L, 92002L, 92003L);
    }


    @Test
    void releaseAndConsumeAcceptEachDeclaredOperationGrantBeforeOrderLookup() {
        // These alternatives permit only the pre-query lifecycle operation. They
        // do not replace the later persisted order-owner, cashier/register or
        // OPEN-session checks performed once the tenant-qualified order is found.
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
        for (String permission : List.of(
                "POS_SALE_CANCEL", "POS_TENDER_MANUAL_VERIFY", "POS_TENDER_EXTERNAL_RECORD")) {
            var balances = mock(InventoryRepository.class);
            var reservations = mock(ReservationRepository.class);
            var dispositions = mock(ReturnDispositionRepository.class);
            var issues = mock(InventoryIssueRepository.class);
            var events = mock(ApplicationEventPublisher.class);
            var customers = mock(CustomerAccess.class);
            var orders = mock(InventoryOrderRepository.class);
            var approvedReturns = mock(InventoryApprovedReturnRepository.class);
            when(orders.findByTenantIdAndId(92001L, "permission-probe"))
                .thenReturn(java.util.Optional.empty());
            var service = new InventoryService(balances, reservations, dispositions, issues, events,
                vendorWithPermissions(permission), customers, orders, approvedReturns);

            assertThatThrownBy(() -> service.release(92001L, "permission-probe"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                    error -> assertThat(error.getStatusCode().value()).isEqualTo(404));
            verify(orders).findByTenantIdAndId(92001L, "permission-probe");
            verifyNoInteractions(balances, reservations, dispositions, issues, events,
                customers, approvedReturns);
        }

        for (String permission : List.of(
                "POS_SALE_CREATE", "POS_TENDER_MANUAL_VERIFY", "POS_TENDER_EXTERNAL_CONFIRM")) {
            var balances = mock(InventoryRepository.class);
            var reservations = mock(ReservationRepository.class);
            var dispositions = mock(ReturnDispositionRepository.class);
            var issues = mock(InventoryIssueRepository.class);
            var events = mock(ApplicationEventPublisher.class);
            var customers = mock(CustomerAccess.class);
            var orders = mock(InventoryOrderRepository.class);
            var approvedReturns = mock(InventoryApprovedReturnRepository.class);
            when(orders.findByTenantIdAndId(92001L, "permission-probe"))
                .thenReturn(java.util.Optional.empty());
            var service = new InventoryService(balances, reservations, dispositions, issues, events,
                vendorWithPermissions(permission), customers, orders, approvedReturns);

            assertThatThrownBy(() -> service.consume(92001L, "permission-probe"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                    error -> assertThat(error.getStatusCode().value()).isEqualTo(404));
            verify(orders).findByTenantIdAndId(92001L, "permission-probe");
            verifyNoInteractions(balances, reservations, dispositions, issues, events,
                customers, approvedReturns);
        }
    }

    private static AuthorizationContext vendorWithPermissions(String... permissions) {
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "inventory-viewer", 92001L, 92002L, "inventory-viewer-membership",
            Set.of(permissions), false, false, true));
        return authorization;
    }

}
