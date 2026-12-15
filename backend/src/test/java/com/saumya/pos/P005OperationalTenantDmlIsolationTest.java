package com.saumya.pos;

import com.saumya.pos.isolation.TenantIsolationFixture;
import com.saumya.pos.isolation.ImmutableTenantAuditAssertions;
import com.saumya.pos.isolation.TenantIsolationFixture.Seed;
import com.saumya.pos.fulfillment.ShipmentService;
import com.saumya.pos.installation.InstallationService;
import com.saumya.pos.service.ServiceRequestService;
import com.saumya.pos.service.ServiceVisitService;
import com.saumya.pos.warranty.WarrantyService;
import com.saumya.pos.warranty.WarrantyClaimService;
import com.saumya.pos.identity.AuthenticationService;
import com.saumya.pos.security.ActorSessionDetails;
import com.saumya.pos.security.AuthorizationContext;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import java.util.function.Supplier;
import java.util.List;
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
 * Data-backed P0 tenant persistence acceptance for operational child families.
 *
 * Positive controls are inserted for both vendors first. Every negative probe
 * then substitutes a parent/resource owned by the other vendor, an orphan,
 * a null tenant, or a duplicate key. This test exercises the actual Flyway
 * constraints rather than inferring integrity from information_schema alone.
 */
@SpringBootTest(properties = {
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:p005-operational-tenant-dml;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}",
    "spring.datasource.password=${TEST_DB_PASSWORD:}",
    "checkout.cleanup-enabled=false"
})
@ActiveProfiles("test")
@Transactional
class P005OperationalTenantDmlIsolationTest {
    @Autowired JdbcTemplate db;
    @Autowired PasswordEncoder passwords;
    @Autowired ShipmentService shipments;
    @Autowired InstallationService installations;
    @Autowired ServiceRequestService serviceRequests;
    @Autowired ServiceVisitService serviceVisits;
    @Autowired WarrantyService warranties;
    @Autowired WarrantyClaimService warrantyClaims;

    private Seed seed;
    private String onlineOrderA = "p005-online-order-a";
    private String onlineOrderB = "p005-online-order-b";
    private String posDraftA = "p005-pos-draft-a";
    private String posDraftB = "p005-pos-draft-b";
    private String posPaidA = "p005-pos-paid-a";
    private String posPaidB = "p005-pos-paid-b";
    private static final String SESSION_A = "p005-session-a";
    private static final String SESSION_B = "p005-session-b";
    private static final long REGISTER_A = 9_875_101L;
    private static final long REGISTER_B = 9_875_102L;

    @BeforeEach
    void seedTwoVendorOwnershipGraph() {
        seed = new TenantIsolationFixture(db, passwords).seed();
        seedOperationalPermissions();
        seedOnlineOrder(onlineOrderA, VENDOR_A_TENANT, CUSTOMER_A_ID, VENDOR_A_BRANCH,
            "p005-online-a-key", "a".repeat(64));
        seedOnlineOrder(onlineOrderB, VENDOR_B_TENANT, CUSTOMER_B_ID, VENDOR_B_BRANCH,
            "p005-online-b-key", "b".repeat(64));
        seedOrderItem(onlineOrderA, VENDOR_A_TENANT, VENDOR_A_PRODUCT_ID, "Vendor A product");
        seedOrderItem(onlineOrderB, VENDOR_B_TENANT, VENDOR_B_PRODUCT_ID, "Vendor B product");

        seedPosContext(VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, REGISTER_A, SESSION_A);
        seedPosContext(VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B, REGISTER_B, SESSION_B);
        seedPosOrder(posDraftA, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, SESSION_A,
            "p005-pos-draft-a-key", "c".repeat(64), "DRAFT", null, null, null);
        seedPosOrder(posDraftB, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B, SESSION_B,
            "p005-pos-draft-b-key", "d".repeat(64), "DRAFT", null, null, null);
        seedPosOrder(posPaidA, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, SESSION_A,
            "p005-pos-paid-a-key", "e".repeat(64), "PAID", new java.math.BigDecimal("100.00"), 5001L, "CASH");
        seedPosOrder(posPaidB, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B, SESSION_B,
            "p005-pos-paid-b-key", "f".repeat(64), "PAID", new java.math.BigDecimal("200.00"), 5002L, "CASH");
        seedOrderItem(posPaidA, VENDOR_A_TENANT, VENDOR_A_PRODUCT_ID, "Vendor A POS product");
        seedOrderItem(posPaidB, VENDOR_B_TENANT, VENDOR_B_PRODUCT_ID, "Vendor B POS product");
    }

    @Test
    void operationalServiceMethodsRemainTenantScopedForPersistedVendorContexts() {
        String shipmentSql = """
            INSERT INTO shipments(tenant_id,order_id,carrier,tracking_reference,created_by)
            VALUES(?,?, 'P005 Service Boundary Carrier', ?,?)
            """;
        db.update(shipmentSql, VENDOR_A_TENANT, onlineOrderA, "P005-SERVICE-TRACK-A", VENDOR_A);
        db.update(shipmentSql, VENDOR_B_TENANT, onlineOrderB, "P005-SERVICE-TRACK-B", VENDOR_B);
        Long shipmentA = db.queryForObject("SELECT id FROM shipments WHERE tenant_id=? AND order_id=?",
            Long.class, VENDOR_A_TENANT, onlineOrderA);
        Long shipmentB = db.queryForObject("SELECT id FROM shipments WHERE tenant_id=? AND order_id=?",
            Long.class, VENDOR_B_TENANT, onlineOrderB);

        long installationA = createInstallation(VENDOR_A_TENANT, onlineOrderA, VENDOR_A);
        long installationB = createInstallation(VENDOR_B_TENANT, onlineOrderB, VENDOR_B);
        rejects("installation job cross-tenant update", () -> db.update("""
            UPDATE installation_jobs SET tenant_id=? WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_A_TENANT, installationA));
        long requestA = createServiceRequest(VENDOR_A_TENANT, onlineOrderA, installationA, VENDOR_A,
            "p005-boundary-request-a");
        long requestB = createServiceRequest(VENDOR_B_TENANT, onlineOrderB, installationB, VENDOR_B,
            "p005-boundary-request-b");
        // FK-PROOF: fk_service_request_installation nullable-reference accepted
        // FK-PROOF: fk_service_request_assignee nullable-reference accepted
        db.update("UPDATE service_requests SET installation_id=NULL,assigned_to=NULL WHERE tenant_id=? AND id=?",
            VENDOR_A_TENANT, requestA);
        assertThat(db.queryForObject("SELECT installation_id FROM service_requests WHERE tenant_id=? AND id=?",
            Long.class, VENDOR_A_TENANT, requestA)).isNull();
        assertThat(db.queryForObject("SELECT assigned_to FROM service_requests WHERE tenant_id=? AND id=?",
            String.class, VENDOR_A_TENANT, requestA)).isNull();
        db.update("UPDATE service_requests SET installation_id=?,assigned_to=? WHERE tenant_id=? AND id=?",
            installationA, VENDOR_A, VENDOR_A_TENANT, requestA);

        String visitSql = """
            INSERT INTO service_visits(visit_key,tenant_id,case_type,warranty_claim_id,service_request_id,
                site_address,scheduled_at,status,assigned_to,created_by,updated_by,created_at,updated_at)
            VALUES(?,?,'SERVICE_REQUEST',NULL,?,'P005 service site',CURRENT_TIMESTAMP,'SCHEDULED',?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """;
        db.update(visitSql, "p005-boundary-visit-a", VENDOR_A_TENANT, requestA,
            VENDOR_A, VENDOR_A, VENDOR_A);
        db.update(visitSql, "p005-boundary-visit-b", VENDOR_B_TENANT, requestB,
            VENDOR_B, VENDOR_B, VENDOR_B);
        Long visitA = db.queryForObject("SELECT id FROM service_visits WHERE tenant_id=? AND visit_key=?",
            Long.class, VENDOR_A_TENANT, "p005-boundary-visit-a");
        Long visitB = db.queryForObject("SELECT id FROM service_visits WHERE tenant_id=? AND visit_key=?",
            Long.class, VENDOR_B_TENANT, "p005-boundary-visit-b");

        long warrantyA = createWarranty(VENDOR_A_TENANT, onlineOrderA, VENDOR_A_PRODUCT_ID,
            installationA, VENDOR_A);
        long warrantyB = createWarranty(VENDOR_B_TENANT, onlineOrderB, VENDOR_B_PRODUCT_ID,
            null, VENDOR_B);
        // FK-PROOF: fk_warranty_installation nullable-reference accepted
        assertThat(db.queryForObject("SELECT installation_id FROM warranty_records WHERE tenant_id=? AND id=?",
            Long.class, VENDOR_B_TENANT, warrantyB)).isNull();
        long claimA = createWarrantyClaim(VENDOR_A_TENANT, warrantyA, VENDOR_A);
        long claimB = createWarrantyClaim(VENDOR_B_TENANT, warrantyB, null);
        // FK-PROOF: fk_warranty_claim_assignee nullable-reference accepted
        assertThat(db.queryForObject("SELECT assigned_to FROM warranty_claims WHERE tenant_id=? AND id=?",
            String.class, VENDOR_B_TENANT, claimB)).isNull();
        rejects("warranty claim cross-tenant update", () -> db.update("""
            UPDATE warranty_claims SET tenant_id=? WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_A_TENANT, claimA));

        asVendor(VENDOR_A, VENDOR_A_TENANT, VENDOR_A_BRANCH, () -> {
            assertThat(shipments.shipments()).extracting(ShipmentService.Shipment::orderId)
                .containsExactly(onlineOrderA);
            assertThat(installations.vendorList()).extracting(InstallationService.Job::orderId)
                .containsExactly(onlineOrderA);
            assertThat(serviceRequests.vendorList()).extracting(ServiceRequestService.VendorRequest::orderId)
                .containsExactly(onlineOrderA);
            assertThat(serviceVisits.vendorList()).extracting(ServiceVisitService.VendorVisit::orderId)
                .containsExactly(onlineOrderA);
            assertThat(warranties.vendorList()).extracting(WarrantyService.Warranty::orderId)
                .containsExactly(onlineOrderA);
            assertThat(warrantyClaims.vendorList()).extracting(WarrantyClaimService.Claim::orderId)
                .containsExactly(onlineOrderA);

            assertThatThrownBy(() -> shipments.vendorSerialAssets(shipmentB))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            assertThatThrownBy(() -> installations.vendorGet(installationB))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            assertThatThrownBy(() -> serviceRequests.vendorGet(requestB))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            assertThatThrownBy(() -> serviceVisits.vendorGet(visitB))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            assertThatThrownBy(() -> warranties.eligibleItems(onlineOrderB))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            assertThatThrownBy(() -> warrantyClaims.vendorGet(claimB))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            return null;
        });

        asVendor(VENDOR_B, VENDOR_B_TENANT, VENDOR_B_BRANCH, () -> {
            assertThat(shipments.shipments()).extracting(ShipmentService.Shipment::orderId)
                .containsExactly(onlineOrderB);
            assertThat(installations.vendorList()).extracting(InstallationService.Job::orderId)
                .containsExactly(onlineOrderB);
            assertThat(serviceRequests.vendorList()).extracting(ServiceRequestService.VendorRequest::orderId)
                .containsExactly(onlineOrderB);
            assertThat(serviceVisits.vendorList()).extracting(ServiceVisitService.VendorVisit::orderId)
                .containsExactly(onlineOrderB);
            assertThat(warranties.vendorList()).extracting(WarrantyService.Warranty::orderId)
                .containsExactly(onlineOrderB);
            assertThat(warrantyClaims.vendorList()).extracting(WarrantyClaimService.Claim::orderId)
                .containsExactly(onlineOrderB);

            assertThatThrownBy(() -> shipments.vendorSerialAssets(shipmentA))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            assertThatThrownBy(() -> installations.vendorGet(installationA))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            assertThatThrownBy(() -> serviceRequests.vendorGet(requestA))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            assertThatThrownBy(() -> serviceVisits.vendorGet(visitA))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            assertThatThrownBy(() -> warranties.eligibleItems(onlineOrderA))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            assertThatThrownBy(() -> warrantyClaims.vendorGet(claimA))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            return null;
        });

        assertThat(db.queryForObject("SELECT COUNT(*) FROM shipments WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM service_requests WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM warranty_claims WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
    }

    @Test
    void reservationsReceiptsAndSerializedInboundChildrenRejectForeignParents() {
        String reservation = """
            INSERT INTO stock_reservations(tenant_id,order_id,product_id,branch_id,quantity,state,expires_at)
            VALUES(?,?,?,?,1,'HELD',CURRENT_TIMESTAMP)
            """;
        db.update(reservation, VENDOR_A_TENANT, onlineOrderA, VENDOR_A_PRODUCT_ID, VENDOR_A_BRANCH);
        db.update(reservation, VENDOR_B_TENANT, onlineOrderB, VENDOR_B_PRODUCT_ID, VENDOR_B_BRANCH);
        rejects("reservation cross-tenant order", () -> db.update(reservation,
            VENDOR_A_TENANT, onlineOrderB, VENDOR_A_PRODUCT_ID, VENDOR_A_BRANCH));
        rejects("reservation cross-tenant stock branch/product", () -> db.update(reservation,
            VENDOR_A_TENANT, onlineOrderA, VENDOR_B_PRODUCT_ID, VENDOR_B_BRANCH));
        rejects("reservation orphan order", () -> db.update(reservation,
            VENDOR_A_TENANT, "p005-missing-order", VENDOR_A_PRODUCT_ID, VENDOR_A_BRANCH));
        rejects("reservation null tenant", () -> db.update("""
            INSERT INTO stock_reservations(tenant_id,order_id,product_id,branch_id,quantity,state,expires_at)
            VALUES(NULL,?,?,?,1,'HELD',CURRENT_TIMESTAMP)
            """, onlineOrderA, VENDOR_A_PRODUCT_ID, VENDOR_A_BRANCH));
        rejects("reservation duplicate composite key", () -> db.update(reservation,
            VENDOR_A_TENANT, onlineOrderA, VENDOR_A_PRODUCT_ID, VENDOR_A_BRANCH));
        rejects("reservation cross-tenant update", () -> db.update("""
            UPDATE stock_reservations SET tenant_id=? WHERE tenant_id=? AND order_id=? AND product_id=?
            """, VENDOR_B_TENANT, VENDOR_A_TENANT, onlineOrderA, VENDOR_A_PRODUCT_ID));
        rejects("reservation UPDATE foreign order", () -> db.update(
            "UPDATE stock_reservations SET order_id=? WHERE tenant_id=? AND order_id=? AND product_id=?",
            onlineOrderB, VENDOR_A_TENANT, onlineOrderA, VENDOR_A_PRODUCT_ID));
        rejects("reservation UPDATE foreign stock branch", () -> db.update(
            "UPDATE stock_reservations SET branch_id=? WHERE tenant_id=? AND order_id=? AND product_id=?",
            VENDOR_B_BRANCH, VENDOR_A_TENANT, onlineOrderA, VENDOR_A_PRODUCT_ID));
        rejects("reservation UPDATE foreign inventory product", () -> db.update(
            "UPDATE stock_reservations SET product_id=? WHERE tenant_id=? AND order_id=? AND product_id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, onlineOrderA, VENDOR_A_PRODUCT_ID));

        String receipt = """
            INSERT INTO inventory_receipts(id,tenant_id,branch_id,product_id,quantity,actor,reason,
                command_key,available_after,created_at)
            VALUES(?,?,?,?,1,?,?,?,6,CURRENT_TIMESTAMP)
            """;
        long branchAWithoutPos = db.queryForObject(
            "SELECT COALESCE(MAX(id),0)+1 FROM branches", Long.class);
        long branchBWithoutPos = branchAWithoutPos + 1;
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(?,?,?),(?,?,?)",
            branchAWithoutPos, VENDOR_A_TENANT, "P005 branch without POS stock A",
            branchBWithoutPos, VENDOR_B_TENANT, "P005 branch without POS stock B");
        // FK-PROOF: fk_inventory_receipts_pos_stock_location same-tenant positive INSERT
        // FK-PROOF: inventory_receipts_ibfk_1 same-tenant positive INSERT
        // FK-PROOF: inventory_receipts_ibfk_2 same-tenant positive INSERT
        db.update(receipt, "p005-receipt-a", VENDOR_A_TENANT, VENDOR_A_BRANCH,
            VENDOR_A_PRODUCT_ID, VENDOR_A, "P005 tenant receipt", "p005-receipt-a-key");
        db.update(receipt, "p005-receipt-b", VENDOR_B_TENANT, VENDOR_B_BRANCH,
            VENDOR_B_PRODUCT_ID, VENDOR_B, "P005 tenant receipt", "p005-receipt-b-key");
        // FK-PROOF: fk_inventory_receipts_pos_stock_location foreign-parent INSERT
        rejects("inventory receipt without POS stock location INSERT", () -> db.update(receipt,
            "p005-receipt-a-no-pos", VENDOR_A_TENANT, branchAWithoutPos,
            VENDOR_A_PRODUCT_ID, VENDOR_A, "P005 missing POS stock row", "p005-receipt-a-no-pos-key"));
        // FK-PROOF: fk_inventory_receipts_pos_stock_location foreign-parent UPDATE
        rejects("inventory receipt without POS stock location UPDATE", () -> db.update(
            "UPDATE inventory_receipts SET branch_id=? WHERE tenant_id=? AND id=?",
            branchAWithoutPos, VENDOR_A_TENANT, "p005-receipt-a"));
        // FK-PROOF: fk_inventory_receipts_pos_stock_location tenant-substitution UPDATE
        rejects("inventory receipt POS location tenant substitution", () -> db.update("""
            UPDATE inventory_receipts SET tenant_id=?,branch_id=?,product_id=?,actor=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, branchBWithoutPos, VENDOR_B_PRODUCT_ID, VENDOR_B,
            VENDOR_A_TENANT, "p005-receipt-a"));
        // FK-PROOF: inventory_receipts_ibfk_2 tenant-substitution UPDATE
        rejects("inventory receipt product tenant substitution", () -> db.update("""
            UPDATE inventory_receipts SET tenant_id=?,branch_id=?,actor=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B, VENDOR_A_TENANT, "p005-receipt-a"));
        // FK-PROOF: inventory_receipts_ibfk_2 foreign-parent INSERT
        rejects("receipt cross-tenant product", () -> db.update(receipt,
            "p005-receipt-a-foreign", VENDOR_A_TENANT, VENDOR_A_BRANCH,
            VENDOR_B_PRODUCT_ID, VENDOR_A, "P005 foreign receipt", "p005-receipt-a-foreign-key"));
        // FK-PROOF: inventory_receipts_ibfk_2 foreign-parent UPDATE
        rejects("receipt UPDATE foreign product", () -> db.update(
            "UPDATE inventory_receipts SET product_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, "p005-receipt-a"));
        rejects("receipt UPDATE foreign branch", () -> db.update(
            "UPDATE inventory_receipts SET branch_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_BRANCH, VENDOR_A_TENANT, "p005-receipt-a"));
        rejects("receipt cross-tenant branch", () -> db.update(receipt,
            "p005-receipt-a-foreign-branch", VENDOR_A_TENANT, VENDOR_B_BRANCH,
            VENDOR_A_PRODUCT_ID, VENDOR_A, "P005 foreign branch", "p005-receipt-a-foreign-branch-key"));
        rejects("receipt orphan product", () -> db.update(receipt,
            "p005-receipt-a-orphan", VENDOR_A_TENANT, VENDOR_A_BRANCH,
            9_879_999L, VENDOR_A, "P005 orphan product", "p005-receipt-a-orphan-key"));
        rejects("receipt null tenant", () -> db.update("""
            INSERT INTO inventory_receipts(id,tenant_id,branch_id,product_id,quantity,actor,reason,
                command_key,available_after,created_at)
            VALUES(?,NULL,?,?,1,?,?,?,6,CURRENT_TIMESTAMP)
            """, "p005-receipt-null", VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID,
            VENDOR_A, "P005 null tenant", "p005-receipt-null-key"));
        rejects("receipt duplicate scoped command", () -> db.update(receipt,
            "p005-receipt-a-duplicate", VENDOR_A_TENANT, VENDOR_A_BRANCH,
            VENDOR_A_PRODUCT_ID, VENDOR_A, "P005 duplicate", "p005-receipt-a-key"));

        String serial = """
            INSERT INTO inventory_receipt_serial_assets(tenant_id,branch_id,receipt_id,product_id,serial_number,recorded_by)
            VALUES(?,?,?,?,?,?)
            """;
        // FK-PROOF: fk_inventory_receipt_serial_asset_receipt same-tenant positive INSERT
        // FK-PROOF: fk_inventory_receipt_serial_asset_product same-tenant positive INSERT
        // FK-PROOF: fk_inventory_receipt_serial_asset_actor same-tenant positive INSERT
        db.update(serial, VENDOR_A_TENANT, VENDOR_A_BRANCH, "p005-receipt-a",
            VENDOR_A_PRODUCT_ID, "P005-A-SERIAL-001", VENDOR_A);
        db.update(serial, VENDOR_B_TENANT, VENDOR_B_BRANCH, "p005-receipt-b",
            VENDOR_B_PRODUCT_ID, "P005-B-SERIAL-001", VENDOR_B);
        // FK-PROOF: fk_inventory_receipt_serial_asset_receipt foreign-parent INSERT
        rejects("receipt serial foreign receipt/product", () -> db.update(serial,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, "p005-receipt-b", VENDOR_A_PRODUCT_ID,
            "P005-A-SERIAL-FOREIGN", VENDOR_A));
        rejects("receipt serial foreign product", () -> db.update(serial,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, "p005-receipt-a", VENDOR_B_PRODUCT_ID,
            "P005-A-SERIAL-FOREIGN-PRODUCT", VENDOR_A));
        // FK-PROOF: fk_inventory_receipt_serial_asset_actor foreign-parent INSERT
        rejects("receipt serial foreign actor", () -> db.update(serial,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, "p005-receipt-a", VENDOR_A_PRODUCT_ID,
            "P005-A-SERIAL-FOREIGN-ACTOR", VENDOR_B));
        rejects("receipt serial orphan", () -> db.update(serial,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, "p005-missing-receipt",
            VENDOR_A_PRODUCT_ID, "P005-A-SERIAL-ORPHAN", VENDOR_A));
        rejects("receipt serial null tenant", () -> db.update("""
            INSERT INTO inventory_receipt_serial_assets(tenant_id,branch_id,receipt_id,product_id,serial_number,recorded_by)
            VALUES(NULL,?,?,?,?,?)
            """, VENDOR_A_BRANCH, "p005-receipt-a", VENDOR_A_PRODUCT_ID,
            "P005-A-SERIAL-NULL", VENDOR_A));
        rejects("receipt serial duplicate tenant serial", () -> db.update(serial,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, "p005-receipt-a", VENDOR_A_PRODUCT_ID,
            "P005-A-SERIAL-001", VENDOR_A));
        rejects("receipt serial UPDATE foreign receipt", () -> db.update(
            "UPDATE inventory_receipt_serial_assets SET receipt_id=? WHERE tenant_id=? AND serial_number=?",
            "p005-receipt-b", VENDOR_A_TENANT, "P005-A-SERIAL-001"));
        rejects("receipt serial UPDATE foreign product", () -> db.update(
            "UPDATE inventory_receipt_serial_assets SET product_id=? WHERE tenant_id=? AND serial_number=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, "P005-A-SERIAL-001"));
        rejects("receipt serial UPDATE foreign actor", () -> db.update(
            "UPDATE inventory_receipt_serial_assets SET recorded_by=? WHERE tenant_id=? AND serial_number=?",
            VENDOR_B, VENDOR_A_TENANT, "P005-A-SERIAL-001"));
        rejects("receipt serial UPDATE tenant substitution", () -> db.update(
            "UPDATE inventory_receipt_serial_assets SET tenant_id=? WHERE tenant_id=? AND serial_number=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, "P005-A-SERIAL-001"));
        // FK-PROOF: fk_inventory_receipt_serial_asset_receipt immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_inventory_receipt_serial_asset_product immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_inventory_receipt_serial_asset_actor immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "inventory_receipt_serial_assets",
            "tenant_id=? AND serial_number=?", VENDOR_A_TENANT, "P005-A-SERIAL-001");
    }

    @Test
    void posProjectionsReturnsAndRefundChildrenRejectForeignSessionOrderAndReturn() {
        String activeDraft = """
            INSERT INTO pos_active_drafts(tenant_id,branch_id,cashier,session_id,order_reference)
            VALUES(?,?,?,?,?)
            """;
        // FK-PROOF: fk_pos_active_draft_order same-tenant positive INSERT
        // FK-PROOF: pos_active_drafts_ibfk_1 same-tenant positive INSERT
        db.update(activeDraft, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, SESSION_A, posDraftA);
        db.update(activeDraft, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B, SESSION_B, posDraftB);
        // FK-PROOF: fk_pos_active_draft_order tenant-substitution UPDATE
        rejects("active draft order tenant substitution", () -> db.update("""
            UPDATE pos_active_drafts SET tenant_id=?,branch_id=?,cashier=?,session_id=?
            WHERE tenant_id=? AND order_reference=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B, SESSION_B, VENDOR_A_TENANT, posDraftA));
        // FK-PROOF: fk_pos_active_draft_order foreign-parent UPDATE
        rejects("active draft UPDATE foreign order", () -> db.update(
            "UPDATE pos_active_drafts SET order_reference=? WHERE tenant_id=? AND order_reference=?",
            posDraftB, VENDOR_A_TENANT, posDraftA));
        rejects("active draft UPDATE foreign session", () -> db.update(
            "UPDATE pos_active_drafts SET session_id=? WHERE tenant_id=? AND order_reference=?",
            SESSION_B, VENDOR_A_TENANT, posDraftA));
        rejects("active draft UPDATE foreign cashier", () -> db.update(
            "UPDATE pos_active_drafts SET cashier=? WHERE tenant_id=? AND order_reference=?",
            VENDOR_B, VENDOR_A_TENANT, posDraftA));
        // FK-PROOF: fk_pos_active_draft_order foreign-parent INSERT
        rejects("active draft foreign order/session", () -> db.update(activeDraft,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, SESSION_A, posDraftB));
        rejects("active draft orphan order", () -> db.update(activeDraft,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, SESSION_A, "p005-missing-pos-order"));
        rejects("active draft null tenant", () -> db.update("""
            INSERT INTO pos_active_drafts(tenant_id,branch_id,cashier,session_id,order_reference)
            VALUES(NULL,?,?,?,?)
            """, VENDOR_A_BRANCH, VENDOR_A, SESSION_A, posDraftA));
        rejects("active draft duplicate", () -> db.update(activeDraft,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, SESSION_A, posDraftA));

        String drawer = """
            INSERT INTO pos_drawer_tenders(id,tenant_id,branch_id,session_id,order_reference,cash_received,change_given)
            VALUES(?,?,?,?,?,100,0)
            """;
        // FK-PROOF: fk_pos_drawer_tender_order same-tenant positive INSERT
        // FK-PROOF: fk_pos_drawer_tender_branch same-tenant positive INSERT
        // FK-PROOF: fk_pos_drawer_tender_session same-tenant positive INSERT
        db.update(drawer, "p005-drawer-a", VENDOR_A_TENANT, VENDOR_A_BRANCH, SESSION_A, posDraftA);
        db.update(drawer, "p005-drawer-b", VENDOR_B_TENANT, VENDOR_B_BRANCH, SESSION_B, posDraftB);
        // FK-PROOF: fk_pos_drawer_tender_order tenant-substitution UPDATE
        rejects("drawer tender order tenant substitution", () -> db.update("""
            UPDATE pos_drawer_tenders SET tenant_id=?,branch_id=?,session_id=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, SESSION_B, VENDOR_A_TENANT, "p005-drawer-a"));
        rejects("drawer tender UPDATE foreign branch", () -> db.update(
            "UPDATE pos_drawer_tenders SET branch_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_BRANCH, VENDOR_A_TENANT, "p005-drawer-a"));
        rejects("drawer tender UPDATE foreign session", () -> db.update(
            "UPDATE pos_drawer_tenders SET session_id=? WHERE tenant_id=? AND id=?",
            SESSION_B, VENDOR_A_TENANT, "p005-drawer-a"));
        // FK-PROOF: fk_pos_drawer_tender_order foreign-parent UPDATE
        rejects("drawer tender UPDATE foreign order", () -> db.update(
            "UPDATE pos_drawer_tenders SET order_reference=? WHERE tenant_id=? AND id=?",
            posDraftB, VENDOR_A_TENANT, "p005-drawer-a"));
        // FK-PROOF: fk_pos_drawer_tender_order foreign-parent INSERT
        rejects("drawer tender foreign session/order", () -> db.update(drawer,
            "p005-drawer-a-foreign", VENDOR_A_TENANT, VENDOR_A_BRANCH, SESSION_A, posDraftB));
        rejects("drawer tender orphan order", () -> db.update(drawer,
            "p005-drawer-a-orphan", VENDOR_A_TENANT, VENDOR_A_BRANCH, SESSION_A, "p005-missing-pos-order"));
        rejects("drawer tender null tenant", () -> db.update("""
            INSERT INTO pos_drawer_tenders(id,tenant_id,branch_id,session_id,order_reference,cash_received,change_given)
            VALUES(?,NULL,?,?,?,?,0)
            """, "p005-drawer-null", VENDOR_A_BRANCH, SESSION_A, posDraftA, 100));
        rejects("drawer tender duplicate id", () -> db.update(drawer,
            "p005-drawer-a", VENDOR_A_TENANT, VENDOR_A_BRANCH, SESSION_A, posDraftA));

        String posReturn = """
            INSERT INTO pos_returns(id,tenant_id,branch_id,order_id,requester,session_id,idempotency_key,
                request_hash,reason,proof,proof_note,state,created_at)
            VALUES(?,?,?,?,?,?,?,?,'P005 return','ORDER_AND_ITEM_VERIFIED','P005 verified item','REQUESTED',CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: pos_returns_ibfk_1 same-tenant positive INSERT
        // FK-PROOF: pos_returns_ibfk_2 same-tenant positive INSERT
        db.update(posReturn, "p005-return-a", VENDOR_A_TENANT, VENDOR_A_BRANCH, posPaidA,
            VENDOR_A, SESSION_A, "p005-return-a-key", "1".repeat(64));
        db.update(posReturn, "p005-return-b", VENDOR_B_TENANT, VENDOR_B_BRANCH, posPaidB,
            VENDOR_B, SESSION_B, "p005-return-b-key", "2".repeat(64));
        // FK-PROOF: pos_returns_ibfk_1 foreign-parent UPDATE
        rejects("POS return UPDATE foreign order", () -> db.update(
            "UPDATE pos_returns SET order_id=? WHERE tenant_id=? AND id=?",
            posPaidB, VENDOR_A_TENANT, "p005-return-a"));
        // FK-PROOF: pos_returns_ibfk_2 foreign-parent UPDATE
        rejects("POS return UPDATE foreign session", () -> db.update(
            "UPDATE pos_returns SET requester=?,session_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B, SESSION_B, VENDOR_A_TENANT, "p005-return-a"));
        // FK-PROOF: pos_returns_ibfk_1 tenant-substitution UPDATE
        rejects("POS return order tenant substitution", () -> db.update("""
            UPDATE pos_returns SET tenant_id=?,branch_id=?,requester=?,session_id=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B, SESSION_B, VENDOR_A_TENANT, "p005-return-a"));
        // FK-PROOF: pos_returns_ibfk_2 tenant-substitution UPDATE
        rejects("POS return session tenant substitution", () -> db.update("""
            UPDATE pos_returns SET tenant_id=?,branch_id=?,order_id=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, posPaidB, VENDOR_A_TENANT, "p005-return-a"));
        // FK-PROOF: pos_returns_ibfk_1 foreign-parent INSERT
        rejects("return foreign order", () -> db.update(posReturn,
            "p005-return-a-foreign", VENDOR_A_TENANT, VENDOR_A_BRANCH, posPaidB,
            VENDOR_A, SESSION_A, "p005-return-a-foreign-key", "3".repeat(64)));
        // FK-PROOF: pos_returns_ibfk_2 foreign-parent INSERT
        rejects("return foreign session", () -> db.update(posReturn,
            "p005-return-a-foreign-session", VENDOR_A_TENANT, VENDOR_A_BRANCH, posPaidA,
            VENDOR_B, SESSION_B, "p005-return-a-foreign-session-key", "4".repeat(64)));
        rejects("return orphan order", () -> db.update(posReturn,
            "p005-return-a-orphan", VENDOR_A_TENANT, VENDOR_A_BRANCH, "p005-missing-order",
            VENDOR_A, SESSION_A, "p005-return-a-orphan-key", "5".repeat(64)));
        rejects("return null tenant", () -> db.update("""
            INSERT INTO pos_returns(id,tenant_id,branch_id,order_id,requester,session_id,idempotency_key,
                request_hash,reason,proof,proof_note,state,created_at)
            VALUES(?,NULL,?,?,?,?,?,?, 'P005 return','ORDER_AND_ITEM_VERIFIED','P005 verified item','REQUESTED',CURRENT_TIMESTAMP)
            """, "p005-return-null", VENDOR_A_BRANCH, posPaidA, VENDOR_A, SESSION_A,
            "p005-return-null-key", "6".repeat(64)));

        String returnItem = """
            INSERT INTO pos_return_items(tenant_id,return_id,order_id,product_id,name,quantity)
            VALUES(?,?,?,?,?,1)
            """;
        // FK-PROOF: pos_return_items_ibfk_1 same-tenant positive INSERT
        // FK-PROOF: pos_return_items_ibfk_2 same-tenant positive INSERT
        db.update(returnItem, VENDOR_A_TENANT, "p005-return-a", posPaidA, VENDOR_A_PRODUCT_ID, "Vendor A returned item");
        db.update(returnItem, VENDOR_B_TENANT, "p005-return-b", posPaidB, VENDOR_B_PRODUCT_ID, "Vendor B returned item");
        // FK-PROOF: pos_return_items_ibfk_1 foreign-parent INSERT
        rejects("return item foreign return/order/product", () -> db.update(returnItem,
            VENDOR_A_TENANT, "p005-return-b", posPaidA, VENDOR_A_PRODUCT_ID, "Foreign return"));
        // FK-PROOF: pos_return_items_ibfk_2 foreign-parent INSERT
        rejects("return item foreign product", () -> db.update(returnItem,
            VENDOR_A_TENANT, "p005-return-a", posPaidA, VENDOR_B_PRODUCT_ID, "Foreign product"));
        rejects("return item orphan return", () -> db.update(returnItem,
            VENDOR_A_TENANT, "p005-missing-return", posPaidA, VENDOR_A_PRODUCT_ID, "Orphan return"));
        // FK-PROOF: pos_return_items_ibfk_1 foreign-parent UPDATE
        rejects("return item UPDATE foreign return", () -> db.update(
            "UPDATE pos_return_items SET return_id=? WHERE tenant_id=? AND return_id=?",
            "p005-return-b", VENDOR_A_TENANT, "p005-return-a"));
        // FK-PROOF: pos_return_items_ibfk_2 foreign-parent UPDATE
        rejects("return item UPDATE foreign order item", () -> db.update(
            "UPDATE pos_return_items SET product_id=? WHERE tenant_id=? AND return_id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, "p005-return-a"));
        // FK-PROOF: pos_return_items_ibfk_1 tenant-substitution UPDATE
        rejects("return item parent tenant substitution", () -> db.update("""
            UPDATE pos_return_items SET tenant_id=?,order_id=?,product_id=?
            WHERE tenant_id=? AND return_id=?
            """, VENDOR_B_TENANT, posPaidB, VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, "p005-return-a"));
        // FK-PROOF: pos_return_items_ibfk_2 tenant-substitution UPDATE.
        // Keep the return parent tuple valid in tenant B; only its order-item
        // product reference remains tenant A, isolating this composite edge.
        rejects("return item order-item tenant substitution", () -> db.update("""
            UPDATE pos_return_items SET tenant_id=?,return_id=?,order_id=?
            WHERE tenant_id=? AND return_id=?
            """, VENDOR_B_TENANT, "p005-return-b", posPaidB,
            VENDOR_A_TENANT, "p005-return-a"));

        String returnEvent = """
            INSERT INTO pos_return_events(id,tenant_id,return_id,actor,action,note,created_at)
            VALUES(?,?,? ,?,'REQUESTED','P005 event',CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: pos_return_events_ibfk_1 same-tenant positive INSERT
        db.update(returnEvent, "p005-return-event-a", VENDOR_A_TENANT, "p005-return-a", VENDOR_A);
        db.update(returnEvent, "p005-return-event-b", VENDOR_B_TENANT, "p005-return-b", VENDOR_B);
        // FK-PROOF: pos_return_events_ibfk_1 foreign-parent INSERT
        rejects("return event foreign parent", () -> db.update(returnEvent,
            "p005-return-event-a-foreign", VENDOR_A_TENANT, "p005-return-b", VENDOR_A));
        rejects("return event orphan parent", () -> db.update(returnEvent,
            "p005-return-event-a-orphan", VENDOR_A_TENANT, "p005-missing-return", VENDOR_A));
        // FK-PROOF: pos_return_events_ibfk_1 foreign-parent UPDATE
        rejects("return event UPDATE foreign parent", () -> db.update(
            "UPDATE pos_return_events SET return_id=? WHERE tenant_id=? AND id=?",
            "p005-return-b", VENDOR_A_TENANT, "p005-return-event-a"));
        // FK-PROOF: pos_return_events_ibfk_1 tenant-substitution UPDATE
        rejects("return event UPDATE tenant substitution", () -> db.update(
            "UPDATE pos_return_events SET tenant_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, "p005-return-event-a"));

        String refund = """
            INSERT INTO pos_cash_refunds(id,tenant_id,branch_id,return_id,order_id,original_receipt,
                cashier,return_requester,session_id,idempotency_key,request_hash,quote_hash,amount,reason,paid_at)
            VALUES(?,?,?,?,?,? ,?,?,?, ?,?,?,10.00,'P005 refund',CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: pos_cash_refunds_ibfk_1 same-tenant positive INSERT
        // FK-PROOF: pos_cash_refunds_ibfk_2 same-tenant positive INSERT
        // FK-PROOF: pos_cash_refunds_ibfk_3 same-tenant positive INSERT
        db.update(refund, "p005-refund-a", VENDOR_A_TENANT, VENDOR_A_BRANCH, "p005-return-a",
            posPaidA, 5001L, VENDOR_A, CUSTOMER_A, SESSION_A,
            "p005-refund-a-key", "7".repeat(64), "8".repeat(64));
        db.update(refund, "p005-refund-b", VENDOR_B_TENANT, VENDOR_B_BRANCH, "p005-return-b",
            posPaidB, 5002L, VENDOR_B, CUSTOMER_B, SESSION_B,
            "p005-refund-b-key", "9".repeat(64), "a".repeat(64));
        // FK-PROOF: pos_cash_refunds_ibfk_1 tenant-substitution UPDATE
        rejects("cash refund return tenant substitution", () -> db.update("""
            UPDATE pos_cash_refunds SET tenant_id=?,branch_id=?,order_id=?,cashier=?,session_id=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, posPaidB, VENDOR_B, SESSION_B, VENDOR_A_TENANT, "p005-refund-a"));
        // FK-PROOF: pos_cash_refunds_ibfk_2 tenant-substitution UPDATE
        rejects("cash refund order tenant substitution", () -> db.update("""
            UPDATE pos_cash_refunds SET tenant_id=?,branch_id=?,return_id=?,cashier=?,session_id=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, "p005-return-b", VENDOR_B, SESSION_B, VENDOR_A_TENANT, "p005-refund-a"));
        // FK-PROOF: pos_cash_refunds_ibfk_3 tenant-substitution UPDATE
        rejects("cash refund session tenant substitution", () -> db.update("""
            UPDATE pos_cash_refunds SET tenant_id=?,branch_id=?,return_id=?,order_id=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, "p005-return-b", posPaidB, VENDOR_A_TENANT, "p005-refund-a"));
        // FK-PROOF: pos_cash_refunds_ibfk_1 foreign-parent INSERT
        rejects("refund foreign return/order", () -> db.update(refund,
            "p005-refund-a-foreign", VENDOR_A_TENANT, VENDOR_A_BRANCH, "p005-return-b",
            posPaidA, 5001L, VENDOR_A, CUSTOMER_A, SESSION_A,
            "p005-refund-a-foreign-key", "b".repeat(64), "c".repeat(64)));
        // FK-PROOF: pos_cash_refunds_ibfk_2 foreign-parent INSERT
        rejects("refund foreign order INSERT", () -> db.update(refund,
            "p005-refund-a-foreign-order", VENDOR_A_TENANT, VENDOR_A_BRANCH, "p005-return-a",
            posPaidB, 5001L, VENDOR_A, CUSTOMER_A, SESSION_A,
            "p005-refund-a-foreign-order-key", "d".repeat(64), "e".repeat(64)));
        // FK-PROOF: pos_cash_refunds_ibfk_3 foreign-parent INSERT
        rejects("refund foreign session", () -> db.update(refund,
            "p005-refund-a-foreign-session", VENDOR_A_TENANT, VENDOR_A_BRANCH, "p005-return-a",
            posPaidA, 5001L, VENDOR_B, CUSTOMER_A, SESSION_B,
            "p005-refund-a-foreign-session-key", "d".repeat(64), "e".repeat(64)));
        rejects("refund orphan return", () -> db.update(refund,
            "p005-refund-a-orphan", VENDOR_A_TENANT, VENDOR_A_BRANCH, "p005-missing-return",
            posPaidA, 5001L, VENDOR_A, CUSTOMER_A, SESSION_A,
            "p005-refund-a-orphan-key", "f".repeat(64), "0".repeat(64)));
        // FK-PROOF: pos_cash_refunds_ibfk_1 foreign-parent UPDATE
        rejects("refund UPDATE foreign return", () -> db.update(
            "UPDATE pos_cash_refunds SET return_id=? WHERE tenant_id=? AND id=?",
            "p005-return-b", VENDOR_A_TENANT, "p005-refund-a"));
        // FK-PROOF: pos_cash_refunds_ibfk_2 foreign-parent UPDATE
        rejects("refund UPDATE foreign order", () -> db.update(
            "UPDATE pos_cash_refunds SET order_id=? WHERE tenant_id=? AND id=?",
            posPaidB, VENDOR_A_TENANT, "p005-refund-a"));
        // FK-PROOF: pos_cash_refunds_ibfk_3 foreign-parent UPDATE
        rejects("refund UPDATE foreign session", () -> db.update(
            "UPDATE pos_cash_refunds SET session_id=? WHERE tenant_id=? AND id=?",
            SESSION_B, VENDOR_A_TENANT, "p005-refund-a"));

        String refundItem = """
            INSERT INTO pos_cash_refund_items(tenant_id,refund_id,return_id,order_id,product_id,name,
                quantity,net,tax,amount)
            VALUES(?,?,?,?,?,?,1,10.00,0.00,10.00)
            """;
        // FK-PROOF: pos_cash_refund_items_ibfk_1 same-tenant positive INSERT
        // FK-PROOF: pos_cash_refund_items_ibfk_2 same-tenant positive INSERT
        // FK-PROOF: pos_cash_refund_items_ibfk_3 same-tenant positive INSERT
        db.update(refundItem, VENDOR_A_TENANT, "p005-refund-a", "p005-return-a", posPaidA,
            VENDOR_A_PRODUCT_ID, "Vendor A refunded item");
        db.update(refundItem, VENDOR_B_TENANT, "p005-refund-b", "p005-return-b", posPaidB,
            VENDOR_B_PRODUCT_ID, "Vendor B refunded item");
        // FK-PROOF: pos_cash_refund_items_ibfk_1 foreign-parent INSERT
        rejects("refund item foreign refund/return/product", () -> db.update(refundItem,
            VENDOR_A_TENANT, "p005-refund-b", "p005-return-a", posPaidA,
            VENDOR_A_PRODUCT_ID, "Foreign refund"));
        // FK-PROOF: pos_cash_refund_items_ibfk_2 foreign-parent INSERT
        // FK-PROOF: pos_cash_refund_items_ibfk_3 foreign-parent INSERT
        rejects("refund item foreign product", () -> db.update(refundItem,
            VENDOR_A_TENANT, "p005-refund-a", "p005-return-a", posPaidA,
            VENDOR_B_PRODUCT_ID, "Foreign product"));
        rejects("refund item orphan refund", () -> db.update(refundItem,
            VENDOR_A_TENANT, "p005-missing-refund", "p005-return-a", posPaidA,
            VENDOR_A_PRODUCT_ID, "Orphan refund"));
        // FK-PROOF: pos_cash_refund_items_ibfk_1 foreign-parent UPDATE
        rejects("refund item UPDATE foreign refund", () -> db.update(
            "UPDATE pos_cash_refund_items SET refund_id=? WHERE tenant_id=? AND refund_id=?",
            "p005-refund-b", VENDOR_A_TENANT, "p005-refund-a"));
        // FK-PROOF: pos_cash_refund_items_ibfk_2 foreign-parent UPDATE
        rejects("refund item UPDATE foreign return", () -> db.update(
            "UPDATE pos_cash_refund_items SET return_id=? WHERE tenant_id=? AND refund_id=?",
            "p005-return-b", VENDOR_A_TENANT, "p005-refund-a"));
        // FK-PROOF: pos_cash_refund_items_ibfk_3 foreign-parent UPDATE
        rejects("refund item UPDATE foreign order", () -> db.update(
            "UPDATE pos_cash_refund_items SET order_id=? WHERE tenant_id=? AND refund_id=?",
            posPaidB, VENDOR_A_TENANT, "p005-refund-a"));
        rejects("refund item UPDATE foreign order product", () -> db.update(
            "UPDATE pos_cash_refund_items SET product_id=? WHERE tenant_id=? AND refund_id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, "p005-refund-a"));
        // FK-PROOF: pos_cash_refund_items_ibfk_1 tenant-substitution UPDATE
        // FK-PROOF: pos_cash_refund_items_ibfk_2 tenant-substitution UPDATE
        // FK-PROOF: pos_cash_refund_items_ibfk_3 tenant-substitution UPDATE
        rejects("refund item UPDATE tenant substitution", () -> db.update(
            "UPDATE pos_cash_refund_items SET tenant_id=? WHERE tenant_id=? AND refund_id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, "p005-refund-a"));

        assertThat(db.queryForObject("SELECT COUNT(*) FROM pos_cash_refunds WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM pos_return_items WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
    }

    @Test
    void shipmentSerialInstallationServiceAndWarrantyChildrenRejectForeignOwners() {
        String shipment = """
            INSERT INTO shipments(tenant_id,order_id,carrier,tracking_reference,created_by)
            VALUES(?,?, 'P005 Carrier', ?,?)
            """;
        // FK-PROOF: fk_shipments_order same-tenant positive INSERT
        // FK-PROOF: fk_shipments_actor same-tenant positive INSERT
        db.update(shipment, VENDOR_A_TENANT, onlineOrderA, "P005-TRACK-A", VENDOR_A);
        db.update(shipment, VENDOR_B_TENANT, onlineOrderB, "P005-TRACK-B", VENDOR_B);
        Long shipmentA = db.queryForObject("SELECT id FROM shipments WHERE tenant_id=? AND tracking_reference=?",
            Long.class, VENDOR_A_TENANT, "P005-TRACK-A");
        Long shipmentB = db.queryForObject("SELECT id FROM shipments WHERE tenant_id=? AND tracking_reference=?",
            Long.class, VENDOR_B_TENANT, "P005-TRACK-B");
        // FK-PROOF: fk_shipments_order tenant-substitution UPDATE
        rejects("shipment order tenant substitution", () -> db.update("""
            UPDATE shipments SET tenant_id=?,created_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B, VENDOR_A_TENANT, shipmentA));
        // FK-PROOF: fk_shipments_actor tenant-substitution UPDATE
        rejects("shipment actor tenant substitution", () -> db.update("""
            UPDATE shipments SET tenant_id=?,order_id=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, onlineOrderB, VENDOR_A_TENANT, shipmentA));
        // FK-PROOF: fk_shipments_order foreign-parent INSERT
        rejects("shipment foreign order", () -> db.update(shipment,
            VENDOR_A_TENANT, onlineOrderB, "P005-TRACK-A-FOREIGN", VENDOR_A));
        // FK-PROOF: fk_shipments_actor foreign-parent INSERT
        rejects("shipment foreign actor", () -> db.update(shipment,
            VENDOR_A_TENANT, onlineOrderA, "P005-TRACK-A-FOREIGN-ACTOR", VENDOR_B));
        // FK-PROOF: fk_shipments_order foreign-parent UPDATE
        rejects("shipment UPDATE foreign order", () -> db.update(
            "UPDATE shipments SET order_id=? WHERE tenant_id=? AND id=?", onlineOrderB, VENDOR_A_TENANT, shipmentA));
        // FK-PROOF: fk_shipments_actor foreign-parent UPDATE
        rejects("shipment UPDATE foreign creator", () -> db.update(
            "UPDATE shipments SET created_by=? WHERE tenant_id=? AND id=?", VENDOR_B, VENDOR_A_TENANT, shipmentA));
        rejects("shipment duplicate tenant order", () -> db.update(shipment,
            VENDOR_A_TENANT, onlineOrderA, "P005-TRACK-A-DUPLICATE", VENDOR_A));

        String shipmentEvent = """
            INSERT INTO shipment_events(tenant_id,shipment_id,event_code,description,reason,actor_username)
            VALUES(?,?,'DISPATCHED','P005 shipment event','P005 tenant probe',?)
            """;
        // FK-PROOF: fk_shipment_events_shipment same-tenant positive INSERT
        // FK-PROOF: fk_shipment_events_actor same-tenant positive INSERT
        db.update(shipmentEvent, VENDOR_A_TENANT, shipmentA, VENDOR_A);
        db.update(shipmentEvent, VENDOR_B_TENANT, shipmentB, VENDOR_B);
        // FK-PROOF: fk_shipment_events_shipment foreign-parent INSERT
        rejects("shipment event foreign parent", () -> db.update(shipmentEvent,
            VENDOR_A_TENANT, shipmentB, VENDOR_A));
        // FK-PROOF: fk_shipment_events_actor foreign-parent INSERT
        rejects("shipment event foreign actor", () -> db.update(shipmentEvent,
            VENDOR_A_TENANT, shipmentA, VENDOR_B));
        Long shipmentEventA = db.queryForObject(
            "SELECT id FROM shipment_events WHERE tenant_id=? AND shipment_id=? ORDER BY id LIMIT 1",
            Long.class, VENDOR_A_TENANT, shipmentA);
        // FK-PROOF: fk_shipment_events_shipment foreign-parent UPDATE
        rejects("shipment event UPDATE foreign parent", () -> db.update(
            "UPDATE shipment_events SET shipment_id=? WHERE tenant_id=? AND id=?", shipmentB, VENDOR_A_TENANT, shipmentEventA));
        // FK-PROOF: fk_shipment_events_actor foreign-parent UPDATE
        rejects("shipment event UPDATE foreign actor", () -> db.update(
            "UPDATE shipment_events SET actor_username=? WHERE tenant_id=? AND id=?", VENDOR_B, VENDOR_A_TENANT, shipmentEventA));
        // FK-PROOF: fk_shipment_events_shipment tenant-substitution UPDATE
        rejects("shipment event parent tenant substitution", () -> db.update("""
            UPDATE shipment_events SET tenant_id=?,actor_username=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B, VENDOR_A_TENANT, shipmentEventA));
        // FK-PROOF: fk_shipment_events_actor tenant-substitution UPDATE
        rejects("shipment event actor tenant substitution", () -> db.update("""
            UPDATE shipment_events SET tenant_id=?,shipment_id=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, shipmentB, VENDOR_A_TENANT, shipmentEventA));

        String shipmentSerial = """
            INSERT INTO shipment_serial_assets(tenant_id,shipment_id,order_id,product_id,serial_number,recorded_by,reason)
            VALUES(?,?,?,?,?,?,?)
            """;
        // FK-PROOF: fk_shipment_serial_asset_shipment same-tenant positive INSERT
        // FK-PROOF: fk_shipment_serial_asset_order same-tenant positive INSERT
        // FK-PROOF: fk_shipment_serial_asset_order_item same-tenant positive INSERT
        // FK-PROOF: fk_shipment_serial_asset_product same-tenant positive INSERT
        // FK-PROOF: fk_shipment_serial_asset_actor same-tenant positive INSERT
        db.update(shipmentSerial, VENDOR_A_TENANT, shipmentA, onlineOrderA,
            VENDOR_A_PRODUCT_ID, "P005-SHIP-A-001", VENDOR_A, "P005 serial dispatch");
        db.update(shipmentSerial, VENDOR_B_TENANT, shipmentB, onlineOrderB,
            VENDOR_B_PRODUCT_ID, "P005-SHIP-B-001", VENDOR_B, "P005 serial dispatch");
        // FK-PROOF: fk_shipment_serial_asset_shipment foreign-parent INSERT
        rejects("shipment serial foreign shipment/order/product", () -> db.update(shipmentSerial,
            VENDOR_A_TENANT, shipmentB, onlineOrderA, VENDOR_A_PRODUCT_ID,
            "P005-SHIP-A-FOREIGN", VENDOR_A, "P005 foreign shipment"));
        // The order-item FK is tested with a valid same-tenant product that is not
        // present on this order, isolating the composite order-item relationship.
        Long unlistedOrderProductA = db.queryForObject(
            "SELECT COALESCE(MAX(id),0)+1 FROM products", Long.class);
        db.update("""
            INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published,version)
            VALUES(?,?,?,'P005 unlisted order product',1.00,0.00,TRUE,0)
            """, unlistedOrderProductA, VENDOR_A_TENANT, "P005-SERIAL-ORDER-ITEM-PROBE");
        // FK-PROOF: fk_shipment_serial_asset_order_item foreign-parent INSERT
        rejects("shipment serial foreign order item INSERT", () -> db.update(shipmentSerial,
            VENDOR_A_TENANT, shipmentA, onlineOrderA, unlistedOrderProductA,
            "P005-SHIP-A-FOREIGN-ORDER-ITEM", VENDOR_A, "P005 missing order-item relationship"));
        // The separate product and order FKs are implied by the stronger
        // (tenant,order,product) order_items FK and the order_items parent FKs.
        rejects("shipment serial foreign product", () -> db.update(shipmentSerial,
            VENDOR_A_TENANT, shipmentA, onlineOrderA, VENDOR_B_PRODUCT_ID,
            "P005-SHIP-A-FOREIGN-PRODUCT", VENDOR_A, "P005 foreign product"));
        rejects("shipment serial foreign order parent INSERT", () -> db.update(shipmentSerial,
            VENDOR_A_TENANT, shipmentA, onlineOrderB, VENDOR_B_PRODUCT_ID,
            "P005-SHIP-A-FOREIGN-ORDER", VENDOR_A, "P005 foreign order"));
        // FK-PROOF: fk_shipment_serial_asset_actor foreign-parent INSERT
        rejects("shipment serial foreign actor INSERT", () -> db.update(shipmentSerial,
            VENDOR_A_TENANT, shipmentA, onlineOrderA, VENDOR_A_PRODUCT_ID,
            "P005-SHIP-A-FOREIGN-ACTOR", VENDOR_B, "P005 foreign actor"));
        rejects("shipment serial orphan parent", () -> db.update(shipmentSerial,
            VENDOR_A_TENANT, 9_879_998L, onlineOrderA, VENDOR_A_PRODUCT_ID,
            "P005-SHIP-A-ORPHAN", VENDOR_A, "P005 orphan shipment"));
        rejects("shipment serial UPDATE foreign shipment", () -> db.update(
            "UPDATE shipment_serial_assets SET shipment_id=? WHERE tenant_id=? AND serial_number=?",
            shipmentB, VENDOR_A_TENANT, "P005-SHIP-A-001"));
        rejects("shipment serial UPDATE foreign order", () -> db.update(
            "UPDATE shipment_serial_assets SET order_id=? WHERE tenant_id=? AND serial_number=?",
            onlineOrderB, VENDOR_A_TENANT, "P005-SHIP-A-001"));
        rejects("shipment serial UPDATE foreign product", () -> db.update(
            "UPDATE shipment_serial_assets SET product_id=? WHERE tenant_id=? AND serial_number=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, "P005-SHIP-A-001"));
        rejects("shipment serial UPDATE foreign actor", () -> db.update(
            "UPDATE shipment_serial_assets SET recorded_by=? WHERE tenant_id=? AND serial_number=?",
            VENDOR_B, VENDOR_A_TENANT, "P005-SHIP-A-001"));
        rejects("shipment serial UPDATE tenant substitution", () -> db.update(
            "UPDATE shipment_serial_assets SET tenant_id=? WHERE tenant_id=? AND serial_number=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, "P005-SHIP-A-001"));
        // FK-PROOF: fk_shipment_serial_asset_shipment immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_shipment_serial_asset_order immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_shipment_serial_asset_order_item immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_shipment_serial_asset_product immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_shipment_serial_asset_actor immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "shipment_serial_assets",
            "tenant_id=? AND serial_number=?", VENDOR_A_TENANT, "P005-SHIP-A-001");

        // FK-PROOF: fk_installation_job_order same-tenant positive INSERT
        // FK-PROOF: fk_installation_job_assignee same-tenant positive INSERT
        // FK-PROOF: fk_installation_job_created_by same-tenant positive INSERT
        // FK-PROOF: fk_installation_job_updated_by same-tenant positive INSERT
        long installationA = createInstallation(VENDOR_A_TENANT, onlineOrderA, VENDOR_A);
        long installationB = createInstallation(VENDOR_B_TENANT, onlineOrderB, VENDOR_B);
        // FK-PROOF: fk_installation_job_order foreign-parent UPDATE
        rejects("installation job UPDATE foreign order", () -> db.update(
            "UPDATE installation_jobs SET order_id=? WHERE tenant_id=? AND id=?",
            onlineOrderB, VENDOR_A_TENANT, installationA));
        // FK-PROOF: fk_installation_job_assignee foreign-parent UPDATE
        rejects("installation job UPDATE foreign assignee", () -> db.update(
            "UPDATE installation_jobs SET assigned_to=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, installationA));
        // FK-PROOF: fk_installation_job_created_by foreign-parent UPDATE
        rejects("installation job UPDATE foreign creator", () -> db.update(
            "UPDATE installation_jobs SET created_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, installationA));
        // FK-PROOF: fk_installation_job_updated_by foreign-parent UPDATE
        rejects("installation job UPDATE foreign updater", () -> db.update(
            "UPDATE installation_jobs SET updated_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, installationA));
        // FK-PROOF: fk_installation_job_order foreign-parent INSERT
        String installationInsert = """
            INSERT INTO installation_jobs(tenant_id,order_id,site_address,scheduled_at,status,assigned_to,
                created_by,updated_by,created_at,updated_at)
            VALUES(?,?,'P005 foreign parent',CURRENT_TIMESTAMP,'ASSIGNED',?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """;
        rejects("installation job foreign order INSERT", () -> db.update(installationInsert,
            VENDOR_A_TENANT, onlineOrderB, VENDOR_A, VENDOR_A, VENDOR_A));
        // FK-PROOF: fk_installation_job_assignee foreign-parent INSERT
        rejects("installation job foreign assignee INSERT", () -> db.update(installationInsert,
            VENDOR_A_TENANT, onlineOrderA, VENDOR_B, VENDOR_A, VENDOR_A));
        // FK-PROOF: fk_installation_job_created_by foreign-parent INSERT
        rejects("installation job foreign creator INSERT", () -> db.update(installationInsert,
            VENDOR_A_TENANT, onlineOrderA, VENDOR_A, VENDOR_B, VENDOR_A));
        // FK-PROOF: fk_installation_job_updated_by foreign-parent INSERT
        rejects("installation job foreign updater INSERT", () -> db.update(installationInsert,
            VENDOR_A_TENANT, onlineOrderA, VENDOR_A, VENDOR_A, VENDOR_B));
        // Each tenant-substitution probe keeps unrelated parent references valid
        // for tenant B so that only the selected tenant-A parent edge rejects.
        // FK-PROOF: fk_installation_job_order tenant-substitution UPDATE
        rejects("installation job order tenant substitution", () -> db.update("""
            UPDATE installation_jobs SET tenant_id=?,assigned_to=?,created_by=?,updated_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B, VENDOR_B, VENDOR_B, VENDOR_A_TENANT, installationA));
        // FK-PROOF: fk_installation_job_assignee tenant-substitution UPDATE
        rejects("installation job assignee tenant substitution", () -> db.update("""
            UPDATE installation_jobs SET tenant_id=?,order_id=?,created_by=?,updated_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, onlineOrderB, VENDOR_B, VENDOR_B, VENDOR_A_TENANT, installationA));
        // FK-PROOF: fk_installation_job_created_by tenant-substitution UPDATE
        rejects("installation job creator tenant substitution", () -> db.update("""
            UPDATE installation_jobs SET tenant_id=?,order_id=?,assigned_to=?,updated_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, onlineOrderB, VENDOR_B, VENDOR_B, VENDOR_A_TENANT, installationA));
        // FK-PROOF: fk_installation_job_updated_by tenant-substitution UPDATE
        rejects("installation job updater tenant substitution", () -> db.update("""
            UPDATE installation_jobs SET tenant_id=?,order_id=?,assigned_to=?,created_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, onlineOrderB, VENDOR_B, VENDOR_B, VENDOR_A_TENANT, installationA));

        String installationEvent = """
            INSERT INTO installation_events(tenant_id,installation_id,actor_username,event_type,status,note,reason,occurred_at)
            VALUES(?,?,?,'CREATED','ASSIGNED','P005 event','P005 tenant probe',CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_installation_event_job same-tenant positive INSERT
        // FK-PROOF: fk_installation_event_actor same-tenant positive INSERT
        db.update(installationEvent, VENDOR_A_TENANT, installationA, VENDOR_A);
        db.update(installationEvent, VENDOR_B_TENANT, installationB, VENDOR_B);
        // FK-PROOF: fk_installation_event_job foreign-parent INSERT
        rejects("installation event foreign parent", () -> db.update(installationEvent,
            VENDOR_A_TENANT, installationB, VENDOR_A));
        // FK-PROOF: fk_installation_event_actor foreign-parent INSERT
        rejects("installation event foreign actor", () -> db.update(installationEvent,
            VENDOR_A_TENANT, installationA, VENDOR_B));
        Long installationEventA = db.queryForObject(
            "SELECT id FROM installation_events WHERE tenant_id=? AND installation_id=? ORDER BY id LIMIT 1",
            Long.class, VENDOR_A_TENANT, installationA);
        rejects("installation event UPDATE foreign installation", () -> db.update(
            "UPDATE installation_events SET installation_id=? WHERE tenant_id=? AND id=?",
            installationB, VENDOR_A_TENANT, installationEventA));
        rejects("installation event UPDATE foreign actor", () -> db.update(
            "UPDATE installation_events SET actor_username=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, installationEventA));
        // FK-PROOF: fk_installation_event_job immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_installation_event_actor immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "installation_events",
            "tenant_id=? AND id=?", VENDOR_A_TENANT, installationEventA);

        String checklist = """
            INSERT INTO installation_checklist_items(tenant_id,installation_id,item_key,label,sort_order,required,completed)
            VALUES(?,?, 'P005-SAFETY','P005 safety check',1,TRUE,FALSE)
            """;
        // FK-PROOF: fk_installation_checklist_job same-tenant positive INSERT
        // FK-PROOF: fk_installation_checklist_actor same-tenant positive INSERT
        // FK-PROOF: fk_installation_checklist_actor nullable-reference accepted
        db.update(checklist, VENDOR_A_TENANT, installationA);
        db.update(checklist, VENDOR_B_TENANT, installationB);
        assertThat(db.queryForObject("SELECT completed_by FROM installation_checklist_items WHERE tenant_id=? AND installation_id=? AND item_key='P005-SAFETY'",
            String.class, VENDOR_A_TENANT, installationA)).isNull();
        // Positive control for the nullable tenant-qualified completion actor:
        // a completed checklist item accepts an employee from the same tenant.
        db.update("""
            INSERT INTO installation_checklist_items(tenant_id,installation_id,item_key,label,
                sort_order,required,completed,completed_by,completed_at,evidence_note)
            VALUES(?,?,'P005-SAFETY-DONE','P005 completed safety check',2,TRUE,TRUE,?,
                CURRENT_TIMESTAMP(6),'same-tenant completion evidence')
            """, VENDOR_A_TENANT, installationA, VENDOR_A);
        assertThat(db.queryForObject("""
            SELECT completed_by FROM installation_checklist_items
            WHERE tenant_id=? AND installation_id=? AND item_key='P005-SAFETY-DONE'
            """, String.class, VENDOR_A_TENANT, installationA)).isEqualTo(VENDOR_A);
        // FK-PROOF: fk_installation_checklist_actor foreign-parent INSERT
        rejects("checklist foreign completed-by employee", () -> db.update("""
            INSERT INTO installation_checklist_items(tenant_id,installation_id,item_key,label,sort_order,
                required,completed,completed_by,completed_at,evidence_note)
            VALUES(?,?,'P005-FOREIGN-ACTOR','P005 actor probe',90,TRUE,TRUE,?,CURRENT_TIMESTAMP(6),'P005 evidence')
            """, VENDOR_A_TENANT, installationA, VENDOR_B));
        // FK-PROOF: fk_installation_checklist_job foreign-parent INSERT
        rejects("checklist foreign installation", () -> db.update(checklist, VENDOR_A_TENANT, installationB));
        rejects("checklist orphan installation", () -> db.update(checklist, VENDOR_A_TENANT, 9_879_997L));
        rejects("checklist UPDATE foreign installation", () -> db.update(
            "UPDATE installation_checklist_items SET installation_id=? WHERE tenant_id=? AND installation_id=?",
            installationB, VENDOR_A_TENANT, installationA));
        db.update("""
            UPDATE installation_checklist_items SET completed=TRUE,completed_by=?,
                completed_at=CURRENT_TIMESTAMP(6),evidence_note='P005 verified completion evidence'
            WHERE tenant_id=? AND installation_id=? AND item_key='P005-SAFETY'
            """, VENDOR_A, VENDOR_A_TENANT, installationA);
        rejects("checklist item UPDATE foreign completed-by employee", () -> db.update(
            "UPDATE installation_checklist_items SET completed_by=? WHERE tenant_id=? AND installation_id=? AND item_key='P005-SAFETY'",
            VENDOR_B, VENDOR_A_TENANT, installationA));
        // FK-PROOF: fk_installation_checklist_job immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_installation_checklist_actor immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "installation_checklist_items",
            "tenant_id=? AND installation_id=? AND item_key=?", VENDOR_A_TENANT, installationA, "P005-SAFETY");
        String checklistEvent = """
            INSERT INTO installation_checklist_events(tenant_id,installation_id,item_key,actor_username,event_type,evidence_note,occurred_at)
            VALUES(?,?, 'P005-SAFETY',?,'ITEM_COMPLETED','P005 evidence',CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_installation_checklist_event_item same-tenant positive INSERT
        // FK-PROOF: fk_installation_checklist_event_actor same-tenant positive INSERT
        db.update(checklistEvent, VENDOR_A_TENANT, installationA, VENDOR_A);
        db.update(checklistEvent, VENDOR_B_TENANT, installationB, VENDOR_B);
        // FK-PROOF: fk_installation_checklist_event_actor foreign-parent INSERT
        rejects("checklist event foreign actor", () -> db.update(checklistEvent,
            VENDOR_A_TENANT, installationA, VENDOR_B));
        // FK-PROOF: fk_installation_checklist_event_item foreign-parent INSERT
        rejects("checklist event foreign installation", () -> db.update(checklistEvent,
            VENDOR_A_TENANT, installationB, VENDOR_A));
        rejects("checklist event UPDATE foreign item parent", () -> db.update(
            "UPDATE installation_checklist_events SET installation_id=? WHERE tenant_id=? AND installation_id=?",
            installationB, VENDOR_A_TENANT, installationA));
        rejects("checklist event UPDATE tenant substitution", () -> db.update(
            "UPDATE installation_checklist_events SET tenant_id=? WHERE tenant_id=? AND installation_id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, installationA));
        rejectsDatabaseConstraintOrImmutableTrigger("checklist event UPDATE foreign actor is rejected",
            "Installation checklist events are immutable", () -> db.update(
                "UPDATE installation_checklist_events SET actor_username=? WHERE tenant_id=? AND installation_id=? AND item_key=?",
                VENDOR_B, VENDOR_A_TENANT, installationA, "P005-SAFETY"));
        // FK-PROOF: fk_installation_checklist_event_item immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_installation_checklist_event_actor immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "installation_checklist_events",
            "tenant_id=? AND installation_id=? AND item_key=?", VENDOR_A_TENANT, installationA, "P005-SAFETY");

        // FK-PROOF: fk_service_request_order same-tenant positive INSERT
        // FK-PROOF: fk_service_request_installation same-tenant positive INSERT
        // FK-PROOF: fk_service_request_assignee same-tenant positive INSERT
        long requestA = createServiceRequest(VENDOR_A_TENANT, onlineOrderA, installationA, VENDOR_A, "p005-request-a");
        long requestB = createServiceRequest(VENDOR_B_TENANT, onlineOrderB, installationB, VENDOR_B, "p005-request-b");
        String serviceRequestInsert = """
            INSERT INTO service_requests(request_key,tenant_id,order_id,installation_id,subject,description,
                priority,status,assigned_to,created_by,created_by_actor,updated_by,updated_by_actor,created_at,updated_at)
            VALUES(?,?,?,?,'P005 FK probe','P005 FK probe','NORMAL','OPEN',?,?,'VENDOR',?,'VENDOR',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_service_request_order foreign-parent INSERT
        rejects("service request foreign order INSERT", () -> db.update(serviceRequestInsert,
            "p005-fk-request-order", VENDOR_A_TENANT, onlineOrderB, installationA,
            VENDOR_A, VENDOR_A, VENDOR_A));
        // FK-PROOF: fk_service_request_installation foreign-parent INSERT
        rejects("service request foreign installation INSERT", () -> db.update(serviceRequestInsert,
            "p005-fk-request-install", VENDOR_A_TENANT, onlineOrderA, installationB,
            VENDOR_A, VENDOR_A, VENDOR_A));
        // FK-PROOF: fk_service_request_assignee foreign-parent INSERT
        rejects("service request foreign assignee INSERT", () -> db.update(serviceRequestInsert,
            "p005-fk-request-assignee", VENDOR_A_TENANT, onlineOrderA, installationA,
            VENDOR_B, VENDOR_A, VENDOR_A));
        // FK-PROOF: fk_service_request_order foreign-parent UPDATE
        rejects("service request UPDATE foreign order", () -> db.update(
            "UPDATE service_requests SET order_id=? WHERE tenant_id=? AND id=?",
            onlineOrderB, VENDOR_A_TENANT, requestA));
        // FK-PROOF: fk_service_request_installation foreign-parent UPDATE
        rejects("service request UPDATE foreign installation", () -> db.update(
            "UPDATE service_requests SET installation_id=? WHERE tenant_id=? AND id=?",
            installationB, VENDOR_A_TENANT, requestA));
        // FK-PROOF: fk_service_request_assignee foreign-parent UPDATE
        rejects("service request UPDATE foreign assignee", () -> db.update(
            "UPDATE service_requests SET assigned_to=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, requestA));
        // FK-PROOF: fk_service_request_order tenant-substitution UPDATE
        rejects("service request order tenant substitution", () -> db.update("""
            UPDATE service_requests SET tenant_id=?,installation_id=?,assigned_to=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, installationB, VENDOR_B, VENDOR_A_TENANT, requestA));
        // FK-PROOF: fk_service_request_installation tenant-substitution UPDATE
        rejects("service request installation tenant substitution", () -> db.update("""
            UPDATE service_requests SET tenant_id=?,order_id=?,assigned_to=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, onlineOrderB, VENDOR_B, VENDOR_A_TENANT, requestA));
        // FK-PROOF: fk_service_request_assignee tenant-substitution UPDATE
        rejects("service request assignee tenant substitution", () -> db.update("""
            UPDATE service_requests SET tenant_id=?,order_id=?,installation_id=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, onlineOrderB, installationB, VENDOR_A_TENANT, requestA));
        String requestEvent = """
            INSERT INTO service_request_events(tenant_id,service_request_id,actor_type,actor_id,event_type,
                to_status,note,customer_visible,occurred_at)
            VALUES(?,?,'VENDOR',?,'CREATED','OPEN','P005 service event',TRUE,CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_service_request_event_request same-tenant positive INSERT
        db.update(requestEvent, VENDOR_A_TENANT, requestA, VENDOR_A);
        db.update(requestEvent, VENDOR_B_TENANT, requestB, VENDOR_B);
        // FK-PROOF: fk_service_request_event_request foreign-parent INSERT
        rejects("service request event foreign parent", () -> db.update(requestEvent,
            VENDOR_A_TENANT, requestB, VENDOR_A));
        Long requestEventA = db.queryForObject(
            "SELECT id FROM service_request_events WHERE tenant_id=? AND service_request_id=? ORDER BY id LIMIT 1",
            Long.class, VENDOR_A_TENANT, requestA);
        rejects("service request event UPDATE foreign parent", () -> db.update(
            "UPDATE service_request_events SET service_request_id=? WHERE tenant_id=? AND id=?",
            requestB, VENDOR_A_TENANT, requestEventA));
        // FK-PROOF: fk_service_request_event_request immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "service_request_events",
            "tenant_id=? AND id=?", VENDOR_A_TENANT, requestEventA);

        // FK-PROOF: fk_service_case_sla_request same-tenant positive INSERT
        long slaA = createSla(VENDOR_A_TENANT, requestA);
        long slaB = createSla(VENDOR_B_TENANT, requestB);
        java.sql.Timestamp slaOpened = java.sql.Timestamp.from(java.time.Instant.now());
        java.sql.Timestamp slaResponseDue = java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(3600));
        java.sql.Timestamp slaResolutionDue = java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(14400));
        String slaRequestInsert = """
            INSERT INTO service_case_sla(tenant_id,case_type,service_request_id,warranty_claim_id,priority,
                response_target_minutes,resolution_target_minutes,opened_at,response_due_at,resolution_due_at,
                created_at,updated_at)
            VALUES(?,'SERVICE_REQUEST',?,NULL,'NORMAL',60,240,?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_service_case_sla_request foreign-parent INSERT
        rejects("service case SLA foreign request INSERT", () -> db.update(slaRequestInsert,
            VENDOR_A_TENANT, requestB, slaOpened, slaResponseDue, slaResolutionDue));
        // FK-PROOF: fk_service_case_sla_request foreign-parent UPDATE
        rejects("service case SLA UPDATE foreign request", () -> db.update(
            "UPDATE service_case_sla SET service_request_id=? WHERE tenant_id=? AND id=?",
            requestB, VENDOR_A_TENANT, slaA));
        // FK-PROOF: fk_service_case_sla_request tenant-substitution UPDATE
        rejects("service case SLA request tenant substitution", () -> db.update(
            "UPDATE service_case_sla SET tenant_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, slaA));
        String slaEvent = """
            INSERT INTO service_sla_events(tenant_id,service_case_sla_id,event_type,actor_type,actor_id,detail,occurred_at)
            VALUES(?,?,'SLA_STARTED','SYSTEM','p005-test-worker','P005 SLA event',CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_service_sla_event_clock same-tenant positive INSERT
        db.update(slaEvent, VENDOR_A_TENANT, slaA);
        db.update(slaEvent, VENDOR_B_TENANT, slaB);
        // FK-PROOF: fk_service_sla_event_clock foreign-parent INSERT
        rejects("SLA event foreign parent", () -> db.update(slaEvent, VENDOR_A_TENANT, slaB));
        Long slaEventA = db.queryForObject(
            "SELECT id FROM service_sla_events WHERE tenant_id=? AND service_case_sla_id=? ORDER BY id LIMIT 1",
            Long.class, VENDOR_A_TENANT, slaA);
        rejects("SLA event UPDATE foreign parent", () -> db.update(
            "UPDATE service_sla_events SET service_case_sla_id=? WHERE tenant_id=? AND id=?",
            slaB, VENDOR_A_TENANT, slaEventA));
        // FK-PROOF: fk_service_sla_event_clock immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "service_sla_events",
            "tenant_id=? AND id=?", VENDOR_A_TENANT, slaEventA);

        // FK-PROOF: fk_warranty_order_item same-tenant positive INSERT
        // FK-PROOF: fk_warranty_installation same-tenant positive INSERT
        // FK-PROOF: fk_warranty_registered_by same-tenant positive INSERT
        long warrantyA = createWarranty(VENDOR_A_TENANT, onlineOrderA, VENDOR_A_PRODUCT_ID, installationA, VENDOR_A);
        long warrantyB = createWarranty(VENDOR_B_TENANT, onlineOrderB, VENDOR_B_PRODUCT_ID, installationB, VENDOR_B);
        // FK-PROOF: fk_warranty_order_item immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_warranty_installation immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_warranty_registered_by immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "warranty_records",
            "tenant_id=? AND id=?", VENDOR_A_TENANT, warrantyA);
        rejectsDatabaseConstraintOrImmutableTrigger("warranty record tenant mutation is rejected", () -> db.update("""
            UPDATE warranty_records SET tenant_id=? WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_A_TENANT, warrantyA));
        // FK-PROOF: fk_warranty_order_item foreign-parent INSERT
        rejects("warranty foreign order line", () -> db.update("""
            INSERT INTO warranty_records(tenant_id,order_id,product_id,coverage_start_date,coverage_end_date,
                terms_summary,registration_reason,registered_by,registered_at)
            VALUES(?,?,?,?,?,?,?, ?,CURRENT_TIMESTAMP)
            """, VENDOR_A_TENANT, onlineOrderB, VENDOR_A_PRODUCT_ID,
            java.sql.Date.valueOf("2026-01-01"), java.sql.Date.valueOf("2027-01-01"),
            "P005 warranty", "P005 foreign order", VENDOR_A));
        // FK-PROOF: fk_warranty_registered_by foreign-parent INSERT
        rejects("warranty foreign actor", () -> db.update("""
            INSERT INTO warranty_records(tenant_id,order_id,product_id,coverage_start_date,coverage_end_date,
                terms_summary,registration_reason,registered_by,registered_at)
            VALUES(?,?,?,?,?,?,?, ?,CURRENT_TIMESTAMP)
            """, VENDOR_A_TENANT, onlineOrderA, VENDOR_A_PRODUCT_ID,
            java.sql.Date.valueOf("2026-01-01"), java.sql.Date.valueOf("2027-01-01"),
            "P005 warranty", "P005 foreign actor", VENDOR_B));

        // FK-PROOF: fk_warranty_installation foreign-parent INSERT
        rejects("warranty foreign installation INSERT", () -> db.update("""
            INSERT INTO warranty_records(tenant_id,order_id,product_id,installation_id,coverage_start_date,
                coverage_end_date,terms_summary,registration_reason,registered_by,registered_at)
            VALUES(?,?,?,?,DATE '2026-01-01',DATE '2027-01-01','P005 terms','P005 foreign installation',?,CURRENT_TIMESTAMP)
            """, VENDOR_A_TENANT, onlineOrderA, VENDOR_A_PRODUCT_ID, installationB, VENDOR_A));
        rejectsDatabaseConstraintOrImmutableTrigger("warranty record UPDATE foreign order line is rejected", () -> db.update(
            "UPDATE warranty_records SET order_id=? WHERE tenant_id=? AND id=?",
            onlineOrderB, VENDOR_A_TENANT, warrantyA));
        rejectsDatabaseConstraintOrImmutableTrigger("warranty record UPDATE foreign registered-by employee is rejected", () -> db.update(
            "UPDATE warranty_records SET registered_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, warrantyA));
        rejects("warranty UPDATE foreign installation", () -> db.update(
            "UPDATE warranty_records SET installation_id=? WHERE tenant_id=? AND id=?",
            installationB, VENDOR_A_TENANT, warrantyA));
        String warrantyEvent = """
            INSERT INTO warranty_events(tenant_id,warranty_id,event_type,actor_type,actor_id,note,occurred_at)
            VALUES(?,?,'REGISTERED','VENDOR',?,'P005 warranty event',CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_warranty_event_record same-tenant positive INSERT
        // FK-PROOF: fk_warranty_event_actor same-tenant positive INSERT
        db.update(warrantyEvent, VENDOR_A_TENANT, warrantyA, VENDOR_A);
        db.update(warrantyEvent, VENDOR_B_TENANT, warrantyB, VENDOR_B);
        // FK-PROOF: fk_warranty_event_actor foreign-parent INSERT
        rejects("warranty event foreign actor", () -> db.update(warrantyEvent,
            VENDOR_A_TENANT, warrantyA, VENDOR_B));
        // FK-PROOF: fk_warranty_event_record foreign-parent INSERT
        rejects("warranty event foreign record", () -> db.update(warrantyEvent,
            VENDOR_A_TENANT, warrantyB, VENDOR_A));
        Long warrantyEventA = db.queryForObject(
            "SELECT id FROM warranty_events WHERE tenant_id=? AND warranty_id=? ORDER BY id LIMIT 1",
            Long.class, VENDOR_A_TENANT, warrantyA);
        rejectsDatabaseConstraintOrImmutableTrigger("warranty event UPDATE foreign actor is rejected",
            "Warranty events are immutable", () -> db.update(
                "UPDATE warranty_events SET actor_id=? WHERE tenant_id=? AND id=?",
                VENDOR_B, VENDOR_A_TENANT, warrantyEventA));
        rejects("warranty event UPDATE foreign record", () -> db.update(
            "UPDATE warranty_events SET warranty_id=? WHERE tenant_id=? AND id=?",
            warrantyB, VENDOR_A_TENANT, warrantyEventA));
        // FK-PROOF: fk_warranty_event_record immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_warranty_event_actor immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "warranty_events",
            "tenant_id=? AND id=?", VENDOR_A_TENANT, warrantyEventA);

        // FK-PROOF: fk_warranty_claim_coverage same-tenant positive INSERT
        // FK-PROOF: fk_warranty_claim_assignee same-tenant positive INSERT
        long claimA = createWarrantyClaim(VENDOR_A_TENANT, warrantyA, VENDOR_A);
        long claimB = createWarrantyClaim(VENDOR_B_TENANT, warrantyB, VENDOR_B);
        String claimInsert = """
            INSERT INTO warranty_claims(tenant_id,warranty_id,submitted_by,claim_key,subject,description,
                assigned_to,submitted_at,updated_at)
            VALUES(?,?,'p005-customer@example.test',?,'P005 FK claim','P005 FK claim',?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_warranty_claim_coverage foreign-parent INSERT
        rejects("warranty claim foreign coverage INSERT", () -> db.update(claimInsert,
            VENDOR_A_TENANT, warrantyB, "p005-fk-claim-coverage", VENDOR_A));
        // FK-PROOF: fk_warranty_claim_assignee foreign-parent INSERT
        rejects("warranty claim foreign assignee INSERT", () -> db.update(claimInsert,
            VENDOR_A_TENANT, warrantyA, "p005-fk-claim-assignee", VENDOR_B));
        // FK-PROOF: fk_warranty_claim_coverage foreign-parent UPDATE
        rejects("warranty claim UPDATE foreign coverage", () -> db.update(
            "UPDATE warranty_claims SET warranty_id=? WHERE tenant_id=? AND id=?",
            warrantyB, VENDOR_A_TENANT, claimA));
        // FK-PROOF: fk_warranty_claim_assignee foreign-parent UPDATE
        rejects("warranty claim UPDATE foreign assignee", () -> db.update(
            "UPDATE warranty_claims SET assigned_to=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, claimA));
        // FK-PROOF: fk_warranty_claim_coverage tenant-substitution UPDATE
        rejects("warranty claim coverage tenant substitution", () -> db.update("""
            UPDATE warranty_claims SET tenant_id=?,assigned_to=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B, VENDOR_A_TENANT, claimA));
        // FK-PROOF: fk_warranty_claim_assignee tenant-substitution UPDATE
        rejects("warranty claim assignee tenant substitution", () -> db.update("""
            UPDATE warranty_claims SET tenant_id=?,warranty_id=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, warrantyB, VENDOR_A_TENANT, claimA));
        String claimEvent = """
            INSERT INTO warranty_claim_events(tenant_id,claim_id,actor_type,actor_id,event_type,to_status,note,customer_visible,occurred_at)
            VALUES(?,?,'VENDOR',?,'ASSIGNED','ASSIGNED','P005 claim event',TRUE,CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_warranty_claim_event_claim same-tenant positive INSERT
        db.update(claimEvent, VENDOR_A_TENANT, claimA, VENDOR_A);
        db.update(claimEvent, VENDOR_B_TENANT, claimB, VENDOR_B);
        // FK-PROOF: fk_warranty_claim_event_claim foreign-parent INSERT
        rejects("claim event foreign parent", () -> db.update(claimEvent,
            VENDOR_A_TENANT, claimB, VENDOR_A));
        Long claimEventA = db.queryForObject(
            "SELECT id FROM warranty_claim_events WHERE tenant_id=? AND claim_id=? ORDER BY id LIMIT 1",
            Long.class, VENDOR_A_TENANT, claimA);
        rejects("claim event UPDATE foreign parent", () -> db.update(
            "UPDATE warranty_claim_events SET claim_id=? WHERE tenant_id=? AND id=?",
            claimB, VENDOR_A_TENANT, claimEventA));
        // FK-PROOF: fk_warranty_claim_event_claim immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "warranty_claim_events",
            "tenant_id=? AND id=?", VENDOR_A_TENANT, claimEventA);

        // FK-PROOF: fk_service_case_sla_claim same-tenant positive INSERT
        Long claimSlaA = createClaimSla(VENDOR_A_TENANT, claimA);
        Long claimSlaB = createClaimSla(VENDOR_B_TENANT, claimB);
        assertThat(db.queryForObject("SELECT service_request_id FROM service_case_sla WHERE tenant_id=? AND id=?",
            Long.class, VENDOR_A_TENANT, claimSlaA)).isNull();
        assertThat(db.queryForObject("SELECT warranty_claim_id FROM service_case_sla WHERE tenant_id=? AND id=?",
            Long.class, VENDOR_A_TENANT, slaA)).isNull();
        java.sql.Timestamp claimSlaOpened = java.sql.Timestamp.from(java.time.Instant.now());
        java.sql.Timestamp claimSlaResponseDue = java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(3600));
        java.sql.Timestamp claimSlaResolutionDue = java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(14400));
        String claimSlaInsert = """
            INSERT INTO service_case_sla(tenant_id,case_type,service_request_id,warranty_claim_id,priority,
                response_target_minutes,resolution_target_minutes,opened_at,response_due_at,resolution_due_at,
                created_at,updated_at)
            VALUES(?,'WARRANTY_CLAIM',NULL,?,'NORMAL',60,240,?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_service_case_sla_claim foreign-parent INSERT
        rejects("service case SLA foreign claim INSERT", () -> db.update(claimSlaInsert,
            VENDOR_A_TENANT, claimB, claimSlaOpened, claimSlaResponseDue, claimSlaResolutionDue));
        // FK-PROOF: fk_service_case_sla_claim foreign-parent UPDATE
        rejects("service case SLA UPDATE foreign claim", () -> db.update(
            "UPDATE service_case_sla SET warranty_claim_id=? WHERE tenant_id=? AND id=?",
            claimB, VENDOR_A_TENANT, claimSlaA));
        // FK-PROOF: fk_service_case_sla_claim tenant-substitution UPDATE
        rejects("service case SLA claim tenant substitution", () -> db.update(
            "UPDATE service_case_sla SET tenant_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, claimSlaA));

        String evidence = """
            INSERT INTO warranty_claim_evidence(id,tenant_id,claim_id,object_key,original_file_name,
                content_type,byte_size,sha256,uploaded_by,uploader_type,customer_visible,created_at)
            VALUES(?,?,?,?,?,'application/pdf',10,?,?, 'VENDOR',TRUE,CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_warranty_claim_evidence_claim same-tenant positive INSERT
        db.update(evidence, "p005-evidence-a", VENDOR_A_TENANT, claimA, "p005/a.pdf",
            "p005-a.pdf", "1".repeat(64), VENDOR_A);
        db.update(evidence, "p005-evidence-b", VENDOR_B_TENANT, claimB, "p005/b.pdf",
            "p005-b.pdf", "2".repeat(64), VENDOR_B);
        // FK-PROOF: fk_warranty_claim_evidence_claim foreign-parent INSERT
        rejects("claim evidence foreign claim", () -> db.update(evidence,
            "p005-evidence-a-foreign", VENDOR_A_TENANT, claimB, "p005/a-foreign.pdf",
            "p005-a-foreign.pdf", "3".repeat(64), VENDOR_A));
        rejects("claim evidence UPDATE foreign claim", () -> db.update(
            "UPDATE warranty_claim_evidence SET claim_id=? WHERE tenant_id=? AND id=?",
            claimB, VENDOR_A_TENANT, "p005-evidence-a"));
        // FK-PROOF: fk_warranty_claim_evidence_claim immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "warranty_claim_evidence",
            "tenant_id=? AND id=?", VENDOR_A_TENANT, "p005-evidence-a");

        String visit = """
            INSERT INTO service_visits(visit_key,tenant_id,case_type,warranty_claim_id,service_request_id,
                site_address,scheduled_at,status,assigned_to,created_by,updated_by,created_at,updated_at)
            VALUES(?,?,'SERVICE_REQUEST',NULL,?,'P005 DML visit',CURRENT_TIMESTAMP,'SCHEDULED',?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_service_visit_request same-tenant positive INSERT
        db.update(visit, "p005-dml-visit-a", VENDOR_A_TENANT, requestA, VENDOR_A, VENDOR_A, VENDOR_A);
        db.update(visit, "p005-dml-visit-b", VENDOR_B_TENANT, requestB, VENDOR_B, VENDOR_B, VENDOR_B);
        Long visitA = db.queryForObject("SELECT id FROM service_visits WHERE tenant_id=? AND visit_key=?",
            Long.class, VENDOR_A_TENANT, "p005-dml-visit-a");
        Long visitB = db.queryForObject("SELECT id FROM service_visits WHERE tenant_id=? AND visit_key=?",
            Long.class, VENDOR_B_TENANT, "p005-dml-visit-b");
        String claimVisit = """
            INSERT INTO service_visits(visit_key,tenant_id,case_type,warranty_claim_id,service_request_id,
                site_address,scheduled_at,status,assigned_to,created_by,updated_by,created_at,updated_at)
            VALUES(?,?,'WARRANTY_CLAIM',?,NULL,'P005 warranty visit',CURRENT_TIMESTAMP,'SCHEDULED',?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_service_visit_claim same-tenant positive INSERT
        // FK-PROOF: fk_service_visit_assignee same-tenant positive INSERT
        // FK-PROOF: fk_service_visit_created_by same-tenant positive INSERT
        // FK-PROOF: fk_service_visit_updated_by same-tenant positive INSERT
        db.update(claimVisit, "p005-claim-visit-a", VENDOR_A_TENANT, claimA, VENDOR_A, VENDOR_A, VENDOR_A);
        db.update(claimVisit, "p005-claim-visit-b", VENDOR_B_TENANT, claimB, VENDOR_B, VENDOR_B, VENDOR_B);
        // FK-PROOF: fk_service_visit_request nullable-reference accepted
        assertThat(db.queryForObject("SELECT service_request_id FROM service_visits WHERE tenant_id=? AND visit_key=?",
            Long.class, VENDOR_A_TENANT, "p005-claim-visit-a")).isNull();
        // FK-PROOF: fk_service_visit_claim nullable-reference accepted
        assertThat(db.queryForObject("SELECT warranty_claim_id FROM service_visits WHERE tenant_id=? AND visit_key=?",
            Long.class, VENDOR_A_TENANT, "p005-dml-visit-a")).isNull();
        // FK-PROOF: fk_service_visit_claim foreign-parent INSERT
        rejects("service visit foreign warranty claim INSERT", () -> db.update(claimVisit,
            "p005-claim-visit-foreign-claim", VENDOR_A_TENANT, claimB, VENDOR_A, VENDOR_A, VENDOR_A));
        // FK-PROOF: fk_service_visit_assignee foreign-parent INSERT
        rejects("service visit foreign assignee INSERT", () -> db.update(claimVisit,
            "p005-claim-visit-foreign-assignee", VENDOR_A_TENANT, claimA, VENDOR_B, VENDOR_A, VENDOR_A));
        // FK-PROOF: fk_service_visit_created_by foreign-parent INSERT
        rejects("service visit foreign creator INSERT", () -> db.update(claimVisit,
            "p005-claim-visit-foreign-creator", VENDOR_A_TENANT, claimA, VENDOR_A, VENDOR_B, VENDOR_A));
        // FK-PROOF: fk_service_visit_updated_by foreign-parent INSERT
        rejects("service visit foreign updater INSERT", () -> db.update(claimVisit,
            "p005-claim-visit-foreign-updater", VENDOR_A_TENANT, claimA, VENDOR_A, VENDOR_A, VENDOR_B));
        Long claimVisitA = db.queryForObject(
            "SELECT id FROM service_visits WHERE tenant_id=? AND visit_key=?",
            Long.class, VENDOR_A_TENANT, "p005-claim-visit-a");
        // FK-PROOF: fk_service_visit_claim foreign-parent UPDATE
        rejects("service visit UPDATE foreign warranty claim", () -> db.update(
            "UPDATE service_visits SET warranty_claim_id=? WHERE tenant_id=? AND id=?",
            claimB, VENDOR_A_TENANT, claimVisitA));
        // FK-PROOF: fk_service_visit_created_by foreign-parent UPDATE
        rejects("service visit UPDATE foreign creator", () -> db.update(
            "UPDATE service_visits SET created_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, claimVisitA));
        // FK-PROOF: fk_service_visit_updated_by foreign-parent UPDATE
        rejects("service visit UPDATE foreign updater", () -> db.update(
            "UPDATE service_visits SET updated_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, claimVisitA));

        // FK-PROOF: fk_service_visit_request foreign-parent INSERT
        rejects("service visit foreign request", () -> db.update(visit,
            "p005-visit-a-foreign", VENDOR_A_TENANT, requestB, VENDOR_A, VENDOR_A, VENDOR_A));

        String visitEvent = """
            INSERT INTO service_visit_events(tenant_id,service_visit_id,actor_username,event_type,to_status,note,reason,customer_visible,occurred_at)
            VALUES(?,?,?,'SCHEDULED','SCHEDULED','P005 event','P005 tenant probe',TRUE,CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_service_visit_event_visit same-tenant positive INSERT
        // FK-PROOF: fk_service_visit_event_actor same-tenant positive INSERT
        db.update(visitEvent, VENDOR_A_TENANT, visitA, VENDOR_A);
        db.update(visitEvent, VENDOR_B_TENANT, visitB, VENDOR_B);
        // FK-PROOF: fk_service_visit_event_visit foreign-parent INSERT
        rejects("service visit event foreign parent", () -> db.update(visitEvent,
            VENDOR_A_TENANT, visitB, VENDOR_A));
        // FK-PROOF: fk_service_visit_request foreign-parent UPDATE
        rejects("service visit UPDATE foreign request", () -> db.update(
            "UPDATE service_visits SET service_request_id=? WHERE tenant_id=? AND id=?",
            requestB, VENDOR_A_TENANT, visitA));
        // FK-PROOF: fk_service_visit_assignee foreign-parent UPDATE
        rejects("service visit UPDATE foreign assignee", () -> db.update(
            "UPDATE service_visits SET assigned_to=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, visitA));
        // FK-PROOF: fk_service_visit_request tenant-substitution UPDATE
        rejects("service visit request tenant substitution", () -> db.update("""
            UPDATE service_visits SET tenant_id=?,assigned_to=?,created_by=?,updated_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B, VENDOR_B, VENDOR_B, VENDOR_A_TENANT, visitA));
        // FK-PROOF: fk_service_visit_claim tenant-substitution UPDATE
        rejects("service visit claim tenant substitution", () -> db.update("""
            UPDATE service_visits SET tenant_id=?,assigned_to=?,created_by=?,updated_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B, VENDOR_B, VENDOR_B, VENDOR_A_TENANT, claimVisitA));
        // FK-PROOF: fk_service_visit_assignee tenant-substitution UPDATE
        rejects("service visit assignee tenant substitution", () -> db.update("""
            UPDATE service_visits SET tenant_id=?,warranty_claim_id=?,created_by=?,updated_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, claimB, VENDOR_B, VENDOR_B, VENDOR_A_TENANT, claimVisitA));
        // FK-PROOF: fk_service_visit_created_by tenant-substitution UPDATE
        rejects("service visit creator tenant substitution", () -> db.update("""
            UPDATE service_visits SET tenant_id=?,warranty_claim_id=?,assigned_to=?,updated_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, claimB, VENDOR_B, VENDOR_B, VENDOR_A_TENANT, claimVisitA));
        // FK-PROOF: fk_service_visit_updated_by tenant-substitution UPDATE
        rejects("service visit updater tenant substitution", () -> db.update("""
            UPDATE service_visits SET tenant_id=?,warranty_claim_id=?,assigned_to=?,created_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, claimB, VENDOR_B, VENDOR_B, VENDOR_A_TENANT, claimVisitA));
        // FK-PROOF: fk_service_visit_event_actor foreign-parent INSERT
        rejects("service visit event foreign actor INSERT", () -> db.update(visitEvent,
            VENDOR_A_TENANT, visitA, VENDOR_B));
        Long visitEventA = db.queryForObject(
            "SELECT id FROM service_visit_events WHERE tenant_id=? AND service_visit_id=? ORDER BY id LIMIT 1",
            Long.class, VENDOR_A_TENANT, visitA);
        rejects("service visit event UPDATE foreign visit", () -> db.update(
            "UPDATE service_visit_events SET service_visit_id=? WHERE tenant_id=? AND id=?",
            visitB, VENDOR_A_TENANT, visitEventA));
        rejects("service visit event UPDATE foreign actor", () -> db.update(
            "UPDATE service_visit_events SET actor_username=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, visitEventA));
        // FK-PROOF: fk_service_visit_event_visit immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_service_visit_event_actor immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "service_visit_events",
            "tenant_id=? AND id=?", VENDOR_A_TENANT, visitEventA);

        assertThat(db.queryForObject("SELECT COUNT(*) FROM shipments WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM installation_jobs WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM service_requests WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM warranty_records WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM warranty_claims WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
    }

    private void seedOperationalPermissions() {
        List<String> permissions = List.of(
            "SHIPMENT_VIEW", "SHIPMENT_UPDATE",
            "INSTALLATION_VIEW", "INSTALLATION_ASSIGN", "INSTALLATION_UPDATE", "INSTALLATION_COMMISSION",
            "SERVICE_VIEW", "SERVICE_CREATE", "SERVICE_ASSIGN", "SERVICE_UPDATE", "SERVICE_RESOLVE"
        );
        for (String permission : permissions) {
            db.update("""
                INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
                VALUES(?,?,?,?)
                """, VENDOR_A_TENANT, seed.vendorARoleId(), permission, VENDOR_A);
            db.update("""
                INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
                VALUES(?,?,?,?)
                """, VENDOR_B_TENANT, seed.vendorBRoleId(), permission, VENDOR_B);
        }
    }

    private <T> T asVendor(String username, long tenant, long branch, Supplier<T> operation) {
        var previous = SecurityContextHolder.getContext();
        var current = SecurityContextHolder.createEmptyContext();
        List<String> permissions = List.of(
            "SHIPMENT_VIEW", "SHIPMENT_UPDATE",
            "INSTALLATION_VIEW", "INSTALLATION_ASSIGN", "INSTALLATION_UPDATE", "INSTALLATION_COMMISSION",
            "SERVICE_VIEW", "SERVICE_CREATE", "SERVICE_ASSIGN", "SERVICE_UPDATE", "SERVICE_RESOLVE"
        );
        var authorities = java.util.stream.Stream.concat(
            permissions.stream(), java.util.stream.Stream.of(AuthorizationContext.ACTOR_CONTEXT_VENDOR))
            .map(SimpleGrantedAuthority::new).toList();
        var authentication = UsernamePasswordAuthenticationToken.authenticated(username, "P005", authorities);
        authentication.setDetails(new ActorSessionDetails("VENDOR", tenant, tenant + ":" + username, "p005-test-family"));
        current.setAuthentication(authentication);
        SecurityContextHolder.setContext(current);
        try {
            return operation.get();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    private void seedOnlineOrder(String id, long tenant, long customer, long stockBranch,
            String idempotencyKey, String hash) {
        db.update("""
            INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,request_hash,total,tax_invoice,stock_branch_id)
            VALUES(?,?,?,'ONLINE',?,?,100.00,FALSE,?)
            """, id, tenant, customer, idempotencyKey, hash, stockBranch);
    }

    private void seedOrderItem(String order, long tenant, long product, String name) {
        db.update("""
            INSERT INTO order_items(tenant_id,order_id,product_id,name,quantity,price,tax_rate,tax,total,
                list_price,discount,discount_percent,manual_discount)
            VALUES(?,?,?,?,1,100.00,0.00,0.00,100.00,100.00,0.00,0.00,0.00)
            """, tenant, order, product, name);
    }

    private void seedPosContext(long tenant, long branch, String cashier, long register, String session) {
        db.update("INSERT INTO registers(id,tenant_id,branch_id) VALUES(?,?,?)", register, tenant, branch);
        db.update("""
            INSERT INTO pos_sessions(id,tenant_id,branch_id,cashier,register_id,state,opening_float)
            VALUES(?,?,?,?,?,'OPEN',0)
            """, session, tenant, branch, cashier, register);
    }

    private void seedPosOrder(String id, long tenant, long branch, String cashier, String session,
            String key, String hash, String status, java.math.BigDecimal cashReceived,
            Long receiptNumber, String paymentMethod) {
        db.update("""
            INSERT INTO orders(id,tenant_id,branch_id,cashier,session_id,sales_channel,idempotency_key,
                request_hash,total,cash_received,change_given,receipt_number,tax_invoice,status,stock_branch_id,payment_method)
            VALUES(?,?,?,?,?,'IN_STORE',?,?,100.00,?,?,?,FALSE,?,?,?)
            """, id, tenant, branch, cashier, session, key, hash, cashReceived,
            cashReceived == null ? null : cashReceived.subtract(new java.math.BigDecimal("100.00")), receiptNumber, status,
            tenant == VENDOR_A_TENANT ? VENDOR_A_BRANCH : VENDOR_B_BRANCH,
            paymentMethod == null ? "CASH" : paymentMethod);
    }

    private long createInstallation(long tenant, String order, String actor) {
        db.update("""
            INSERT INTO installation_jobs(tenant_id,order_id,site_address,scheduled_at,status,assigned_to,
                created_by,updated_by,created_at,updated_at)
            VALUES(?,?, 'P005 installation site',CURRENT_TIMESTAMP,'ASSIGNED',?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """, tenant, order, actor, actor, actor);
        return db.queryForObject("SELECT id FROM installation_jobs WHERE tenant_id=? AND order_id=?",
            Long.class, tenant, order);
    }

    private long createServiceRequest(long tenant, String order, long installation, String actor, String requestKey) {
        db.update("""
            INSERT INTO service_requests(request_key,tenant_id,order_id,installation_id,subject,description,
                priority,status,assigned_to,created_by,created_by_actor,updated_by,updated_by_actor,
                created_at,updated_at)
            VALUES(?,?,?,?,?,'P005 service description','NORMAL','OPEN',?,?,'VENDOR',?,'VENDOR',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """, requestKey, tenant, order, installation, "P005 service request " + requestKey, actor, actor, actor);
        return db.queryForObject("SELECT id FROM service_requests WHERE tenant_id=? AND request_key=?",
            Long.class, tenant, requestKey);
    }

    private long createSla(long tenant, long request) {
        java.sql.Timestamp openedAt = java.sql.Timestamp.from(java.time.Instant.now());
        java.sql.Timestamp responseDueAt = java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(60L * 60L));
        java.sql.Timestamp resolutionDueAt = java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(240L * 60L));
        db.update("""
            INSERT INTO service_case_sla(tenant_id,case_type,service_request_id,priority,response_target_minutes,
                resolution_target_minutes,opened_at,response_due_at,resolution_due_at,created_at,updated_at)
            VALUES(?,'SERVICE_REQUEST',?,'NORMAL',60,240,?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """, tenant, request, openedAt, responseDueAt, resolutionDueAt);
        return db.queryForObject("SELECT id FROM service_case_sla WHERE tenant_id=? AND service_request_id=?",
            Long.class, tenant, request);
    }

    private long createClaimSla(long tenant, long claim) {
        java.sql.Timestamp openedAt = java.sql.Timestamp.from(java.time.Instant.now());
        java.sql.Timestamp responseDueAt = java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(60L * 60L));
        java.sql.Timestamp resolutionDueAt = java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(240L * 60L));
        db.update("""
            INSERT INTO service_case_sla(tenant_id,case_type,service_request_id,warranty_claim_id,priority,
                response_target_minutes,resolution_target_minutes,opened_at,response_due_at,resolution_due_at,
                created_at,updated_at)
            VALUES(?,'WARRANTY_CLAIM',NULL,?,'NORMAL',60,240,?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """, tenant, claim, openedAt, responseDueAt, resolutionDueAt);
        return db.queryForObject("SELECT id FROM service_case_sla WHERE tenant_id=? AND warranty_claim_id=?",
            Long.class, tenant, claim);
    }

    private long createWarranty(long tenant, String order, long product, Long installation, String actor) {
        db.update("""
            INSERT INTO warranty_records(tenant_id,order_id,product_id,installation_id,coverage_start_date,
                coverage_end_date,terms_summary,registration_reason,registered_by,registered_at)
            VALUES(?,?,?,?,DATE '2026-01-01',DATE '2027-01-01','P005 terms','P005 registration',?,CURRENT_TIMESTAMP)
            """, tenant, order, product, installation, actor);
        return db.queryForObject("SELECT id FROM warranty_records WHERE tenant_id=? AND order_id=? AND product_id=?",
            Long.class, tenant, order, product);
    }

    private long createWarrantyClaim(long tenant, long warranty, String actor) {
        db.update("""
            INSERT INTO warranty_claims(tenant_id,warranty_id,submitted_by,claim_key,subject,description,
                assigned_to,submitted_at,updated_at)
            VALUES(?,?,'p005-customer@example.test',?,'P005 claim','P005 claim description',?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """, tenant, warranty, "p005-claim-" + tenant, actor);
        return db.queryForObject("SELECT id FROM warranty_claims WHERE tenant_id=? AND warranty_id=?",
            Long.class, tenant, warranty);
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

    private static void rejectsDatabaseConstraintOrImmutableTrigger(String assertion,
            org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        rejectsDatabaseConstraintOrImmutableTrigger(assertion,
            "Registered warranty terms are immutable", operation);
    }

    private static void rejectsDatabaseConstraintOrImmutableTrigger(String assertion,
            String expectedTriggerMessage,
            org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        assertThatThrownBy(operation).as(assertion)
            .satisfies(actual -> {
                if (actual instanceof DataIntegrityViolationException) return;
                assertThat(actual).isInstanceOf(org.springframework.jdbc.UncategorizedSQLException.class);
                var sql = ((org.springframework.jdbc.UncategorizedSQLException) actual).getSQLException();
                assertThat(sql.getSQLState()).isEqualTo("45000");
                assertThat(sql.getMessage()).contains(expectedTriggerMessage);
            });
    }
}
