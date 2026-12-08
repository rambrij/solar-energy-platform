package com.saumya.pos;

import com.saumya.pos.retail.PosService;
import com.saumya.pos.security.AuthorizationContext;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class PosServiceBoundaryTest {
    @Test void internalLockReceiptAndAuditPrimitivesRequireTrustedOperationPermissionBeforeJdbc(){
        var db=mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var auth=mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context("cashier", 7L, 12L, String.valueOf(7L) + ":" + ("cashier"), java.util.Set.of("PRODUCT_VIEW"), false, false, true));
        var service=new PosService(db,null,auth);
        var scope=new PosService.Scope(7,12,"cashier");
        assertThatThrownBy(()->service.lockOutlet(scope)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.lockInventoryOutlet(scope)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.allocateReceipt(scope)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.draftAudit(scope,"DRAFT_RESERVE","draft-1")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.draftAudit(scope,"SALE_COMPLETE","draft-1")).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(db);
    }

    @Test void supervisorSessionFinalizationRequiresManualVerificationBeforeJdbc(){
        var db=mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var auth=mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context("manager", 7L, 12L, String.valueOf(7L) + ":" + ("manager"), java.util.Set.of("POS_VIEW"), false, false, true));
        var service=new PosService(db,null,auth);
        var supervisorScope=new PosService.Scope(7,12,"manager");

        assertThatThrownBy(()->service.requireOpenForPaymentReview(supervisorScope,"cashier","session-1"))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("Missing required POS operation permission");
        assertThatThrownBy(()->service.requireOpenResourceSession(supervisorScope,"cashier","session-1","POS_TENDER_MANUAL_VERIFY"))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("Missing required POS operation permission");

        verifyNoInteractions(db);
    }


    @Test void publicSessionVarianceMovementAndReconciliationMethodsDenyBeforeJdbc(){
        var db=mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var auth=mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context("cashier", 7L, 12L, String.valueOf(7L) + ":" + ("cashier"), java.util.Set.of("PRODUCT_VIEW"), false, false, true));
        var service=new PosService(db,null,auth);
        var scope=new PosService.Scope(7,12,"cashier");
        var open=new PosService.OpenSession(1,java.math.BigDecimal.ZERO);
        var movement=new PosService.CashMovement(PosService.MovementType.CASH_IN,
            java.math.BigDecimal.ONE,"Float");

        assertThatThrownBy(()->service.products(scope)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.activeSessions(scope)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.sessionDetails(scope,"session-1")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.resume(scope,"session-1")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.open(scope,open)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.closeStatus(scope,"session-1")).isInstanceOf(ResponseStatusException.class);

        assertThatThrownBy(()->service.close(scope,"session-1",java.math.BigDecimal.ZERO))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.close(scope,"session-1",java.math.BigDecimal.ZERO,"Counted"))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.close(scope,"session-1",java.math.BigDecimal.ZERO,"Counted","request-1"))
            .isInstanceOf(ResponseStatusException.class);

        assertThatThrownBy(()->service.pendingVariances(scope)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.reviewVariance(scope,"session-1","request-1","Reviewed",
            PosService.ReviewAction.APPROVE)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.cashMovement(scope,"session-1","movement-1",movement))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.reconciliation(scope,"session-1"))
            .isInstanceOf(ResponseStatusException.class);

        verifyNoInteractions(db);
    }


    @Test void standardAndTenderSessionGuardsRequireTheirExactPermissionBeforeJdbc(){
        var db=mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var auth=mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context("cashier", 7L, 12L, String.valueOf(7L) + ":" + ("cashier"), java.util.Set.of("POS_VIEW"), false, false, true));
        var service=new PosService(db,null,auth);
        var scope=new PosService.Scope(7,12,"cashier");
        assertThatThrownBy(()->service.requireOpen(scope,"session-1"))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("Missing required POS operation permission");
        assertThatThrownBy(()->service.requireOpenForTender(scope,"session-1","POS_TENDER_EXTERNAL_RECORD"))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("Missing required POS operation permission");
        assertThatThrownBy(()->service.requireOpenForTender(scope,"session-1","POS_VIEW"))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("A tender-record permission is required");
        verify(auth,times(2)).current();
        verifyNoInteractions(db);
    }

    @Test
    void reopenRequiresSessionReopenGrantBeforeCatalogOrJdbc() {
        var db=mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var catalogue=mock(com.saumya.pos.catalog.CatalogService.class);
        var auth=mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context(
            "cashier",7L,12L,"7:cashier",java.util.Set.of("POS_VIEW"),false,false,true));
        var service=new PosService(db,catalogue,auth);
        var scope=new PosService.Scope(7,12,"cashier");

        assertThatThrownBy(()->service.reopen(scope,"closed-session",
            new PosService.ReopenSession(java.math.BigDecimal.ZERO,"reopen reason")))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("POS_SESSION_REOPEN");

        verifyNoInteractions(db,catalogue);
    }

    @Test
    void assignedSessionPortsRequireExactPermissionBeforeCatalogOrJdbc() {
        var db=mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var catalogue=mock(com.saumya.pos.catalog.CatalogService.class);
        var auth=mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context(
            "cashier",7L,12L,"7:cashier",java.util.Set.of("PRODUCT_VIEW"),false,false,true));
        var service=new PosService(db,catalogue,auth);
        var scope=new PosService.Scope(7,12,"cashier");

        assertThatThrownBy(()->service.requireAssignedRegisterScope(scope,"POS_VIEW"))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.requireOpenPosScope(scope,"POS_VIEW"))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.requireAssignedSession(scope,"session-1"))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.requireAssignedResourceSession(scope,"owner","session-1","POS_RECEIPT_VIEW"))
            .isInstanceOf(ResponseStatusException.class);

        verifyNoInteractions(db,catalogue);
    }

    @Test
    void publicActorGuardHelpersRejectForgedVendorAndWrongActorBeforeDataAccess() {
        var db=mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var catalogue=mock(com.saumya.pos.catalog.CatalogService.class);
        var customers=mock(com.saumya.pos.identity.CustomerAccess.class);
        var auth=mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context(
            "cashier",7L,12L,"7:cashier",java.util.Set.of("POS_VIEW"),false,false,true));
        var service=new PosService(db,catalogue,auth,customers);
        var scope=new PosService.Scope(7,12,"cashier");

        assertThatThrownBy(()->service.authorize(scope,"different-actor","POS_VIEW"))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.authorizeCustomer("cashier"))
            .isInstanceOf(ResponseStatusException.class);

        verifyNoInteractions(db,catalogue,customers);
    }

    @Test
    void customerOwnedPosPortsRejectMismatchedIdentityBeforeOrderOrReceiptReads() {
        var db=mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var catalogue=mock(com.saumya.pos.catalog.CatalogService.class);
        var customers=mock(com.saumya.pos.identity.CustomerAccess.class);
        var auth=mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context(
            "customer-identity",null,null,null,java.util.Set.of(),false,true,false));
        when(customers.resolve("customer-identity")).thenReturn(101L);
        var service=new PosService(db,catalogue,auth,customers);

        assertThatThrownBy(service::scope).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.authorizeCustomer("different-customer"))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.requireOpenForCustomer(7L,12L,202L,
            "order-1","cashier","session-1")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.allocateReceiptForCustomer(7L,12L,202L,"order-1"))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.customerDraftAudit(7L,12L,202L,
            "CUSTOMER_RECEIPT_COPY","order-1")).isInstanceOf(ResponseStatusException.class);

        verify(customers,times(3)).resolve("customer-identity");
        verifyNoInteractions(db,catalogue);
    }

}
