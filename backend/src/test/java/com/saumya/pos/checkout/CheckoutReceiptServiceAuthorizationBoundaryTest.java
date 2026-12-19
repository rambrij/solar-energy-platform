package com.saumya.pos.checkout;

import com.saumya.pos.checkout.internal.DraftLineRepository;
import com.saumya.pos.checkout.internal.DraftRepository;
import com.saumya.pos.checkout.internal.InvoiceSnapshotRepository;
import com.saumya.pos.checkout.internal.PaymentAttemptRepository;
import com.saumya.pos.retail.PosService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class CheckoutReceiptServiceAuthorizationBoundaryTest {

    private static final String ACTOR = "cashier@vendor.test";
    private static final PosService.Scope SCOPE = new PosService.Scope(7L, 11L, ACTOR);

    private record Fixture(
        CheckoutReceiptService service,
        DraftRepository orders,
        DraftLineRepository lines,
        InvoiceSnapshotRepository invoices,
        PaymentAttemptRepository tenders,
        BuyerDetailsService buyers,
        PosService retail
    ) {}

    @Test
    void receiptRejectsMissingPermissionBeforeAnyReceiptRead() {
        var fixture = fixture();
        doThrow(forbidden()).when(fixture.retail()).authorize(eq(SCOPE), eq(ACTOR), any(String[].class));

        assertForbidden(() -> fixture.service().receipt(SCOPE, "receipt-001"));

        verifyNoReceiptCollaboratorInteractions(fixture);
    }

    @Test
    void receiptRejectsMissingRegisterAssignmentBeforeAnyReceiptRead() {
        var fixture = fixture();
        doThrow(forbidden()).when(fixture.retail())
            .requireAssignedRegisterScope(SCOPE, "POS_RECEIPT_VIEW");

        assertForbidden(() -> fixture.service().receipt(SCOPE, "receipt-001"));

        verifyNoReceiptCollaboratorInteractions(fixture);
    }

    @Test
    void reprintRejectsMissingPermissionBeforeReceiptReadOrAuditWrite() {
        var fixture = fixture();
        doThrow(forbidden()).when(fixture.retail()).authorize(
            eq(SCOPE), eq(ACTOR), any(String[].class));

        assertForbidden(() -> fixture.service().reprint(SCOPE, "receipt-001", "Requested copy"));

        verifyNoReceiptCollaboratorInteractions(fixture);
        verify(fixture.retail(), never()).draftAudit(any(), any(), any(), any());
    }

    @Test
    void reprintRejectsMissingRegisterAssignmentBeforeReceiptReadOrAuditWrite() {
        var fixture = fixture();
        doThrow(forbidden()).when(fixture.retail())
            .requireAssignedRegisterScope(SCOPE, "POS_RECEIPT_REPRINT");

        assertForbidden(() -> fixture.service().reprint(SCOPE, "receipt-001", "Requested copy"));

        verifyNoReceiptCollaboratorInteractions(fixture);
        verify(fixture.retail(), never()).draftAudit(any(), any(), any(), any());
    }


    @Test
    void reprintRequiresEachReceiptGrantIndependentlyBeforeAnyReceiptReadOrAuditWrite() {
        for (String missingPermission : java.util.List.of(
                "POS_RECEIPT_VIEW", "POS_RECEIPT_REPRINT")) {
            var fixture = fixture();
            var effectiveGrants = new java.util.HashSet<>(java.util.List.of(
                "POS_RECEIPT_VIEW", "POS_RECEIPT_REPRINT"));
            effectiveGrants.remove(missingPermission);
            doAnswer(invocation -> {
                Object[] arguments = invocation.getArguments();
                for (int argumentIndex = 2; argumentIndex < arguments.length; argumentIndex++) {
                    Object argument = arguments[argumentIndex];
                    if (argument instanceof String requestedPermission
                            && !effectiveGrants.contains(requestedPermission)) {
                        throw forbidden();
                    }
                    if (argument instanceof String[] requestedPermissions) {
                        for (String requestedPermission : requestedPermissions) {
                            if (!effectiveGrants.contains(requestedPermission)) {
                                throw forbidden();
                            }
                        }
                    }
                }
                return null;
            }).when(fixture.retail()).authorize(
                eq(SCOPE), eq(ACTOR), any(String[].class));

            assertForbidden(() -> fixture.service().reprint(SCOPE, "receipt-001", "Requested copy"));

            verify(fixture.retail()).authorize(
                SCOPE, ACTOR, "POS_RECEIPT_VIEW", "POS_RECEIPT_REPRINT");
            verifyNoReceiptCollaboratorInteractions(fixture);
            verify(fixture.retail(), never()).requireAssignedRegisterScope(any(), any());
            verify(fixture.retail(), never()).draftAudit(any(), any(), any(), any());
        }
    }

    private static Fixture fixture() {
        var orders = mock(DraftRepository.class);
        var lines = mock(DraftLineRepository.class);
        var invoices = mock(InvoiceSnapshotRepository.class);
        var tenders = mock(PaymentAttemptRepository.class);
        var buyers = mock(BuyerDetailsService.class);
        var retail = mock(PosService.class);
        when(retail.scope()).thenReturn(SCOPE);
        var service = new CheckoutReceiptService(orders, lines, invoices, tenders, buyers, retail);
        return new Fixture(service, orders, lines, invoices, tenders, buyers, retail);
    }

    private static void verifyNoReceiptCollaboratorInteractions(Fixture fixture) {
        verifyNoInteractions(fixture.orders(), fixture.lines(), fixture.invoices(), fixture.tenders(), fixture.buyers());
    }

    private static ResponseStatusException forbidden() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, "POS receipt access denied");
    }

    private static void assertForbidden(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(ResponseStatusException.class,
            error -> org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN));
    }
}
