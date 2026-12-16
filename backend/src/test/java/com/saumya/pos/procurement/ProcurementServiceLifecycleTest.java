package com.saumya.pos.procurement;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.saumya.pos.catalog.CatalogService;
import com.saumya.pos.inventory.StockReceivingService;
import com.saumya.pos.retail.PosService;
import com.saumya.pos.security.AuthorizationContext;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** H2 lifecycle contract: procurement never posts stock until a receipt is accepted. */
class ProcurementServiceLifecycleTest {
    private JdbcDataSource source;
    private JdbcTemplate jdbc;
    private CatalogService catalog;
    private StockReceivingService receiving;
    private PosService pos;
    private AuthorizationContext authorization;
    private java.util.concurrent.atomic.AtomicReference<AuthorizationContext.Context> actor;
    private ProcurementService service;
    private final AtomicInteger receiptSequence=new AtomicInteger();

    private static AuthorizationContext.Context vendor(String username,Set<String> permissions) {
        return new AuthorizationContext.Context(username,7L,12L,"7:"+username,permissions,false,false,true);
    }

    @BeforeEach
    void setUp() {
        source=new JdbcDataSource();
        source.setURL("jdbc:h2:mem:procurement_"+System.nanoTime()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        jdbc=new JdbcTemplate(source);
        schema();
        jdbc.update("INSERT INTO branches(tenant_id,id,currency) VALUES(7,12,'INR')");
        actor=new java.util.concurrent.atomic.AtomicReference<>(vendor("maker",Set.of(
            "SUPPLIER_VIEW","SUPPLIER_MANAGE","PRODUCT_VIEW","PURCHASE_ORDER_VIEW",
            "PURCHASE_ORDER_CREATE","PURCHASE_ORDER_UPDATE","PURCHASE_ORDER_SUBMIT",
            "PURCHASE_ORDER_APPROVE","PURCHASE_ORDER_ORDER","PURCHASE_ORDER_RECEIVE",
            "PURCHASE_ORDER_CANCEL","INVENTORY_RECEIVE")));
        authorization=mock(AuthorizationContext.class);
        when(authorization.current()).thenAnswer(invocation->actor.get());
        catalog=mock(CatalogService.class);
        when(catalog.product(eq(7L),eq(101L))).thenReturn(new CatalogService.ProductInfo(
            101L,"SKU-101","BAR-101","Solar panel",new BigDecimal("10.00"),BigDecimal.ZERO,true,true));
        receiving=mock(StockReceivingService.class);
        when(receiving.receive(anyLong(),anyLong(),anyString(),anyString(),any(StockReceivingService.Input.class)))
            .thenAnswer(invocation->{
                var input=invocation.getArgument(4,StockReceivingService.Input.class);
                int sequence=receiptSequence.incrementAndGet();
                return new StockReceivingService.View("receipt-"+sequence,input.productId(),input.quantity(),
                    input.quantity(),invocation.getArgument(2),input.reason(),java.time.Instant.now(),List.of());
            });
        pos=mock(PosService.class);
        when(pos.scope()).thenAnswer(invocation->new PosService.Scope(7,12,actor.get().username()));
        service=new ProcurementService(jdbc,authorization,catalog,receiving,pos,new ObjectMapper(),Clock.systemUTC());
    }

    @Test
    void purchaseOrderLifecycleSupportsMakerCheckerPartialReceiptsReplayAndFinalClosure() {
        var supplier=service.createSupplier(supplierRequest("Solar Supply"));
        service.mapSupplierProduct(supplier.id(),new ProcurementController.SupplierProductRequest(
            101,"SUP-101",true,true,"Map approved supplier SKU"));
        var line=new ProcurementController.PurchaseOrderLineRequest(101,5,new BigDecimal("10.00"),"Panels");
        var created=service.createPurchaseOrder(orderRequest(supplier.id(),line));
        assertThat(created.status()).isEqualTo("DRAFT");
        assertThat(created.orderedQuantity()).isEqualTo(5);
        assertThat(created.receivedQuantity()).isZero();
        verifyNoInteractions(receiving);

        var submitted=service.submitPurchaseOrder(created.id(),new ProcurementController.PurchaseOrderTransitionRequest(
            created.version(),"Submit for review"));
        assertThat(submitted.status()).isEqualTo("SUBMITTED");
        assertThat(submitted.version()).isEqualTo(1);

        assertThatThrownBy(()->service.approvePurchaseOrder(created.id(),
            new ProcurementController.PurchaseOrderTransitionRequest(submitted.version(),"Self approval")))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error->assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThat(service.purchaseOrder(created.id()).status()).isEqualTo("SUBMITTED");

        actor.set(vendor("checker",actor.get().permissions()));
        var approved=service.approvePurchaseOrder(created.id(),new ProcurementController.PurchaseOrderTransitionRequest(
            submitted.version(),"Independent approval"));
        assertThat(approved.status()).isEqualTo("APPROVED");
        var ordered=service.markPurchaseOrderOrdered(created.id(),new ProcurementController.PurchaseOrderTransitionRequest(
            approved.version(),"Supplier order issued"));
        assertThat(ordered.status()).isEqualTo("ORDERED");
        assertThat(ordered.receivedQuantity()).isZero();
        verifyNoInteractions(receiving);

        var first=service.receivePurchaseOrder(created.id(),"receipt-key-001",
            new ProcurementController.PurchaseOrderReceiptRequest(ordered.version(),ordered.lines().getFirst().id(),
                2,"First delivery",List.of()));
        assertThat(first.status()).isEqualTo("PARTIALLY_RECEIVED");
        assertThat(first.receivedQuantity()).isEqualTo(2);
        assertThat(first.outstandingQuantity()).isEqualTo(3);
        assertThat(first.lines().getFirst().outstandingQuantity()).isEqualTo(3);
        int afterFirst=receiptSequence.get();
        var replay=service.receivePurchaseOrder(created.id(),"receipt-key-001",
            new ProcurementController.PurchaseOrderReceiptRequest(ordered.version(),ordered.lines().getFirst().id(),
                2,"First delivery",List.of()));
        assertThat(replay.receivedQuantity()).isEqualTo(2);
        assertThat(receiptSequence.get()).isEqualTo(afterFirst);

        assertThatThrownBy(()->service.receivePurchaseOrder(created.id(),"receipt-key-002",
            new ProcurementController.PurchaseOrderReceiptRequest(first.version(),first.lines().getFirst().id(),
                4,"Over receipt",List.of())))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error->assertThat(error.getStatusCode().value()).isEqualTo(409));
        assertThat(receiptSequence.get()).isEqualTo(afterFirst);

        var closed=service.receivePurchaseOrder(created.id(),"receipt-key-003",
            new ProcurementController.PurchaseOrderReceiptRequest(first.version(),first.lines().getFirst().id(),
                3,"Final delivery",List.of()));
        assertThat(closed.status()).isEqualTo("CLOSED");
        assertThat(closed.receivedQuantity()).isEqualTo(5);
        assertThat(closed.outstandingQuantity()).isZero();
        verify(receiving,times(2)).receive(eq(7L),eq(12L),eq("checker"),anyString(),any());
    }

    @Test
    void readOnlySupplierUsersCannotSeeTaxIdentifiersOrInternalNotesInDirectoryDetailOrAudit() {
        var request=new ProcurementController.SupplierWriteRequest(
            "Private Solar Supply", "Private Contact", "private@example.test", "1234567890",
            "Private Road", null, "Pune", "Maharashtra", "411001", "IN",
            "GSTIN", "27ABCDE1234F1Z5", "30 days", "Buyer-only negotiation note",
            null, "Create supplier with protected fields");
        var created=service.createSupplier(request);
        actor.set(vendor("reader",Set.of("SUPPLIER_VIEW")));

        var page=service.suppliers(null,"ACTIVE",0,20);
        var directoryRecord=page.items().stream().filter(item->item.id().equals(created.id())).findFirst().orElseThrow();
        var detail=service.supplier(created.id());

        assertThat(directoryRecord.taxIdentifierValue()).isNull();
        assertThat(directoryRecord.internalNotes()).isNull();
        assertThat(detail.supplier().taxIdentifierType()).isNull();
        assertThat(detail.supplier().taxIdentifierValue()).isNull();
        assertThat(detail.supplier().internalNotes()).isNull();
        assertThat(detail.auditHistory()).isNotEmpty();
        assertThat(detail.auditHistory().toString()).doesNotContain("27ABCDE1234F1Z5","Buyer-only negotiation note");
    }

    @Test
    void purchaseOrderCanBeCancelledBeforeItIsOrderedButNotAfterOrdering() {
        var supplier=service.createSupplier(supplierRequest("Solar Supply"));
        service.mapSupplierProduct(supplier.id(),new ProcurementController.SupplierProductRequest(
            101,"SUP-101",true,true,"Map approved supplier SKU"));
        var line=new ProcurementController.PurchaseOrderLineRequest(101,2,new BigDecimal("9.50"),null);
        var draft=service.createPurchaseOrder(orderRequest(supplier.id(),line));
        var cancelled=service.cancelPurchaseOrder(draft.id(),new ProcurementController.PurchaseOrderTransitionRequest(
            draft.version(),"Supplier quote withdrawn"));
        assertThat(cancelled.status()).isEqualTo("CANCELLED");

        var second=service.createPurchaseOrder(orderRequest(supplier.id(),line));
        var submitted=service.submitPurchaseOrder(second.id(),new ProcurementController.PurchaseOrderTransitionRequest(
            second.version(),"Submit second request"));
        actor.set(vendor("checker",actor.get().permissions()));
        var approved=service.approvePurchaseOrder(second.id(),new ProcurementController.PurchaseOrderTransitionRequest(
            submitted.version(),"Independent second approval"));
        var ordered=service.markPurchaseOrderOrdered(second.id(),new ProcurementController.PurchaseOrderTransitionRequest(
            approved.version(),"Second order issued"));
        assertThatThrownBy(()->service.cancelPurchaseOrder(ordered.id(),
            new ProcurementController.PurchaseOrderTransitionRequest(ordered.version(),"Too late")))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error->assertThat(error.getStatusCode().value()).isEqualTo(409));
        verifyNoInteractions(receiving);
    }

    @Test
    void concurrentReceiptAttemptsWithTheSameVersionCannotBothAcceptStock() throws Exception {
        var supplier=service.createSupplier(supplierRequest("Concurrent Supply"));
        service.mapSupplierProduct(supplier.id(),new ProcurementController.SupplierProductRequest(
            101,"SUP-RACE-101",true,true,"Map concurrent supplier SKU"));
        var line=new ProcurementController.PurchaseOrderLineRequest(101,5,new BigDecimal("10.00"),"Race panels");
        var created=service.createPurchaseOrder(orderRequest(supplier.id(),line));
        var submitted=service.submitPurchaseOrder(created.id(),new ProcurementController.PurchaseOrderTransitionRequest(
            created.version(),"Submit concurrent receipt test"));
        actor.set(vendor("checker",actor.get().permissions()));
        var approved=service.approvePurchaseOrder(created.id(),new ProcurementController.PurchaseOrderTransitionRequest(
            submitted.version(),"Approve concurrent receipt test"));
        var ordered=service.markPurchaseOrderOrdered(created.id(),new ProcurementController.PurchaseOrderTransitionRequest(
            approved.version(),"Order concurrent receipt test"));

        CountDownLatch ready=new CountDownLatch(2);
        CountDownLatch start=new CountDownLatch(1);
        ExecutorService workers=Executors.newFixedThreadPool(2);
        try {
            var transactionManager=new DataSourceTransactionManager(source);
            java.util.concurrent.Callable<Object> firstAttempt=()->{
                ready.countDown();
                if(!start.await(5,TimeUnit.SECONDS))throw new IllegalStateException("Concurrent receipt start gate timed out");
                try {
                    return new TransactionTemplate(transactionManager).execute(status -> (Object)service.receivePurchaseOrder(
                        created.id(),"receipt-race-001",new ProcurementController.PurchaseOrderReceiptRequest(
                            ordered.version(),ordered.lines().getFirst().id(),3,"First concurrent receipt",List.of())));
                } catch(ResponseStatusException denied) {
                    return denied;
                }
            };
            java.util.concurrent.Callable<Object> secondAttempt=()->{
                ready.countDown();
                if(!start.await(5,TimeUnit.SECONDS))throw new IllegalStateException("Concurrent receipt start gate timed out");
                try {
                    return new TransactionTemplate(transactionManager).execute(status -> (Object)service.receivePurchaseOrder(
                        created.id(),"receipt-race-002",new ProcurementController.PurchaseOrderReceiptRequest(
                            ordered.version(),ordered.lines().getFirst().id(),3,"Second concurrent receipt",List.of())));
                } catch(ResponseStatusException denied) {
                    return denied;
                }
            };
            Future<Object> first=workers.submit(firstAttempt);
            Future<Object> second=workers.submit(secondAttempt);
            assertThat(ready.await(5,TimeUnit.SECONDS)).isTrue();
            start.countDown();
            Object firstResult=first.get(15,TimeUnit.SECONDS);
            Object secondResult=second.get(15,TimeUnit.SECONDS);
            List<Object> outcomes=List.of(firstResult,secondResult);
            List<ResponseStatusException> rejected=outcomes.stream()
                .filter(ResponseStatusException.class::isInstance)
                .map(ResponseStatusException.class::cast).toList();
            assertThat(rejected).hasSize(1);
            assertThat(rejected.getFirst().getStatusCode().value()).isEqualTo(409);
            assertThat(outcomes.stream().filter(value->!(value instanceof ResponseStatusException))).hasSize(1);

            var finalOrder=service.purchaseOrder(created.id());
            assertThat(finalOrder.status()).isEqualTo("PARTIALLY_RECEIVED");
            assertThat(finalOrder.receivedQuantity()).isEqualTo(3);
            assertThat(finalOrder.outstandingQuantity()).isEqualTo(2);
            assertThat(finalOrder.version()).isEqualTo(ordered.version()+1);
            assertThat(receiptSequence.get()).isEqualTo(1);
            verify(receiving,times(1)).receive(eq(7L),eq(12L),eq("checker"),anyString(),any());
        } finally {
            start.countDown();
            workers.shutdownNow();
        }
    }

    @Test
    void supplierAndPurchaseOrderSelectorsDoNotCrossTenantOrBranchBoundaries() {
        jdbc.update("""
            INSERT INTO suppliers(id,tenant_id,name,status,version,created_by,updated_by,created_at,updated_at)
            VALUES('foreign-supplier',8,'Foreign supplier','ACTIVE',0,'other','other',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """);
        assertThatThrownBy(()->service.supplier("foreign-supplier"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error->assertThat(error.getStatusCode().value()).isEqualTo(404));

        var supplier=service.createSupplier(supplierRequest("Local supplier"));
        jdbc.update("INSERT INTO purchase_orders(id,tenant_id,branch_id,po_number,supplier_id,destination_type,currency,status,created_by,created_at,updated_at,version) VALUES('foreign-branch-po',7,99,'PO-FOREIGN','"+supplier.id()+"','BRANCH','INR','DRAFT','maker',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)");
        assertThatThrownBy(()->service.purchaseOrder("foreign-branch-po"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error->assertThat(error.getStatusCode().value()).isEqualTo(404));
        verifyNoInteractions(receiving);
    }

    private ProcurementController.SupplierWriteRequest supplierRequest(String name) {
        return new ProcurementController.SupplierWriteRequest(name,null,null,null,null,null,null,null,null,
            null,null,null,"30 days",null,null,"Supplier master data entered");
    }
    private ProcurementController.PurchaseOrderWriteRequest orderRequest(String supplierId,
            ProcurementController.PurchaseOrderLineRequest line) {
        return new ProcurementController.PurchaseOrderWriteRequest(supplierId,"BRANCH",null,null,
            "Procurement for branch",List.of(line),null,"Procurement request");
    }

    private void schema() {
        jdbc.execute("""
            CREATE TABLE branches(tenant_id BIGINT NOT NULL,id BIGINT NOT NULL,currency CHAR(3),PRIMARY KEY(tenant_id,id))
            """);
        jdbc.execute("""
            CREATE TABLE suppliers(id VARCHAR(36) PRIMARY KEY,tenant_id BIGINT NOT NULL,name VARCHAR(180),
              contact_name VARCHAR(120),email VARCHAR(254),phone VARCHAR(40),address_line1 VARCHAR(180),
              address_line2 VARCHAR(180),city VARCHAR(100),region VARCHAR(100),postal_code VARCHAR(30),
              country_code CHAR(2),tax_identifier_type VARCHAR(16),tax_identifier_value VARCHAR(64),
              payment_terms VARCHAR(100),internal_notes VARCHAR(2000),status VARCHAR(16),version BIGINT,
              created_by VARCHAR(100),updated_by VARCHAR(100),created_at TIMESTAMP,updated_at TIMESTAMP)
            """);
        jdbc.execute("""
            CREATE TABLE supplier_products(tenant_id BIGINT,supplier_id VARCHAR(36),product_id BIGINT,
              supplier_sku VARCHAR(100),preferred BOOLEAN,active BOOLEAN,created_by VARCHAR(100),
              updated_by VARCHAR(100),created_at TIMESTAMP,updated_at TIMESTAMP,
              PRIMARY KEY(tenant_id,supplier_id,product_id))
            """);
        jdbc.execute("""
            CREATE TABLE supplier_audit_events(id VARCHAR(36),tenant_id BIGINT,supplier_id VARCHAR(36),
              actor_username VARCHAR(100),event_type VARCHAR(32),reason VARCHAR(500),before_state CLOB,
              after_state CLOB,occurred_at TIMESTAMP)
            """);
        jdbc.execute("""
            CREATE TABLE warehouses(tenant_id BIGINT,branch_id BIGINT,id BIGINT,active BOOLEAN,
              PRIMARY KEY(tenant_id,branch_id,id))
            """);
        jdbc.execute("""
            CREATE TABLE purchase_orders(id VARCHAR(36) PRIMARY KEY,tenant_id BIGINT,branch_id BIGINT,
              po_number VARCHAR(40),supplier_id VARCHAR(36),destination_type VARCHAR(16),warehouse_id BIGINT,
              currency CHAR(3),expected_delivery_date DATE,notes VARCHAR(2000),status VARCHAR(24),
              created_by VARCHAR(100),submitted_by VARCHAR(100),approved_by VARCHAR(100),ordered_by VARCHAR(100),
              cancelled_by VARCHAR(100),cancellation_reason VARCHAR(500),created_at TIMESTAMP,updated_at TIMESTAMP,
              submitted_at TIMESTAMP,approved_at TIMESTAMP,ordered_at TIMESTAMP,cancelled_at TIMESTAMP,version BIGINT)
            """);
        jdbc.execute("""
            CREATE TABLE purchase_order_items(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,
              purchase_order_id VARCHAR(36),product_id BIGINT,product_sku VARCHAR(100),product_name VARCHAR(180),
              supplier_sku VARCHAR(100),ordered_quantity INT,received_quantity INT,unit_price DECIMAL(19,2),
              notes VARCHAR(500),created_at TIMESTAMP)
            """);
        jdbc.execute("""
            CREATE TABLE purchase_order_audit_events(id VARCHAR(36),tenant_id BIGINT,purchase_order_id VARCHAR(36),
              actor_username VARCHAR(100),event_type VARCHAR(32),reason VARCHAR(500),before_state CLOB,
              after_state CLOB,occurred_at TIMESTAMP)
            """);
        jdbc.execute("""
            CREATE TABLE purchase_order_receipt_allocations(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,
              branch_id BIGINT,purchase_order_id VARCHAR(36),purchase_order_item_id BIGINT,product_id BIGINT,
              inventory_receipt_id VARCHAR(36),quantity INT,command_key VARCHAR(80),command_hash CHAR(64),
              received_by VARCHAR(100),received_at TIMESTAMP)
            """);
    }
}
