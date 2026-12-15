package com.saumya.pos;

import com.saumya.pos.checkout.OnlineReceiptService;
import com.saumya.pos.checkout.internal.DraftLineRepository;
import com.saumya.pos.checkout.internal.DraftRepository;
import com.saumya.pos.checkout.internal.InvoiceSnapshotRepository;
import com.saumya.pos.identity.CustomerAccess;
import com.saumya.pos.retail.PosService;
import com.saumya.pos.security.AuthorizationContext;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OnlineReceiptServiceAuthorizationBoundaryTest {

    @Test
    void readAndCopyRejectVendorActorBeforeCustomerOrderOrReceiptDataAccess() {
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "vendor-a", 91001L, 91002L, "vendor-a-membership",
            Set.of("POS_VIEW"), false, false, true));

        var customers = mock(CustomerAccess.class);
        var orders = mock(DraftRepository.class);
        var lines = mock(DraftLineRepository.class);
        var invoices = mock(InvoiceSnapshotRepository.class);
        var retail = new PosService(null, null, authorization, customers);
        var receipts = new OnlineReceiptService(orders, lines, invoices, customers, retail);

        assertForbidden(() -> receipts.read("vendor-a", "paid-online-order"));
        assertForbidden(() -> receipts.copy("vendor-a", "paid-online-order"));

        verify(authorization, org.mockito.Mockito.times(2)).current();
        verifyNoInteractions(customers, orders, lines, invoices);
    }

    @Test
    void mismatchedCustomerPrincipalCannotReadOrCopyAnotherUsernameBeforeReceiptDataAccess() {
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "verified-buyer", null, null, null, Set.of("CUSTOMER"), false, true, false));

        var customers = mock(CustomerAccess.class);
        var orders = mock(DraftRepository.class);
        var lines = mock(DraftLineRepository.class);
        var invoices = mock(InvoiceSnapshotRepository.class);
        var retail = new PosService(null, null, authorization, customers);
        var receipts = new OnlineReceiptService(orders, lines, invoices, customers, retail);

        assertForbidden(() -> receipts.read("attacker", "paid-online-order"));
        assertForbidden(() -> receipts.copy("attacker", "paid-online-order"));

        verify(authorization, org.mockito.Mockito.times(2)).current();
        verifyNoInteractions(customers, orders, lines, invoices);
    }

    private static void assertForbidden(
            org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        assertThatThrownBy(operation)
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> org.assertj.core.api.Assertions.assertThat(error.getStatusCode().value()).isEqualTo(403));
    }
}
