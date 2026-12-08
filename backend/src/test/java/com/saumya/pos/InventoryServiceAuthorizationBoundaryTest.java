package com.saumya.pos;

import com.saumya.pos.identity.CustomerAccess;
import com.saumya.pos.inventory.InventoryService;
import com.saumya.pos.inventory.internal.*;
import com.saumya.pos.security.AuthorizationContext;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.web.server.ResponseStatusException;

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

    private static void denied(org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        assertThatThrownBy(operation)
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> org.assertj.core.api.Assertions.assertThat(error.getStatusCode().value()).isEqualTo(403));
    }
}
