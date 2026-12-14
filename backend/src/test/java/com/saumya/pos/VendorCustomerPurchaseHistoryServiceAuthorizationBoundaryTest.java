package com.saumya.pos;

import com.saumya.pos.checkout.internal.DraftOrder;
import com.saumya.pos.checkout.internal.DraftRepository;
import com.saumya.pos.checkout.internal.InvoiceSnapshot;
import com.saumya.pos.checkout.internal.InvoiceSnapshotRepository;
import com.saumya.pos.checkout.internal.PaymentAttempt;
import com.saumya.pos.checkout.internal.PaymentAttemptRepository;
import com.saumya.pos.checkout.VendorCustomerPurchaseHistoryService;
import com.saumya.pos.customer.VendorCustomerCrmService;
import com.saumya.pos.security.AuthorizationContext;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class VendorCustomerPurchaseHistoryServiceAuthorizationBoundaryTest {
    @Test void customerActorIsRejectedBeforeAnyRepositoryRead() {
        var crm=mock(VendorCustomerCrmService.class);
        var orders=mock(DraftRepository.class);
        var attempts=mock(PaymentAttemptRepository.class);
        var invoices=mock(InvoiceSnapshotRepository.class);
        var auth=mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context("buyer@example.test",null,null,null,
            Set.of("CUSTOMER"),false,true,false));
        when(crm.purchaseHistoryOwner("relationship-1")).thenThrow(
            new ResponseStatusException(HttpStatus.FORBIDDEN, "Customer actor denied"));
        var service=new VendorCustomerPurchaseHistoryService(crm,orders,attempts,invoices);
        assertThatThrownBy(()->service.forRelationship("relationship-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verify(crm).purchaseHistoryOwner("relationship-1");
        verifyNoInteractions(orders,attempts,invoices);
    }

    @Test void vendorNeedsBothRelationshipAndReportingPermissionsBeforeReads() {
        var crm=mock(VendorCustomerCrmService.class);
        var orders=mock(DraftRepository.class);
        var attempts=mock(PaymentAttemptRepository.class);
        var invoices=mock(InvoiceSnapshotRepository.class);
        var auth=mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context("sales@vendor.test",71L,9L,
            "71:sales@vendor.test",Set.of("CUSTOMER_RELATION_VIEW"),false,false,true));
        when(crm.purchaseHistoryOwner("relationship-1")).thenThrow(
            new ResponseStatusException(HttpStatus.FORBIDDEN, "Permission denied"));
        var service=new VendorCustomerPurchaseHistoryService(crm,orders,attempts,invoices);
        assertThatThrownBy(()->service.forRelationship("relationship-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verify(crm).purchaseHistoryOwner("relationship-1");
        verifyNoInteractions(orders,attempts,invoices);
    }

    @Test void missingOrForeignRelationshipStopsBeforeOrderAndPaymentQueries() {
        var crm=mock(VendorCustomerCrmService.class);
        var orders=mock(DraftRepository.class);
        var attempts=mock(PaymentAttemptRepository.class);
        var invoices=mock(InvoiceSnapshotRepository.class);
        var auth=mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context("sales@vendor-a.test",71L,9L,
            "71:sales@vendor-a.test",Set.of("CUSTOMER_RELATION_VIEW","POS_REPORT_VIEW"),false,false,true));
        when(crm.purchaseHistoryOwner("foreign-relationship")).thenThrow(
            new ResponseStatusException(HttpStatus.NOT_FOUND, "Customer relationship unavailable"));
        var service=new VendorCustomerPurchaseHistoryService(crm,orders,attempts,invoices);
        assertThatThrownBy(()->service.forRelationship("foreign-relationship"))
            .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        verify(crm).purchaseHistoryOwner("foreign-relationship");
        verifyNoInteractions(orders,attempts,invoices);
    }

    @Test void historyUsesActiveTenantAndLinkedCustomerAndReturnsPaymentFacts() {
        var crm=mock(VendorCustomerCrmService.class);
        var orders=mock(DraftRepository.class);
        var attempts=mock(PaymentAttemptRepository.class);
        var invoices=mock(InvoiceSnapshotRepository.class);
        var auth=mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context("sales@vendor-a.test",71L,9L,
            "71:sales@vendor-a.test",Set.of("CUSTOMER_RELATION_VIEW","POS_REPORT_VIEW"),false,false,true));
        when(crm.purchaseHistoryOwner("relationship-a")).thenReturn(
            new VendorCustomerCrmService.PurchaseHistoryOwner(71L,91L));
        var order=new DraftOrder("order-a",71,91L,null,null,null,"ONLINE","key","hash",
            new BigDecimal("110.00"),1,"owner",Instant.now(),false);
        order.finish("PAID",Instant.parse("2026-12-06T10:02:00Z"));
        when(orders.findAll(any(org.springframework.data.jpa.domain.Specification.class),
            any(org.springframework.data.domain.Pageable.class))).thenReturn(new PageImpl<>(List.of(order)));
        var payment=new PaymentAttempt(71,"order-a","UPI",new BigDecimal("110.00"),Instant.parse("2026-12-06T10:00:00Z"));
        payment.confirm(Instant.parse("2026-12-06T10:01:00Z"),"MOCK-SUCCESS-attempt");
        when(attempts.findAllForHistoryByTenantAndOrder(71L,"order-a")).thenReturn(List.of(payment));
        when(invoices.findByTenantAndOrder(71L,"order-a")).thenReturn(Optional.of(
            new InvoiceSnapshot(71,"order-a","INV-71-1","Vendor A","Main outlet",new BigDecimal("110.00"))));
        var service=new VendorCustomerPurchaseHistoryService(crm,orders,attempts,invoices);
        var result=service.forRelationship("relationship-a");
        assertThat(result).hasSize(1);
        assertThat(result.getFirst().orderId()).isEqualTo("order-a");
        assertThat(result.getFirst().invoiceNumber()).isEqualTo("INV-71-1");
        assertThat(result.getFirst().payments()).singleElement().satisfies(row->{
            assertThat(row.paymentMode()).isEqualTo("MOCK");
            assertThat(row.state()).isEqualTo("CONFIRMED");
            assertThat(row.providerReference()).isEqualTo("MOCK-SUCCESS-attempt");
        });
        verify(orders).findAll(any(org.springframework.data.jpa.domain.Specification.class),
            org.mockito.ArgumentMatchers.<org.springframework.data.domain.Pageable>argThat(
                pageable->pageable.getPageSize()==100));
        verify(attempts).findAllForHistoryByTenantAndOrder(71L,"order-a");
        verify(invoices).findByTenantAndOrder(71L,"order-a");
    }
    @Test void malformedRelationshipIdIsRejectedBeforeAnyCollaboratorRead() {
        var crm=mock(VendorCustomerCrmService.class);
        var orders=mock(DraftRepository.class);
        var attempts=mock(PaymentAttemptRepository.class);
        var invoices=mock(InvoiceSnapshotRepository.class);
        var service=new VendorCustomerPurchaseHistoryService(crm,orders,attempts,invoices);

        for (String invalid : new String[] { null, "", "../foreign", "x".repeat(37), "relationship?x=1" }) {
            assertThatThrownBy(() -> service.forRelationship(invalid))
                .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                    assertThat(error.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        }
        verifyNoInteractions(crm,orders,attempts,invoices);
    }
}
