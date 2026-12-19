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
        assertThatThrownBy(()->service.lockOutlet(scope)).isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.lockInventoryOutlet(scope)).isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.allocateReceipt(scope)).isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.draftAudit(scope,"DRAFT_RESERVE","draft-1")).isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.draftAudit(scope,"SALE_COMPLETE","draft-1")).isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.draftAudit(scope,"RECEIPT_REPRINT","receipt-1",new PosService.DraftAuditEvidence("Requested copy")))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        verifyNoInteractions(db);
    }

    @Test void supervisorSessionFinalizationRequiresManualVerificationBeforeJdbc(){
        var db=mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var auth=mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context("manager", 7L, 12L, String.valueOf(7L) + ":" + ("manager"), java.util.Set.of("POS_VIEW"), false, false, true));
        var service=new PosService(db,null,auth);
        var supervisorScope=new PosService.Scope(7,12,"manager");

        assertThatThrownBy(()->service.requireOpenForPaymentReview(supervisorScope,"cashier","session-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403))
            .hasMessageContaining("Missing required POS operation permission");
        assertThatThrownBy(()->service.requireOpenResourceSession(supervisorScope,"cashier","session-1","POS_TENDER_MANUAL_VERIFY"))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403))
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

        assertThatThrownBy(()->service.products(scope)).isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.activeSessions(scope)).isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.sessionDetails(scope,"session-1")).isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.resume(scope,"session-1")).isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.open(scope,open)).isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.closeStatus(scope,"session-1")).isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));

        assertThatThrownBy(()->service.close(scope,"session-1",java.math.BigDecimal.ZERO))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.close(scope,"session-1",java.math.BigDecimal.ZERO,"Counted"))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.close(scope,"session-1",java.math.BigDecimal.ZERO,"Counted","request-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));

        assertThatThrownBy(()->service.pendingVariances(scope)).isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.reviewVariance(scope,"session-1","request-1","Reviewed",
            PosService.ReviewAction.APPROVE)).isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.cashMovement(scope,"session-1","movement-1",movement))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.reviewDrawer(scope,"session-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.reconciliation(scope,"session-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));

        verifyNoInteractions(db);
    }


    @Test void standardAndTenderSessionGuardsRequireTheirExactPermissionBeforeJdbc(){
        var db=mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var auth=mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context("cashier", 7L, 12L, String.valueOf(7L) + ":" + ("cashier"), java.util.Set.of("POS_VIEW"), false, false, true));
        var service=new PosService(db,null,auth);
        var scope=new PosService.Scope(7,12,"cashier");
        assertThatThrownBy(()->service.requireOpen(scope,"session-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403))
            .hasMessageContaining("Missing required POS operation permission");
        assertThatThrownBy(()->service.requireOpenForTender(scope,"session-1","POS_TENDER_EXTERNAL_RECORD"))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403))
            .hasMessageContaining("Missing required POS operation permission");
        assertThatThrownBy(()->service.requireOpenForTender(scope,"session-1","POS_VIEW"))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403))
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
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403))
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
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.requireOpenPosScope(scope,"POS_VIEW"))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.requireAssignedSession(scope,"session-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.requireAssignedResourceSession(scope,"owner","session-1","POS_RECEIPT_VIEW"))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));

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
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.authorizeCustomer("cashier"))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));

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

        assertThatThrownBy(service::scope).isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.authorizeCustomer("different-customer"))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.requireOpenForCustomer(7L,12L,202L,
            "order-1","cashier","session-1")).isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.allocateReceiptForCustomer(7L,12L,202L,"order-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(()->service.customerDraftAudit(7L,12L,202L,
            "CUSTOMER_RECEIPT_COPY","order-1")).isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));

        verify(customers,times(3)).resolve("customer-identity");
        verifyNoInteractions(db,catalogue);
    }


    @Test
    void branchCatalogueReadAcceptsMoreThanOneAssignedOpenRegister() {
        var db = mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var catalogue = mock(com.saumya.pos.catalog.CatalogService.class);
        var auth = mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context(
            "cashier", 7L, 12L, "7:cashier", java.util.Set.of("POS_VIEW"),
            false, false, true));
        when(db.queryForObject(anyString(), eq(Integer.class), eq(7L), eq(12L), eq("cashier")))
            .thenReturn(1);
        when(db.queryForList(anyString(), eq(7L), eq(12L), eq("cashier")))
            .thenReturn(java.util.List.of(
                java.util.Map.of("id", "session-1"),
                java.util.Map.of("id", "session-2")));
        when(catalogue.posProducts(7L, 12L))
            .thenReturn(java.util.List.of(java.util.Map.of("id", 101L)));

        var service = new PosService(db, catalogue, auth);
        var scope = new PosService.Scope(7L, 12L, "cashier");

        assertThat(service.products(scope))
            .containsExactly(java.util.Map.of("id", 101L));
        verify(catalogue).requirePosStockLocation(7L, 12L);
        verify(catalogue).posProducts(7L, 12L);
    }

    @Test
    void branchCatalogueReadStillRequiresAtLeastOneAssignedOpenRegister() {
        var db = mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var catalogue = mock(com.saumya.pos.catalog.CatalogService.class);
        var auth = mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context(
            "cashier", 7L, 12L, "7:cashier", java.util.Set.of("POS_VIEW"),
            false, false, true));
        when(db.queryForObject(anyString(), eq(Integer.class), eq(7L), eq(12L), eq("cashier")))
            .thenReturn(1);
        when(db.queryForList(anyString(), eq(7L), eq(12L), eq("cashier")))
            .thenReturn(java.util.List.of());

        var service = new PosService(db, catalogue, auth);
        var scope = new PosService.Scope(7L, 12L, "cashier");

        assertThatThrownBy(() -> service.products(scope))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        verify(catalogue).requirePosStockLocation(7L, 12L);
        verify(catalogue, never()).posProducts(anyLong(), anyLong());
    }


    @Test
    void drawerReviewRequiresReportPermissionBeforeCatalogueOrJdbc() {
        var db=mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var catalogue=mock(com.saumya.pos.catalog.CatalogService.class);
        var auth=mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context(
            "reviewer",7L,12L,"7:reviewer",java.util.Set.of("POS_VIEW"),false,false,true));
        var service=new PosService(db,catalogue,auth);
        var scope=new PosService.Scope(7,12,"reviewer");

        assertThatThrownBy(() -> service.reviewDrawer(scope,"session-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(403))
            .hasMessageContaining("Missing required permission: POS_REPORT_VIEW");
        verify(auth).current();
        verifyNoInteractions(db,catalogue);
    }

    @Test
    void customerCannotReviewDrawerWithForgedVendorGrantsBeforeCatalogueOrJdbc() {
        var db=mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var catalogue=mock(com.saumya.pos.catalog.CatalogService.class);
        var auth=mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context(
            "customer-identity",null,null,null,
            java.util.Set.of("CUSTOMER","POS_VIEW","POS_REPORT_VIEW"),false,true,false));
        var service=new PosService(db,catalogue,auth);
        var scope=new PosService.Scope(7,12,"customer-identity");

        assertThatThrownBy(() -> service.reviewDrawer(scope,"session-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        verify(auth).current();
        verifyNoInteractions(db,catalogue);
    }

    @Test
    void drawerReviewRejectsClientSelectedTenantBeforeCatalogueOrJdbc() {
        var db=mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var catalogue=mock(com.saumya.pos.catalog.CatalogService.class);
        var auth=mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context(
            "reviewer",71L,12L,"71:reviewer",
            java.util.Set.of("POS_VIEW","POS_REPORT_VIEW"),false,false,true));
        var service=new PosService(db,catalogue,auth);
        var forgedScope=new PosService.Scope(7,12,"reviewer");

        assertThatThrownBy(() -> service.reviewDrawer(forgedScope,"session-1"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        verify(auth).current();
        verifyNoInteractions(db,catalogue);
    }
}
