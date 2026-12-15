package com.saumya.pos;

import com.saumya.pos.customer.VendorCustomerCrmService;
import com.saumya.pos.customer.internal.VendorAccessAuditRepository;
import com.saumya.pos.customer.internal.VendorCustomerCrmNoteRepository;
import com.saumya.pos.customer.internal.VendorCustomerRepository;
import com.saumya.pos.security.AuthorizationContext;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class VendorCustomerCrmServiceAuthorizationBoundaryTest {
    @Test void customerActorIsRejectedBeforePersistenceAccess() {
        var relationships=mock(VendorCustomerRepository.class);
        var notes=mock(VendorCustomerCrmNoteRepository.class);
        var audit=mock(VendorAccessAuditRepository.class);
        var auth=mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context("customer@example.test",null,null,null,
            Set.of("CUSTOMER_RELATION_VIEW","CRM_NOTE_VIEW","CRM_NOTE_CREATE","CRM_NOTE_UPDATE","POS_REPORT_VIEW"),false,true,false));
        var service=new VendorCustomerCrmService(relationships,notes,audit,auth);
        assertThatThrownBy(service::customers).isInstanceOfSatisfying(ResponseStatusException.class,
            e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.notes("relationship-a"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.createNote("relationship-a","Customer forged note","Actor domain test"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.updateNote("relationship-a",1L,0L,"Customer forged update","Actor domain test"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.purchaseHistoryOwner("relationship-a"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(relationships,notes,audit);
    }

    @Test void eachOperationRequiresItsOwnVendorPermissionBeforePersistenceAccess() {
        var relationships=mock(VendorCustomerRepository.class);
        var notes=mock(VendorCustomerCrmNoteRepository.class);
        var audit=mock(VendorAccessAuditRepository.class);
        var auth=mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context("employee@vendor.test",7L,11L,
            "7:employee@vendor.test",Set.of("PRODUCT_VIEW"),false,false,true));
        var service=new VendorCustomerCrmService(relationships,notes,audit,auth);
        assertThatThrownBy(service::customers).isInstanceOfSatisfying(ResponseStatusException.class,
            e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(()->service.notes("foreign-relationship")).isInstanceOfSatisfying(ResponseStatusException.class,
            e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(()->service.createNote("relationship-a","Private note","Test")).isInstanceOfSatisfying(ResponseStatusException.class,
            e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(()->service.updateNote("relationship-a",1L,0L,"Changed note","Test")).isInstanceOfSatisfying(ResponseStatusException.class,
            e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(relationships,notes,audit);
    }

    @Test void customerRelationshipMustBelongToActiveVendorTenant() {
        var relationships=mock(VendorCustomerRepository.class);
        var notes=mock(VendorCustomerCrmNoteRepository.class);
        var audit=mock(VendorAccessAuditRepository.class);
        var auth=mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context("employee@vendor-a.test",7L,11L,
            "7:employee@vendor-a.test",Set.of("CRM_NOTE_VIEW"),false,false,true));
        when(relationships.existsByTenantAndId(7L,"foreign-relationship")).thenReturn(false);
        var service=new VendorCustomerCrmService(relationships,notes,audit,auth);
        assertThatThrownBy(()->service.notes("foreign-relationship")).isInstanceOfSatisfying(ResponseStatusException.class,
            e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        verify(relationships).existsByTenantAndId(7L,"foreign-relationship");
        verifyNoInteractions(notes,audit);
    }
    @Test void purchaseHistoryOwnerRequiresBothViewPermissionsBeforeRelationshipLookup() {
        var relationships=mock(VendorCustomerRepository.class);
        var notes=mock(VendorCustomerCrmNoteRepository.class);
        var audit=mock(VendorAccessAuditRepository.class);
        var auth=mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context("employee@vendor.test",7L,11L,
            "7:employee@vendor.test",Set.of("CUSTOMER_RELATION_VIEW"),false,false,true));
        var service=new VendorCustomerCrmService(relationships,notes,audit,auth);
        assertThatThrownBy(()->service.purchaseHistoryOwner("relationship-a"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(relationships,notes,audit);
    }

    @Test void purchaseHistoryOwnerRequiresRelationshipViewWhenReportingViewIsPresentBeforeLookup() {
        var relationships=mock(VendorCustomerRepository.class);
        var notes=mock(VendorCustomerCrmNoteRepository.class);
        var audit=mock(VendorAccessAuditRepository.class);
        var auth=mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context("employee@vendor.test",7L,11L,
            "7:employee@vendor.test",Set.of("POS_REPORT_VIEW"),false,false,true));
        var service=new VendorCustomerCrmService(relationships,notes,audit,auth);
        assertThatThrownBy(()->service.purchaseHistoryOwner("relationship-a"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(relationships,notes,audit);
    }

    @Test void purchaseHistoryOwnerReturnsOnlyAuthenticatedTenantsLinkedCustomer() {
        var relationships=mock(VendorCustomerRepository.class);
        var notes=mock(VendorCustomerCrmNoteRepository.class);
        var audit=mock(VendorAccessAuditRepository.class);
        var auth=mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context("employee@vendor-a.test",7L,11L,
            "7:employee@vendor-a.test",Set.of("CUSTOMER_RELATION_VIEW","POS_REPORT_VIEW"),false,false,true));
        when(relationships.findCustomerIdForTenantAndId(7L,"relationship-a")).thenReturn(java.util.Optional.of(91L));
        var service=new VendorCustomerCrmService(relationships,notes,audit,auth);
        assertThat(service.purchaseHistoryOwner("relationship-a"))
            .isEqualTo(new VendorCustomerCrmService.PurchaseHistoryOwner(7L,91L));
        verify(relationships).findCustomerIdForTenantAndId(7L,"relationship-a");
        verifyNoInteractions(notes,audit);
    }
}
