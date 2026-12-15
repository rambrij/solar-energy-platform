package com.saumya.pos;

import com.saumya.pos.checkout.OnlineReceiptService;
import com.saumya.pos.checkout.internal.DraftLineRepository;
import com.saumya.pos.checkout.internal.DraftRepository;
import com.saumya.pos.checkout.internal.InvoiceSnapshotRepository;
import com.saumya.pos.documents.CustomerReceiptDocumentService;
import com.saumya.pos.documents.ReceiptPdfRenderer;
import com.saumya.pos.identity.CustomerAccess;
import com.saumya.pos.retail.PosService;
import com.saumya.pos.security.AuthorizationContext;
import java.time.Clock;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class CustomerReceiptDocumentServiceAuthorizationBoundaryTest {

    @Test
    void vendorActorCannotGenerateAnotherCustomersReceiptBeforeLookupOrRendering() {
        assertRejectedBeforeReceiptAccess(
            new AuthorizationContext.Context(
                "vendor-a", 91001L, 91002L, "vendor-a-membership",
                Set.of("CUSTOMER_RECEIPT_COPY"), false, false, true),
            "vendor-a", "order-owned-by-customer");
    }

    @Test
    void customerCannotGenerateReceiptForAnotherAuthenticatedUsername() {
        assertRejectedBeforeReceiptAccess(
            new AuthorizationContext.Context(
                "customer-a", null, null, null,
                Set.of("CUSTOMER"), false, true, false),
            "customer-b", "order-owned-by-customer-a");
    }

    private static void assertRejectedBeforeReceiptAccess(
            AuthorizationContext.Context actor, String requestedUsername, String orderId) {
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(actor);

        var orders = mock(DraftRepository.class);
        var lines = mock(DraftLineRepository.class);
        var invoices = mock(InvoiceSnapshotRepository.class);
        var customers = mock(CustomerAccess.class);
        var renderer = mock(ReceiptPdfRenderer.class);

        var retail = new PosService(null, null, authorization, customers);
        var receipts = new OnlineReceiptService(orders, lines, invoices, customers, retail);
        var documents = new CustomerReceiptDocumentService(receipts, renderer, Clock.systemUTC());

        assertThatThrownBy(() -> documents.generate(requestedUsername, orderId))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> org.assertj.core.api.Assertions.assertThat(error.getStatusCode().value()).isEqualTo(403));

        verifyNoInteractions(orders, lines, invoices, customers, renderer);
    }
}
