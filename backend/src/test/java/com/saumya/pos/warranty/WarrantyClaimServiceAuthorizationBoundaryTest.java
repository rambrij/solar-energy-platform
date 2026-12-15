package com.saumya.pos.warranty;

import com.saumya.pos.catalog.ObjectStoragePort;
import com.saumya.pos.checkout.OrderHistoryService;
import com.saumya.pos.security.AuthorizationContext;
import com.saumya.pos.service.ServiceSlaService;
import com.saumya.pos.shared.EventOutbox;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WarrantyClaimServiceAuthorizationBoundaryTest {
    private final JdbcTemplate db=mock(JdbcTemplate.class);
    private final AuthorizationContext authorization=mock(AuthorizationContext.class);
    private final OrderHistoryService orders=mock(OrderHistoryService.class);
    private final EventOutbox outbox=mock(EventOutbox.class);
    private final ObjectStoragePort storage=mock(ObjectStoragePort.class);
    private final ServiceSlaService serviceSla=mock(ServiceSlaService.class);
    private final Clock clock=Clock.fixed(Instant.parse("2026-11-27T12:00:00Z"),ZoneOffset.UTC);
    private WarrantyClaimService service(){return new WarrantyClaimService(db,authorization,orders,outbox,storage,serviceSla,clock);}
    private void customer(String username){
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            username,null,null,null,Set.of("CUSTOMER"),false,true,false));
    }
    private void vendor(Set<String> grants){
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "engineer@vendor.test",7L,2L,"7:engineer",grants,false,false,true));
    }

    @Test void customerCanSubmitClaimForTheirActiveRegisteredWarranty(){
        customer("customer@example.test");
        when(orders.customerPaidOnlineOrderReferences("customer@example.test")).thenReturn(List.of(
            new OrderHistoryService.CustomerOrderReference("own-order",7L,"Vendor A")));
        var warranty=new java.util.HashMap<String,Object>();
        warranty.put("id",99L);warranty.put("order_id","own-order");
        warranty.put("coverage_start_date",java.sql.Date.valueOf("2020-01-01"));
        warranty.put("coverage_end_date",java.sql.Date.valueOf("2030-11-27"));
        warranty.put("product_name","Solar Panel");
        var claim=new java.util.HashMap<String,Object>();
        claim.put("id",101L);claim.put("tenant_id",7L);claim.put("warranty_id",99L);
        claim.put("order_id","own-order");claim.put("product_name","Solar Panel");
        claim.put("subject","Panel issue");claim.put("description","Panel stopped producing");
        claim.put("status","SUBMITTED");claim.put("assigned_to",null);claim.put("inspection_summary",null);
        claim.put("decision",null);claim.put("decision_reason",null);claim.put("resolution_type",null);
        claim.put("submitted_at",java.sql.Timestamp.from(clock.instant()));
        claim.put("updated_at",java.sql.Timestamp.from(clock.instant()));claim.put("resolved_at",null);
        claim.put("version",0L);
        when(db.queryForList(contains("SELECT w.id,w.order_id"),eq(7L),eq("own-order"),eq(99L)))
            .thenReturn(List.of(warranty));
        when(db.queryForObject(contains("SELECT id FROM warranty_claims"),eq(Long.class),eq(7L),anyString()))
            .thenReturn(101L);
        when(db.queryForList(contains("SELECT c.id,c.tenant_id"),eq(7L),eq(101L))).thenReturn(List.of(claim));
        when(db.update(anyString(),any(Object[].class))).thenReturn(1);

        var result=service().submit("customer@example.test",
            new WarrantyClaimService.Create(99,"Panel issue","Panel stopped producing"));

        assertThat(result.id()).isEqualTo(101L);
        assertThat(result.status()).isEqualTo("SUBMITTED");
        assertThat(result.productName()).isEqualTo("Solar Panel");
        verify(db).update(contains("INSERT INTO warranty_claims"),any(Object[].class));
        verify(db).update(contains("INSERT INTO warranty_claim_events"),any(Object[].class));
        verify(outbox).append(eq(7L),eq("customer@example.test"),eq("WARRANTY_CLAIM"),eq("101"),
            eq("WARRANTY_CLAIM.SUBMITTED"),isNull(),anyMap());
    }

    @Test void customerCannotSubmitClaimForForeignWarranty(){
        customer("customer@example.test");
        when(orders.customerPaidOnlineOrderReferences("customer@example.test")).thenReturn(List.of());
        assertThatThrownBy(()->service().submit("customer@example.test",
            new WarrantyClaimService.Create(99,"Panel issue","Panel stopped working")))
            .isInstanceOfSatisfying(ResponseStatusException.class,e->
                assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.NOT_FOUND));
        verifyNoInteractions(db,outbox,storage);
    }

    @Test void customerCannotReadClaimOutsideTheirPaidOrderHistory(){
        customer("customer@example.test");
        when(orders.customerPaidOnlineOrderReferences("customer@example.test")).thenReturn(List.of());
        assertThatThrownBy(()->service().customerGet("customer@example.test",99))
            .isInstanceOfSatisfying(ResponseStatusException.class,e->
                assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.NOT_FOUND));
        verifyNoInteractions(db,outbox,storage);
    }

    @Test void claimSubmissionIsRejectedOutsideInclusiveCoverageWindow(){
        customer("customer@example.test");
        when(orders.customerPaidOnlineOrderReferences("customer@example.test")).thenReturn(List.of(
            new OrderHistoryService.CustomerOrderReference("own-order",7L,"Vendor A")));
        var warranty=new java.util.HashMap<String,Object>();
        warranty.put("id",99L);warranty.put("order_id","own-order");
        warranty.put("coverage_start_date",java.sql.Date.valueOf("2026-11-28"));
        warranty.put("coverage_end_date",java.sql.Date.valueOf("2030-11-27"));
        warranty.put("product_name","Solar Panel");
        when(db.queryForList(contains("SELECT w.id,w.order_id"),eq(7L),eq("own-order"),eq(99L)))
            .thenReturn(List.of(warranty));
        assertThatThrownBy(()->service().submit("customer@example.test",
            new WarrantyClaimService.Create(99,"Panel issue","Panel stopped working")))
            .isInstanceOfSatisfying(ResponseStatusException.class,e->
                assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.CONFLICT));
        verify(db,never()).update(anyString(),any(Object[].class));
        verifyNoInteractions(outbox,storage);
    }

    @Test void vendorMustHaveServiceViewBeforeClaimQueries(){
        vendor(Set.of("SERVICE_UPDATE"));
        assertThatThrownBy(service()::vendorList).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(db,orders,outbox,storage);
    }

    @Test void vendorClaimMethodsDenyMissingOperationGrantsBeforeDatabaseOrStorageAccess(){
        vendor(Set.of("SERVICE_UPDATE"));
        assertThatThrownBy(()->service().vendorGet(99)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service().vendorEvidence(99,"evidence-1")).isInstanceOf(ResponseStatusException.class);

        vendor(Set.of("SERVICE_VIEW","SERVICE_ASSIGN"));
        assertThatThrownBy(()->service().inspect(99,new WarrantyClaimService.Inspection(
            0,"Inspection summary","Inspection note",true))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service().uploadVendorEvidence(99,"evidence.pdf","application/pdf",
            new byte[]{'%', 'P','D','F'},true)).isInstanceOf(ResponseStatusException.class);

        vendor(Set.of("SERVICE_VIEW","SERVICE_UPDATE"));
        assertThatThrownBy(()->service().decide(99,new WarrantyClaimService.Decision(
            0,"APPROVED","REPAIR","Decision reason"))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service().resolve(99,new WarrantyClaimService.Resolution(
            0,"Resolution note"))).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(db,orders,outbox,storage,serviceSla);
    }

    @Test void customerClaimListsAndEvidenceRejectMismatchedIdentityBeforeOwnershipLookup(){
        customer("different@example.test");
        assertThatThrownBy(()->service().customerList("customer@example.test"))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service().customerGet("customer@example.test",99))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service().customerEvidence("customer@example.test",99,"evidence-1"))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service().submit("customer@example.test",
            new WarrantyClaimService.Create(99,"Panel issue","Customer claim")))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service().uploadCustomerEvidence("customer@example.test",99,
            "evidence.pdf","application/pdf",new byte[]{'%', 'P','D','F'}))
            .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(db,orders,outbox,storage,serviceSla);
    }

    @Test void serviceEngineerCannotAssignWithoutServiceAssign(){
        vendor(Set.of("SERVICE_VIEW","SERVICE_UPDATE"));
        assertThatThrownBy(()->service().assign(9,new WarrantyClaimService.Assignment(0,"other@vendor.test","Assign")))
            .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(db,outbox,storage);
    }
    @Test void sameTenantServicePeerCannotAccessAnotherEmployeesClaim(){
        vendor(Set.of("SERVICE_VIEW","SERVICE_UPDATE","SERVICE_RESOLVE"));
        var row=new java.util.HashMap<String,Object>();
        row.put("id",99L);row.put("tenant_id",7L);row.put("warranty_id",88L);
        row.put("order_id","order-1");row.put("status","SUBMITTED");
        row.put("assigned_to","another-engineer@vendor.test");
        row.put("inspection_summary",null);row.put("decision",null);
        row.put("decision_reason",null);row.put("resolution_type",null);row.put("version",0L);
        when(db.queryForList(anyString(),any(Object[].class))).thenReturn(List.of(row));

        assertThatThrownBy(()->service().vendorGet(99))
            .isInstanceOfSatisfying(ResponseStatusException.class,e->
                assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.NOT_FOUND));
        assertThatThrownBy(()->service().inspect(99,new WarrantyClaimService.Inspection(
            0,"Inspection summary","Inspection note",true)))
            .isInstanceOfSatisfying(ResponseStatusException.class,e->
                assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.NOT_FOUND));
        assertThatThrownBy(()->service().decide(99,new WarrantyClaimService.Decision(
            0,"APPROVED","REPAIR","Decision reason")))
            .isInstanceOfSatisfying(ResponseStatusException.class,e->
                assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.NOT_FOUND));
        assertThatThrownBy(()->service().resolve(99,new WarrantyClaimService.Resolution(
            0,"Resolution note")))
            .isInstanceOfSatisfying(ResponseStatusException.class,e->
                assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.NOT_FOUND));
        assertThatThrownBy(()->service().uploadVendorEvidence(99,"evidence.pdf","application/pdf",
            new byte[]{'%', 'P','D','F'},true))
            .isInstanceOfSatisfying(ResponseStatusException.class,e->
                assertThat(e.getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.NOT_FOUND));

        verify(db,times(5)).queryForList(anyString(),any(Object[].class));
        verify(db,never()).update(anyString(),any(Object[].class));
        verifyNoInteractions(outbox,storage,serviceSla);
    }

}
