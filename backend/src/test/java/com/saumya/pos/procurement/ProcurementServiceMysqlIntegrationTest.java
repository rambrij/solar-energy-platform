package com.saumya.pos.procurement;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.saumya.pos.catalog.CatalogService;
import com.saumya.pos.inventory.StockReceivingService;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.context.ApplicationEventPublisher;
import java.util.Optional;
import com.saumya.pos.inventory.internal.StockReceiptRepository;
import com.saumya.pos.inventory.internal.StockReceipt;
import com.saumya.pos.inventory.internal.InventoryReceiptSerialAssetRepository;
import com.saumya.pos.inventory.WarehouseInventoryService;
import com.saumya.pos.inventory.ProductSerialTrackingPolicy;
import com.saumya.pos.inventory.InventoryService;
import com.saumya.pos.retail.PosService;
import com.saumya.pos.security.AuthorizationContext;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * MySQL 8.4 integration coverage for the V10 procurement service against a clean,
 * migrated tenant schema. StockReceivingService remains the inventory boundary:
 * this test persists its accepted receipt contract in the same MySQL transaction
 * and verifies PO allocation, receipt FK, optimistic locking and replay behavior.
 */
class ProcurementServiceMysqlIntegrationTest {
    private static final long TENANT = 771001L;
    private static final long BRANCH = 771001L;
    private static final long PRODUCT = 771001L;
    private static final String MAKER = "mysql-procurement-maker";
    private static final String CHECKER = "mysql-procurement-checker";

    @Test
    void mysqlPurchaseOrderLifecyclePersistsReceiptsAndSerializesConcurrentCommands() throws Exception {
        withSchema((url, user, password, schema) -> {
            Flyway.configure()
                .dataSource(url, user, password)
                .locations("classpath:db/migration")
                .schemas(schema)
                .defaultSchema(schema)
                .createSchemas(false)
                .cleanDisabled(true)
                .load()
                .migrate();

            DataSource dataSource = new DriverManagerDataSource(url, user, password);
            JdbcTemplate jdbc = new JdbcTemplate(dataSource);
            seedTenant(jdbc);
            PlatformTransactionManager transactionManager = new DataSourceTransactionManager(dataSource);

            AtomicReference<AuthorizationContext.Context> current = new AtomicReference<>(makerContext());
            AuthorizationContext authorization = mock(AuthorizationContext.class);
            when(authorization.current()).thenAnswer(invocation -> current.get());

            CatalogService catalog = mock(CatalogService.class);
            when(catalog.product(eq(TENANT), eq(PRODUCT))).thenReturn(new CatalogService.ProductInfo(
                PRODUCT, "MYSQL-PO-PANEL", null, "MySQL Procurement Panel",
                new BigDecimal("100.00"), BigDecimal.ZERO, true, true));

            AtomicInteger acceptedReceipts = new AtomicInteger();
            StockReceivingService receiving = mock(StockReceivingService.class);
            when(receiving.receive(anyLong(), anyLong(), anyString(), anyString(),
                    any(StockReceivingService.Input.class)))
                .thenAnswer(invocation -> {
                    long tenant = invocation.getArgument(0);
                    long branch = invocation.getArgument(1);
                    String actor = invocation.getArgument(2);
                    String commandKey = invocation.getArgument(3);
                    StockReceivingService.Input input = invocation.getArgument(4);
                    String receiptId = UUID.randomUUID().toString();
                    Instant now = Instant.now();
                    jdbc.update("""
                        INSERT INTO inventory_receipts(
                            id,tenant_id,branch_id,product_id,quantity,actor,reason,command_key,
                            available_after,created_at
                        ) VALUES(?,?,?,?,?,?,?,?,?,?)
                        """, receiptId, tenant, branch, input.productId(), input.quantity(),
                        actor, input.reason(), commandKey, 100, Timestamp.from(now));
                    acceptedReceipts.incrementAndGet();
                    return new StockReceivingService.View(receiptId, input.productId(), input.quantity(),
                        100, actor, input.reason(), now, input.serialNumbers());
                });

            PosService pos = mock(PosService.class);
            when(pos.scope()).thenAnswer(invocation ->
                new PosService.Scope(TENANT, BRANCH, current.get().username()));

            ProcurementService service = new ProcurementService(
                jdbc, authorization, catalog, receiving, pos, new ObjectMapper(), Clock.systemUTC());

            SupplierView supplier = inTransaction(transactionManager, () ->
                service.createSupplier(supplierRequest()));
            inTransaction(transactionManager, () -> service.mapSupplierProduct(supplier.id(),
                new ProcurementController.SupplierProductRequest(
                    PRODUCT, "SUP-MYSQL-PANEL", true, true, "Map approved supplier SKU")));

            var line = new ProcurementController.PurchaseOrderLineRequest(
                PRODUCT, 5, new BigDecimal("100.00"), "Solar panels");
            PurchaseOrderView created = inTransaction(transactionManager, () ->
                service.createPurchaseOrder(orderRequest(supplier.id(), line)));
            assertThat(created.status()).isEqualTo("DRAFT");
            assertThat(created.receivedQuantity()).isZero();
            assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=?", Integer.class, TENANT)).isZero();
            verifyNoInteractions(receiving);

            PurchaseOrderView submitted = inTransaction(transactionManager, () ->
                service.submitPurchaseOrder(created.id(),
                    new ProcurementController.PurchaseOrderTransitionRequest(
                        created.version(), "Submit purchase order for independent review")));
            assertThat(submitted.status()).isEqualTo("SUBMITTED");

            assertThatThrownBy(() -> inTransaction(transactionManager, () ->
                service.approvePurchaseOrder(created.id(),
                    new ProcurementController.PurchaseOrderTransitionRequest(
                        submitted.version(), "Maker cannot approve own purchase order"))))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                    error -> assertThat(error.getStatusCode().value()).isEqualTo(403));

            assertThatThrownBy(() -> inTransaction(transactionManager, () ->
                service.setSupplierStatus(supplier.id(),
                    new ProcurementController.SupplierStatusRequest(
                        supplier.version(), false, "Cannot deactivate supplier with an open PO"))))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                    error -> assertThat(error.getStatusCode().value()).isEqualTo(409));

            current.set(checkerContext());
            PurchaseOrderView approved = inTransaction(transactionManager, () ->
                service.approvePurchaseOrder(created.id(),
                    new ProcurementController.PurchaseOrderTransitionRequest(
                        submitted.version(), "Independent checker approval")));
            assertThat(approved.status()).isEqualTo("APPROVED");

            PurchaseOrderView ordered = inTransaction(transactionManager, () ->
                service.markPurchaseOrderOrdered(created.id(),
                    new ProcurementController.PurchaseOrderTransitionRequest(
                        approved.version(), "Supplier order issued")));
            assertThat(ordered.status()).isEqualTo("ORDERED");
            assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=?", Integer.class, TENANT)).isZero();
            verifyNoInteractions(receiving);

            current.set(makerContext());
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService workers = Executors.newFixedThreadPool(2);
            Object firstResult;
            Object secondResult;
            try {
                Callable<Object> firstAttempt = receiptAttempt(
                    transactionManager, service, ordered, ready, start,
                    "mysql-po-race-001", "Concurrent receipt one");
                Callable<Object> secondAttempt = receiptAttempt(
                    transactionManager, service, ordered, ready, start,
                    "mysql-po-race-002", "Concurrent receipt two");
                Future<Object> first = workers.submit(firstAttempt);
                Future<Object> second = workers.submit(secondAttempt);
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
                start.countDown();
                firstResult = first.get(30, TimeUnit.SECONDS);
                secondResult = second.get(30, TimeUnit.SECONDS);
            } finally {
                start.countDown();
                workers.shutdownNow();
            }

            List<Object> outcomes = List.of(firstResult, secondResult);
            List<ResponseStatusException> rejected = outcomes.stream()
                .filter(ResponseStatusException.class::isInstance)
                .map(ResponseStatusException.class::cast)
                .toList();
            assertThat(rejected).hasSize(1);
            assertThat(rejected.getFirst().getStatusCode().value()).isEqualTo(409);
            PurchaseOrderView partial = outcomes.stream()
                .filter(PurchaseOrderView.class::isInstance)
                .map(PurchaseOrderView.class::cast)
                .findFirst()
                .orElseThrow();
            assertThat(partial.status()).isEqualTo("PARTIALLY_RECEIVED");
            assertThat(partial.receivedQuantity()).isEqualTo(3);
            assertThat(partial.outstandingQuantity()).isEqualTo(2);
            assertThat(acceptedReceipts.get()).isEqualTo(1);

            String acceptedKey = jdbc.queryForObject("""
                SELECT command_key FROM purchase_order_receipt_allocations
                WHERE tenant_id=? AND purchase_order_id=?
                """, String.class, TENANT, ordered.id());
            String acceptedReason = acceptedKey.endsWith("001")
                ? "Concurrent receipt one" : "Concurrent receipt two";
            PurchaseOrderView replay = inTransaction(transactionManager, () ->
                service.receivePurchaseOrder(ordered.id(), acceptedKey,
                    new ProcurementController.PurchaseOrderReceiptRequest(
                        ordered.version(), ordered.lines().getFirst().id(), 3,
                        acceptedReason, List.of())));
            assertThat(replay.receivedQuantity()).isEqualTo(3);
            assertThat(acceptedReceipts.get()).isEqualTo(1);

            PurchaseOrderView closed = inTransaction(transactionManager, () ->
                service.receivePurchaseOrder(ordered.id(), "mysql-po-final-003",
                    new ProcurementController.PurchaseOrderReceiptRequest(
                        partial.version(), partial.lines().getFirst().id(), 2,
                        "Final supplier delivery", List.of())));
            assertThat(closed.status()).isEqualTo("CLOSED");
            assertThat(closed.receivedQuantity()).isEqualTo(5);
            assertThat(closed.outstandingQuantity()).isZero();
            assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM inventory_receipts
                WHERE tenant_id=? AND branch_id=?
                """, Integer.class, TENANT, BRANCH)).isEqualTo(2);
            assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM purchase_order_receipt_allocations
                WHERE tenant_id=? AND purchase_order_id=?
                """, Integer.class, TENANT, ordered.id())).isEqualTo(2);
            List<String> orderAuditSnapshots = jdbc.queryForList("""
                SELECT after_state FROM purchase_order_audit_events
                WHERE tenant_id=? AND purchase_order_id=?
                """, String.class, TENANT, ordered.id());
            assertThat(orderAuditSnapshots).isNotEmpty();
            assertThat(orderAuditSnapshots)
                .allSatisfy(snapshot -> assertThat(snapshot).doesNotContain("eventType"));
            assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM inventory_ledger WHERE tenant_id=?
                """, Integer.class, TENANT)).isZero();
            verify(receiving, times(2)).receive(
                eq(TENANT), eq(BRANCH), eq(MAKER), anyString(), any(StockReceivingService.Input.class));
            verify(pos, times(2)).lockInventoryOutlet(any(PosService.Scope.class));

            SupplierView inactive = inTransaction(transactionManager, () ->
                service.setSupplierStatus(supplier.id(),
                    new ProcurementController.SupplierStatusRequest(
                        supplier.version(), false, "Supplier can be deactivated after all orders close")));
            assertThat(inactive.status()).isEqualTo("INACTIVE");
        });
    }


    @Test
    void mysqlWarehousePurchaseOrderReceiptUsesRealInventoryReceivingAndPostsStockOnlyOnce() throws Exception {
        withSchema((url, user, password, schema) -> {
            Flyway.configure()
                .dataSource(url, user, password)
                .locations("classpath:db/migration")
                .schemas(schema)
                .defaultSchema(schema)
                .createSchemas(false)
                .cleanDisabled(true)
                .load()
                .migrate();

            DataSource dataSource = new DriverManagerDataSource(url, user, password);
            JdbcTemplate jdbc = new JdbcTemplate(dataSource);
            seedTenant(jdbc);
            long warehouseId = seedWarehouse(jdbc);
            PlatformTransactionManager transactionManager = new DataSourceTransactionManager(dataSource);

            AtomicReference<AuthorizationContext.Context> current = new AtomicReference<>(makerContext());
            AuthorizationContext authorization = mock(AuthorizationContext.class);
            when(authorization.current()).thenAnswer(invocation -> current.get());

            CatalogService catalog = mock(CatalogService.class);
            when(catalog.product(eq(TENANT), eq(PRODUCT))).thenReturn(new CatalogService.ProductInfo(
                PRODUCT, "MYSQL-PO-WAREHOUSE-PANEL", null, "MySQL Warehouse Procurement Panel",
                new BigDecimal("100.00"), BigDecimal.ZERO, true, true));

            StockReceiptRepository receipts = mock(StockReceiptRepository.class);
            when(receipts.findByTenantAndBranchAndKey(anyLong(), anyLong(), anyString()))
                .thenReturn(Optional.empty());
            when(receipts.saveAndFlush(any(StockReceipt.class))).thenAnswer(invocation -> {
                StockReceipt receipt = invocation.getArgument(0);
                jdbc.update("""
                    INSERT INTO inventory_receipts(
                        id,tenant_id,branch_id,product_id,quantity,actor,reason,command_key,
                        available_after,created_at,location_type,warehouse_id
                    ) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)
                    """, receipt.id(), receipt.tenant(), receipt.branch(), receipt.product(),
                    receipt.quantity(), receipt.actor(), receipt.reason(), receipt.key(),
                    receipt.available(), Timestamp.from(receipt.created()), receipt.locationType(),
                    receipt.warehouseId());
                return receipt;
            });

            ProductSerialTrackingPolicy trackingPolicy = mock(ProductSerialTrackingPolicy.class);
            when(trackingPolicy.serialTrackingRequired(TENANT, BRANCH, MAKER, PRODUCT)).thenReturn(false);
            InventoryReceiptSerialAssetRepository serialAssets = mock(InventoryReceiptSerialAssetRepository.class);
            when(serialAssets.findByTenantAndBranchAndReceiptIdOrderByIdAsc(anyLong(), anyLong(), anyString()))
                .thenReturn(List.of());

            WarehouseInventoryService warehouseInventory = new WarehouseInventoryService(
                jdbc, authorization, Clock.systemUTC(), mock(ApplicationEventPublisher.class));
            StockReceivingService receiving = new StockReceivingService(
                receipts, mock(InventoryService.class), Clock.systemUTC(),
                trackingPolicy, serialAssets, jdbc, warehouseInventory);
            ReflectionTestUtils.setField(receiving, "authorization", authorization);

            ProcurementService service = new ProcurementService(
                jdbc, authorization, catalog, receiving, mock(PosService.class),
                new ObjectMapper(), Clock.systemUTC());

            SupplierView supplier = inTransaction(transactionManager, () ->
                service.createSupplier(supplierRequest()));
            inTransaction(transactionManager, () -> service.mapSupplierProduct(supplier.id(),
                new ProcurementController.SupplierProductRequest(
                    PRODUCT, "SUP-MYSQL-WH-PANEL", true, true, "Map warehouse supplier SKU")));

            var line = new ProcurementController.PurchaseOrderLineRequest(
                PRODUCT, 5, new BigDecimal("100.00"), "Warehouse solar panels");
            var orderRequest = new ProcurementController.PurchaseOrderWriteRequest(
                supplier.id(), "WAREHOUSE", warehouseId, null, "Warehouse receipt integration",
                List.of(line), null, "Create warehouse-directed purchase order");
            PurchaseOrderView created = inTransaction(transactionManager, () ->
                service.createPurchaseOrder(orderRequest));

            assertThat(created.status()).isEqualTo("DRAFT");
            assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM warehouse_inventory
                WHERE tenant_id=? AND warehouse_id=? AND product_id=?
                """, Integer.class, TENANT, warehouseId, PRODUCT)).isZero();
            assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=?", Integer.class, TENANT)).isZero();

            PurchaseOrderView submitted = inTransaction(transactionManager, () ->
                service.submitPurchaseOrder(created.id(),
                    new ProcurementController.PurchaseOrderTransitionRequest(
                        created.version(), "Submit for independent warehouse procurement approval")));
            assertThatThrownBy(() -> inTransaction(transactionManager, () ->
                service.approvePurchaseOrder(created.id(),
                    new ProcurementController.PurchaseOrderTransitionRequest(
                        submitted.version(), "Maker self-approval is prohibited"))))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                    error -> assertThat(error.getStatusCode().value()).isEqualTo(403));

            current.set(checkerContext());
            PurchaseOrderView approved = inTransaction(transactionManager, () ->
                service.approvePurchaseOrder(created.id(),
                    new ProcurementController.PurchaseOrderTransitionRequest(
                        submitted.version(), "Independent warehouse purchase approval")));
            PurchaseOrderView ordered = inTransaction(transactionManager, () ->
                service.markPurchaseOrderOrdered(created.id(),
                    new ProcurementController.PurchaseOrderTransitionRequest(
                        approved.version(), "Supplier order issued")));

            assertThat(ordered.status()).isEqualTo("ORDERED");
            assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM warehouse_inventory
                WHERE tenant_id=? AND warehouse_id=? AND product_id=?
                """, Integer.class, TENANT, warehouseId, PRODUCT)).isZero();
            assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=?", Integer.class, TENANT)).isZero();

            current.set(makerContext());
            long lineId = ordered.lines().getFirst().id();
            PurchaseOrderView partial = inTransaction(transactionManager, () ->
                service.receivePurchaseOrder(ordered.id(), "mysql-wh-receipt-001",
                    new ProcurementController.PurchaseOrderReceiptRequest(
                        ordered.version(), lineId, 2, "First warehouse delivery accepted", List.of())));
            assertThat(partial.status()).isEqualTo("PARTIALLY_RECEIVED");
            assertThat(partial.receivedQuantity()).isEqualTo(2);
            assertThat(partial.outstandingQuantity()).isEqualTo(3);
            assertThat(jdbc.queryForObject("""
                SELECT on_hand FROM warehouse_inventory
                WHERE tenant_id=? AND warehouse_id=? AND product_id=?
                """, Integer.class, TENANT, warehouseId, PRODUCT)).isEqualTo(2);
            assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM inventory_receipts
                WHERE tenant_id=? AND branch_id=? AND location_type='WAREHOUSE' AND warehouse_id=?
                """, Integer.class, TENANT, BRANCH, warehouseId)).isEqualTo(1);

            PurchaseOrderView replay = inTransaction(transactionManager, () ->
                service.receivePurchaseOrder(ordered.id(), "mysql-wh-receipt-001",
                    new ProcurementController.PurchaseOrderReceiptRequest(
                        ordered.version(), lineId, 2, "First warehouse delivery accepted", List.of())));
            assertThat(replay.receivedQuantity()).isEqualTo(2);
            assertThat(jdbc.queryForObject("""
                SELECT on_hand FROM warehouse_inventory
                WHERE tenant_id=? AND warehouse_id=? AND product_id=?
                """, Integer.class, TENANT, warehouseId, PRODUCT)).isEqualTo(2);
            assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=?", Integer.class, TENANT)).isEqualTo(1);

            assertThatThrownBy(() -> inTransaction(transactionManager, () ->
                service.receivePurchaseOrder(ordered.id(), "mysql-wh-over-receipt-01",
                    new ProcurementController.PurchaseOrderReceiptRequest(
                        partial.version(), lineId, 4, "Reject warehouse over-receipt", List.of()))))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                    error -> assertThat(error.getStatusCode().value()).isEqualTo(409));
            assertThat(jdbc.queryForObject("""
                SELECT on_hand FROM warehouse_inventory
                WHERE tenant_id=? AND warehouse_id=? AND product_id=?
                """, Integer.class, TENANT, warehouseId, PRODUCT)).isEqualTo(2);

            PurchaseOrderView closed = inTransaction(transactionManager, () ->
                service.receivePurchaseOrder(ordered.id(), "mysql-wh-receipt-002",
                    new ProcurementController.PurchaseOrderReceiptRequest(
                        partial.version(), lineId, 3, "Final warehouse delivery accepted", List.of())));
            assertThat(closed.status()).isEqualTo("CLOSED");
            assertThat(closed.receivedQuantity()).isEqualTo(5);
            assertThat(closed.outstandingQuantity()).isZero();
            assertThat(jdbc.queryForObject("""
                SELECT on_hand FROM warehouse_inventory
                WHERE tenant_id=? AND warehouse_id=? AND product_id=?
                """, Integer.class, TENANT, warehouseId, PRODUCT)).isEqualTo(5);
            assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM inventory_receipts
                WHERE tenant_id=? AND branch_id=? AND location_type='WAREHOUSE' AND warehouse_id=?
                """, Integer.class, TENANT, BRANCH, warehouseId)).isEqualTo(2);
            assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM purchase_order_receipt_allocations
                WHERE tenant_id=? AND purchase_order_id=?
                """, Integer.class, TENANT, closed.id())).isEqualTo(2);
            verify(receipts, times(2)).saveAndFlush(any(StockReceipt.class));
        });
    }

    private static long seedWarehouse(JdbcTemplate jdbc) {
        jdbc.update("""
            INSERT INTO warehouses(tenant_id,branch_id,code,name,active,created_by,updated_by,
                created_at,updated_at,version)
            VALUES(?,?,?,'Main Procurement Warehouse',TRUE,?,?,CURRENT_TIMESTAMP(6),CURRENT_TIMESTAMP(6),0)
            """, TENANT, BRANCH, "PROCUREMENT-MAIN", MAKER, MAKER);
        return jdbc.queryForObject("""
            SELECT id FROM warehouses WHERE tenant_id=? AND branch_id=? AND code=?
            """, Long.class, TENANT, BRANCH, "PROCUREMENT-MAIN");
    }

    private Callable<Object> receiptAttempt(PlatformTransactionManager manager,
            ProcurementService service, PurchaseOrderView order, CountDownLatch ready,
            CountDownLatch start, String commandKey, String reason) {
        return () -> {
            ready.countDown();
            if (!start.await(10, TimeUnit.SECONDS))
                throw new IllegalStateException("MySQL receipt concurrency start gate timed out");
            try {
                return inTransaction(manager, () -> service.receivePurchaseOrder(order.id(), commandKey,
                    new ProcurementController.PurchaseOrderReceiptRequest(
                        order.version(), order.lines().getFirst().id(), 3, reason, List.of())));
            } catch (ResponseStatusException rejected) {
                return rejected;
            }
        };
    }

    private ProcurementController.SupplierWriteRequest supplierRequest() {
        return new ProcurementController.SupplierWriteRequest(
            "MySQL Solar Supplier", null, null, null, null, null, null, null, null, null,
            null, null, "30 days", null, null, "Create supplier for MySQL lifecycle acceptance");
    }

    private ProcurementController.PurchaseOrderWriteRequest orderRequest(
            String supplierId, ProcurementController.PurchaseOrderLineRequest line) {
        return new ProcurementController.PurchaseOrderWriteRequest(
            supplierId, "BRANCH", null, null, "MySQL procurement acceptance",
            List.of(line), null, "Create MySQL purchase order");
    }

    private static AuthorizationContext.Context makerContext() {
        return new AuthorizationContext.Context(MAKER, TENANT, BRANCH, TENANT + ":" + MAKER,
            Set.of("SUPPLIER_VIEW","SUPPLIER_MANAGE","PRODUCT_VIEW","PURCHASE_ORDER_VIEW",
                "PURCHASE_ORDER_CREATE","PURCHASE_ORDER_UPDATE","PURCHASE_ORDER_SUBMIT",
                "PURCHASE_ORDER_APPROVE","PURCHASE_ORDER_ORDER","PURCHASE_ORDER_RECEIVE",
                "PURCHASE_ORDER_CANCEL","INVENTORY_RECEIVE"), false, false, true);
    }

    private static AuthorizationContext.Context checkerContext() {
        return new AuthorizationContext.Context(CHECKER, TENANT, BRANCH, TENANT + ":" + CHECKER,
            Set.of("PURCHASE_ORDER_VIEW","PURCHASE_ORDER_APPROVE","PURCHASE_ORDER_ORDER",
                "PURCHASE_ORDER_CANCEL"), false, false, true);
    }

    private static <T> T inTransaction(PlatformTransactionManager manager,
            java.util.function.Supplier<T> work) {
        return new TransactionTemplate(manager).execute(status -> work.get());
    }

    private static void seedTenant(JdbcTemplate jdbc) {
        jdbc.update("""
            INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status)
            VALUES(?,?,?,?,?)
            """, TENANT, "Procurement MySQL Tenant", "procurement-mysql-tenant",
            "Procurement MySQL Tenant", "ACTIVE");
        jdbc.update("""
            INSERT INTO branches(id,tenant_id,name,currency) VALUES(?,?,?,?)
            """, BRANCH, TENANT, "Procurement MySQL Branch", "INR");
        jdbc.update("""
            INSERT INTO users(id,username,password_hash,enabled)
            VALUES(?,?,?,TRUE),(?,?,?,TRUE)
            """, 771011L, MAKER, "unused-test-password-hash",
                771012L, CHECKER, "unused-test-password-hash");
        jdbc.update("""
            INSERT INTO employees(username,tenant_id,branch_id,enabled)
            VALUES(?,?,?,TRUE),(?,?,?,TRUE)
            """, MAKER, TENANT, BRANCH, CHECKER, TENANT, BRANCH);
        jdbc.update("""
            INSERT INTO products(id,tenant_id,sku,barcode,name,price,tax_rate,published)
            VALUES(?,?,?,?,?,?,?,TRUE)
            """, PRODUCT, TENANT, "MYSQL-PO-PANEL", null, "MySQL Procurement Panel",
                new BigDecimal("100.00"), BigDecimal.ZERO);
        jdbc.update("""
            INSERT INTO pos_stock_locations(
                tenant_id,branch_id,stock_location_id,location_code,display_name,active
            ) VALUES(?,?,?,'POS_DEFAULT','Procurement POS Stock',TRUE)
            """, TENANT, BRANCH, BRANCH);
    }

    private static void withSchema(SchemaWork work) throws Exception {
        String baseUrl = System.getenv("TEST_DB_URL");
        String user = System.getenv("TEST_DB_USER");
        String password = System.getenv("TEST_DB_PASSWORD");
        assumeTrue(baseUrl != null && baseUrl.startsWith("jdbc:mysql://"),
            "Procurement MySQL integration requires the MySQL 8.4 CI lane");
        String schema = "solar_proc_po_" + UUID.randomUUID().toString().replace("-", "");
        String serverUrl = baseUrl.substring(0, baseUrl.lastIndexOf('/') + 1);
        try (Connection admin = DriverManager.getConnection(baseUrl, user, password);
             Statement statement = admin.createStatement()) {
            statement.execute("CREATE DATABASE " + schema);
        }
        try {
            work.run(serverUrl + schema, user, password, schema);
        } finally {
            try (Connection admin = DriverManager.getConnection(baseUrl, user, password);
                 Statement statement = admin.createStatement()) {
                statement.execute("DROP DATABASE IF EXISTS " + schema);
            }
        }
    }

    @FunctionalInterface
    private interface SchemaWork {
        void run(String url, String user, String password, String schema) throws Exception;
    }
}
