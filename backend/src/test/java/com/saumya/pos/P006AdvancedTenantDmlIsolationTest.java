package com.saumya.pos;

import com.saumya.pos.isolation.TenantIsolationFixture;
import com.saumya.pos.isolation.ImmutableTenantAuditAssertions;
import com.saumya.pos.isolation.TenantIsolationFixture.Seed;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static com.saumya.pos.isolation.TenantIsolationFixture.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Adversarial database ownership tests for the later online-return and
 * serialized-inventory lifecycle tables. Both vendors have positive controls
 * before foreign-parent, orphan, null-tenant and tenant-substitution probes.
 */
@SpringBootTest(properties = {
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:p006-advanced-tenant-dml;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}",
    "spring.datasource.password=${TEST_DB_PASSWORD:}",
    "checkout.cleanup-enabled=false"
})
@ActiveProfiles("test")
@Transactional
class P006AdvancedTenantDmlIsolationTest {
    @Autowired JdbcTemplate db;
    @Autowired PasswordEncoder passwords;

    private Seed seed;
    private static final String ORDER_A = "p006-online-order-a";
    private static final String ORDER_B = "p006-online-order-b";
    private static final long BRANCH_A2 = 9_876_101L;
    private static final long BRANCH_B2 = 9_876_102L;
    private static final String RECEIPT_A = "p006-receipt-a";
    private static final String RECEIPT_B = "p006-receipt-b";
    private static final String TRANSFER_A = "p006-transfer-a";
    private static final String TRANSFER_B = "p006-transfer-b";

    @BeforeEach
    void seedDistinctVendorOrdersAndSecondBranches() {
        seed = new TenantIsolationFixture(db, passwords).seed();
        seedOrder(ORDER_A, VENDOR_A_TENANT, CUSTOMER_A_ID, "p006-order-a-key", "a".repeat(64));
        seedOrder(ORDER_B, VENDOR_B_TENANT, CUSTOMER_B_ID, "p006-order-b-key", "b".repeat(64));
        seedOrderItem(ORDER_A, VENDOR_A_TENANT, VENDOR_A_PRODUCT_ID);
        seedOrderItem(ORDER_B, VENDOR_B_TENANT, VENDOR_B_PRODUCT_ID);
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(?,?,?),(?,?,?)",
            BRANCH_A2, VENDOR_A_TENANT, "P006 Vendor A Transfer Branch",
            BRANCH_B2, VENDOR_B_TENANT, "P006 Vendor B Transfer Branch");
        seedReceipt(RECEIPT_A, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID, VENDOR_A, "p006-receipt-a-key");
        seedReceipt(RECEIPT_B, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B_PRODUCT_ID, VENDOR_B, "p006-receipt-b-key");
    }

    @Test
    void onlineReturnAggregateItemsAndEventsRejectForeignOrdersAndReturns() {
        String returnSql = """
            INSERT INTO online_returns(id,tenant_id,customer_id,order_id,idempotency_key,request_hash,reason,created_at)
            VALUES(?,?,?,?,?,?,?,CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_online_return_order same-tenant positive INSERT
        db.update(returnSql, "p006-return-a", VENDOR_A_TENANT, CUSTOMER_A_ID, ORDER_A,
            "p006-return-a-key", "1".repeat(64), "P006 same-tenant return A");
        db.update(returnSql, "p006-return-b", VENDOR_B_TENANT, CUSTOMER_B_ID, ORDER_B,
            "p006-return-b-key", "2".repeat(64), "P006 same-tenant return B");

        // REQUESTED rows exercise the nullable reviewer FK; approved rows
        // prove that a valid same-tenant reviewer can be persisted.
        assertThat(db.queryForObject("SELECT reviewed_by FROM online_returns WHERE tenant_id=? AND id=?",
            String.class, VENDOR_A_TENANT, "p006-return-a")).isNull();
        String reviewedReturn = """
            INSERT INTO online_returns(id,tenant_id,customer_id,order_id,idempotency_key,request_hash,reason,
                status,reviewed_by,review_reason,customer_message,created_at,reviewed_at)
            VALUES(?,?,?,?,?,?,'P006 reviewed return','APPROVED',?,? ,?,CURRENT_TIMESTAMP(6),CURRENT_TIMESTAMP(6))
            """;
        // FK-PROOF: fk_online_return_reviewer same-tenant positive INSERT
        db.update(reviewedReturn, "p006-reviewed-return-a", VENDOR_A_TENANT, CUSTOMER_A_ID, ORDER_A,
            "p006-reviewed-return-a-key", "7".repeat(64), VENDOR_A, "P006 same-tenant review", "P006 approved");
        db.update(reviewedReturn, "p006-reviewed-return-b", VENDOR_B_TENANT, CUSTOMER_B_ID, ORDER_B,
            "p006-reviewed-return-b-key", "8".repeat(64), VENDOR_B, "P006 same-tenant review", "P006 approved");
        // FK-PROOF: fk_online_return_reviewer foreign-parent INSERT
        rejects("online return reviewer foreign-parent INSERT", () -> db.update(reviewedReturn,
            "p006-reviewed-return-a-foreign", VENDOR_A_TENANT, CUSTOMER_A_ID, ORDER_A,
            "p006-reviewed-return-a-foreign-key", "9".repeat(64), VENDOR_B,
            "P006 foreign review", "P006 should reject foreign reviewer"));

        // FK-PROOF: fk_online_return_order foreign-parent INSERT
        rejects("online return aggregate foreign order", () -> db.update(returnSql,
            "p006-return-a-foreign-order", VENDOR_A_TENANT, CUSTOMER_A_ID, ORDER_B,
            "p006-return-a-foreign-order-key", "3".repeat(64), "Foreign order"));
        rejects("online return aggregate orphan order", () -> db.update(returnSql,
            "p006-return-a-orphan", VENDOR_A_TENANT, CUSTOMER_A_ID, "p006-missing-order",
            "p006-return-a-orphan-key", "4".repeat(64), "Orphan order"));
        rejects("online return aggregate null tenant", () -> db.update("""
            INSERT INTO online_returns(id,tenant_id,customer_id,order_id,idempotency_key,request_hash,reason,created_at)
            VALUES(?,NULL,?,?,?,?,?,CURRENT_TIMESTAMP)
            """, "p006-return-null-tenant", CUSTOMER_A_ID, ORDER_A,
            "p006-return-null-key", "5".repeat(64), "Null tenant"));
        rejects("online return aggregate duplicate tenant idempotency", () -> db.update(returnSql,
            "p006-return-a-duplicate", VENDOR_A_TENANT, CUSTOMER_A_ID, ORDER_A,
            "p006-return-a-key", "6".repeat(64), "Duplicate idempotency"));
        String itemSql = """
            INSERT INTO online_return_items(tenant_id,return_id,order_id,product_id,product_name,quantity)
            VALUES(?,?,?,?,?,1)
            """;
        // FK-PROOF: fk_online_return_item_return same-tenant positive INSERT
        // FK-PROOF: fk_online_return_item_order_line same-tenant positive INSERT
        db.update(itemSql, VENDOR_A_TENANT, "p006-return-a", ORDER_A, VENDOR_A_PRODUCT_ID, "P006 item snapshot A");
        db.update(itemSql, VENDOR_B_TENANT, "p006-return-b", ORDER_B, VENDOR_B_PRODUCT_ID, "P006 item snapshot B");
        // FK-PROOF: fk_online_return_order tenant-substitution UPDATE
        rejects("online return order tenant substitution", () -> db.update("""
            UPDATE online_returns SET tenant_id=?,customer_id=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, CUSTOMER_B_ID, VENDOR_A_TENANT, "p006-return-a"));
        // FK-PROOF: fk_online_return_reviewer tenant-substitution UPDATE
        rejects("online return reviewer tenant substitution", () -> db.update("""
            UPDATE online_returns SET tenant_id=?,customer_id=?,order_id=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, CUSTOMER_B_ID, ORDER_B, VENDOR_A_TENANT, "p006-reviewed-return-a"));
        // FK-PROOF: fk_online_return_order foreign-parent UPDATE
        rejects("online return UPDATE foreign order", () -> db.update(
            "UPDATE online_returns SET order_id=? WHERE tenant_id=? AND id=?",
            ORDER_B, VENDOR_A_TENANT, "p006-return-a"));
        // FK-PROOF: fk_online_return_reviewer foreign-parent UPDATE
        rejects("online return UPDATE foreign reviewer", () -> db.update("""
            UPDATE online_returns SET status='APPROVED',reviewed_by=?,review_reason='P006 review',
                customer_message='P006 reviewed',reviewed_at=CURRENT_TIMESTAMP(6)
            WHERE tenant_id=? AND id=?
            """, VENDOR_B, VENDOR_A_TENANT, "p006-return-a"));
        // FK-PROOF: fk_online_return_item_return foreign-parent INSERT
        rejects("online return item foreign return", () -> db.update(itemSql,
            VENDOR_A_TENANT, "p006-return-b", ORDER_A, VENDOR_A_PRODUCT_ID, "Foreign return"));
        // FK-PROOF: fk_online_return_item_order_line foreign-parent INSERT
        rejects("online return item foreign order", () -> db.update(itemSql,
            VENDOR_A_TENANT, "p006-return-a", ORDER_B, VENDOR_A_PRODUCT_ID, "Foreign order"));
        rejects("online return item foreign product/order line", () -> db.update(itemSql,
            VENDOR_A_TENANT, "p006-return-a", ORDER_A, VENDOR_B_PRODUCT_ID, "Foreign product"));
        rejects("online return item orphan return", () -> db.update(itemSql,
            VENDOR_A_TENANT, "p006-missing-return", ORDER_A, VENDOR_A_PRODUCT_ID, "Orphan return"));
        // FK-PROOF: fk_online_return_item_return tenant-substitution UPDATE
        rejects("online return item parent tenant substitution", () -> db.update("""
            UPDATE online_return_items SET tenant_id=?,order_id=?,product_id=?
            WHERE tenant_id=? AND return_id=?
            """, VENDOR_B_TENANT, ORDER_B, VENDOR_B_PRODUCT_ID,
            VENDOR_A_TENANT, "p006-return-a"));
        // FK-PROOF: fk_online_return_item_order_line tenant-substitution UPDATE
        rejects("online return item order-line tenant substitution", () -> db.update("""
            UPDATE online_return_items SET tenant_id=?,return_id=?,order_id=?
            WHERE tenant_id=? AND return_id=?
            """, VENDOR_B_TENANT, "p006-return-b", ORDER_B, VENDOR_A_TENANT, "p006-return-a"));
        // FK-PROOF: fk_online_return_item_return foreign-parent UPDATE
        rejects("online return item UPDATE foreign return", () -> db.update(
            "UPDATE online_return_items SET return_id=? WHERE tenant_id=? AND return_id=? AND product_id=?",
            "p006-return-b", VENDOR_A_TENANT, "p006-return-a", VENDOR_A_PRODUCT_ID));
        // FK-PROOF: fk_online_return_item_order_line foreign-parent UPDATE
        rejects("online return item UPDATE foreign order", () -> db.update(
            "UPDATE online_return_items SET order_id=? WHERE tenant_id=? AND return_id=? AND product_id=?",
            ORDER_B, VENDOR_A_TENANT, "p006-return-a", VENDOR_A_PRODUCT_ID));
        rejects("online return item UPDATE foreign order item product", () -> db.update(
            "UPDATE online_return_items SET product_id=? WHERE tenant_id=? AND return_id=? AND product_id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, "p006-return-a", VENDOR_A_PRODUCT_ID));

        String eventSql = """
            INSERT INTO online_return_events(tenant_id,return_id,actor_type,actor_id,event_type,customer_message,occurred_at)
            VALUES(?,?,'CUSTOMER',?,'REQUESTED','P006 event',CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_online_return_event_return same-tenant positive INSERT
        db.update(eventSql, VENDOR_A_TENANT, "p006-return-a", CUSTOMER_A);
        db.update(eventSql, VENDOR_B_TENANT, "p006-return-b", CUSTOMER_B);
        // FK-PROOF: fk_online_return_event_return foreign-parent INSERT
        rejects("online return event foreign parent", () -> db.update(eventSql,
            VENDOR_A_TENANT, "p006-return-b", CUSTOMER_A));
        rejects("online return event orphan parent", () -> db.update(eventSql,
            VENDOR_A_TENANT, "p006-missing-return", CUSTOMER_A));
        Long returnEventA = db.queryForObject(
            "SELECT id FROM online_return_events WHERE tenant_id=? AND return_id=? ORDER BY id LIMIT 1",
            Long.class, VENDOR_A_TENANT, "p006-return-a");
        rejects("online return event UPDATE foreign parent", () -> db.update(
            "UPDATE online_return_events SET return_id=? WHERE tenant_id=? AND id=?",
            "p006-return-b", VENDOR_A_TENANT, returnEventA));
        rejects("online return event UPDATE tenant substitution", () -> db.update(
            "UPDATE online_return_events SET tenant_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, returnEventA));
        // FK-PROOF: fk_online_return_event_return immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "online_return_events",
            "tenant_id=? AND id=?", VENDOR_A_TENANT, returnEventA);

        assertThat(db.queryForObject("SELECT COUNT(*) FROM online_returns WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(4);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM online_return_items WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM online_return_events
            WHERE tenant_id IN (?,?) AND customer_message='P006 event'
            """, Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
    }

    @Test
    void transferSerialPositionMovementAndShipmentInstallationLinksRejectForeignParents() {
        seedTransfer(TRANSFER_A, VENDOR_A_TENANT, VENDOR_A_BRANCH, BRANCH_A2,
            VENDOR_A_PRODUCT_ID, VENDOR_A, "p006-transfer-a-key");
        // FK-PROOF: fk_inventory_transfer_source_warehouse nullable-reference accepted
        assertThat(db.queryForObject("SELECT source_warehouse_id FROM inventory_transfers WHERE tenant_id=? AND id=?",
            Long.class, VENDOR_A_TENANT, TRANSFER_A)).isNull();
        // FK-PROOF: fk_inventory_transfer_destination_warehouse nullable-reference accepted
        assertThat(db.queryForObject("SELECT destination_warehouse_id FROM inventory_transfers WHERE tenant_id=? AND id=?",
            Long.class, VENDOR_A_TENANT, TRANSFER_A)).isNull();

        // Warehouse-to-warehouse transfer controls cover the composite
        // (tenant, branch, warehouse) parents independently of branch-only transfers.
        String warehouseSql = """
            INSERT INTO warehouses(tenant_id,branch_id,code,name,active,created_by,updated_by,
                created_at,updated_at,version)
            VALUES(?,?,?,'P006 FK warehouse',TRUE,?,?,CURRENT_TIMESTAMP(6),CURRENT_TIMESTAMP(6),0)
            """;
        db.update(warehouseSql, VENDOR_A_TENANT, VENDOR_A_BRANCH, "P006-WH-A", VENDOR_A, VENDOR_A);
        db.update(warehouseSql, VENDOR_A_TENANT, BRANCH_A2, "P006-WH-A2", VENDOR_A, VENDOR_A);
        db.update(warehouseSql, VENDOR_B_TENANT, VENDOR_B_BRANCH, "P006-WH-B", VENDOR_B, VENDOR_B);
        db.update(warehouseSql, VENDOR_B_TENANT, BRANCH_B2, "P006-WH-B2", VENDOR_B, VENDOR_B);
        Long warehouseA = db.queryForObject("SELECT id FROM warehouses WHERE tenant_id=? AND code='P006-WH-A'",
            Long.class, VENDOR_A_TENANT);
        Long warehouseA2 = db.queryForObject("SELECT id FROM warehouses WHERE tenant_id=? AND code='P006-WH-A2'",
            Long.class, VENDOR_A_TENANT);
        Long warehouseB = db.queryForObject("SELECT id FROM warehouses WHERE tenant_id=? AND code='P006-WH-B'",
            Long.class, VENDOR_B_TENANT);
        Long warehouseB2 = db.queryForObject("SELECT id FROM warehouses WHERE tenant_id=? AND code='P006-WH-B2'",
            Long.class, VENDOR_B_TENANT);
        String warehouseTransfer = """
            INSERT INTO inventory_transfers(id,tenant_id,command_key,source_type,source_warehouse_id,
                source_branch_id,destination_type,destination_warehouse_id,destination_branch_id,product_id,
                quantity,received_quantity,status,reason,created_by,approved_by,dispatched_by,completed_by,created_at)
            VALUES(?,?,?,'WAREHOUSE',?,?,'WAREHOUSE',?,?,?,1,0,'DRAFT','P006 warehouse transfer',?,?,?,?,CURRENT_TIMESTAMP(6))
            """;
        // FK-PROOF: fk_inventory_transfer_source_branch same-tenant positive INSERT
        // FK-PROOF: fk_inventory_transfer_destination_branch same-tenant positive INSERT
        // FK-PROOF: fk_inventory_transfer_source_warehouse same-tenant positive INSERT
        // FK-PROOF: fk_inventory_transfer_destination_warehouse same-tenant positive INSERT
        // FK-PROOF: fk_inventory_transfer_product same-tenant positive INSERT
        // FK-PROOF: fk_inventory_transfer_created_by same-tenant positive INSERT
        // FK-PROOF: fk_inventory_transfer_approved_by same-tenant positive INSERT
        // FK-PROOF: fk_inventory_transfer_dispatched_by same-tenant positive INSERT
        // FK-PROOF: fk_inventory_transfer_completed_by same-tenant positive INSERT
        db.update(warehouseTransfer, "p006-warehouse-transfer-a", VENDOR_A_TENANT, "p006-wh-transfer-a",
            warehouseA, VENDOR_A_BRANCH, warehouseA2, BRANCH_A2, VENDOR_A_PRODUCT_ID,
            VENDOR_A, VENDOR_A, VENDOR_A, VENDOR_A);
        // FK-PROOF: fk_inventory_transfer_source_branch foreign-parent INSERT
        rejects("inventory transfer foreign source branch INSERT", () -> db.update("""
            INSERT INTO inventory_transfers(id,tenant_id,command_key,source_type,source_warehouse_id,
                source_branch_id,destination_type,destination_warehouse_id,destination_branch_id,product_id,
                quantity,received_quantity,status,reason,created_by,created_at)
            VALUES('p006-transfer-foreign-source-branch',?,'p006-foreign-source-branch','BRANCH',NULL,?,
                'BRANCH',NULL,?,?,1,0,'DRAFT','P006 foreign source branch',?,CURRENT_TIMESTAMP(6))
            """, VENDOR_A_TENANT, VENDOR_B_BRANCH, BRANCH_A2, VENDOR_A_PRODUCT_ID, VENDOR_A));
        // FK-PROOF: fk_inventory_transfer_destination_branch foreign-parent INSERT
        rejects("inventory transfer foreign destination branch INSERT", () -> db.update("""
            INSERT INTO inventory_transfers(id,tenant_id,command_key,source_type,source_warehouse_id,
                source_branch_id,destination_type,destination_warehouse_id,destination_branch_id,product_id,
                quantity,received_quantity,status,reason,created_by,created_at)
            VALUES('p006-xdest-branch',?,'p006-foreign-destination-branch','BRANCH',NULL,?,
                'BRANCH',NULL,?,?,1,0,'DRAFT','P006 foreign destination branch',?,CURRENT_TIMESTAMP(6))
            """, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_B_BRANCH, VENDOR_A_PRODUCT_ID, VENDOR_A));
        // FK-PROOF: fk_inventory_transfer_source_warehouse foreign-parent INSERT
        rejects("inventory transfer foreign source warehouse INSERT", () -> db.update(warehouseTransfer,
            "p006-x-src-wh", VENDOR_A_TENANT, "p006-foreign-source-warehouse",
            warehouseB, VENDOR_A_BRANCH, warehouseA2, BRANCH_A2, VENDOR_A_PRODUCT_ID,
            VENDOR_A, VENDOR_A, VENDOR_A, VENDOR_A));
        // FK-PROOF: fk_inventory_transfer_destination_warehouse foreign-parent INSERT
        rejects("inventory transfer foreign destination warehouse INSERT", () -> db.update(warehouseTransfer,
            "p006-x-dst-wh", VENDOR_A_TENANT, "p006-foreign-destination-warehouse",
            warehouseA, VENDOR_A_BRANCH, warehouseB, BRANCH_A2, VENDOR_A_PRODUCT_ID,
            VENDOR_A, VENDOR_A, VENDOR_A, VENDOR_A));
        // FK-PROOF: fk_inventory_transfer_product foreign-parent INSERT
        rejects("inventory transfer foreign product INSERT", () -> db.update(warehouseTransfer,
            "p006-transfer-foreign-product", VENDOR_A_TENANT, "p006-foreign-product",
            warehouseA, VENDOR_A_BRANCH, warehouseA2, BRANCH_A2, VENDOR_B_PRODUCT_ID,
            VENDOR_A, VENDOR_A, VENDOR_A, VENDOR_A));
        // FK-PROOF: fk_inventory_transfer_created_by foreign-parent INSERT
        rejects("inventory transfer foreign creator INSERT", () -> db.update(warehouseTransfer,
            "p006-transfer-foreign-creator", VENDOR_A_TENANT, "p006-foreign-creator",
            warehouseA, VENDOR_A_BRANCH, warehouseA2, BRANCH_A2, VENDOR_A_PRODUCT_ID,
            VENDOR_B, VENDOR_A, VENDOR_A, VENDOR_A));
        // FK-PROOF: fk_inventory_transfer_approved_by foreign-parent INSERT
        rejects("inventory transfer foreign approver INSERT", () -> db.update(warehouseTransfer,
            "p006-transfer-foreign-approver", VENDOR_A_TENANT, "p006-foreign-approver",
            warehouseA, VENDOR_A_BRANCH, warehouseA2, BRANCH_A2, VENDOR_A_PRODUCT_ID,
            VENDOR_A, VENDOR_B, VENDOR_A, VENDOR_A));
        // FK-PROOF: fk_inventory_transfer_dispatched_by foreign-parent INSERT
        rejects("inventory transfer foreign dispatcher INSERT", () -> db.update(warehouseTransfer,
            "p006-transfer-foreign-dispatcher", VENDOR_A_TENANT, "p006-foreign-dispatcher",
            warehouseA, VENDOR_A_BRANCH, warehouseA2, BRANCH_A2, VENDOR_A_PRODUCT_ID,
            VENDOR_A, VENDOR_A, VENDOR_B, VENDOR_A));
        // FK-PROOF: fk_inventory_transfer_completed_by foreign-parent INSERT
        rejects("inventory transfer foreign completer INSERT", () -> db.update(warehouseTransfer,
            "p006-transfer-foreign-completer", VENDOR_A_TENANT, "p006-foreign-completer",
            warehouseA, VENDOR_A_BRANCH, warehouseA2, BRANCH_A2, VENDOR_A_PRODUCT_ID,
            VENDOR_A, VENDOR_A, VENDOR_A, VENDOR_B));

        // Optional approver/dispatcher/completer columns accept NULL and
        // same-tenant employees; foreign employees are rejected below.
        db.update("UPDATE inventory_transfers SET approved_by=? WHERE tenant_id=? AND id=?",
            VENDOR_A, VENDOR_A_TENANT, TRANSFER_A);
        assertThat(db.queryForObject("SELECT approved_by FROM inventory_transfers WHERE tenant_id=? AND id=?",
            String.class, VENDOR_A_TENANT, TRANSFER_A)).isEqualTo(VENDOR_A);
        db.update("UPDATE inventory_transfers SET approved_by=NULL WHERE tenant_id=? AND id=?",
            VENDOR_A_TENANT, TRANSFER_A);
        db.update("UPDATE inventory_transfers SET dispatched_by=? WHERE tenant_id=? AND id=?",
            VENDOR_A, VENDOR_A_TENANT, TRANSFER_A);
        assertThat(db.queryForObject("SELECT dispatched_by FROM inventory_transfers WHERE tenant_id=? AND id=?",
            String.class, VENDOR_A_TENANT, TRANSFER_A)).isEqualTo(VENDOR_A);
        db.update("UPDATE inventory_transfers SET dispatched_by=NULL WHERE tenant_id=? AND id=?",
            VENDOR_A_TENANT, TRANSFER_A);
        db.update("UPDATE inventory_transfers SET completed_by=? WHERE tenant_id=? AND id=?",
            VENDOR_A, VENDOR_A_TENANT, TRANSFER_A);
        assertThat(db.queryForObject("SELECT completed_by FROM inventory_transfers WHERE tenant_id=? AND id=?",
            String.class, VENDOR_A_TENANT, TRANSFER_A)).isEqualTo(VENDOR_A);
        db.update("UPDATE inventory_transfers SET completed_by=NULL WHERE tenant_id=? AND id=?",
            VENDOR_A_TENANT, TRANSFER_A);
        // FK-PROOF: fk_inventory_transfer_approved_by nullable-reference accepted
        assertThat(db.queryForObject("SELECT approved_by FROM inventory_transfers WHERE tenant_id=? AND id=?",
            String.class, VENDOR_A_TENANT, TRANSFER_A)).isNull();
        // FK-PROOF: fk_inventory_transfer_dispatched_by nullable-reference accepted
        assertThat(db.queryForObject("SELECT dispatched_by FROM inventory_transfers WHERE tenant_id=? AND id=?",
            String.class, VENDOR_A_TENANT, TRANSFER_A)).isNull();
        // FK-PROOF: fk_inventory_transfer_completed_by nullable-reference accepted
        assertThat(db.queryForObject("SELECT completed_by FROM inventory_transfers WHERE tenant_id=? AND id=?",
            String.class, VENDOR_A_TENANT, TRANSFER_A)).isNull();
        // FK-PROOF: fk_inventory_transfer_source_branch foreign-parent UPDATE
        rejects("inventory transfer UPDATE foreign source branch", () -> db.update(
            "UPDATE inventory_transfers SET source_branch_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_BRANCH, VENDOR_A_TENANT, TRANSFER_A));
        // FK-PROOF: fk_inventory_transfer_destination_branch foreign-parent UPDATE
        rejects("inventory transfer UPDATE foreign destination branch", () -> db.update(
            "UPDATE inventory_transfers SET destination_branch_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_BRANCH, VENDOR_A_TENANT, TRANSFER_A));
        // FK-PROOF: fk_inventory_transfer_product foreign-parent UPDATE
        rejects("inventory transfer UPDATE foreign product", () -> db.update(
            "UPDATE inventory_transfers SET product_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, TRANSFER_A));
        rejects("inventory transfer UPDATE tenant substitution", () -> db.update(
            "UPDATE inventory_transfers SET tenant_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, TRANSFER_A));
        // FK-PROOF: fk_inventory_transfer_created_by foreign-parent UPDATE
        rejects("inventory transfer UPDATE foreign creator", () -> db.update(
            "UPDATE inventory_transfers SET created_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, TRANSFER_A));
        // FK-PROOF: fk_inventory_transfer_approved_by foreign-parent UPDATE
        rejects("inventory transfer UPDATE foreign approver", () -> db.update(
            "UPDATE inventory_transfers SET approved_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, TRANSFER_A));
        // FK-PROOF: fk_inventory_transfer_dispatched_by foreign-parent UPDATE
        rejects("inventory transfer UPDATE foreign dispatcher", () -> db.update(
            "UPDATE inventory_transfers SET dispatched_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, TRANSFER_A));
        // FK-PROOF: fk_inventory_transfer_completed_by foreign-parent UPDATE
        rejects("inventory transfer UPDATE foreign completer", () -> db.update(
            "UPDATE inventory_transfers SET completed_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, TRANSFER_A));
        // FK-PROOF: fk_inventory_transfer_source_warehouse foreign-parent UPDATE
        rejects("inventory transfer UPDATE foreign source warehouse", () -> db.update(
            "UPDATE inventory_transfers SET source_warehouse_id=? WHERE tenant_id=? AND id=?",
            warehouseB, VENDOR_A_TENANT, "p006-warehouse-transfer-a"));
        // FK-PROOF: fk_inventory_transfer_destination_warehouse foreign-parent UPDATE
        rejects("inventory transfer UPDATE foreign destination warehouse", () -> db.update(
            "UPDATE inventory_transfers SET destination_warehouse_id=? WHERE tenant_id=? AND id=?",
            warehouseB, VENDOR_A_TENANT, "p006-warehouse-transfer-a"));
        // The previous failures leave the warehouse-transfer seed unchanged.
        // The two tenant-B reference rows below make every sibling edge valid for each substitution.
        // FK-PROOF: fk_inventory_transfer_source_branch tenant-substitution UPDATE
        rejects("inventory transfer source branch tenant substitution", () -> db.update("""
            UPDATE inventory_transfers SET tenant_id=?,source_type='BRANCH',source_warehouse_id=NULL,
                destination_branch_id=?,destination_warehouse_id=?,product_id=?,created_by=?,approved_by=?,dispatched_by=?,completed_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, BRANCH_B2, warehouseB2, VENDOR_B_PRODUCT_ID,
            VENDOR_B, VENDOR_B, VENDOR_B, VENDOR_B, VENDOR_A_TENANT, "p006-warehouse-transfer-a"));
        // FK-PROOF: fk_inventory_transfer_destination_branch tenant-substitution UPDATE
        rejects("inventory transfer destination branch tenant substitution", () -> db.update("""
            UPDATE inventory_transfers SET tenant_id=?,source_branch_id=?,source_warehouse_id=?,
                destination_type='BRANCH',destination_warehouse_id=NULL,product_id=?,created_by=?,approved_by=?,dispatched_by=?,completed_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, warehouseB, VENDOR_B_PRODUCT_ID,
            VENDOR_B, VENDOR_B, VENDOR_B, VENDOR_B, VENDOR_A_TENANT, "p006-warehouse-transfer-a"));
        // FK-PROOF: fk_inventory_transfer_source_warehouse tenant-substitution UPDATE
        rejects("inventory transfer source warehouse tenant substitution", () -> db.update("""
            UPDATE inventory_transfers SET tenant_id=?,source_branch_id=?,destination_branch_id=?,destination_warehouse_id=?,
                product_id=?,created_by=?,approved_by=?,dispatched_by=?,completed_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, BRANCH_B2, warehouseB2, VENDOR_B_PRODUCT_ID,
            VENDOR_B, VENDOR_B, VENDOR_B, VENDOR_B, VENDOR_A_TENANT, "p006-warehouse-transfer-a"));
        // FK-PROOF: fk_inventory_transfer_destination_warehouse tenant-substitution UPDATE
        rejects("inventory transfer destination warehouse tenant substitution", () -> db.update("""
            UPDATE inventory_transfers SET tenant_id=?,source_branch_id=?,source_warehouse_id=?,destination_branch_id=?,
                product_id=?,created_by=?,approved_by=?,dispatched_by=?,completed_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, warehouseB, BRANCH_B2, VENDOR_B_PRODUCT_ID,
            VENDOR_B, VENDOR_B, VENDOR_B, VENDOR_B, VENDOR_A_TENANT, "p006-warehouse-transfer-a"));
        // FK-PROOF: fk_inventory_transfer_product tenant-substitution UPDATE
        rejects("inventory transfer product tenant substitution", () -> db.update("""
            UPDATE inventory_transfers SET tenant_id=?,source_branch_id=?,source_warehouse_id=?,destination_branch_id=?,destination_warehouse_id=?,
                product_id=?,created_by=?,approved_by=?,dispatched_by=?,completed_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, warehouseB, BRANCH_B2, warehouseB2,
            VENDOR_A_PRODUCT_ID, VENDOR_B, VENDOR_B, VENDOR_B, VENDOR_B, VENDOR_A_TENANT, "p006-warehouse-transfer-a"));
        // FK-PROOF: fk_inventory_transfer_created_by tenant-substitution UPDATE
        rejects("inventory transfer creator tenant substitution", () -> db.update("""
            UPDATE inventory_transfers SET tenant_id=?,source_branch_id=?,source_warehouse_id=?,destination_branch_id=?,destination_warehouse_id=?,
                product_id=?,created_by=?,approved_by=?,dispatched_by=?,completed_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, warehouseB, BRANCH_B2, warehouseB2,
            VENDOR_B_PRODUCT_ID, VENDOR_A, VENDOR_B, VENDOR_B, VENDOR_B, VENDOR_A_TENANT, "p006-warehouse-transfer-a"));
        // FK-PROOF: fk_inventory_transfer_approved_by tenant-substitution UPDATE
        rejects("inventory transfer approver tenant substitution", () -> db.update("""
            UPDATE inventory_transfers SET tenant_id=?,source_branch_id=?,source_warehouse_id=?,destination_branch_id=?,destination_warehouse_id=?,
                product_id=?,created_by=?,approved_by=?,dispatched_by=?,completed_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, warehouseB, BRANCH_B2, warehouseB2,
            VENDOR_B_PRODUCT_ID, VENDOR_B, VENDOR_A, VENDOR_B, VENDOR_B, VENDOR_A_TENANT, "p006-warehouse-transfer-a"));
        // FK-PROOF: fk_inventory_transfer_dispatched_by tenant-substitution UPDATE
        rejects("inventory transfer dispatcher tenant substitution", () -> db.update("""
            UPDATE inventory_transfers SET tenant_id=?,source_branch_id=?,source_warehouse_id=?,destination_branch_id=?,destination_warehouse_id=?,
                product_id=?,created_by=?,approved_by=?,dispatched_by=?,completed_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, warehouseB, BRANCH_B2, warehouseB2,
            VENDOR_B_PRODUCT_ID, VENDOR_B, VENDOR_B, VENDOR_A, VENDOR_B, VENDOR_A_TENANT, "p006-warehouse-transfer-a"));
        // FK-PROOF: fk_inventory_transfer_completed_by tenant-substitution UPDATE
        rejects("inventory transfer completer tenant substitution", () -> db.update("""
            UPDATE inventory_transfers SET tenant_id=?,source_branch_id=?,source_warehouse_id=?,destination_branch_id=?,destination_warehouse_id=?,
                product_id=?,created_by=?,approved_by=?,dispatched_by=?,completed_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, warehouseB, BRANCH_B2, warehouseB2,
            VENDOR_B_PRODUCT_ID, VENDOR_B, VENDOR_B, VENDOR_B, VENDOR_A, VENDOR_A_TENANT, "p006-warehouse-transfer-a"));
        seedTransfer(TRANSFER_B, VENDOR_B_TENANT, VENDOR_B_BRANCH, BRANCH_B2,
            VENDOR_B_PRODUCT_ID, VENDOR_B, "p006-transfer-b-key");

        Long serialA = serialAssetId(VENDOR_A_TENANT, "P006-RECEIVED-A-001");
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "inventory_receipt_serial_assets",
            "tenant_id=? AND id=?", VENDOR_A_TENANT, serialA);
        Long serialB = serialAssetId(VENDOR_B_TENANT, "P006-RECEIVED-B-001");

        String positionSql = """
            INSERT INTO inventory_serial_asset_positions(tenant_id,serial_asset_id,product_id,location_type,
                branch_id,warehouse_id,status,reserved_transfer_id,in_transit_transfer_id,updated_at)
            VALUES(?,?,?,'BRANCH',?,NULL,'AVAILABLE',NULL,NULL,CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_inventory_serial_asset_position_source same-tenant positive INSERT
        // FK-PROOF: fk_inventory_serial_asset_position_branch same-tenant positive INSERT
        db.update(positionSql, VENDOR_A_TENANT, serialA, VENDOR_A_PRODUCT_ID, VENDOR_A_BRANCH);
        db.update(positionSql, VENDOR_B_TENANT, serialB, VENDOR_B_PRODUCT_ID, VENDOR_B_BRANCH);
        // FK-PROOF: fk_inventory_serial_asset_position_warehouse nullable-reference accepted
        assertThat(db.queryForObject("SELECT warehouse_id FROM inventory_serial_asset_positions WHERE tenant_id=? AND serial_asset_id=?",
            Long.class, VENDOR_A_TENANT, serialA)).isNull();
        // FK-PROOF: fk_inventory_serial_asset_position_reserved_transfer nullable-reference accepted
        assertThat(db.queryForObject("SELECT reserved_transfer_id FROM inventory_serial_asset_positions WHERE tenant_id=? AND serial_asset_id=?",
            String.class, VENDOR_A_TENANT, serialA)).isNull();
        // FK-PROOF: fk_inventory_serial_asset_position_transit_transfer nullable-reference accepted
        assertThat(db.queryForObject("SELECT in_transit_transfer_id FROM inventory_serial_asset_positions WHERE tenant_id=? AND serial_asset_id=?",
            String.class, VENDOR_A_TENANT, serialA)).isNull();

        // A second received serial can be held in a tenant-owned warehouse.
        db.update("""
            INSERT INTO inventory_receipts(id,tenant_id,branch_id,product_id,quantity,actor,reason,
                command_key,available_after,created_at)
            VALUES('p006-receipt-a-warehouse',?,?,?,1,?,'P006 warehouse serial receipt',
                'p006-receipt-a-warehouse-key',1,CURRENT_TIMESTAMP)
            """, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID, VENDOR_A);
        db.update("""
            INSERT INTO inventory_receipt_serial_assets(tenant_id,branch_id,receipt_id,product_id,serial_number,recorded_by)
            VALUES(?,?,?,?,?,?)
            """, VENDOR_A_TENANT, VENDOR_A_BRANCH, "p006-receipt-a-warehouse",
            VENDOR_A_PRODUCT_ID, "P006-RECEIVED-A-WH-001", VENDOR_A);
        Long serialWarehouseA = serialAssetId(VENDOR_A_TENANT, "P006-RECEIVED-A-WH-001");
        db.update("""
            INSERT INTO inventory_receipts(id,tenant_id,branch_id,product_id,quantity,actor,reason,
                command_key,available_after,created_at)
            VALUES(?,?,?,?,1,?,'P006 serial-position FK controls',?,1,CURRENT_TIMESTAMP)
            """, "p006-position-proof-a", VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID,
            VENDOR_A, "p006-position-proof-a-key");
        db.update("""
            INSERT INTO inventory_receipts(id,tenant_id,branch_id,product_id,quantity,actor,reason,
                command_key,available_after,created_at)
            VALUES(?,?,?,?,1,?,'P006 serial-position FK controls',?,1,CURRENT_TIMESTAMP)
            """, "p006-position-proof-b", VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B_PRODUCT_ID,
            VENDOR_B, "p006-position-proof-b-key");
        db.update("""
            INSERT INTO inventory_receipt_serial_assets(tenant_id,branch_id,receipt_id,product_id,serial_number,recorded_by)
            VALUES(?,?,?,?,?,?),(?,?,?,?,?,?),(?,?,?,?,?,?),(?,?,?,?,?,?),(?,?,?,?,?,?),(?,?,?,?,?,?),(?,?,?,?,?,?)
            """,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, "p006-position-proof-a", VENDOR_A_PRODUCT_ID,
                "P006-POS-BRANCH-INSERT-A", VENDOR_A,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, "p006-position-proof-a", VENDOR_A_PRODUCT_ID,
                "P006-POS-WAREHOUSE-INSERT-A", VENDOR_A,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, "p006-position-proof-a", VENDOR_A_PRODUCT_ID,
                "P006-POS-RESERVED-POSITIVE-A", VENDOR_A,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, "p006-position-proof-a", VENDOR_A_PRODUCT_ID,
                "P006-POS-RESERVED-FOREIGN-A", VENDOR_A,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, "p006-position-proof-a", VENDOR_A_PRODUCT_ID,
                "P006-POS-TRANSIT-POSITIVE-A", VENDOR_A,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, "p006-position-proof-a", VENDOR_A_PRODUCT_ID,
                "P006-POS-TRANSIT-FOREIGN-A", VENDOR_A,
            VENDOR_B_TENANT, VENDOR_B_BRANCH, "p006-position-proof-b", VENDOR_B_PRODUCT_ID,
                "P006-POS-TENANT-SUB-B", VENDOR_B);
        Long serialBranchInsertA = serialAssetId(VENDOR_A_TENANT, "P006-POS-BRANCH-INSERT-A");
        Long serialWarehouseInsertA = serialAssetId(VENDOR_A_TENANT, "P006-POS-WAREHOUSE-INSERT-A");
        Long serialReservedPositiveA = serialAssetId(VENDOR_A_TENANT, "P006-POS-RESERVED-POSITIVE-A");
        Long serialReservedForeignA = serialAssetId(VENDOR_A_TENANT, "P006-POS-RESERVED-FOREIGN-A");
        Long serialTransitPositiveA = serialAssetId(VENDOR_A_TENANT, "P006-POS-TRANSIT-POSITIVE-A");
        Long serialTransitForeignA = serialAssetId(VENDOR_A_TENANT, "P006-POS-TRANSIT-FOREIGN-A");
        Long serialPositionBSub = serialAssetId(VENDOR_B_TENANT, "P006-POS-TENANT-SUB-B");
        String warehousePositionSql = """
            INSERT INTO inventory_serial_asset_positions(tenant_id,serial_asset_id,product_id,location_type,
                branch_id,warehouse_id,status,reserved_transfer_id,in_transit_transfer_id,updated_at)
            VALUES(?,?,?,'WAREHOUSE',?,?,'AVAILABLE',NULL,NULL,CURRENT_TIMESTAMP(6))
            """;
        // FK-PROOF: fk_inventory_serial_asset_position_warehouse same-tenant positive INSERT
        db.update(warehousePositionSql, VENDOR_A_TENANT, serialWarehouseA, VENDOR_A_PRODUCT_ID,
            VENDOR_A_BRANCH, warehouseA);
        // FK-PROOF: fk_inventory_serial_asset_position_warehouse foreign-parent UPDATE
        rejects("serial position UPDATE foreign warehouse", () -> db.update(
            "UPDATE inventory_serial_asset_positions SET warehouse_id=? WHERE tenant_id=? AND serial_asset_id=?",
            warehouseB, VENDOR_A_TENANT, serialWarehouseA));
        String reservedPositionSql = """
            INSERT INTO inventory_serial_asset_positions(tenant_id,serial_asset_id,product_id,location_type,
                branch_id,warehouse_id,status,reserved_transfer_id,in_transit_transfer_id,updated_at)
            VALUES(?,?,?,'BRANCH',?,NULL,'RESERVED',?,NULL,CURRENT_TIMESTAMP(6))
            """;
        // FK-PROOF: fk_inventory_serial_asset_position_reserved_transfer same-tenant positive INSERT
        db.update(reservedPositionSql, VENDOR_A_TENANT, serialReservedPositiveA, VENDOR_A_PRODUCT_ID,
            VENDOR_A_BRANCH, TRANSFER_A);
        String transitPositionSql = """
            INSERT INTO inventory_serial_asset_positions(tenant_id,serial_asset_id,product_id,location_type,
                branch_id,warehouse_id,status,reserved_transfer_id,in_transit_transfer_id,updated_at)
            VALUES(?,?,?,'IN_TRANSIT',?,NULL,'IN_TRANSIT',NULL,?,CURRENT_TIMESTAMP(6))
            """;
        // FK-PROOF: fk_inventory_serial_asset_position_transit_transfer same-tenant positive INSERT
        db.update(transitPositionSql, VENDOR_A_TENANT, serialTransitPositiveA, VENDOR_A_PRODUCT_ID,
            VENDOR_A_BRANCH, TRANSFER_A);
        // FK-PROOF: fk_inventory_serial_asset_position_warehouse foreign-parent INSERT
        rejects("serial position INSERT foreign warehouse", () -> db.update(warehousePositionSql,
            VENDOR_A_TENANT, serialWarehouseInsertA, VENDOR_A_PRODUCT_ID, VENDOR_A_BRANCH, warehouseB));
        // FK-PROOF: fk_inventory_serial_asset_position_reserved_transfer foreign-parent INSERT
        rejects("serial position INSERT foreign reserved transfer", () -> db.update(reservedPositionSql,
            VENDOR_A_TENANT, serialReservedForeignA, VENDOR_A_PRODUCT_ID, VENDOR_A_BRANCH, TRANSFER_B));
        // FK-PROOF: fk_inventory_serial_asset_position_transit_transfer foreign-parent INSERT
        rejects("serial position INSERT foreign transit transfer", () -> db.update(transitPositionSql,
            VENDOR_A_TENANT, serialTransitForeignA, VENDOR_A_PRODUCT_ID, VENDOR_A_BRANCH, TRANSFER_B));
        db.update("UPDATE inventory_serial_asset_positions SET status='RESERVED',reserved_transfer_id=? WHERE tenant_id=? AND serial_asset_id=?",
            TRANSFER_A, VENDOR_A_TENANT, serialA);
        assertThat(db.queryForObject("SELECT reserved_transfer_id FROM inventory_serial_asset_positions WHERE tenant_id=? AND serial_asset_id=?",
            String.class, VENDOR_A_TENANT, serialA)).isEqualTo(TRANSFER_A);
        db.update("UPDATE inventory_serial_asset_positions SET status='AVAILABLE',reserved_transfer_id=NULL WHERE tenant_id=? AND serial_asset_id=?",
            VENDOR_A_TENANT, serialA);
        assertThat(db.queryForObject("SELECT reserved_transfer_id FROM inventory_serial_asset_positions WHERE tenant_id=? AND serial_asset_id=?",
            String.class, VENDOR_A_TENANT, serialA)).isNull();
        db.update("UPDATE inventory_serial_asset_positions SET status='IN_TRANSIT',location_type='IN_TRANSIT',in_transit_transfer_id=? WHERE tenant_id=? AND serial_asset_id=?",
            TRANSFER_A, VENDOR_A_TENANT, serialA);
        assertThat(db.queryForObject("SELECT in_transit_transfer_id FROM inventory_serial_asset_positions WHERE tenant_id=? AND serial_asset_id=?",
            String.class, VENDOR_A_TENANT, serialA)).isEqualTo(TRANSFER_A);
        db.update("UPDATE inventory_serial_asset_positions SET status='AVAILABLE',location_type='BRANCH',in_transit_transfer_id=NULL WHERE tenant_id=? AND serial_asset_id=?",
            VENDOR_A_TENANT, serialA);
        // FK-PROOF: fk_inventory_serial_asset_position_transit_transfer foreign-parent UPDATE
        rejects("serial position UPDATE foreign transit transfer", () -> db.update(
            "UPDATE inventory_serial_asset_positions SET status='IN_TRANSIT',location_type='IN_TRANSIT',in_transit_transfer_id=? WHERE tenant_id=? AND serial_asset_id=?",
            TRANSFER_B, VENDOR_A_TENANT, serialA));

        // FK-PROOF: fk_inventory_serial_asset_position_source foreign-parent INSERT
        rejects("serial position foreign source asset", () -> db.update(positionSql,
            VENDOR_A_TENANT, serialB, VENDOR_A_PRODUCT_ID, VENDOR_A_BRANCH));
        // FK-PROOF: fk_inventory_serial_asset_position_branch foreign-parent INSERT
        rejects("serial position foreign branch", () -> db.update(positionSql,
            VENDOR_A_TENANT, serialBranchInsertA, VENDOR_A_PRODUCT_ID, VENDOR_B_BRANCH));
        rejects("serial position foreign product", () -> db.update(positionSql,
            VENDOR_A_TENANT, serialA, VENDOR_B_PRODUCT_ID, VENDOR_A_BRANCH));
        rejects("serial position null tenant", () -> db.update("""
            INSERT INTO inventory_serial_asset_positions(tenant_id,serial_asset_id,product_id,location_type,
                branch_id,warehouse_id,status,reserved_transfer_id,in_transit_transfer_id,updated_at)
            VALUES(NULL,?,?, 'BRANCH',?,NULL,'AVAILABLE',NULL,NULL,CURRENT_TIMESTAMP)
            """, serialA, VENDOR_A_PRODUCT_ID, VENDOR_A_BRANCH));
        // FK-PROOF: fk_inventory_serial_asset_position_source tenant-substitution UPDATE
        rejects("serial position source tenant substitution", () -> db.update("""
            UPDATE inventory_serial_asset_positions SET tenant_id=?,branch_id=?,location_type='BRANCH',
                warehouse_id=NULL,status='AVAILABLE',reserved_transfer_id=NULL,in_transit_transfer_id=NULL
            WHERE tenant_id=? AND serial_asset_id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_A_TENANT, serialA));
        // FK-PROOF: fk_inventory_serial_asset_position_branch tenant-substitution UPDATE
        rejects("serial position branch tenant substitution", () -> db.update("""
            UPDATE inventory_serial_asset_positions SET tenant_id=?,serial_asset_id=?,product_id=?,branch_id=?,
                location_type='BRANCH',warehouse_id=NULL,status='AVAILABLE',reserved_transfer_id=NULL,in_transit_transfer_id=NULL
            WHERE tenant_id=? AND serial_asset_id=?
            """, VENDOR_B_TENANT, serialPositionBSub, VENDOR_B_PRODUCT_ID, VENDOR_A_BRANCH,
            VENDOR_A_TENANT, serialA));
        // FK-PROOF: fk_inventory_serial_asset_position_warehouse tenant-substitution UPDATE
        rejects("serial position warehouse tenant substitution", () -> db.update("""
            UPDATE inventory_serial_asset_positions SET tenant_id=?,serial_asset_id=?,product_id=?,branch_id=?,
                location_type='WAREHOUSE',warehouse_id=?,status='AVAILABLE',reserved_transfer_id=NULL,in_transit_transfer_id=NULL
            WHERE tenant_id=? AND serial_asset_id=?
            """, VENDOR_B_TENANT, serialPositionBSub, VENDOR_B_PRODUCT_ID, VENDOR_B_BRANCH, warehouseA,
            VENDOR_A_TENANT, serialA));
        // FK-PROOF: fk_inventory_serial_asset_position_reserved_transfer tenant-substitution UPDATE
        rejects("serial position reserved transfer tenant substitution", () -> db.update("""
            UPDATE inventory_serial_asset_positions SET tenant_id=?,serial_asset_id=?,product_id=?,branch_id=?,
                location_type='BRANCH',warehouse_id=NULL,status='RESERVED',reserved_transfer_id=?,in_transit_transfer_id=NULL
            WHERE tenant_id=? AND serial_asset_id=?
            """, VENDOR_B_TENANT, serialPositionBSub, VENDOR_B_PRODUCT_ID, VENDOR_B_BRANCH, TRANSFER_A,
            VENDOR_A_TENANT, serialA));
        // FK-PROOF: fk_inventory_serial_asset_position_transit_transfer tenant-substitution UPDATE
        rejects("serial position transit transfer tenant substitution", () -> db.update("""
            UPDATE inventory_serial_asset_positions SET tenant_id=?,serial_asset_id=?,product_id=?,branch_id=?,
                location_type='IN_TRANSIT',warehouse_id=NULL,status='IN_TRANSIT',reserved_transfer_id=NULL,in_transit_transfer_id=?
            WHERE tenant_id=? AND serial_asset_id=?
            """, VENDOR_B_TENANT, serialPositionBSub, VENDOR_B_PRODUCT_ID, VENDOR_B_BRANCH, TRANSFER_A,
            VENDOR_A_TENANT, serialA));
        // FK-PROOF: fk_inventory_serial_asset_position_source foreign-parent UPDATE
        rejects("serial position UPDATE foreign serial asset", () -> db.update(
            "UPDATE inventory_serial_asset_positions SET serial_asset_id=? WHERE tenant_id=? AND serial_asset_id=?",
            serialB, VENDOR_A_TENANT, serialA));
        // FK-PROOF: fk_inventory_serial_asset_position_branch foreign-parent UPDATE
        rejects("serial position UPDATE foreign branch", () -> db.update(
            "UPDATE inventory_serial_asset_positions SET branch_id=? WHERE tenant_id=? AND serial_asset_id=?",
            VENDOR_B_BRANCH, VENDOR_A_TENANT, serialA));
        rejects("serial position UPDATE foreign product", () -> db.update(
            "UPDATE inventory_serial_asset_positions SET product_id=? WHERE tenant_id=? AND serial_asset_id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, serialA));
        // FK-PROOF: fk_inventory_serial_asset_position_reserved_transfer foreign-parent UPDATE
        rejects("serial position UPDATE foreign reserved transfer", () -> db.update("""
            UPDATE inventory_serial_asset_positions SET status='RESERVED',location_type='BRANCH',
                reserved_transfer_id=? WHERE tenant_id=? AND serial_asset_id=?
            """, TRANSFER_B, VENDOR_A_TENANT, serialA));

        String transferEventSql = """
            INSERT INTO inventory_transfer_events(id,tenant_id,transfer_id,event_type,actor_username,
                quantity,is_final,command_key,detail,occurred_at)
            VALUES(?,?,?,'CREATED',?,1,FALSE,?,'P006 transfer event',CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_inventory_transfer_event_transfer same-tenant positive INSERT
        // FK-PROOF: fk_inventory_transfer_event_actor same-tenant positive INSERT
        db.update(transferEventSql, "p006-transfer-event-a", VENDOR_A_TENANT, TRANSFER_A, VENDOR_A, "p006-event-a");
        db.update(transferEventSql, "p006-transfer-event-b", VENDOR_B_TENANT, TRANSFER_B, VENDOR_B, "p006-event-b");
        // FK-PROOF: fk_inventory_transfer_event_transfer foreign-parent INSERT
        rejects("transfer event foreign aggregate", () -> db.update(transferEventSql,
            "p006-transfer-event-a-foreign", VENDOR_A_TENANT, TRANSFER_B, VENDOR_A, "p006-event-a-foreign"));
        // FK-PROOF: fk_inventory_transfer_event_actor foreign-parent INSERT
        rejects("transfer event foreign actor", () -> db.update(transferEventSql,
            "p006-transfer-event-a-actor", VENDOR_A_TENANT, TRANSFER_A, VENDOR_B, "p006-event-a-actor"));
        rejects("transfer event UPDATE foreign transfer", () -> db.update(
            "UPDATE inventory_transfer_events SET transfer_id=? WHERE tenant_id=? AND id=?",
            TRANSFER_B, VENDOR_A_TENANT, "p006-transfer-event-a"));
        rejects("transfer event UPDATE foreign actor", () -> db.update(
            "UPDATE inventory_transfer_events SET actor_username=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, "p006-transfer-event-a"));
        // FK-PROOF: fk_inventory_transfer_event_transfer immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_inventory_transfer_event_actor immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "inventory_transfer_events",
            "tenant_id=? AND id=?", VENDOR_A_TENANT, "p006-transfer-event-a");

        String movementSql = """
            INSERT INTO inventory_transfer_movements(id,tenant_id,transfer_id,location_type,warehouse_id,
                branch_id,product_id,movement_type,quantity_delta,movement_key,actor_username,occurred_at)
            VALUES(?,?,?,'BRANCH',NULL,? ,?,'DISPATCH_OUT',-1,?,?,CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_inventory_transfer_movement_transfer same-tenant positive INSERT
        // FK-PROOF: fk_inventory_transfer_movement_branch same-tenant positive INSERT
        // FK-PROOF: fk_inventory_transfer_movement_product same-tenant positive INSERT
        // FK-PROOF: fk_inventory_transfer_movement_actor same-tenant positive INSERT
        db.update(movementSql, "p006-transfer-movement-a", VENDOR_A_TENANT, TRANSFER_A,
            VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID, "p006-movement-a", VENDOR_A);
        db.update(movementSql, "p006-transfer-movement-b", VENDOR_B_TENANT, TRANSFER_B,
            VENDOR_B_BRANCH, VENDOR_B_PRODUCT_ID, "p006-movement-b", VENDOR_B);
        // FK-PROOF: fk_inventory_transfer_movement_warehouse nullable-reference accepted
        assertThat(db.queryForObject("SELECT warehouse_id FROM inventory_transfer_movements WHERE tenant_id=? AND id=?",
            Long.class, VENDOR_A_TENANT, "p006-transfer-movement-a")).isNull();
        String warehouseMovementSql = """
            INSERT INTO inventory_transfer_movements(id,tenant_id,transfer_id,location_type,warehouse_id,
                branch_id,product_id,movement_type,quantity_delta,movement_key,actor_username,occurred_at)
            VALUES(?,?,?,'WAREHOUSE',?,?,?,'DISPATCH_OUT',-1,?,?,CURRENT_TIMESTAMP(6))
            """;
        // FK-PROOF: fk_inventory_transfer_movement_warehouse same-tenant positive INSERT
        db.update(warehouseMovementSql, "p006-transfer-movement-warehouse-a", VENDOR_A_TENANT,
            TRANSFER_A, warehouseA, VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID, "p006-wh-movement-a", VENDOR_A);
        // FK-PROOF: fk_inventory_transfer_movement_warehouse foreign-parent INSERT
        rejects("transfer movement foreign warehouse INSERT", () -> db.update(warehouseMovementSql,
            "p006-wh-move-foreign", VENDOR_A_TENANT, TRANSFER_A, warehouseB,
            VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID, "p006-wh-movement-foreign", VENDOR_A));
        // FK-PROOF: fk_inventory_transfer_movement_transfer foreign-parent INSERT
        rejects("transfer movement foreign aggregate", () -> db.update(movementSql,
            "p006-transfer-movement-a-foreign", VENDOR_A_TENANT, TRANSFER_B,
            VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID, "p006-movement-a-foreign", VENDOR_A));
        // FK-PROOF: fk_inventory_transfer_movement_branch foreign-parent INSERT
        // FK-PROOF: fk_inventory_transfer_movement_product foreign-parent INSERT
        rejects("transfer movement foreign product", () -> db.update(movementSql,
            "p006-transfer-movement-a-product", VENDOR_A_TENANT, TRANSFER_A,
            VENDOR_A_BRANCH, VENDOR_B_PRODUCT_ID, "p006-movement-a-product", VENDOR_A));
        rejects("transfer movement foreign branch/product", () -> db.update(movementSql,
            "p006-transfer-movement-a-location", VENDOR_A_TENANT, TRANSFER_A,
            VENDOR_B_BRANCH, VENDOR_A_PRODUCT_ID, "p006-movement-a-location", VENDOR_A));
        // FK-PROOF: fk_inventory_transfer_movement_actor foreign-parent INSERT
        rejects("transfer movement foreign actor", () -> db.update(movementSql,
            "p006-transfer-movement-a-actor", VENDOR_A_TENANT, TRANSFER_A,
            VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID, "p006-movement-a-actor", VENDOR_B));
        rejects("transfer movement UPDATE foreign transfer", () -> db.update(
            "UPDATE inventory_transfer_movements SET transfer_id=? WHERE tenant_id=? AND id=?",
            TRANSFER_B, VENDOR_A_TENANT, "p006-transfer-movement-a"));
        rejects("transfer movement UPDATE foreign branch", () -> db.update(
            "UPDATE inventory_transfer_movements SET branch_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_BRANCH, VENDOR_A_TENANT, "p006-transfer-movement-a"));
        rejects("transfer movement UPDATE foreign product", () -> db.update(
            "UPDATE inventory_transfer_movements SET product_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, "p006-transfer-movement-a"));
        rejects("transfer movement UPDATE foreign actor", () -> db.update(
            "UPDATE inventory_transfer_movements SET actor_username=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, "p006-transfer-movement-a"));
        // FK-PROOF: fk_inventory_transfer_movement_transfer immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_inventory_transfer_movement_branch immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_inventory_transfer_movement_warehouse immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_inventory_transfer_movement_product immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_inventory_transfer_movement_actor immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "inventory_transfer_movements",
            "tenant_id=? AND id=?", VENDOR_A_TENANT, "p006-transfer-movement-a");

        String transferSerialSql = """
            INSERT INTO inventory_transfer_serial_assets(tenant_id,transfer_id,receipt_serial_asset_id,
                product_id,serial_number,state,receipt_command_key)
            VALUES(?,?,?,?,?,'RESERVED',?)
            """;
        // FK-PROOF: fk_inventory_transfer_serial_transfer same-tenant positive INSERT
        // FK-PROOF: fk_inventory_transfer_serial_source same-tenant positive INSERT
        db.update(transferSerialSql, VENDOR_A_TENANT, TRANSFER_A, serialA,
            VENDOR_A_PRODUCT_ID, "P006-RECEIVED-A-001", "p006-receipt-a-key");
        db.update(transferSerialSql, VENDOR_B_TENANT, TRANSFER_B, serialB,
            VENDOR_B_PRODUCT_ID, "P006-RECEIVED-B-001", "p006-receipt-b-key");
        // FK-PROOF: fk_inventory_transfer_serial_transfer foreign-parent INSERT
        rejects("transfer serial foreign transfer", () -> db.update(transferSerialSql,
            VENDOR_A_TENANT, TRANSFER_B, serialA, VENDOR_A_PRODUCT_ID, "P006-TRANSFER-A-FOREIGN", "p006-receipt-a-key"));
        // FK-PROOF: fk_inventory_transfer_serial_source foreign-parent INSERT
        rejects("transfer serial foreign inbound identity", () -> db.update(transferSerialSql,
            VENDOR_A_TENANT, TRANSFER_A, serialB, VENDOR_A_PRODUCT_ID, "P006-TRANSFER-A-FOREIGN-SERIAL", "p006-receipt-a-key"));
        rejects("transfer serial foreign product", () -> db.update(transferSerialSql,
            VENDOR_A_TENANT, TRANSFER_A, serialA, VENDOR_B_PRODUCT_ID, "P006-TRANSFER-A-FOREIGN-PRODUCT", "p006-receipt-a-key"));
        rejects("transfer serial duplicate tenant serial on transfer", () -> db.update(transferSerialSql,
            VENDOR_A_TENANT, TRANSFER_A, serialA, VENDOR_A_PRODUCT_ID, "P006-RECEIVED-A-001", "p006-receipt-a-key"));
        // FK-PROOF: fk_inventory_transfer_serial_transfer foreign-parent UPDATE
        rejects("transfer serial UPDATE foreign transfer", () -> db.update(
            "UPDATE inventory_transfer_serial_assets SET transfer_id=? WHERE tenant_id=? AND receipt_serial_asset_id=?",
            TRANSFER_B, VENDOR_A_TENANT, serialA));
        // FK-PROOF: fk_inventory_transfer_serial_source foreign-parent UPDATE
        rejects("transfer serial UPDATE foreign receipt asset", () -> db.update(
            "UPDATE inventory_transfer_serial_assets SET receipt_serial_asset_id=? WHERE tenant_id=? AND transfer_id=?",
            serialB, VENDOR_A_TENANT, TRANSFER_A));
        // FK-PROOF: fk_inventory_transfer_serial_transfer tenant-substitution UPDATE
        rejects("transfer serial tenant substitution isolating transfer parent", () -> db.update("""
            UPDATE inventory_transfer_serial_assets SET tenant_id=?,receipt_serial_asset_id=?,product_id=?
            WHERE tenant_id=? AND transfer_id=? AND receipt_serial_asset_id=?
            """, VENDOR_B_TENANT, serialB, VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, TRANSFER_A, serialA));
        // FK-PROOF: fk_inventory_transfer_serial_source tenant-substitution UPDATE
        rejects("transfer serial tenant substitution isolating receipt parent", () -> db.update("""
            UPDATE inventory_transfer_serial_assets SET tenant_id=?,transfer_id=?,product_id=?
            WHERE tenant_id=? AND transfer_id=? AND receipt_serial_asset_id=?
            """, VENDOR_B_TENANT, TRANSFER_B, VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, TRANSFER_A, serialA));
        rejects("transfer serial UPDATE foreign product", () -> db.update(
            "UPDATE inventory_transfer_serial_assets SET product_id=? WHERE tenant_id=? AND transfer_id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, TRANSFER_A));

        // FK-PROOF: fk_inventory_serial_asset_movement_source same-tenant positive INSERT
        // FK-PROOF: fk_inventory_serial_asset_movement_transfer same-tenant positive INSERT
        // FK-PROOF: fk_inventory_serial_asset_movement_actor same-tenant positive INSERT
        String serialMovementSql = """
            INSERT INTO inventory_serial_asset_movements(id,tenant_id,serial_asset_id,product_id,transfer_id,
                from_location_type,from_branch_id,from_warehouse_id,to_location_type,to_branch_id,to_warehouse_id,
                movement_type,movement_key,actor_username,detail,occurred_at)
            VALUES(?,?,?,?,?,'BRANCH',?,NULL,'BRANCH',?,NULL,'TRANSFER_RESERVED',?,?, 'P006 serial movement',CURRENT_TIMESTAMP)
            """;
        db.update(serialMovementSql, "p006-serial-movement-a", VENDOR_A_TENANT, serialA,
            VENDOR_A_PRODUCT_ID, TRANSFER_A, VENDOR_A_BRANCH, BRANCH_A2, "p006-serial-move-a", VENDOR_A);
        db.update(serialMovementSql, "p006-serial-movement-b", VENDOR_B_TENANT, serialB,
            VENDOR_B_PRODUCT_ID, TRANSFER_B, VENDOR_B_BRANCH, BRANCH_B2, "p006-serial-move-b", VENDOR_B);
        // FK-PROOF: fk_inventory_serial_asset_movement_transfer nullable-reference accepted
        // The transfer relationship is optional for non-transfer movement
        // history (for example, the original RECEIVED movement). Exercise the
        // NULL composite-key component with an otherwise valid same-tenant row.
        db.update("""
            INSERT INTO inventory_serial_asset_movements(id,tenant_id,serial_asset_id,product_id,transfer_id,
                from_location_type,from_branch_id,from_warehouse_id,to_location_type,to_branch_id,to_warehouse_id,
                movement_type,movement_key,actor_username,detail,occurred_at)
            VALUES('p006-serial-movement-received-a',?,?,?,?,NULL,NULL,NULL,'BRANCH',?,NULL,
                'RECEIVED','p006-serial-received-a',?,'P006 original receipt movement',CURRENT_TIMESTAMP(6))
            """, VENDOR_A_TENANT, serialA, VENDOR_A_PRODUCT_ID, null, VENDOR_A_BRANCH, VENDOR_A);
        assertThat(db.queryForObject("""
            SELECT transfer_id FROM inventory_serial_asset_movements
            WHERE tenant_id=? AND id='p006-serial-movement-received-a'
            """, String.class, VENDOR_A_TENANT)).isNull();
        // FK-PROOF: fk_inventory_serial_asset_movement_source foreign-parent INSERT
        rejects("serial movement foreign asset", () -> db.update(serialMovementSql,
            "p006-serial-movement-a-foreign", VENDOR_A_TENANT, serialB,
            VENDOR_A_PRODUCT_ID, TRANSFER_A, VENDOR_A_BRANCH, BRANCH_A2, "p006-serial-move-a-foreign", VENDOR_A));
        // FK-PROOF: fk_inventory_serial_asset_movement_transfer foreign-parent INSERT
        rejects("serial movement foreign transfer", () -> db.update(serialMovementSql,
            "p006-serial-movement-a-transfer", VENDOR_A_TENANT, serialA,
            VENDOR_A_PRODUCT_ID, TRANSFER_B, VENDOR_A_BRANCH, BRANCH_A2, "p006-serial-move-a-transfer", VENDOR_A));
        // FK-PROOF: fk_inventory_serial_asset_movement_actor foreign-parent INSERT
        rejects("serial movement foreign actor", () -> db.update(serialMovementSql,
            "p006-serial-movement-a-actor", VENDOR_A_TENANT, serialA,
            VENDOR_A_PRODUCT_ID, TRANSFER_A, VENDOR_A_BRANCH, BRANCH_A2, "p006-serial-move-a-actor", VENDOR_B));
        rejects("serial movement UPDATE foreign asset", () -> db.update(
            "UPDATE inventory_serial_asset_movements SET serial_asset_id=? WHERE tenant_id=? AND id=?",
            serialB, VENDOR_A_TENANT, "p006-serial-movement-a"));
        rejects("serial movement UPDATE foreign transfer", () -> db.update(
            "UPDATE inventory_serial_asset_movements SET transfer_id=? WHERE tenant_id=? AND id=?",
            TRANSFER_B, VENDOR_A_TENANT, "p006-serial-movement-a"));
        rejects("serial movement UPDATE foreign actor", () -> db.update(
            "UPDATE inventory_serial_asset_movements SET actor_username=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, "p006-serial-movement-a"));
        // FK-PROOF: fk_inventory_serial_asset_movement_source immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_inventory_serial_asset_movement_transfer immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_inventory_serial_asset_movement_actor immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "inventory_serial_asset_movements",
            "tenant_id=? AND id=?", VENDOR_A_TENANT, "p006-serial-movement-a");

        // FK-PROOF: fk_shipment_serial_asset_receipt_source same-tenant positive INSERT
        seedShipmentAndInstallation(VENDOR_A_TENANT, ORDER_A, VENDOR_A_BRANCH, VENDOR_A,
            "P006-SHIP-A-001", "p006-shipment-a", "p006-installation-a", serialA);
        // FK-PROOF: fk_shipment_serial_asset_receipt_source nullable-reference accepted
        // A NULL receipt source remains a valid optional relationship for B.
        seedShipmentAndInstallation(VENDOR_B_TENANT, ORDER_B, VENDOR_B_BRANCH, VENDOR_B,
            "P006-SHIP-B-001", "p006-shipment-b", "p006-installation-b", null);
        Long shipmentSerialA = db.queryForObject("""
            SELECT id FROM shipment_serial_assets WHERE tenant_id=? AND serial_number=?
            """, Long.class, VENDOR_A_TENANT, "P006-SHIP-A-001");
        Long shipmentSerialB = db.queryForObject("""
            SELECT id FROM shipment_serial_assets WHERE tenant_id=? AND serial_number=?
            """, Long.class, VENDOR_B_TENANT, "P006-SHIP-B-001");
        assertThat(db.queryForObject("SELECT receipt_serial_asset_id FROM shipment_serial_assets WHERE tenant_id=? AND id=?",
            Long.class, VENDOR_A_TENANT, shipmentSerialA)).isEqualTo(serialA);
        assertThat(db.queryForObject("SELECT receipt_serial_asset_id FROM shipment_serial_assets WHERE tenant_id=? AND id=?",
            Long.class, VENDOR_B_TENANT, shipmentSerialB)).isNull();
        // FK-PROOF: fk_shipment_serial_asset_receipt_source foreign-parent INSERT
        rejects("shipment serial asset INSERT foreign receipt source", () -> db.update("""
            INSERT INTO shipment_serial_assets(tenant_id,shipment_id,order_id,product_id,serial_number,
                recorded_by,reason,receipt_serial_asset_id)
            VALUES(?,?,?,?,?,?,?,?)
            """, VENDOR_A_TENANT,
            db.queryForObject("SELECT id FROM shipments WHERE tenant_id=? AND order_id=?",
                Long.class, VENDOR_A_TENANT, ORDER_A),
            ORDER_A, VENDOR_A_PRODUCT_ID, "P006-SHIP-A-FOREIGN-SOURCE", VENDOR_A,
            "P006 foreign receipt-source probe", serialB));
        Long installationA = db.queryForObject("""
            SELECT id FROM installation_jobs WHERE tenant_id=? AND order_id=?
            """, Long.class, VENDOR_A_TENANT, ORDER_A);
        Long installationB = db.queryForObject("""
            SELECT id FROM installation_jobs WHERE tenant_id=? AND order_id=?
            """, Long.class, VENDOR_B_TENANT, ORDER_B);

        String linkSql = """
            INSERT INTO installation_serial_asset_links(tenant_id,serial_asset_id,order_id,installation_id,linked_by)
            VALUES(?,?,?,?,?)
            """;
        // FK-PROOF: fk_installation_serial_asset_asset same-tenant positive INSERT
        // FK-PROOF: fk_installation_serial_asset_job same-tenant positive INSERT
        // FK-PROOF: fk_installation_serial_asset_actor same-tenant positive INSERT
        db.update(linkSql, VENDOR_A_TENANT, shipmentSerialA, ORDER_A, installationA, VENDOR_A);
        db.update(linkSql, VENDOR_B_TENANT, shipmentSerialB, ORDER_B, installationB, VENDOR_B);
        // FK-PROOF: fk_installation_serial_asset_asset foreign-parent INSERT
        rejects("installation serial link foreign shipped asset", () -> db.update(linkSql,
            VENDOR_A_TENANT, shipmentSerialB, ORDER_A, installationA, VENDOR_A));
        // FK-PROOF: fk_installation_serial_asset_job foreign-parent INSERT
        rejects("installation serial link foreign installation", () -> db.update(linkSql,
            VENDOR_A_TENANT, shipmentSerialA, ORDER_A, installationB, VENDOR_A));
        // FK-PROOF: fk_installation_serial_asset_actor foreign-parent INSERT
        rejects("installation serial link foreign actor", () -> db.update(linkSql,
            VENDOR_A_TENANT, shipmentSerialA, ORDER_A, installationA, VENDOR_B));
        rejects("installation serial link null tenant", () -> db.update("""
            INSERT INTO installation_serial_asset_links(tenant_id,serial_asset_id,order_id,installation_id,linked_by)
            VALUES(NULL,?,?,?,?)
            """, shipmentSerialA, ORDER_A, installationA, VENDOR_A));
        // FK-PROOF: fk_installation_serial_asset_asset foreign-parent UPDATE
        rejects("installation serial link UPDATE foreign asset", () -> db.update(
            "UPDATE installation_serial_asset_links SET serial_asset_id=? WHERE tenant_id=? AND installation_id=?",
            shipmentSerialB, VENDOR_A_TENANT, installationA));
        rejects("installation serial link UPDATE foreign order", () -> db.update(
            "UPDATE installation_serial_asset_links SET order_id=? WHERE tenant_id=? AND installation_id=?",
            ORDER_B, VENDOR_A_TENANT, installationA));
        // FK-PROOF: fk_installation_serial_asset_job foreign-parent UPDATE
        rejects("installation serial link UPDATE foreign installation", () -> db.update(
            "UPDATE installation_serial_asset_links SET installation_id=? WHERE tenant_id=? AND serial_asset_id=?",
            installationB, VENDOR_A_TENANT, shipmentSerialA));
        // FK-PROOF: fk_installation_serial_asset_actor foreign-parent UPDATE
        rejects("installation serial link UPDATE foreign actor", () -> db.update(
            "UPDATE installation_serial_asset_links SET linked_by=? WHERE tenant_id=? AND installation_id=?",
            VENDOR_B, VENDOR_A_TENANT, installationA));
        // FK-PROOF: fk_installation_serial_asset_asset immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_installation_serial_asset_job immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_installation_serial_asset_actor immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "installation_serial_asset_links",
            "tenant_id=? AND serial_asset_id=?", VENDOR_A_TENANT, shipmentSerialA);

        String shipmentEventSql = """
            INSERT INTO shipment_serial_asset_events(tenant_id,serial_asset_id,actor_username,event_type,detail,occurred_at)
            VALUES(?,?,?,'INSTALLATION_LINKED','P006 event',CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_shipment_serial_asset_event_asset same-tenant positive INSERT
        // FK-PROOF: fk_shipment_serial_asset_event_actor same-tenant positive INSERT
        db.update(shipmentEventSql, VENDOR_A_TENANT, shipmentSerialA, VENDOR_A);
        db.update(shipmentEventSql, VENDOR_B_TENANT, shipmentSerialB, VENDOR_B);
        // FK-PROOF: fk_shipment_serial_asset_event_asset foreign-parent INSERT
        rejects("shipment serial event foreign asset", () -> db.update(shipmentEventSql,
            VENDOR_A_TENANT, shipmentSerialB, VENDOR_A));
        // FK-PROOF: fk_shipment_serial_asset_event_actor foreign-parent INSERT
        rejects("shipment serial event foreign actor", () -> db.update(shipmentEventSql,
            VENDOR_A_TENANT, shipmentSerialA, VENDOR_B));
        Long shipmentEventA = db.queryForObject(
            "SELECT id FROM shipment_serial_asset_events WHERE tenant_id=? AND serial_asset_id=? ORDER BY id LIMIT 1",
            Long.class, VENDOR_A_TENANT, shipmentSerialA);
        rejects("shipment serial event UPDATE foreign asset", () -> db.update(
            "UPDATE shipment_serial_asset_events SET serial_asset_id=? WHERE tenant_id=? AND id=?",
            shipmentSerialB, VENDOR_A_TENANT, shipmentEventA));
        rejects("shipment serial event UPDATE foreign actor", () -> db.update(
            "UPDATE shipment_serial_asset_events SET actor_username=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, shipmentEventA));
        // FK-PROOF: fk_shipment_serial_asset_event_asset immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_shipment_serial_asset_event_actor immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "shipment_serial_asset_events",
            "tenant_id=? AND id=?", VENDOR_A_TENANT, shipmentEventA);
        // FK-PROOF: fk_shipment_serial_asset_receipt_source immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "shipment_serial_assets",
            "tenant_id=? AND id=?", VENDOR_A_TENANT, shipmentSerialA);

        // Two baseline transfers plus the valid warehouse-to-warehouse positive control above.
        assertThat(db.queryForObject("SELECT COUNT(*) FROM inventory_transfers WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(3);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM inventory_transfer_serial_assets WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
        // Two tenant baseline movement rows plus the warehouse positive-control movement above.
        assertThat(db.queryForObject("SELECT COUNT(*) FROM inventory_serial_asset_movements WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(3);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM installation_serial_asset_links WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
    }

    private void seedOrder(String orderId, long tenant, long customer, String key, String hash) {
        db.update("""
            INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,request_hash,total,tax_invoice)
            VALUES(?,?,?,'ONLINE',?,?,100.00,FALSE)
            """, orderId, tenant, customer, key, hash);
    }

    private void seedOrderItem(String orderId, long tenant, long product) {
        db.update("""
            INSERT INTO order_items(tenant_id,order_id,product_id,name,quantity,price,tax_rate,tax,total,
                list_price,discount,discount_percent,manual_discount)
            VALUES(?,?,?,'P006 product',1,100.00,0.00,0.00,100.00,100.00,0.00,0.00,0.00)
            """, tenant, orderId, product);
    }

    private void seedReceipt(String id, long tenant, long branch, long product, String actor, String key) {
        db.update("""
            INSERT INTO inventory_receipts(id,tenant_id,branch_id,product_id,quantity,actor,reason,
                command_key,available_after,created_at)
            VALUES(?,?,?,?,1,?,'P006 serialized receipt',?,1,CURRENT_TIMESTAMP)
            """, id, tenant, branch, product, actor, key);
        db.update("""
            INSERT INTO inventory_receipt_serial_assets(tenant_id,branch_id,receipt_id,product_id,serial_number,recorded_by)
            VALUES(?,?,?,?,?,?)
            """, tenant, branch, id, product,
            tenant == VENDOR_A_TENANT ? "P006-RECEIVED-A-001" : "P006-RECEIVED-B-001", actor);
    }

    private Long serialAssetId(long tenant, String serial) {
        return db.queryForObject("""
            SELECT id FROM inventory_receipt_serial_assets WHERE tenant_id=? AND serial_number=?
            """, Long.class, tenant, serial);
    }

    private void seedTransfer(String id, long tenant, long sourceBranch, long destinationBranch,
            long product, String actor, String commandKey) {
        db.update("""
            INSERT INTO inventory_transfers(id,tenant_id,command_key,source_type,source_warehouse_id,
                source_branch_id,destination_type,destination_warehouse_id,destination_branch_id,product_id,
                quantity,received_quantity,status,reason,created_by,created_at)
            VALUES(?,? ,?,'BRANCH',NULL,?,'BRANCH',NULL,?,?,1,0,'DRAFT','P006 tenant transfer',?,CURRENT_TIMESTAMP)
            """, id, tenant, commandKey, sourceBranch, destinationBranch, product, actor);
    }

    private void seedShipmentAndInstallation(long tenant, String order, long branch, String actor,
            String serial, String tracking, String installationKey, Long receiptSerialAssetId) {
        db.update("""
            INSERT INTO shipments(tenant_id,order_id,carrier,tracking_reference,created_by)
            VALUES(?,?, 'P006 carrier', ?,?)
            """, tenant, order, tracking, actor);
        Long shipment = db.queryForObject("SELECT id FROM shipments WHERE tenant_id=? AND order_id=?",
            Long.class, tenant, order);
        db.update("""
            INSERT INTO shipment_serial_assets(tenant_id,shipment_id,order_id,product_id,serial_number,
                recorded_by,reason,receipt_serial_asset_id)
            VALUES(?,?,?,?,?,?, 'P006 shipment serial',?)
            """, tenant, shipment, order,
            tenant == VENDOR_A_TENANT ? VENDOR_A_PRODUCT_ID : VENDOR_B_PRODUCT_ID,
            serial, actor, receiptSerialAssetId);
        db.update("""
            INSERT INTO installation_jobs(tenant_id,order_id,site_address,scheduled_at,status,assigned_to,
                created_by,updated_by,created_at,updated_at)
            VALUES(?,?, 'P006 installation site',CURRENT_TIMESTAMP,'ASSIGNED',?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """, tenant, order, actor, actor, actor);
    }

    private static void rejects(String assertion, org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        assertThatThrownBy(operation)
            .as(assertion + " must fail at the database ownership boundary")
            .isInstanceOf(org.springframework.dao.DataAccessException.class)
            .satisfies(error -> {
                Throwable cause = error.getCause();
                while (cause != null && !(cause instanceof java.sql.SQLException)) cause = cause.getCause();
                assertThat(cause).as("database rejection cause for " + assertion)
                    .isInstanceOf(java.sql.SQLException.class);
                var sql = (java.sql.SQLException) cause;
                String state = sql.getSQLState();
                boolean integrityState = state != null && state.startsWith("23");
                boolean mysqlCheckConstraint = "HY000".equals(state) && sql.getErrorCode() == 3819;
                boolean mysqlTriggerSignal = "45000".equals(state) && sql.getErrorCode() == 1644;
                assertThat(integrityState || mysqlCheckConstraint || mysqlTriggerSignal)
                    .as("expected database integrity/trigger rejection, got SQLState=%s errorCode=%s",
                        state, sql.getErrorCode())
                    .isTrue();
            });
    }
}
