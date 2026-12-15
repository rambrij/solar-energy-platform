package com.saumya.pos.service;

import com.saumya.pos.checkout.OrderHistoryService;
import com.saumya.pos.security.AuthorizationContext;
import com.saumya.pos.shared.EventOutbox;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ServiceVisitServiceAuthorizationBoundaryTest {
    private final JdbcTemplate db=mock(JdbcTemplate.class);
    private final AuthorizationContext authorization=mock(AuthorizationContext.class);
    private final OrderHistoryService orders=mock(OrderHistoryService.class);
    private final EventOutbox outbox=mock(EventOutbox.class);
    private final ServiceSlaService serviceSla=mock(ServiceSlaService.class);
    private final Clock clock=Clock.fixed(Instant.parse("2026-11-28T12:00:00Z"),ZoneOffset.UTC);
    private ServiceVisitService service(){return new ServiceVisitService(db,authorization,orders,outbox,serviceSla,clock);}
    private void vendor(Set<String> grants){
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "engineer@vendor.test",7L,2L,"7:engineer",grants,false,false,true));
    }

    @Test void viewOnlyEmployeeCannotScheduleOrReassignVisits(){
        vendor(Set.of("SERVICE_VIEW"));
        assertThatThrownBy(()->service().create(new ServiceVisitService.Create(
            "SERVICE_REQUEST",9,"Solar site",clock.instant().plusSeconds(3600),"engineer@vendor.test","Reason")))
            .isInstanceOfSatisfying(ResponseStatusException.class,e->
                assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
        assertThatThrownBy(()->service().assign(9,new ServiceVisitService.Assignment(
            0,"engineer@vendor.test",clock.instant().plusSeconds(3600),"Reason")))
            .isInstanceOfSatisfying(ResponseStatusException.class,e->
                assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
        verifyNoInteractions(db,orders,outbox);
    }

    @Test void unrelatedVendorGrantCannotReadVisitQueue(){
        vendor(Set.of("SHIPMENT_VIEW","SHIPMENT_UPDATE"));
        assertThatThrownBy(service()::vendorList).isInstanceOfSatisfying(ResponseStatusException.class,e->
                assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
        verifyNoInteractions(db,orders,outbox);
    }

    @Test void assignmentAndDetailSelectorsRejectMissingServicePermissionsBeforeJdbc(){
        vendor(Set.of("SHIPMENT_VIEW","SHIPMENT_UPDATE"));
        assertThatThrownBy(service()::eligibleAssignees).isInstanceOfSatisfying(ResponseStatusException.class,e->
                assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
        assertThatThrownBy(()->service().vendorGet(81)).isInstanceOfSatisfying(ResponseStatusException.class,e->
                assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
        assertThatThrownBy(()->service().recordNote(81,new ServiceVisitService.VisitNote(
            0,"Engineer progress note",true))).isInstanceOfSatisfying(ResponseStatusException.class,e->
                assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
        verifyNoInteractions(db,orders,outbox,serviceSla);
    }

    @Test void transitionSpecificPermissionIsRequiredBeforeVisitLockOrRead(){
        vendor(Set.of("SERVICE_VIEW"));
        for(String next:List.of("IN_PROGRESS","COMPLETED","CANCELLED")){
            assertThatThrownBy(()->service().updateStatus(81,
                new ServiceVisitService.StatusChange(0,next,"Runtime permission boundary probe")))
                .isInstanceOfSatisfying(ResponseStatusException.class,e->
                    assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
        }
        verifyNoInteractions(db,orders,outbox,serviceSla);
    }

    @Test void unsupportedStatusIsRejectedBeforeVisitRead(){
        vendor(Set.of("SHIPMENT_VIEW"));
        assertThatThrownBy(()->service().updateStatus(81,
            new ServiceVisitService.StatusChange(0,"NOT_A_STATUS","Invalid transition probe")))
            .isInstanceOfSatisfying(ResponseStatusException.class,e->
                assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.CONFLICT));
        verifyNoInteractions(db,orders,outbox,serviceSla);
    }

    @Test void customerVisitLookupUsesOnlyAuthenticatedPaidOrderReferences(){
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "customer@example.test",null,null,null,Set.of("CUSTOMER"),false,true,false));
        when(orders.customerPaidOnlineOrderReferences("customer@example.test")).thenReturn(List.of());
        assertThat(service().customerList("customer@example.test")).isEmpty();
        assertThatThrownBy(()->service().customerGet("customer@example.test",77))
            .isInstanceOfSatisfying(ResponseStatusException.class,e->
                assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.NOT_FOUND));
        verify(orders,times(2)).customerPaidOnlineOrderReferences("customer@example.test");
        verifyNoInteractions(db,outbox);
    }

    @Test void mismatchedCustomerPrincipalIsRejectedBeforeOrderLookup(){
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "someone-else@example.test",null,null,null,Set.of("CUSTOMER"),false,true,false));
        assertThatThrownBy(()->service().customerList("customer@example.test"))
            .isInstanceOfSatisfying(ResponseStatusException.class,e->
                assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
        assertThatThrownBy(()->service().customerGet("customer@example.test",81))
            .isInstanceOfSatisfying(ResponseStatusException.class,e->
                assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
        verifyNoInteractions(db,orders,outbox);
    }
}
