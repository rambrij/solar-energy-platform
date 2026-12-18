package com.saumya.pos.installation;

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
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class InstallationServiceAuthorizationBoundaryTest {
    private final JdbcTemplate db=mock(JdbcTemplate.class);
    private final AuthorizationContext authorization=mock(AuthorizationContext.class);
    private final OrderHistoryService orders=mock(OrderHistoryService.class);
    private final EventOutbox eventOutbox=mock(EventOutbox.class);
    private final Clock clock=Clock.fixed(Instant.parse("2026-11-27T12:00:00Z"),ZoneOffset.UTC);

    private InstallationService service(){return new InstallationService(db,authorization,orders,eventOutbox,clock);}
    private void vendorContext(Set<String> permissions) {
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "engineer@vendor.test",7L,2L,"7:engineer",permissions,false,false,true));
    }

    @Test
    void unrelatedShipmentGrantCannotReadOrMutateInstallationData() {
        vendorContext(Set.of("SHIPMENT_VIEW","SHIPMENT_UPDATE"));
        var service=service();
        assertThatThrownBy(service::eligibleOrders).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(service::eligibleEngineers).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(service::vendorList).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.vendorGet(10)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.create(new InstallationService.Create("order-1","Site",clock.instant().plusSeconds(600),"engineer@vendor.test","Reason")))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.assign(10,new InstallationService.Assign(0,"engineer@vendor.test",clock.instant().plusSeconds(600),"Reason")))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.updateStatus(10,new InstallationService.StatusChange(0,"IN_PROGRESS","Started")))
            .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(db,orders,eventOutbox);

        // INSTALLATION_ASSIGN is required independently by eligibility, create and assign.
        // INSTALLATION_VIEW does not imply assignment authority.
        vendorContext(Set.of("INSTALLATION_VIEW"));
        denied(service::eligibleOrders);
        denied(service::eligibleEngineers);
        denied(()->service.create(new InstallationService.Create("order-1","Site",
            clock.instant().plusSeconds(600),"engineer@vendor.test","Missing assignment grant")));
        denied(()->service.assign(10,new InstallationService.Assign(0,"engineer@vendor.test",
            clock.instant().plusSeconds(600),"Missing assignment grant")));
        denied(()->service.updateStatus(10,
            new InstallationService.StatusChange(0,"IN_PROGRESS","Missing update grant")));

        // INSTALLATION_ASSIGN alone must not grant list or detail visibility.
        vendorContext(Set.of("INSTALLATION_ASSIGN"));
        denied(service::vendorList);
        denied(()->service.vendorGet(10));
        verifyNoInteractions(db,orders,eventOutbox);
    }

    @Test
    void customerActorWithForgedInstallationPermissionsCannotInvokeVendorMethodsBeforeAnyCollaboratorAccess() {
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "customer@example.test", null, null, null,
            Set.of("CUSTOMER", "INSTALLATION_VIEW", "INSTALLATION_ASSIGN",
                "INSTALLATION_UPDATE", "INSTALLATION_COMMISSION"),
            false, true, false));
        var service=service();

        denied(service::eligibleOrders);
        denied(service::eligibleEngineers);
        denied(service::vendorList);
        denied(()->service.vendorGet(10));
        denied(()->service.create(new InstallationService.Create("order-1", "Site",
            clock.instant().plusSeconds(600), "engineer@vendor.test", "Forged customer grants")));
        denied(()->service.assign(10, new InstallationService.Assign(0,
            "engineer@vendor.test", clock.instant().plusSeconds(600), "Forged customer grants")));
        denied(()->service.completeChecklistItem(10, "SITE_READINESS",
            new InstallationService.ChecklistCompletion(0, "Forged customer grants")));
        denied(()->service.updateStatus(10,
            new InstallationService.StatusChange(0, "IN_PROGRESS", "Forged customer grants")));

        verifyNoInteractions(db, orders, eventOutbox);
    }

    @Test
    void engineerWithoutInstallationUpdateCannotCompleteChecklistBeforeAnyDatabaseOrOutboxAccess() {
        vendorContext(Set.of("INSTALLATION_VIEW"));
        assertThatThrownBy(()->service().completeChecklistItem(11,"SITE_READINESS",
            new InstallationService.ChecklistCompletion(0,"Site readiness checked")))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error->assertThat(error.getStatusCode().value()).isEqualTo(403));
        verifyNoInteractions(db,orders,eventOutbox);
    }

    @Test
    void commissionAndCancelPermissionsAreRequiredBeforeInstallationLookup() {
        vendorContext(Set.of("INSTALLATION_VIEW","INSTALLATION_UPDATE"));
        assertThatThrownBy(()->service().updateStatus(11,
            new InstallationService.StatusChange(0,"COMPLETED","Commission permission probe")))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error->assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service().updateStatus(11,
            new InstallationService.StatusChange(0,"CANCELLED","Assignment permission probe")))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error->assertThat(error.getStatusCode().value()).isEqualTo(403));
        verifyNoInteractions(db,orders,eventOutbox);
    }

    @Test
    void commissioningIsRejectedBeforeWritesWhileRequiredChecklistItemsRemain() {
        vendorContext(Set.of("INSTALLATION_VIEW","INSTALLATION_UPDATE","INSTALLATION_COMMISSION"));
        when(db.queryForList(contains("FOR UPDATE"),eq(7L),eq(11L))).thenReturn(List.of(Map.of(
            "id",11L,"order_id","order-1","status","IN_PROGRESS",
            "assigned_to","engineer@vendor.test","version",0L)));
        when(db.queryForObject(contains("SELECT COUNT(*)"),eq(Integer.class),eq(7L),eq(11L)))
            .thenReturn(2);
        assertThatThrownBy(()->service().updateStatus(11,
            new InstallationService.StatusChange(0,"COMPLETED","Commission checks recorded")))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error->assertThat(error.getStatusCode().value()).isEqualTo(409));
        verify(db,never()).update(anyString(),any(Object[].class));
        verifyNoInteractions(eventOutbox);
    }

    @Test
    void customerListUsesOnlyPaidOrderReferencesReturnedForTheCustomer() {
        var reference=new OrderHistoryService.CustomerOrderReference("owned-order",7L,"Vendor");
        when(orders.customerPaidOnlineOrderReferences("customer@example.test")).thenReturn(List.of(reference));
        when(db.queryForList(contains("FROM installation_jobs WHERE tenant_id=? AND order_id=?"),
            eq(7L),eq("owned-order"))).thenReturn(List.of(Map.of(
                "id",11L,"order_id","owned-order","site_address","Site",
                "scheduled_at",java.sql.Timestamp.from(clock.instant().plusSeconds(600)),
                "status","IN_PROGRESS","created_at",java.sql.Timestamp.from(clock.instant()),
                "updated_at",java.sql.Timestamp.from(clock.instant())
            )));
        var rows=service().customerList("customer@example.test");
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().orderId()).isEqualTo("owned-order");
        verify(orders).customerPaidOnlineOrderReferences("customer@example.test");
        verify(db).queryForList(contains("WHERE tenant_id=? AND order_id=?"),eq(7L),eq("owned-order"));
    }

    @Test
    void customerDetailPropagatesAuthenticatedOrderOwnershipDenialBeforeInstallationReads() {
        var denial = new ResponseStatusException(
            org.springframework.http.HttpStatus.FORBIDDEN,
            "Authenticated customer identity required");
        when(orders.customerPaidOnlineOrderReferences("attacker@example.test"))
            .thenThrow(denial);

        assertThatThrownBy(() -> service().customerGet("attacker@example.test", 91))
            .isSameAs(denial);

        verify(orders).customerPaidOnlineOrderReferences("attacker@example.test");
        verifyNoInteractions(db, eventOutbox);
    }

    private static void denied(org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        assertThatThrownBy(operation).isInstanceOfSatisfying(ResponseStatusException.class,
            error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
    }

}