package com.saumya.pos;

import com.saumya.pos.isolation.TenantIsolationFixture;
import com.saumya.pos.isolation.ImmutableTenantAuditAssertions;
import com.saumya.pos.isolation.TenantIsolationFixture.Seed;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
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
 * Database-backed ownership probes for the remaining CRM, enquiry, quotation,
 * vendor payment-account, image metadata, export/receipt and audit families.
 * Global customer-profile IDs remain global; tenant/customer relationships
 * and all tenant-owned parents are checked through the actual composite FKs.
 */
@SpringBootTest(properties = {
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:p007-crm-quotation-audit;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}",
    "spring.datasource.password=${TEST_DB_PASSWORD:}",
    "checkout.cleanup-enabled=false"
})
@ActiveProfiles("test")
@Transactional
class P007CrmQuotationAndAuditTenantDmlIsolationTest {
    @Autowired JdbcTemplate db;
    @Autowired PasswordEncoder passwords;

    private Seed seed;
    private static final String ENQUIRY_A = "p007-vendor-a-enquiry@example.test";
    private static final String ENQUIRY_B = "p007-vendor-b-enquiry@example.test";
    private static final String POS_ORDER_A = "p007-pos-order-a";
    private static final String POS_ORDER_B = "p007-pos-order-b";
    private static final String SESSION_A = "p007-session-a";
    private static final String SESSION_B = "p007-session-b";
    private static final long REGISTER_A = 9_877_101L;
    private static final long REGISTER_B = 9_877_102L;

    private long enquiryA;
    private long enquiryB;
    private long surveyA;
    private long surveyB;
    private long quotationA;
    private long quotationB;
    private long revisionA;
    private long revisionB;
    private long paymentAccountA;
    private long paymentAccountB;

    @BeforeEach
    void seedTwoVendorCrmAndSalesContext() {
        seed = new TenantIsolationFixture(db, passwords).seed();
        db.update("""
            INSERT INTO marketplace_enquiries(tenant_id,customer_id,product_id,product_name_snapshot,
                contact_name,contact_email,contact_phone,message,consent_at,status,requester_hash)
            VALUES(?,?,?,?,? ,?,NULL,?,CURRENT_TIMESTAMP,'NEW',?),
                  (?,?,?,?,? ,?,NULL,?,CURRENT_TIMESTAMP,'NEW',?)
            """,
            VENDOR_A_TENANT, CUSTOMER_A_ID, VENDOR_A_PRODUCT_ID, "Vendor A product",
            "Customer A", ENQUIRY_A, "P007 enquiry A", "a".repeat(64),
            VENDOR_B_TENANT, CUSTOMER_B_ID, VENDOR_B_PRODUCT_ID, "Vendor B product",
            "Customer B", ENQUIRY_B, "P007 enquiry B", "b".repeat(64));
        enquiryA = db.queryForObject("SELECT id FROM marketplace_enquiries WHERE tenant_id=? AND contact_email=?",
            Long.class, VENDOR_A_TENANT, ENQUIRY_A);
        rejects("marketplace enquiry cross-tenant update", () -> db.update("""
            UPDATE marketplace_enquiries SET tenant_id=? WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_A_TENANT, enquiryA));
        enquiryB = db.queryForObject("SELECT id FROM marketplace_enquiries WHERE tenant_id=? AND contact_email=?",
            Long.class, VENDOR_B_TENANT, ENQUIRY_B);

        // Registers are scoped to a POS stock location as well as a branch.
        // Seed the required same-tenant parents before creating either register.
        db.update("""
            INSERT INTO pos_stock_locations(tenant_id,branch_id,stock_location_id,location_code,display_name,active)
            SELECT ?,?,?,?, ?,TRUE WHERE NOT EXISTS (
                SELECT 1 FROM pos_stock_locations WHERE tenant_id=? AND branch_id=?
            )
            """, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A_BRANCH, "POS_DEFAULT",
            "P007 register stock location A", VENDOR_A_TENANT, VENDOR_A_BRANCH);
        db.update("""
            INSERT INTO pos_stock_locations(tenant_id,branch_id,stock_location_id,location_code,display_name,active)
            SELECT ?,?,?,?, ?,TRUE WHERE NOT EXISTS (
                SELECT 1 FROM pos_stock_locations WHERE tenant_id=? AND branch_id=?
            )
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B_BRANCH, "POS_DEFAULT",
            "P007 register stock location B", VENDOR_B_TENANT, VENDOR_B_BRANCH);
        db.update("INSERT INTO registers(id,tenant_id,branch_id) VALUES(?,?,?),(?,?,?)",
            REGISTER_A, VENDOR_A_TENANT, VENDOR_A_BRANCH,
            REGISTER_B, VENDOR_B_TENANT, VENDOR_B_BRANCH);
        db.update("""
            INSERT INTO pos_sessions(id,tenant_id,branch_id,cashier,register_id,state,opening_float)
            VALUES(?,?,?,? ,?,'OPEN',0),(?,?,?,? ,?,'OPEN',0)
            """,
            SESSION_A, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, REGISTER_A,
            SESSION_B, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B, REGISTER_B);
        seedPosOrder(POS_ORDER_A, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A,
            SESSION_A, "p007-pos-order-a-key", "c".repeat(64), 5701L);
        seedPosOrder(POS_ORDER_B, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B,
            SESSION_B, "p007-pos-order-b-key", "d".repeat(64), 5702L);
    }

    @Test
    void posSessionAndOrderChildrenRejectForeignCashierReviewerRegisterAndSessionTuples() {
        // reviewed_by is nullable, but when present it must be a different
        // employee from the cashier in the same tenant and branch.
        long reviewerUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        String reviewer = "p007-session-reviewer-a@example.test";
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            reviewerUserId, reviewer, passwords.encode("p007-reviewer-test-password"));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,?,?,TRUE)",
            reviewer, VENDOR_A_TENANT, VENDOR_A_BRANCH);

        long reviewerRegister = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM registers", Long.class);
        db.update("INSERT INTO registers(id,tenant_id,branch_id) VALUES(?,?,?)",
            reviewerRegister, VENDOR_A_TENANT, VENDOR_A_BRANCH);
        // FK-PROOF: fk_pos_sessions_stock_location same-tenant positive INSERT
        // FK-PROOF: pos_sessions_ibfk_1 same-tenant positive INSERT
        // FK-PROOF: pos_sessions_ibfk_2 same-tenant positive INSERT
        // FK-PROOF: fk_session_reviewer same-tenant positive INSERT
        db.update("""
            INSERT INTO pos_sessions(id,tenant_id,branch_id,cashier,register_id,state,opening_float,
                reviewed_by,review_reason,reviewed_at)
            VALUES('p007-reviewed-session-a',?,?,?,?,'CLOSED',0.00,?,'P007 valid reviewer',CURRENT_TIMESTAMP(6))
            """, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, reviewerRegister, reviewer);
        long foreignReviewerRegister = reviewerRegister + 1;
        long foreignCashierRegister = reviewerRegister + 2;
        long foreignRegisterId = reviewerRegister + 3;
        db.update("INSERT INTO registers(id,tenant_id,branch_id) VALUES(?,?,?),(?,?,?)",
            foreignReviewerRegister, VENDOR_A_TENANT, VENDOR_A_BRANCH,
            foreignCashierRegister, VENDOR_A_TENANT, VENDOR_A_BRANCH);
        // FK-PROOF: fk_session_reviewer foreign-parent INSERT
        rejects("POS session foreign reviewer INSERT", () -> db.update("""
            INSERT INTO pos_sessions(id,tenant_id,branch_id,cashier,register_id,state,opening_float,
                reviewed_by,review_reason,reviewed_at)
            VALUES('p007-reviewer-foreign-a',?,?,?,?,'CLOSED',0.00,?,'P007 foreign reviewer',CURRENT_TIMESTAMP(6))
            """, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, foreignReviewerRegister, VENDOR_B));
        // FK-PROOF: pos_sessions_ibfk_1 foreign-parent INSERT
        rejects("POS session foreign cashier INSERT", () -> db.update("""
            INSERT INTO pos_sessions(id,tenant_id,branch_id,cashier,register_id,state,opening_float)
            VALUES('p007-session-foreign-cashier',?,?,?,?,'CLOSED',0.00)
            """, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_B, foreignCashierRegister));
        // FK-PROOF: pos_sessions_ibfk_2 foreign-parent INSERT
        rejects("POS session foreign register INSERT", () -> db.update("""
            INSERT INTO pos_sessions(id,tenant_id,branch_id,cashier,register_id,state,opening_float)
            VALUES('p007-session-foreign-register',?,?,?,?,'CLOSED',0.00)
            """, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, REGISTER_B));

        db.update("UPDATE pos_sessions SET reviewed_by=? WHERE tenant_id=? AND id=?",
            reviewer, VENDOR_A_TENANT, SESSION_A);
        assertThat(db.queryForObject("SELECT reviewed_by FROM pos_sessions WHERE tenant_id=? AND id=?",
            String.class, VENDOR_A_TENANT, SESSION_A)).isEqualTo(reviewer);
        db.update("UPDATE pos_sessions SET reviewed_by=NULL WHERE tenant_id=? AND id=?",
            VENDOR_A_TENANT, SESSION_A);
        // FK-PROOF: fk_session_reviewer nullable-reference accepted
        assertThat(db.queryForObject("SELECT reviewed_by FROM pos_sessions WHERE tenant_id=? AND id=?",
            String.class, VENDOR_A_TENANT, SESSION_A)).isNull();

        // FK-PROOF: pos_sessions_ibfk_1 foreign-parent UPDATE
        rejects("POS session UPDATE foreign cashier", () -> db.update(
            "UPDATE pos_sessions SET cashier=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, SESSION_A));
        // FK-PROOF: fk_session_reviewer foreign-parent UPDATE
        rejects("POS session UPDATE foreign reviewer", () -> db.update(
            "UPDATE pos_sessions SET reviewed_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, SESSION_A));
        // FK-PROOF: pos_sessions_ibfk_2 foreign-parent UPDATE
        rejects("POS session UPDATE foreign register", () -> db.update(
            "UPDATE pos_sessions SET register_id=? WHERE tenant_id=? AND id=?",
            REGISTER_B, VENDOR_A_TENANT, SESSION_A));
        rejects("POS order UPDATE foreign session", () -> db.update(
            "UPDATE orders SET session_id=? WHERE tenant_id=? AND id=?",
            SESSION_B, VENDOR_A_TENANT, POS_ORDER_A));
        rejects("POS order UPDATE foreign cashier", () -> db.update(
            "UPDATE orders SET cashier=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, POS_ORDER_A));

        long branchWithoutPosA = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM branches", Long.class);
        long branchWithoutPosB = branchWithoutPosA + 1;
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(?,?,?),(?,?,?)",
            branchWithoutPosA, VENDOR_A_TENANT, "P007 branch without POS A",
            branchWithoutPosB, VENDOR_B_TENANT, "P007 branch without POS B");
        long registerWithoutPosA = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM registers", Long.class);
        long registerWithoutPosB = registerWithoutPosA + 1;
        // A branch without a POS stock location must not be allowed to own a register.
        rejects("register without POS stock location INSERT for vendor A", () -> db.update(
            "INSERT INTO registers(id,tenant_id,branch_id) VALUES(?,?,?)",
            registerWithoutPosA, VENDOR_A_TENANT, branchWithoutPosA));
        rejects("register without POS stock location INSERT for vendor B", () -> db.update(
            "INSERT INTO registers(id,tenant_id,branch_id) VALUES(?,?,?)",
            registerWithoutPosB, VENDOR_B_TENANT, branchWithoutPosB));
        // There can be no valid POS session for either rejected register. Use
        // an existing same-tenant session in downstream order probes so the
        // missing branch/stock-location relationship is the isolated failure.
        String sessionWithoutPosA = SESSION_A;
        String sessionWithoutPosB = SESSION_B;

        // FK-PROOF: fk_order_stock_branch same-tenant positive INSERT
        // FK-PROOF: fk_orders_inventory_stock_location same-tenant positive INSERT
        // FK-PROOF: fk_orders_pos_branch_stock_location same-tenant positive INSERT
        // FK-PROOF: orders_ibfk_1 same-tenant positive INSERT
        String posOrderInsert = """
            INSERT INTO orders(id,tenant_id,branch_id,cashier,session_id,sales_channel,idempotency_key,
                request_hash,total,cash_received,change_given,receipt_number,tax_invoice,status,stock_branch_id,payment_method)
            VALUES(?,?,?,?,?,'IN_STORE',?,?,100.00,100.00,0.00,?,FALSE,'PAID',?,'CASH')
            """;
        rejects("POS order foreign session INSERT", () -> db.update(posOrderInsert,
            "p007-order-foreign-session", VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, SESSION_B,
            "p007-order-foreign-session-key", "e".repeat(64), 5791L, VENDOR_A_BRANCH));
        // FK-PROOF: orders_ibfk_1 foreign-parent INSERT
        rejects("POS order foreign cashier INSERT", () -> db.update(posOrderInsert,
            "p007-order-foreign-cashier", VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_B, SESSION_A,
            "p007-order-foreign-cashier-key", "f".repeat(64), 5792L, VENDOR_A_BRANCH));
        // FK-PROOF: fk_orders_inventory_stock_location foreign-parent INSERT
        rejects("online order stock branch without POS stock location INSERT", () -> db.update("""
            INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,request_hash,total,tax_invoice,stock_branch_id)
            VALUES('p007-online-order-no-stock-location',?,?,'ONLINE','p007-online-no-stock-location-key',?,100.00,FALSE,?)
            """, VENDOR_A_TENANT, CUSTOMER_A_ID, "c".repeat(64), branchWithoutPosA));
        // FK-PROOF: fk_orders_pos_branch_stock_location foreign-parent INSERT
        rejects("POS order branch without POS stock location INSERT", () -> db.update(posOrderInsert,
            "p007-pos-order-no-branch-location", VENDOR_A_TENANT, branchWithoutPosA, VENDOR_A, sessionWithoutPosA,
            "p007-pos-no-branch-location-key", "d".repeat(64), 5793L, VENDOR_A_BRANCH));
        // FK-PROOF: fk_orders_inventory_stock_location nullable-reference accepted
        // FK-PROOF: fk_orders_pos_branch_stock_location nullable-reference accepted
        // FK-PROOF: fk_order_stock_branch nullable-reference accepted
        // FK-PROOF: orders_ibfk_1 nullable-reference accepted
        db.update("""
            INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,request_hash,total,tax_invoice,stock_branch_id)
            VALUES('p007-online-order-null-pos-context',?,?,'ONLINE','p007-online-null-pos-key',?,100.00,FALSE,NULL)
            """, VENDOR_A_TENANT, CUSTOMER_A_ID, "e".repeat(64));
        assertThat(db.queryForObject("""
            SELECT stock_branch_id FROM orders WHERE tenant_id=? AND id='p007-online-order-null-pos-context'
            """, Long.class, VENDOR_A_TENANT)).isNull();

        // FK-PROOF: fk_orders_inventory_stock_location foreign-parent UPDATE
        rejects("order UPDATE stock branch without POS location", () -> db.update(
            "UPDATE orders SET stock_branch_id=? WHERE tenant_id=? AND id=?",
            branchWithoutPosA, VENDOR_A_TENANT, POS_ORDER_A));
        // FK-PROOF: fk_orders_pos_branch_stock_location foreign-parent UPDATE
        rejects("order UPDATE branch without POS location", () -> db.update("""
            UPDATE orders SET branch_id=?,session_id=? WHERE tenant_id=? AND id=?
            """, branchWithoutPosA, sessionWithoutPosA, VENDOR_A_TENANT, POS_ORDER_A));
        // FK-PROOF: orders_ibfk_1 foreign-parent UPDATE
        rejects("POS order UPDATE foreign session", () -> db.update(
            "UPDATE orders SET session_id=? WHERE tenant_id=? AND id=?",
            SESSION_B, VENDOR_A_TENANT, POS_ORDER_A));
        // FK-PROOF: fk_orders_inventory_stock_location tenant-substitution UPDATE
        rejects("online order stock location tenant substitution", () -> db.update("""
            UPDATE orders SET tenant_id=?,customer_id=?,stock_branch_id=?
            WHERE tenant_id=? AND id='p007-online-order-null-pos-context'
            """, VENDOR_B_TENANT, CUSTOMER_B_ID, branchWithoutPosB, VENDOR_A_TENANT));
        // FK-PROOF: fk_orders_pos_branch_stock_location tenant-substitution UPDATE
        rejects("POS order branch location tenant substitution", () -> db.update("""
            UPDATE orders SET tenant_id=?,branch_id=?,cashier=?,session_id=?,stock_branch_id=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, branchWithoutPosB, VENDOR_B, sessionWithoutPosB, VENDOR_B_BRANCH,
            VENDOR_A_TENANT, POS_ORDER_A));
        // FK-PROOF: orders_ibfk_1 tenant-substitution UPDATE
        rejects("POS order session tenant substitution", () -> db.update("""
            UPDATE orders SET tenant_id=?,branch_id=?,cashier=?,session_id=?,stock_branch_id=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_A, SESSION_A, VENDOR_B_BRANCH,
            VENDOR_A_TENANT, POS_ORDER_A));

        rejects("online order foreign stock-branch INSERT", () -> db.update("""
            INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,request_hash,total,tax_invoice,stock_branch_id)
            VALUES('p007-online-order-foreign-stock',?,?,'ONLINE','p007-online-foreign-stock-key',?,100.00,FALSE,?)
            """, VENDOR_A_TENANT, CUSTOMER_A_ID, "a".repeat(64), VENDOR_B_BRANCH));
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM pos_sessions WHERE tenant_id=? AND id=?",
            Integer.class, VENDOR_A_TENANT, SESSION_A)).isEqualTo(1);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM pos_sessions WHERE tenant_id=? AND id=?",
            Integer.class, VENDOR_B_TENANT, SESSION_B)).isEqualTo(1);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM orders WHERE tenant_id=? AND id=?",
            Integer.class, VENDOR_A_TENANT, POS_ORDER_A)).isEqualTo(1);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM orders WHERE tenant_id=? AND id=?",
            Integer.class, VENDOR_B_TENANT, POS_ORDER_B)).isEqualTo(1);

        // FK-PROOF: pos_sessions_ibfk_1 tenant-substitution UPDATE
        rejects("POS session cashier tenant substitution", () -> db.update("""
            UPDATE pos_sessions SET tenant_id=?,branch_id=?,cashier=?,register_id=?,reviewed_by=NULL
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_A, REGISTER_B, VENDOR_A_TENANT, SESSION_A));
        // FK-PROOF: pos_sessions_ibfk_2 tenant-substitution UPDATE
        rejects("POS session register tenant substitution", () -> db.update("""
            UPDATE pos_sessions SET tenant_id=?,branch_id=?,cashier=?,register_id=?,reviewed_by=NULL
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B, REGISTER_A, VENDOR_A_TENANT, SESSION_A));
        // FK-PROOF: fk_session_reviewer tenant-substitution UPDATE
        rejects("POS session reviewer tenant substitution", () -> db.update("""
            UPDATE pos_sessions SET tenant_id=?,branch_id=?,cashier=?,register_id=?,reviewed_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B, REGISTER_B, VENDOR_A,
            VENDOR_A_TENANT, SESSION_A));
        rejects("POS order UPDATE foreign branch stock-location and session tuple", () -> db.update("""
            UPDATE orders SET branch_id=?,stock_branch_id=?,cashier=?,session_id=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_BRANCH, VENDOR_B_BRANCH, VENDOR_B, SESSION_B, VENDOR_A_TENANT, POS_ORDER_A));
    }

    @Test
    void crmNotesEnquiriesAndSiteSurveysRejectForeignRelationshipAndActorRows() {
        String crmNote = """
            INSERT INTO vendor_customer_crm_notes(tenant_id,tenant_customer_id,note_text,created_by,updated_by)
            VALUES(?,?,?, ?,?)
            """;
        // FK-PROOF: fk_vendor_crm_note_relationship same-tenant positive INSERT
        // FK-PROOF: fk_vendor_crm_note_created_by same-tenant positive INSERT
        // FK-PROOF: fk_vendor_crm_note_updated_by same-tenant positive INSERT
        db.update(crmNote, VENDOR_A_TENANT, "p004-a-customer-a", "Vendor A private note", VENDOR_A, VENDOR_A);
        db.update(crmNote, VENDOR_B_TENANT, "p004-b-customer-b", "Vendor B private note", VENDOR_B, VENDOR_B);
        Long crmNoteA = db.queryForObject("""
            SELECT id FROM vendor_customer_crm_notes WHERE tenant_id=? AND note_text=?
            """, Long.class, VENDOR_A_TENANT, "Vendor A private note");
        rejects("CRM note cross-tenant update", () -> db.update("""
            UPDATE vendor_customer_crm_notes SET tenant_id=? WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_A_TENANT, crmNoteA));
        // FK-PROOF: fk_vendor_crm_note_relationship foreign-parent INSERT
        rejects("CRM note foreign customer relationship", () -> db.update(crmNote,
            VENDOR_A_TENANT, "p004-b-customer-b", "must not attach to Vendor B relationship", VENDOR_A, VENDOR_A));
        // FK-PROOF: fk_vendor_crm_note_created_by foreign-parent INSERT
        rejects("CRM note foreign created-by employee", () -> db.update(crmNote,
            VENDOR_A_TENANT, "p004-a-customer-a", "must not use Vendor B actor", VENDOR_B, VENDOR_A));
        // FK-PROOF: fk_vendor_crm_note_updated_by foreign-parent INSERT
        rejects("CRM note foreign updated-by employee", () -> db.update(crmNote,
            VENDOR_A_TENANT, "p004-a-customer-a", "must not be updated by Vendor B", VENDOR_A, VENDOR_B));
        // FK-PROOF: fk_vendor_crm_note_relationship foreign-parent UPDATE
        rejects("CRM note UPDATE foreign customer relationship", () -> db.update(
            "UPDATE vendor_customer_crm_notes SET tenant_customer_id=? WHERE tenant_id=? AND id=?",
            "p004-b-customer-b", VENDOR_A_TENANT, crmNoteA));
        // FK-PROOF: fk_vendor_crm_note_created_by foreign-parent UPDATE
        rejects("CRM note UPDATE foreign creator", () -> db.update(
            "UPDATE vendor_customer_crm_notes SET created_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, crmNoteA));
        // FK-PROOF: fk_vendor_crm_note_updated_by foreign-parent UPDATE
        rejects("CRM note UPDATE foreign updater", () -> db.update(
            "UPDATE vendor_customer_crm_notes SET updated_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, crmNoteA));
        // FK-PROOF: fk_vendor_crm_note_relationship tenant-substitution UPDATE
        rejects("CRM note relationship tenant substitution", () -> db.update("""
            UPDATE vendor_customer_crm_notes SET tenant_id=?,created_by=?,updated_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B, VENDOR_B, VENDOR_A_TENANT, crmNoteA));
        // FK-PROOF: fk_vendor_crm_note_created_by tenant-substitution UPDATE
        rejects("CRM note creator tenant substitution", () -> db.update("""
            UPDATE vendor_customer_crm_notes SET tenant_id=?,tenant_customer_id=?,updated_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, "p004-b-customer-b", VENDOR_B, VENDOR_A_TENANT, crmNoteA));
        // FK-PROOF: fk_vendor_crm_note_updated_by tenant-substitution UPDATE
        rejects("CRM note updater tenant substitution", () -> db.update("""
            UPDATE vendor_customer_crm_notes SET tenant_id=?,tenant_customer_id=?,created_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, "p004-b-customer-b", VENDOR_B, VENDOR_A_TENANT, crmNoteA));
        rejects("CRM note null tenant", () -> db.update("""
            INSERT INTO vendor_customer_crm_notes(tenant_id,tenant_customer_id,note_text,created_by,updated_by)
            VALUES(NULL,?,?,?,?)
            """, "p004-a-customer-a", "null tenant note", VENDOR_A, VENDOR_A));
        rejects("CRM note blank text", () -> db.update(crmNote,
            VENDOR_A_TENANT, "p004-a-customer-a", "   ", VENDOR_A, VENDOR_A));

        String enquiryEvent = """
            INSERT INTO marketplace_enquiry_status_events(tenant_id,enquiry_id,status,occurred_at)
            VALUES(?,?, 'NEW',CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_enquiry_status_event_owner same-tenant positive INSERT
        db.update(enquiryEvent, VENDOR_A_TENANT, enquiryA);
        db.update(enquiryEvent, VENDOR_B_TENANT, enquiryB);
        // FK-PROOF: fk_enquiry_status_event_owner foreign-parent INSERT
        rejects("enquiry event foreign enquiry", () -> db.update(enquiryEvent, VENDOR_A_TENANT, enquiryB));
        rejects("enquiry event orphan enquiry", () -> db.update(enquiryEvent, VENDOR_A_TENANT, 9_879_901L));
        rejects("enquiry event null tenant", () -> db.update("""
            INSERT INTO marketplace_enquiry_status_events(tenant_id,enquiry_id,status,occurred_at)
            VALUES(NULL,?,'NEW',CURRENT_TIMESTAMP)
            """, enquiryA));
        Long enquiryEventA = db.queryForObject(
            "SELECT id FROM marketplace_enquiry_status_events WHERE tenant_id=? AND enquiry_id=? ORDER BY id LIMIT 1",
            Long.class, VENDOR_A_TENANT, enquiryA);
        // FK-PROOF: fk_enquiry_status_event_owner foreign-parent UPDATE
        rejects("enquiry event UPDATE foreign enquiry", () -> db.update(
            "UPDATE marketplace_enquiry_status_events SET enquiry_id=? WHERE tenant_id=? AND id=?",
            enquiryB, VENDOR_A_TENANT, enquiryEventA));
        // FK-PROOF: fk_enquiry_status_event_owner tenant-substitution UPDATE
        rejects("enquiry event UPDATE tenant substitution", () -> db.update(
            "UPDATE marketplace_enquiry_status_events SET tenant_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, enquiryEventA));

        String enquiryWithActors = """
            INSERT INTO marketplace_enquiries(tenant_id,customer_id,product_id,product_name_snapshot,
                contact_name,contact_email,message,consent_at,status,requester_hash,assigned_to,updated_by)
            VALUES(?,?,?,?,?,?,?,CURRENT_TIMESTAMP,'NEW',?,?,?)
            """;
        // FK-PROOF: fk_marketplace_enquiry_customer same-tenant positive INSERT
        // FK-PROOF: fk_marketplace_enquiry_product same-tenant positive INSERT
        // FK-PROOF: fk_marketplace_enquiry_assignee same-tenant positive INSERT
        // FK-PROOF: fk_marketplace_enquiry_updated_by same-tenant positive INSERT
        db.update(enquiryWithActors, VENDOR_A_TENANT, CUSTOMER_A_ID, VENDOR_A_PRODUCT_ID,
            "Vendor A product", "Customer A", "p007-actors-a@example.test", "same-tenant actor insert",
            "a".repeat(64), VENDOR_A, VENDOR_A);
        // FK-PROOF: fk_marketplace_enquiry_customer nullable-reference accepted
        // FK-PROOF: fk_marketplace_enquiry_product nullable-reference accepted
        db.update("""
            INSERT INTO marketplace_enquiries(tenant_id,customer_id,product_id,product_name_snapshot,
                contact_name,contact_email,message,consent_at,status,requester_hash)
            VALUES(?,NULL,NULL,'Optional parent probe','P007 optional customer/product',
                'p007-optional-parent@example.test','NULL customer and product are valid',
                CURRENT_TIMESTAMP,'NEW',?)
            """, VENDOR_A_TENANT, "d".repeat(64));
        Long optionalEnquiry = db.queryForObject(
            "SELECT id FROM marketplace_enquiries WHERE tenant_id=? AND requester_hash=?",
            Long.class, VENDOR_A_TENANT, "d".repeat(64));
        assertThat(db.queryForObject("SELECT customer_id FROM marketplace_enquiries WHERE tenant_id=? AND id=?",
            Long.class, VENDOR_A_TENANT, optionalEnquiry)).isNull();
        assertThat(db.queryForObject("SELECT product_id FROM marketplace_enquiries WHERE tenant_id=? AND id=?",
            Long.class, VENDOR_A_TENANT, optionalEnquiry)).isNull();
        // FK-PROOF: fk_marketplace_enquiry_assignee foreign-parent INSERT
        rejects("marketplace enquiry foreign assignee INSERT", () -> db.update(enquiryWithActors,
            VENDOR_A_TENANT, CUSTOMER_A_ID, VENDOR_A_PRODUCT_ID, "Vendor A product", "Customer A",
            "p007-foreign-assignee@example.test", "foreign assignee insert", "b".repeat(64), VENDOR_B, VENDOR_A));
        // FK-PROOF: fk_marketplace_enquiry_updated_by foreign-parent INSERT
        rejects("marketplace enquiry foreign updater INSERT", () -> db.update(enquiryWithActors,
            VENDOR_A_TENANT, CUSTOMER_A_ID, VENDOR_A_PRODUCT_ID, "Vendor A product", "Customer A",
            "p007-foreign-updater@example.test", "foreign updater insert", "c".repeat(64), VENDOR_A, VENDOR_B));

        // FK-PROOF: fk_marketplace_enquiry_product foreign-parent INSERT
        rejects("marketplace enquiry foreign product", () -> db.update("""
            INSERT INTO marketplace_enquiries(tenant_id,customer_id,product_id,product_name_snapshot,
                contact_name,contact_email,message,consent_at,status,requester_hash)
            VALUES(?,?,?,?,? ,?,? ,CURRENT_TIMESTAMP,'NEW',?)
            """, VENDOR_A_TENANT, CUSTOMER_A_ID, VENDOR_B_PRODUCT_ID, "foreign product",
            "Customer A", "p007-foreign-product@example.test", "foreign product", "e".repeat(64)));
        // FK-PROOF: fk_marketplace_enquiry_customer foreign-parent INSERT
        rejects("marketplace enquiry foreign customer relationship", () -> db.update("""
            INSERT INTO marketplace_enquiries(tenant_id,customer_id,product_id,product_name_snapshot,
                contact_name,contact_email,message,consent_at,status,requester_hash)
            VALUES(?,?,?,?,? ,?,? ,CURRENT_TIMESTAMP,'NEW',?)
            """, VENDOR_A_TENANT, CUSTOMER_B_ID, VENDOR_A_PRODUCT_ID, "Vendor A product",
            "Customer B", "p007-foreign-customer@example.test", "foreign relationship", "f".repeat(64)));
        rejects("marketplace enquiry orphan product", () -> db.update("""
            INSERT INTO marketplace_enquiries(tenant_id,customer_id,product_id,product_name_snapshot,
                contact_name,contact_email,message,consent_at,status,requester_hash)
            VALUES(?,?,?,?,? ,?,? ,CURRENT_TIMESTAMP,'NEW',?)
            """, VENDOR_A_TENANT, CUSTOMER_A_ID, 9_879_902L, "orphan product",
            "Customer A", "p007-orphan-product@example.test", "orphan product", "0".repeat(64)));
        rejects("marketplace enquiry null tenant", () -> db.update("""
            INSERT INTO marketplace_enquiries(tenant_id,customer_id,product_id,contact_name,contact_email,
                message,consent_at,status,requester_hash)
            VALUES(NULL,?,?,?,? ,?,CURRENT_TIMESTAMP,'NEW',?)
            """, CUSTOMER_A_ID, VENDOR_A_PRODUCT_ID, "Customer A",
            "p007-null-tenant@example.test", "null tenant", "1".repeat(64)));
        // FK-PROOF: fk_marketplace_enquiry_product foreign-parent UPDATE
        rejects("marketplace enquiry UPDATE foreign product", () -> db.update(
            "UPDATE marketplace_enquiries SET product_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, enquiryA));
        // FK-PROOF: fk_marketplace_enquiry_customer foreign-parent UPDATE
        rejects("marketplace enquiry UPDATE foreign customer association", () -> db.update(
            "UPDATE marketplace_enquiries SET customer_id=? WHERE tenant_id=? AND id=?",
            CUSTOMER_B_ID, VENDOR_A_TENANT, enquiryA));
        // FK-PROOF: fk_marketplace_enquiry_assignee foreign-parent UPDATE
        rejects("marketplace enquiry UPDATE foreign assignee", () -> db.update(
            "UPDATE marketplace_enquiries SET assigned_to=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, enquiryA));
        // FK-PROOF: fk_marketplace_enquiry_updated_by foreign-parent UPDATE
        rejects("marketplace enquiry UPDATE foreign updater", () -> db.update(
            "UPDATE marketplace_enquiries SET updated_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, enquiryA));
        // Tenant substitutions preserve every sibling parent except the edge
        // under test, proving the specific composite relationship rejects.
        // FK-PROOF: fk_marketplace_enquiry_customer tenant-substitution UPDATE
        rejects("marketplace enquiry customer tenant-substitution UPDATE", () -> db.update("""
            UPDATE marketplace_enquiries
               SET tenant_id=?,product_id=?,assigned_to=?,updated_by=?
             WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B_PRODUCT_ID, VENDOR_B, VENDOR_B,
            VENDOR_A_TENANT, enquiryA));
        // FK-PROOF: fk_marketplace_enquiry_product tenant-substitution UPDATE
        rejects("marketplace enquiry product tenant-substitution UPDATE", () -> db.update("""
            UPDATE marketplace_enquiries
               SET tenant_id=?,customer_id=?,assigned_to=?,updated_by=?
             WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, CUSTOMER_B_ID, VENDOR_B, VENDOR_B,
            VENDOR_A_TENANT, enquiryA));
        // FK-PROOF: fk_marketplace_enquiry_assignee tenant-substitution UPDATE
        rejects("marketplace enquiry assignee tenant-substitution UPDATE", () -> db.update("""
            UPDATE marketplace_enquiries
               SET tenant_id=?,customer_id=?,product_id=?,updated_by=?
             WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, CUSTOMER_B_ID, VENDOR_B_PRODUCT_ID, VENDOR_B,
            VENDOR_A_TENANT, enquiryA));
        // FK-PROOF: fk_marketplace_enquiry_updated_by tenant-substitution UPDATE
        rejects("marketplace enquiry updater tenant-substitution UPDATE", () -> db.update("""
            UPDATE marketplace_enquiries
               SET tenant_id=?,customer_id=?,product_id=?,assigned_to=?
             WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, CUSTOMER_B_ID, VENDOR_B_PRODUCT_ID, VENDOR_B,
            VENDOR_A_TENANT, enquiryA));
        rejects("marketplace enquiry UPDATE tenant substitution", () -> db.update(
            "UPDATE marketplace_enquiries SET tenant_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, enquiryA));
        // Optional assigned_to / updated_by references accept NULL and
        // valid same-tenant employees, but reject foreign-tenant employees below.
        db.update("UPDATE marketplace_enquiries SET assigned_to=?,updated_by=? WHERE tenant_id=? AND id=?",
            VENDOR_A, VENDOR_A, VENDOR_A_TENANT, enquiryA);
        assertThat(db.queryForObject("SELECT assigned_to FROM marketplace_enquiries WHERE tenant_id=? AND id=?",
            String.class, VENDOR_A_TENANT, enquiryA)).isEqualTo(VENDOR_A);
        assertThat(db.queryForObject("SELECT updated_by FROM marketplace_enquiries WHERE tenant_id=? AND id=?",
            String.class, VENDOR_A_TENANT, enquiryA)).isEqualTo(VENDOR_A);
        // FK-PROOF: fk_marketplace_enquiry_assignee nullable-reference accepted
        // FK-PROOF: fk_marketplace_enquiry_updated_by nullable-reference accepted
        db.update("UPDATE marketplace_enquiries SET assigned_to=NULL,updated_by=NULL WHERE tenant_id=? AND id=?",
            VENDOR_A_TENANT, enquiryA);
        assertThat(db.queryForObject("SELECT assigned_to FROM marketplace_enquiries WHERE tenant_id=? AND id=?",
            String.class, VENDOR_A_TENANT, enquiryA)).isNull();
        assertThat(db.queryForObject("SELECT updated_by FROM marketplace_enquiries WHERE tenant_id=? AND id=?",
            String.class, VENDOR_A_TENANT, enquiryA)).isNull();

        String survey = """
            INSERT INTO site_surveys(tenant_id,enquiry_id,site_address,scheduled_at,status,roof_type,
                monthly_consumption_kwh,proposed_capacity_kw,notes,findings,assigned_to,created_by,
                updated_by,created_at,updated_at)
            VALUES(?,?,?, ?, 'SCHEDULED',NULL,NULL,NULL,NULL,NULL,?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_site_survey_enquiry same-tenant positive INSERT
        // FK-PROOF: fk_site_survey_assignee same-tenant positive INSERT
        // FK-PROOF: fk_site_survey_creator same-tenant positive INSERT
        // FK-PROOF: fk_site_survey_updater same-tenant positive INSERT
        db.update(survey, VENDOR_A_TENANT, enquiryA, "Vendor A site", futureTimestamp(), VENDOR_A, VENDOR_A, VENDOR_A);
        db.update(survey, VENDOR_B_TENANT, enquiryB, "Vendor B site", futureTimestamp(), VENDOR_B, VENDOR_B, VENDOR_B);
        surveyA = db.queryForObject("SELECT id FROM site_surveys WHERE tenant_id=? AND enquiry_id=?",
            Long.class, VENDOR_A_TENANT, enquiryA);
        surveyB = db.queryForObject("SELECT id FROM site_surveys WHERE tenant_id=? AND enquiry_id=?",
            Long.class, VENDOR_B_TENANT, enquiryB);
        rejects("site survey cross-tenant update", () -> db.update("""
            UPDATE site_surveys SET tenant_id=? WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_A_TENANT, surveyA));
        // FK-PROOF: fk_site_survey_enquiry foreign-parent INSERT
        rejects("site survey foreign enquiry", () -> db.update(survey,
            VENDOR_A_TENANT, enquiryB, "foreign enquiry site", futureTimestamp(), VENDOR_A, VENDOR_A, VENDOR_A));
        // FK-PROOF: fk_site_survey_assignee foreign-parent INSERT
        rejects("site survey foreign assigned employee", () -> db.update(survey,
            VENDOR_A_TENANT, enquiryA, "foreign assignee site", futureTimestamp(), VENDOR_B, VENDOR_A, VENDOR_A));
        // FK-PROOF: fk_site_survey_creator foreign-parent INSERT
        rejects("site survey foreign creator", () -> db.update(survey,
            VENDOR_A_TENANT, enquiryA, "foreign creator site", futureTimestamp(), VENDOR_A, VENDOR_B, VENDOR_A));
        // FK-PROOF: fk_site_survey_updater foreign-parent INSERT
        rejects("site survey foreign updater", () -> db.update(survey,
            VENDOR_A_TENANT, enquiryA, "foreign updater site", futureTimestamp(), VENDOR_A, VENDOR_A, VENDOR_B));
        // FK-PROOF: fk_site_survey_enquiry foreign-parent UPDATE
        rejects("site survey UPDATE foreign enquiry", () -> db.update(
            "UPDATE site_surveys SET enquiry_id=? WHERE tenant_id=? AND id=?", enquiryB, VENDOR_A_TENANT, surveyA));
        // FK-PROOF: fk_site_survey_assignee foreign-parent UPDATE
        rejects("site survey UPDATE foreign assignee", () -> db.update(
            "UPDATE site_surveys SET assigned_to=? WHERE tenant_id=? AND id=?", VENDOR_B, VENDOR_A_TENANT, surveyA));
        // FK-PROOF: fk_site_survey_creator foreign-parent UPDATE
        rejects("site survey UPDATE foreign creator", () -> db.update(
            "UPDATE site_surveys SET created_by=? WHERE tenant_id=? AND id=?", VENDOR_B, VENDOR_A_TENANT, surveyA));
        // FK-PROOF: fk_site_survey_updater foreign-parent UPDATE
        rejects("site survey UPDATE foreign updater", () -> db.update(
            "UPDATE site_surveys SET updated_by=? WHERE tenant_id=? AND id=?", VENDOR_B, VENDOR_A_TENANT, surveyA));
        // Preserve the sibling parent tuples for each tenant substitution.
        // FK-PROOF: fk_site_survey_enquiry tenant-substitution UPDATE
        rejects("site survey enquiry tenant-substitution UPDATE", () -> db.update("""
            UPDATE site_surveys SET tenant_id=?,assigned_to=?,created_by=?,updated_by=?
             WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B, VENDOR_B, VENDOR_B, VENDOR_A_TENANT, surveyA));
        // FK-PROOF: fk_site_survey_assignee tenant-substitution UPDATE
        rejects("site survey assignee tenant-substitution UPDATE", () -> db.update("""
            UPDATE site_surveys SET tenant_id=?,enquiry_id=?,created_by=?,updated_by=?
             WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, enquiryB, VENDOR_B, VENDOR_B, VENDOR_A_TENANT, surveyA));
        // FK-PROOF: fk_site_survey_creator tenant-substitution UPDATE
        rejects("site survey creator tenant-substitution UPDATE", () -> db.update("""
            UPDATE site_surveys SET tenant_id=?,enquiry_id=?,assigned_to=?,updated_by=?
             WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, enquiryB, VENDOR_B, VENDOR_B, VENDOR_A_TENANT, surveyA));
        // FK-PROOF: fk_site_survey_updater tenant-substitution UPDATE
        rejects("site survey updater tenant-substitution UPDATE", () -> db.update("""
            UPDATE site_surveys SET tenant_id=?,enquiry_id=?,assigned_to=?,created_by=?
             WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, enquiryB, VENDOR_B, VENDOR_B, VENDOR_A_TENANT, surveyA));
        rejects("site survey UPDATE tenant substitution", () -> db.update(
            "UPDATE site_surveys SET tenant_id=? WHERE tenant_id=? AND id=?", VENDOR_B_TENANT, VENDOR_A_TENANT, surveyA));
        rejects("site survey orphan enquiry", () -> db.update(survey,
            VENDOR_A_TENANT, 9_879_903L, "orphan enquiry site", futureTimestamp(), VENDOR_A, VENDOR_A, VENDOR_A));
        rejects("site survey null tenant", () -> db.update("""
            INSERT INTO site_surveys(tenant_id,enquiry_id,site_address,scheduled_at,status,
                assigned_to,created_by,updated_by,created_at,updated_at)
            VALUES(NULL,?,?,?,'SCHEDULED',?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """, enquiryA, "null tenant site", futureTimestamp(), VENDOR_A, VENDOR_A, VENDOR_A));

        assertThat(db.queryForObject("SELECT COUNT(*) FROM site_surveys WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM marketplace_enquiries WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(4);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM vendor_customer_crm_notes WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
        assertThat(surveyA).isPositive();
        assertThat(surveyB).isPositive();
    }

    @Test
    void quotationsRevisionsLinesAndAuditEventsRejectForeignTenantParents() {
        // FK-PROOF: fk_quotation_enquiry same-tenant positive INSERT
        // FK-PROOF: fk_quotation_customer same-tenant positive INSERT
        // FK-PROOF: fk_quotation_created_by same-tenant positive INSERT
        // FK-PROOF: fk_quotation_updated_by same-tenant positive INSERT
        quotationA = createQuotation(VENDOR_A_TENANT, enquiryA, CUSTOMER_A_ID, VENDOR_A);
        quotationB = createQuotation(VENDOR_B_TENANT, enquiryB, CUSTOMER_B_ID, VENDOR_B);
        assertThat(db.queryForObject("SELECT converted_order_id FROM quotations WHERE tenant_id=? AND id=?",
            String.class, VENDOR_A_TENANT, quotationA)).isNull();
        // FK-PROOF: fk_quotation_order nullable-reference accepted
        String quotationInsert = """
            INSERT INTO quotations(tenant_id,enquiry_id,customer_id,latest_revision_number,status,
                created_by,updated_by,created_at,updated_at)
            VALUES(?,?,?,1,'OPEN',?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_quotation_order foreign-parent INSERT
        rejects("quotation foreign converted order INSERT", () -> db.update("""
            INSERT INTO quotations(tenant_id,enquiry_id,customer_id,accepted_revision_number,
                accepted_by_customer_id,accepted_at,converted_order_id,status,latest_revision_number,
                created_by,updated_by,created_at,updated_at)
            VALUES(?,?,?,?,?,CURRENT_TIMESTAMP,?,'CONVERTED',1,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """, VENDOR_A_TENANT, enquiryA, CUSTOMER_A_ID, 1, CUSTOMER_A_ID,
            POS_ORDER_B, VENDOR_A, VENDOR_A));
        // FK-PROOF: fk_quotation_enquiry foreign-parent INSERT
        rejects("quotation foreign enquiry INSERT", () -> db.update(quotationInsert,
            VENDOR_A_TENANT, enquiryB, CUSTOMER_A_ID, VENDOR_A, VENDOR_A));
        // FK-PROOF: fk_quotation_customer foreign-parent INSERT
        rejects("quotation foreign customer INSERT", () -> db.update(quotationInsert,
            VENDOR_A_TENANT, enquiryA, CUSTOMER_B_ID, VENDOR_A, VENDOR_A));
        // FK-PROOF: fk_quotation_created_by foreign-parent INSERT
        rejects("quotation foreign creator INSERT", () -> db.update(quotationInsert,
            VENDOR_A_TENANT, enquiryA, CUSTOMER_A_ID, VENDOR_B, VENDOR_A));
        // FK-PROOF: fk_quotation_updated_by foreign-parent INSERT
        rejects("quotation foreign updater INSERT", () -> db.update(quotationInsert,
            VENDOR_A_TENANT, enquiryA, CUSTOMER_A_ID, VENDOR_A, VENDOR_B));
        // Positive control for the nullable tenant-qualified converted-order
        // relationship: a CONVERTED quotation may point to its own tenant's
        // existing POS order. Keep this distinct from the foreign-order probes.
        // FK-PROOF: fk_quotation_order same-tenant positive INSERT
        db.update("""
            INSERT INTO quotations(tenant_id,enquiry_id,customer_id,accepted_revision_number,
                accepted_by_customer_id,accepted_at,converted_order_id,status,latest_revision_number,
                created_by,updated_by,created_at,updated_at)
            VALUES(?,?,?,?,?,CURRENT_TIMESTAMP,?,'CONVERTED',1,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """, VENDOR_A_TENANT, enquiryA, CUSTOMER_A_ID, 1, CUSTOMER_A_ID,
            POS_ORDER_A, VENDOR_A, VENDOR_A);
        assertThat(db.queryForObject("""
            SELECT converted_order_id FROM quotations
            WHERE tenant_id=? AND converted_order_id=?
            """, String.class, VENDOR_A_TENANT, POS_ORDER_A)).isEqualTo(POS_ORDER_A);

        // Each substitution keeps all sibling references tenant-B-valid and
        // leaves only the edge under test attached to a tenant-A parent.
        // FK-PROOF: fk_quotation_enquiry tenant-substitution UPDATE
        rejects("quotation enquiry tenant-substitution UPDATE", () -> db.update("""
            UPDATE quotations SET tenant_id=?,customer_id=?,created_by=?,updated_by=?
             WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, CUSTOMER_B_ID, VENDOR_B, VENDOR_B, VENDOR_A_TENANT, quotationA));
        // Customer A is intentionally related to both vendors by the shared
        // fixture. Use a separate A-only customer so this isolated tenant
        // substitution tests fk_quotation_customer rather than accidentally
        // remaining valid through Vendor B's independent customer relationship.
        long customerOnlyA = db.queryForObject(
            "SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        String customerOnlyAUsername = "p007-customer-a-only@example.test";
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            customerOnlyA, customerOnlyAUsername, passwords.encode("p007-customer-a-only-test"));
        db.update("INSERT INTO customer_profiles(id,user_id) VALUES(?,?)",
            customerOnlyA, customerOnlyA);
        db.update("""
            INSERT INTO tenant_customers(id,tenant_id,customer_id,consent_at,provenance)
            VALUES(?,?,?,CURRENT_TIMESTAMP,'P007_TEST_CONSENT')
            """, "p007-a-only-customer", VENDOR_A_TENANT, customerOnlyA);
        long quotationCustomerIsolation = createQuotation(
            VENDOR_A_TENANT, enquiryA, customerOnlyA, VENDOR_A);
        // FK-PROOF: fk_quotation_customer tenant-substitution UPDATE
        rejects("quotation customer tenant-substitution UPDATE", () -> db.update("""
            UPDATE quotations SET tenant_id=?,enquiry_id=?,created_by=?,updated_by=?
             WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, enquiryB, VENDOR_B, VENDOR_B,
            VENDOR_A_TENANT, quotationCustomerIsolation));
        // FK-PROOF: fk_quotation_created_by tenant-substitution UPDATE
        rejects("quotation creator tenant-substitution UPDATE", () -> db.update("""
            UPDATE quotations SET tenant_id=?,enquiry_id=?,customer_id=?,updated_by=?
             WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, enquiryB, CUSTOMER_B_ID, VENDOR_B, VENDOR_A_TENANT, quotationA));
        // FK-PROOF: fk_quotation_updated_by tenant-substitution UPDATE
        rejects("quotation updater tenant-substitution UPDATE", () -> db.update("""
            UPDATE quotations SET tenant_id=?,enquiry_id=?,customer_id=?,created_by=?
             WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, enquiryB, CUSTOMER_B_ID, VENDOR_B, VENDOR_A_TENANT, quotationA));
        // The converted quotation below has all non-order references valid.
        Long convertedQuotationA = db.queryForObject(
            "SELECT id FROM quotations WHERE tenant_id=? AND converted_order_id=?",
            Long.class, VENDOR_A_TENANT, POS_ORDER_A);
        // FK-PROOF: fk_quotation_order tenant-substitution UPDATE
        rejects("quotation converted-order tenant-substitution UPDATE", () -> db.update("""
            UPDATE quotations SET tenant_id=?,enquiry_id=?,customer_id=?,created_by=?,updated_by=?
             WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, enquiryB, CUSTOMER_B_ID, VENDOR_B, VENDOR_B,
            VENDOR_A_TENANT, convertedQuotationA));
        rejects("quotation cross-tenant update", () -> db.update("""
            UPDATE quotations SET tenant_id=? WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_A_TENANT, quotationA));
        // FK-PROOF: fk_quotation_revision_root same-tenant positive INSERT
        // FK-PROOF: fk_quotation_revision_actor same-tenant positive INSERT
        revisionA = createRevision(VENDOR_A_TENANT, quotationA, VENDOR_A);
        revisionB = createRevision(VENDOR_B_TENANT, quotationB, VENDOR_B);
        rejects("quotation revision cross-tenant update", () -> db.update("""
            UPDATE quotation_revisions SET tenant_id=? WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_A_TENANT, revisionA));
        // FK-PROOF: fk_quotation_line_root same-tenant positive INSERT
        // FK-PROOF: fk_quotation_line_revision same-tenant positive INSERT
        // FK-PROOF: fk_quotation_line_product same-tenant positive INSERT
        createQuotationLine(VENDOR_A_TENANT, quotationA, revisionA, VENDOR_A_PRODUCT_ID);
        createQuotationLine(VENDOR_B_TENANT, quotationB, revisionB, VENDOR_B_PRODUCT_ID);

        String revision = """
            INSERT INTO quotation_revisions(tenant_id,quotation_id,revision_number,status,currency,valid_until,
                subtotal,tax_total,total,terms,created_by,created_at)
            VALUES(?,?,2,'DRAFT','INR',?,100.00,0.00,100.00,'P007 revision',?,CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_quotation_revision_root foreign-parent INSERT
        rejects("quotation revision foreign quotation", () -> db.update(revision,
            VENDOR_A_TENANT, quotationB, futureTimestamp(), VENDOR_A));
        // FK-PROOF: fk_quotation_revision_actor foreign-parent INSERT
        rejects("quotation revision foreign creator", () -> db.update(revision,
            VENDOR_A_TENANT, quotationA, futureTimestamp(), VENDOR_B));
        rejects("quotation revision orphan quotation", () -> db.update(revision,
            VENDOR_A_TENANT, 9_879_904L, futureTimestamp(), VENDOR_A));
        rejects("quotation revision null tenant", () -> db.update("""
            INSERT INTO quotation_revisions(tenant_id,quotation_id,revision_number,status,currency,valid_until,
                subtotal,tax_total,total,terms,created_by,created_at)
            VALUES(NULL,?,2,'DRAFT','INR',?,100.00,0.00,100.00,'P007 null tenant',?,CURRENT_TIMESTAMP)
            """, quotationA, futureTimestamp(), VENDOR_A));

        String line = """
            INSERT INTO quotation_lines(tenant_id,quotation_revision_id,quotation_id,revision_number,line_number,
                product_id,product_name_snapshot,quantity,list_price,unit_price,discount_percent,tax_rate,tax_amount,line_total)
            VALUES(?,?,?,?,2,?,?,1,100.00,100.00,0.00,0.00,0.00,100.00)
            """;
        // FK-PROOF: fk_quotation_line_root foreign-parent INSERT
        rejects("quotation line foreign quotation", () -> db.update(line,
            VENDOR_A_TENANT, revisionA, quotationB, 1, VENDOR_A_PRODUCT_ID, "foreign quotation"));
        // FK-PROOF: fk_quotation_line_revision foreign-parent INSERT
        rejects("quotation line foreign revision", () -> db.update(line,
            VENDOR_A_TENANT, revisionB, quotationA, 1, VENDOR_A_PRODUCT_ID, "foreign revision"));
        // FK-PROOF: fk_quotation_line_product foreign-parent INSERT
        rejects("quotation line foreign product", () -> db.update(line,
            VENDOR_A_TENANT, revisionA, quotationA, 1, VENDOR_B_PRODUCT_ID, "foreign product"));
        rejects("quotation line orphan revision", () -> db.update(line,
            VENDOR_A_TENANT, 9_879_905L, quotationA, 1, VENDOR_A_PRODUCT_ID, "orphan revision"));
        rejects("quotation line null tenant", () -> db.update("""
            INSERT INTO quotation_lines(tenant_id,quotation_revision_id,quotation_id,revision_number,line_number,
                product_id,product_name_snapshot,quantity,list_price,unit_price,discount_percent,tax_rate,tax_amount,line_total)
            VALUES(NULL,?,?,?,?,?, ?,1,100.00,100.00,0.00,0.00,0.00,100.00)
            """, revisionA, quotationA, 1, 2, VENDOR_A_PRODUCT_ID, "null tenant"));
        // FK-PROOF: fk_quotation_revision_root foreign-parent UPDATE
        rejects("quotation revision UPDATE foreign quotation", () -> db.update(
            "UPDATE quotation_revisions SET quotation_id=? WHERE tenant_id=? AND id=?",
            quotationB, VENDOR_A_TENANT, revisionA));
        // FK-PROOF: fk_quotation_revision_actor foreign-parent UPDATE
        rejects("quotation revision UPDATE foreign creator", () -> db.update(
            "UPDATE quotation_revisions SET created_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, revisionA));
        // FK-PROOF: fk_quotation_revision_root tenant-substitution UPDATE
        rejects("quotation revision root tenant-substitution UPDATE", () -> db.update("""
            UPDATE quotation_revisions SET tenant_id=?,created_by=?
             WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B, VENDOR_A_TENANT, revisionA));
        // FK-PROOF: fk_quotation_revision_actor tenant-substitution UPDATE
        rejects("quotation revision actor tenant-substitution UPDATE", () -> db.update("""
            UPDATE quotation_revisions SET tenant_id=?,quotation_id=?,revision_number=?
             WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, quotationB, 2, VENDOR_A_TENANT, revisionA));
        rejects("quotation revision UPDATE tenant substitution", () -> db.update(
            "UPDATE quotation_revisions SET tenant_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, revisionA));
        // FK-PROOF: fk_quotation_enquiry foreign-parent UPDATE
        rejects("quotation UPDATE foreign enquiry", () -> db.update(
            "UPDATE quotations SET enquiry_id=? WHERE tenant_id=? AND id=?",
            enquiryB, VENDOR_A_TENANT, quotationA));
        // FK-PROOF: fk_quotation_customer foreign-parent UPDATE
        rejects("quotation UPDATE foreign customer", () -> db.update(
            "UPDATE quotations SET customer_id=? WHERE tenant_id=? AND id=?",
            CUSTOMER_B_ID, VENDOR_A_TENANT, quotationA));
        // FK-PROOF: fk_quotation_order foreign-parent UPDATE
        rejects("quotation UPDATE foreign converted order", () -> db.update("""
            UPDATE quotations SET status='CONVERTED',accepted_revision_number=1,
                accepted_by_customer_id=?,accepted_at=CURRENT_TIMESTAMP,converted_order_id=?
            WHERE tenant_id=? AND id=?
            """, CUSTOMER_A_ID, POS_ORDER_B, VENDOR_A_TENANT, quotationA));
        // FK-PROOF: fk_quotation_created_by foreign-parent UPDATE
        rejects("quotation UPDATE foreign creator", () -> db.update(
            "UPDATE quotations SET created_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, quotationA));
        // FK-PROOF: fk_quotation_updated_by foreign-parent UPDATE
        rejects("quotation UPDATE foreign updater", () -> db.update(
            "UPDATE quotations SET updated_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, quotationA));
        // FK-PROOF: fk_quotation_line_revision foreign-parent UPDATE
        rejects("quotation line UPDATE foreign revision", () -> db.update(
            "UPDATE quotation_lines SET quotation_revision_id=? WHERE tenant_id=? AND quotation_id=?",
            revisionB, VENDOR_A_TENANT, quotationA));
        // FK-PROOF: fk_quotation_line_root foreign-parent UPDATE
        rejects("quotation line UPDATE foreign quotation root", () -> db.update(
            "UPDATE quotation_lines SET quotation_id=? WHERE tenant_id=? AND quotation_id=?",
            quotationB, VENDOR_A_TENANT, quotationA));
        // FK-PROOF: fk_quotation_line_product foreign-parent UPDATE
        rejects("quotation line UPDATE foreign product", () -> db.update(
            "UPDATE quotation_lines SET product_id=? WHERE tenant_id=? AND quotation_id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, quotationA));
        // Keep revision and product ownership valid while isolating root.
        // FK-PROOF: fk_quotation_line_root tenant-substitution UPDATE
        rejects("quotation line root tenant-substitution UPDATE", () -> db.update("""
            UPDATE quotation_lines SET tenant_id=?,quotation_revision_id=?,product_id=?,line_number=2
             WHERE tenant_id=? AND quotation_id=? AND quotation_revision_id=?
            """, VENDOR_B_TENANT, revisionB, VENDOR_B_PRODUCT_ID,
            VENDOR_A_TENANT, quotationA, revisionA));
        // Keep root and product ownership valid while isolating revision.
        // FK-PROOF: fk_quotation_line_revision tenant-substitution UPDATE
        rejects("quotation line revision tenant-substitution UPDATE", () -> db.update("""
            UPDATE quotation_lines SET tenant_id=?,quotation_id=?,product_id=?,line_number=2
             WHERE tenant_id=? AND quotation_id=? AND quotation_revision_id=?
            """, VENDOR_B_TENANT, quotationB, VENDOR_B_PRODUCT_ID,
            VENDOR_A_TENANT, quotationA, revisionA));
        // Keep root and revision ownership valid while isolating product.
        // FK-PROOF: fk_quotation_line_product tenant-substitution UPDATE
        rejects("quotation line product tenant-substitution UPDATE", () -> db.update("""
            UPDATE quotation_lines SET tenant_id=?,quotation_id=?,quotation_revision_id=?,line_number=2
             WHERE tenant_id=? AND quotation_id=? AND quotation_revision_id=?
            """, VENDOR_B_TENANT, quotationB, revisionB,
            VENDOR_A_TENANT, quotationA, revisionA));
        rejects("quotation line UPDATE tenant substitution", () -> db.update(
            "UPDATE quotation_lines SET tenant_id=? WHERE tenant_id=? AND quotation_id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, quotationA));

        // FK-PROOF: fk_quotation_audit_root same-tenant positive INSERT
        // FK-PROOF: fk_quotation_audit_revision same-tenant positive INSERT
        String quotationAudit = """
            INSERT INTO quotation_audit_events(tenant_id,quotation_id,revision_id,actor_type,actor_username,
                customer_id,action,reason,occurred_at)
            VALUES(?,?,?,'VENDOR',?,NULL,'QUOTATION_SENT','P007 audit',CURRENT_TIMESTAMP)
            """;
        db.update(quotationAudit, VENDOR_A_TENANT, quotationA, revisionA, VENDOR_A);
        db.update(quotationAudit, VENDOR_B_TENANT, quotationB, revisionB, VENDOR_B);
        // FK-PROOF: fk_quotation_audit_revision nullable-reference accepted
        db.update(quotationAudit, VENDOR_A_TENANT, quotationA, null, VENDOR_A);
        assertThat(db.queryForObject("SELECT revision_id FROM quotation_audit_events WHERE tenant_id=? AND quotation_id=? AND revision_id IS NULL",
            Long.class, VENDOR_A_TENANT, quotationA)).isNull();
        // FK-PROOF: fk_quotation_audit_root foreign-parent INSERT
        rejects("quotation audit foreign quotation", () -> db.update(quotationAudit,
            VENDOR_A_TENANT, quotationB, revisionA, VENDOR_A));
        // FK-PROOF: fk_quotation_audit_revision foreign-parent INSERT
        rejects("quotation audit foreign revision", () -> db.update(quotationAudit,
            VENDOR_A_TENANT, quotationA, revisionB, VENDOR_A));
        rejects("quotation audit orphan quotation", () -> db.update(quotationAudit,
            VENDOR_A_TENANT, 9_879_906L, revisionA, VENDOR_A));
        Long auditA = db.queryForObject(
            "SELECT id FROM quotation_audit_events WHERE tenant_id=? AND quotation_id=? ORDER BY id LIMIT 1",
            Long.class, VENDOR_A_TENANT, quotationA);
        // FK-PROOF: fk_quotation_audit_root foreign-parent UPDATE
        rejects("quotation audit UPDATE foreign quotation", () -> db.update(
            "UPDATE quotation_audit_events SET quotation_id=? WHERE tenant_id=? AND id=?",
            quotationB, VENDOR_A_TENANT, auditA));
        // FK-PROOF: fk_quotation_audit_revision foreign-parent UPDATE
        rejects("quotation audit UPDATE foreign revision", () -> db.update(
            "UPDATE quotation_audit_events SET revision_id=? WHERE tenant_id=? AND id=?",
            revisionB, VENDOR_A_TENANT, auditA));
        // FK-PROOF: fk_quotation_audit_root tenant-substitution UPDATE
        rejects("quotation audit root tenant-substitution UPDATE", () -> db.update("""
            UPDATE quotation_audit_events SET tenant_id=?,revision_id=?
             WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, revisionB, VENDOR_A_TENANT, auditA));
        // FK-PROOF: fk_quotation_audit_revision tenant-substitution UPDATE
        rejects("quotation audit revision tenant-substitution UPDATE", () -> db.update("""
            UPDATE quotation_audit_events SET tenant_id=?,quotation_id=?
             WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, quotationB, VENDOR_A_TENANT, auditA));
        rejects("quotation audit UPDATE tenant substitution", () -> db.update(
            "UPDATE quotation_audit_events SET tenant_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, auditA));
        assertThat(db.queryForObject("SELECT COUNT(*) FROM quotation_lines WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM quotation_audit_events WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(3);
    }

    @Test
    void vendorPaymentAccountsAndProductImageMetadataRejectForeignTenantParentsAndActors() {
        String account = """
            INSERT INTO vendor_payment_accounts(tenant_id,provider_key,merchant_account_reference,status,
                verification_reference,verified_at,rejection_reason,submitted_by,updated_by,submitted_at,updated_at)
            VALUES(?,?,?,'PENDING_VERIFICATION',NULL,NULL,NULL,?,?,CURRENT_TIMESTAMP(6),CURRENT_TIMESTAMP(6))
            """;
        // FK-PROOF: fk_vendor_payment_account_submitted_by same-tenant positive INSERT
        // FK-PROOF: fk_vendor_payment_account_updated_by same-tenant positive INSERT
        db.update(account, VENDOR_A_TENANT, "P007_PROVIDER", "p007-vendor-a-merchant", VENDOR_A, VENDOR_A);
        db.update(account, VENDOR_B_TENANT, "P007_PROVIDER", "p007-vendor-b-merchant", VENDOR_B, VENDOR_B);
        paymentAccountA = db.queryForObject("SELECT id FROM vendor_payment_accounts WHERE tenant_id=? AND provider_key=?",
            Long.class, VENDOR_A_TENANT, "P007_PROVIDER");
        paymentAccountB = db.queryForObject("SELECT id FROM vendor_payment_accounts WHERE tenant_id=? AND provider_key=?",
            Long.class, VENDOR_B_TENANT, "P007_PROVIDER");
        // FK-PROOF: fk_vendor_payment_account_submitted_by tenant-substitution UPDATE
        rejects("payment account submitter tenant-substitution UPDATE", () -> db.update("""
            UPDATE vendor_payment_accounts SET tenant_id=?,updated_by=?,provider_key=?
             WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B, "P007_SUBMITTER_EDGE", VENDOR_A_TENANT, paymentAccountA));
        // FK-PROOF: fk_vendor_payment_account_updated_by tenant-substitution UPDATE
        rejects("payment account updater tenant-substitution UPDATE", () -> db.update("""
            UPDATE vendor_payment_accounts SET tenant_id=?,submitted_by=?,provider_key=?
             WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B, "P007_UPDATER_EDGE", VENDOR_A_TENANT, paymentAccountA));
        rejects("vendor payment account cross-tenant update", () -> db.update("""
            UPDATE vendor_payment_accounts SET tenant_id=? WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_A_TENANT, paymentAccountA));
        // FK-PROOF: fk_vendor_payment_account_submitted_by foreign-parent INSERT
        rejects("payment account foreign submitter", () -> db.update(account,
            VENDOR_A_TENANT, "P007_FOREIGN_SUBMITTER", "p007-a-foreign-submit", VENDOR_B, VENDOR_A));
        // FK-PROOF: fk_vendor_payment_account_updated_by foreign-parent INSERT
        rejects("payment account foreign updater", () -> db.update(account,
            VENDOR_A_TENANT, "P007_FOREIGN_UPDATER", "p007-a-foreign-update", VENDOR_A, VENDOR_B));
        rejects("payment account duplicate tenant provider", () -> db.update(account,
            VENDOR_A_TENANT, "P007_PROVIDER", "p007-a-duplicate", VENDOR_A, VENDOR_A));
        // FK-PROOF: fk_vendor_payment_account_submitted_by foreign-parent UPDATE
        rejects("payment account UPDATE foreign submitter", () -> db.update(
            "UPDATE vendor_payment_accounts SET submitted_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, paymentAccountA));
        // FK-PROOF: fk_vendor_payment_account_updated_by foreign-parent UPDATE
        rejects("payment account UPDATE foreign updater", () -> db.update(
            "UPDATE vendor_payment_accounts SET updated_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, paymentAccountA));

        String accountEvent = """
            INSERT INTO vendor_payment_account_events(tenant_id,account_id,actor_username,action,reason,occurred_at)
            VALUES(?,?,?,'SUBMITTED','P007 account event',CURRENT_TIMESTAMP(6))
            """;
        // FK-PROOF: fk_vendor_payment_account_event_account same-tenant positive INSERT
        // FK-PROOF: fk_vendor_payment_account_event_actor same-tenant positive INSERT
        db.update(accountEvent, VENDOR_A_TENANT, paymentAccountA, VENDOR_A);
        db.update(accountEvent, VENDOR_B_TENANT, paymentAccountB, VENDOR_B);
        // FK-PROOF: fk_vendor_payment_account_event_account foreign-parent INSERT
        rejects("payment account event foreign account", () -> db.update(accountEvent,
            VENDOR_A_TENANT, paymentAccountB, VENDOR_A));
        // FK-PROOF: fk_vendor_payment_account_event_actor foreign-parent INSERT
        rejects("payment account event foreign actor", () -> db.update(accountEvent,
            VENDOR_A_TENANT, paymentAccountA, VENDOR_B));
        rejects("payment account event orphan account", () -> db.update(accountEvent,
            VENDOR_A_TENANT, 9_879_907L, VENDOR_A));
        Long accountEventA = db.queryForObject(
            "SELECT id FROM vendor_payment_account_events WHERE tenant_id=? AND account_id=? ORDER BY id LIMIT 1",
            Long.class, VENDOR_A_TENANT, paymentAccountA);
        // FK-PROOF: fk_vendor_payment_account_event_account foreign-parent UPDATE
        rejects("payment account event UPDATE foreign account", () -> db.update(
            "UPDATE vendor_payment_account_events SET account_id=? WHERE tenant_id=? AND id=?",
            paymentAccountB, VENDOR_A_TENANT, accountEventA));
        // FK-PROOF: fk_vendor_payment_account_event_actor foreign-parent UPDATE
        rejects("payment account event UPDATE foreign actor", () -> db.update(
            "UPDATE vendor_payment_account_events SET actor_username=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, accountEventA));
        // Preserve the sibling parent tuple while substituting tenant.
        // FK-PROOF: fk_vendor_payment_account_event_account tenant-substitution UPDATE
        rejects("payment account event account tenant-substitution UPDATE", () -> db.update("""
            UPDATE vendor_payment_account_events SET tenant_id=?,actor_username=?
             WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B, VENDOR_A_TENANT, accountEventA));
        // FK-PROOF: fk_vendor_payment_account_event_actor tenant-substitution UPDATE
        rejects("payment account event actor tenant-substitution UPDATE", () -> db.update("""
            UPDATE vendor_payment_account_events SET tenant_id=?,account_id=?
             WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, paymentAccountB, VENDOR_A_TENANT, accountEventA));
        rejects("payment account event UPDATE tenant substitution", () -> db.update(
            "UPDATE vendor_payment_account_events SET tenant_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, accountEventA));
        // FK-PROOF: fk_vendor_payment_account_event_account immutable audit update/delete rejection
        // FK-PROOF: fk_vendor_payment_account_event_actor immutable audit update/delete rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "vendor_payment_account_events",
            "tenant_id=? AND id=?", VENDOR_A_TENANT, accountEventA);

        String image = """
            INSERT INTO product_image_metadata(id,tenant_id,product_id,object_key,content_type,byte_size,
                sha256,alt_text,created_by,created_at)
            VALUES(?,?,?,?,?,20,?,?,?,CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_product_image_product same-tenant positive INSERT
        // FK-PROOF: fk_product_image_actor same-tenant positive INSERT
        db.update(image, "p007-image-a", VENDOR_A_TENANT, VENDOR_A_PRODUCT_ID,
            "p007/vendor-a/image.png", "image/png", "2".repeat(64), "Vendor A product", VENDOR_A);
        db.update(image, "p007-image-b", VENDOR_B_TENANT, VENDOR_B_PRODUCT_ID,
            "p007/vendor-b/image.png", "image/png", "3".repeat(64), "Vendor B product", VENDOR_B);
        rejects("product image metadata cross-tenant update", () -> db.update("""
            UPDATE product_image_metadata SET tenant_id=? WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_A_TENANT, "p007-image-a"));
        // FK-PROOF: fk_product_image_product foreign-parent INSERT
        rejects("product image foreign product", () -> db.update(image,
            "p007-image-a-foreign-product", VENDOR_A_TENANT, VENDOR_B_PRODUCT_ID,
            "p007/vendor-a/foreign-product.png", "image/png", "4".repeat(64), "foreign product", VENDOR_A));
        // FK-PROOF: fk_product_image_actor foreign-parent INSERT
        rejects("product image foreign actor", () -> db.update(image,
            "p007-image-a-foreign-actor", VENDOR_A_TENANT, VENDOR_A_PRODUCT_ID,
            "p007/vendor-a/foreign-actor.png", "image/png", "5".repeat(64), "foreign actor", VENDOR_B));
        rejects("product image orphan product", () -> db.update(image,
            "p007-image-a-orphan", VENDOR_A_TENANT, 9_879_908L,
            "p007/vendor-a/orphan.png", "image/png", "6".repeat(64), "orphan product", VENDOR_A));
        rejects("product image null tenant", () -> db.update("""
            INSERT INTO product_image_metadata(id,tenant_id,product_id,object_key,content_type,byte_size,
                sha256,alt_text,created_by,created_at)
            VALUES(?,NULL,?,?,?,20,?,?,?,CURRENT_TIMESTAMP)
            """, "p007-image-null-tenant", VENDOR_A_PRODUCT_ID,
            "p007/vendor-a/null-tenant.png", "image/png", "7".repeat(64), "null tenant", VENDOR_A));
        rejects("product image oversized content", () -> db.update("""
            INSERT INTO product_image_metadata(id,tenant_id,product_id,object_key,content_type,byte_size,
                sha256,alt_text,created_by,created_at)
            VALUES(?,?,?,?,?,5242881,?,?,?,CURRENT_TIMESTAMP)
            """, "p007-image-a-too-large", VENDOR_A_TENANT, VENDOR_A_PRODUCT_ID,
            "p007/vendor-a/too-large.png", "image/png", "8".repeat(64), "oversized", VENDOR_A));
        // FK-PROOF: fk_product_image_product foreign-parent UPDATE
        rejects("product image UPDATE foreign product", () -> db.update(
            "UPDATE product_image_metadata SET product_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, "p007-image-a"));
        // FK-PROOF: fk_product_image_actor foreign-parent UPDATE
        rejects("product image UPDATE foreign creator", () -> db.update(
            "UPDATE product_image_metadata SET created_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, "p007-image-a"));
        // FK-PROOF: fk_product_image_product tenant-substitution UPDATE
        rejects("product image product tenant substitution", () -> db.update("""
            UPDATE product_image_metadata SET tenant_id=?,created_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B, VENDOR_A_TENANT, "p007-image-a"));
        // FK-PROOF: fk_product_image_actor tenant-substitution UPDATE
        rejects("product image actor tenant substitution", () -> db.update("""
            UPDATE product_image_metadata SET tenant_id=?,product_id=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, "p007-image-a"));
        assertThat(db.queryForObject("SELECT COUNT(*) FROM product_image_metadata WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
    }

    @Test
    void reportReceiptAndActorAuditRowsRejectCrossTenantBranchOrderAndEmployeeReferences() {
        String report = """
            INSERT INTO report_export_audit(id,tenant_id,branch_id,actor,report_kind,from_date,to_date,
                channel,row_count,content_sha256,reason,created_at)
            VALUES(?,?,?,?, 'SALES',DATE '2026-01-01',DATE '2026-12-31','ALL',1,?,?,CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: report_export_audit_ibfk_1 same-tenant positive INSERT
        db.update(report, "p007-report-a", VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A,
            "9".repeat(64), "P007 export");
        db.update(report, "p007-report-b", VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B,
            "a".repeat(64), "P007 export");
        // FK-PROOF: report_export_audit_ibfk_1 foreign-parent INSERT
        rejects("report audit foreign branch", () -> db.update(report,
            "p007-report-a-foreign-branch", VENDOR_A_TENANT, VENDOR_B_BRANCH, VENDOR_A,
            "b".repeat(64), "foreign branch"));
        rejects("report audit foreign actor", () -> db.update(report,
            "p007-report-a-foreign-actor", VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_B,
            "c".repeat(64), "foreign actor"));
        // FK-PROOF: report_export_audit_ibfk_1 foreign-parent UPDATE
        rejects("report audit UPDATE foreign branch", () -> db.update(
            "UPDATE report_export_audit SET branch_id=? WHERE id=?",
            VENDOR_B_BRANCH, "p007-report-a"));
        rejects("report audit UPDATE foreign actor", () -> db.update(
            "UPDATE report_export_audit SET actor=? WHERE id=?",
            VENDOR_B, "p007-report-a"));
        // FK-PROOF: report_export_audit_ibfk_1 tenant-substitution UPDATE
        rejects("report audit UPDATE tenant substitution", () -> db.update(
            "UPDATE report_export_audit SET tenant_id=? WHERE id=?",
            VENDOR_B_TENANT, "p007-report-a"));
        rejects("report audit null tenant", () -> db.update("""
            INSERT INTO report_export_audit(id,tenant_id,branch_id,actor,report_kind,from_date,to_date,
                channel,row_count,content_sha256,reason,created_at)
            VALUES(?,NULL,?,?,'SALES',DATE '2026-01-01',DATE '2026-12-31','ALL',1,?,?,CURRENT_TIMESTAMP)
            """, "p007-report-null", VENDOR_A_BRANCH, VENDOR_A,
            "d".repeat(64), "null tenant"));

        String receipt = """
            INSERT INTO receipt_document_audit(id,tenant_id,branch_id,order_id,actor,reason,
                content_sha256,content_length,created_at)
            VALUES(?,?,?,?,?,?,?,100,CURRENT_TIMESTAMP(6))
            """;
        // FK-PROOF: receipt_document_audit_ibfk_1 same-tenant positive INSERT
        // FK-PROOF: receipt_document_audit_ibfk_2 same-tenant positive INSERT
        db.update(receipt, "p007-receipt-a", VENDOR_A_TENANT, VENDOR_A_BRANCH, POS_ORDER_A,
            VENDOR_A, "P007 receipt", "e".repeat(64));
        db.update(receipt, "p007-receipt-b", VENDOR_B_TENANT, VENDOR_B_BRANCH, POS_ORDER_B,
            VENDOR_B, "P007 receipt", "f".repeat(64));
        // FK-PROOF: receipt_document_audit_ibfk_1 foreign-parent INSERT
        rejects("receipt document foreign order", () -> db.update(receipt,
            "p007-receipt-a-foreign-order", VENDOR_A_TENANT, VENDOR_A_BRANCH, POS_ORDER_B,
            VENDOR_A, "foreign order", "0".repeat(64)));
        // FK-PROOF: receipt_document_audit_ibfk_2 foreign-parent INSERT
        rejects("receipt document foreign actor", () -> db.update(receipt,
            "p007-receipt-a-foreign-actor", VENDOR_A_TENANT, VENDOR_A_BRANCH, POS_ORDER_A,
            VENDOR_B, "foreign actor", "1".repeat(64)));
        rejects("receipt document foreign branch", () -> db.update(receipt,
            "p007-receipt-a-foreign-branch", VENDOR_A_TENANT, VENDOR_B_BRANCH, POS_ORDER_A,
            VENDOR_A, "foreign branch", "2".repeat(64)));

        // FK-PROOF: receipt_document_audit_ibfk_1 foreign-parent UPDATE
        rejects("receipt document UPDATE foreign order", () -> db.update(
            "UPDATE receipt_document_audit SET order_id=? WHERE id=?",
            POS_ORDER_B, "p007-receipt-a"));
        // FK-PROOF: receipt_document_audit_ibfk_2 foreign-parent UPDATE
        rejects("receipt document UPDATE foreign actor", () -> db.update(
            "UPDATE receipt_document_audit SET actor=? WHERE id=?",
            VENDOR_B, "p007-receipt-a"));
        rejects("receipt document UPDATE foreign branch", () -> db.update(
            "UPDATE receipt_document_audit SET branch_id=? WHERE id=?",
            VENDOR_B_BRANCH, "p007-receipt-a"));
        // FK-PROOF: receipt_document_audit_ibfk_1 tenant-substitution UPDATE
        rejects("receipt document order tenant substitution", () -> db.update("""
            UPDATE receipt_document_audit SET tenant_id=?,branch_id=?,actor=?
            WHERE id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B, "p007-receipt-a"));
        // FK-PROOF: receipt_document_audit_ibfk_2 tenant-substitution UPDATE
        rejects("receipt document actor tenant substitution", () -> db.update("""
            UPDATE receipt_document_audit SET tenant_id=?,branch_id=?,order_id=?
            WHERE id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, POS_ORDER_B, "p007-receipt-a"));

        String accessAudit = """
            INSERT INTO vendor_access_audit_events(tenant_id,actor_username,subject_username,resource_type,
                resource_id,action,reason,correlation_id,occurred_at)
            VALUES(?,?,?,?,?,'LEAD_VIEW','P007 audit',?,CURRENT_TIMESTAMP)
            """;
        db.update(accessAudit, VENDOR_A_TENANT, VENDOR_A, VENDOR_A, "LEAD", "p007-lead-a", "p007-a");
        db.update(accessAudit, VENDOR_B_TENANT, VENDOR_B, VENDOR_B, "LEAD", "p007-lead-b", "p007-b");
        rejects("vendor access audit foreign actor", () -> db.update(accessAudit,
            VENDOR_A_TENANT, VENDOR_B, VENDOR_A, "LEAD", "p007-foreign-actor", "p007-a-foreign"));
        rejects("vendor access audit foreign subject", () -> db.update(accessAudit,
            VENDOR_A_TENANT, VENDOR_A, VENDOR_B, "LEAD", "p007-foreign-subject", "p007-a-subject"));

        Long accessAuditA = db.queryForObject(
            "SELECT id FROM vendor_access_audit_events WHERE tenant_id=? AND correlation_id=?",
            Long.class, VENDOR_A_TENANT, "p007-a");
        rejects("vendor access audit UPDATE foreign actor", () -> db.update(
            "UPDATE vendor_access_audit_events SET actor_username=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, accessAuditA));
        rejects("vendor access audit UPDATE foreign subject", () -> db.update(
            "UPDATE vendor_access_audit_events SET subject_username=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, accessAuditA));

        String profileAudit = """
            INSERT INTO tenant_profile_audit_events(tenant_id,actor_username,action,changed_fields,
                before_version,after_version,occurred_at)
            VALUES(?,?, 'PROFILE_UPDATED','name',0,1,CURRENT_TIMESTAMP(6))
            """;
        // FK-PROOF: fk_tenant_profile_audit_actor same-tenant positive INSERT
        db.update(profileAudit, VENDOR_A_TENANT, VENDOR_A);
        db.update(profileAudit, VENDOR_B_TENANT, VENDOR_B);
        // FK-PROOF: fk_tenant_profile_audit_actor foreign-parent INSERT
        rejects("tenant profile audit foreign employee", () -> db.update(profileAudit,
            VENDOR_A_TENANT, VENDOR_B));
        rejects("tenant profile audit invalid version", () -> db.update("""
            INSERT INTO tenant_profile_audit_events(tenant_id,actor_username,action,changed_fields,
                before_version,after_version,occurred_at)
            VALUES(?,?,'PROFILE_UPDATED','name',2,1,CURRENT_TIMESTAMP(6))
            """, VENDOR_A_TENANT, VENDOR_A));

        Long profileAuditA = db.queryForObject(
            "SELECT id FROM tenant_profile_audit_events WHERE tenant_id=? AND actor_username=? ORDER BY id DESC LIMIT 1",
            Long.class, VENDOR_A_TENANT, VENDOR_A);
        rejects("tenant profile audit immutable UPDATE", () -> db.update(
            "UPDATE tenant_profile_audit_events SET actor_username=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, profileAuditA));
        // FK-PROOF: fk_tenant_profile_audit_actor immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "tenant_profile_audit_events",
            "tenant_id=? AND id=?", VENDOR_A_TENANT, profileAuditA);

        String branchEvent = """
            INSERT INTO branch_settings_events(id,tenant_id,branch_id,actor,reason,before_state,after_state,created_at)
            VALUES(?,?,?,?,'P007 branch change','{}','{}',CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: branch_settings_events_ibfk_1 same-tenant positive INSERT
        db.update(branchEvent, "p007-branch-a", VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A);
        db.update(branchEvent, "p007-branch-b", VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B);
        // FK-PROOF: branch_settings_events_ibfk_1 foreign-parent INSERT
        rejects("branch settings event foreign branch", () -> db.update(branchEvent,
            "p007-branch-a-foreign", VENDOR_A_TENANT, VENDOR_B_BRANCH, VENDOR_A));

        // FK-PROOF: branch_settings_events_ibfk_1 foreign-parent UPDATE
        rejects("branch settings event UPDATE foreign branch", () -> db.update(
            "UPDATE branch_settings_events SET branch_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_BRANCH, VENDOR_A_TENANT, "p007-branch-a"));
        // FK-PROOF: branch_settings_events_ibfk_1 tenant-substitution UPDATE
        rejects("branch settings event UPDATE tenant substitution", () -> db.update(
            "UPDATE branch_settings_events SET tenant_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, "p007-branch-a"));

        String promotionAudit = """
            INSERT INTO catalog_promotion_audit(id,tenant_id,product_id,previous_percent,new_percent,
                actor,reason,created_at)
            VALUES(?,?,?,0.00,10.00,?,'P007 promotion',CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: catalog_promotion_audit_ibfk_1 same-tenant positive INSERT
        db.update(promotionAudit, "p007-promotion-a", VENDOR_A_TENANT, VENDOR_A_PRODUCT_ID, VENDOR_A);
        db.update(promotionAudit, "p007-promotion-b", VENDOR_B_TENANT, VENDOR_B_PRODUCT_ID, VENDOR_B);
        // FK-PROOF: catalog_promotion_audit_ibfk_1 foreign-parent INSERT
        rejects("promotion audit foreign product", () -> db.update(promotionAudit,
            "p007-promotion-a-foreign", VENDOR_A_TENANT, VENDOR_B_PRODUCT_ID, VENDOR_A));
        rejects("promotion audit orphan product", () -> db.update(promotionAudit,
            "p007-promotion-a-orphan", VENDOR_A_TENANT, 9_879_909L, VENDOR_A));

        // FK-PROOF: catalog_promotion_audit_ibfk_1 foreign-parent UPDATE
        rejects("promotion audit UPDATE foreign product", () -> db.update(
            "UPDATE catalog_promotion_audit SET product_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, "p007-promotion-a"));
        // FK-PROOF: catalog_promotion_audit_ibfk_1 tenant-substitution UPDATE
        rejects("promotion audit UPDATE tenant substitution", () -> db.update(
            "UPDATE catalog_promotion_audit SET tenant_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, "p007-promotion-a"));

        String slaPolicy = """
            INSERT INTO service_sla_policies(tenant_id,case_type,priority,response_target_minutes,
                resolution_target_minutes,updated_by,updated_reason,created_at,updated_at)
            VALUES(?,'SERVICE_REQUEST','NORMAL',60,240,?,'P007 policy',CURRENT_TIMESTAMP(6),CURRENT_TIMESTAMP(6))
            """;
        // FK-PROOF: fk_service_sla_policy_actor same-tenant positive INSERT
        db.update(slaPolicy, VENDOR_A_TENANT, VENDOR_A);
        db.update(slaPolicy, VENDOR_B_TENANT, VENDOR_B);
        // FK-PROOF: fk_service_sla_policy_actor foreign-parent INSERT
        rejects("SLA policy INSERT foreign updater", () -> db.update(slaPolicy,
            VENDOR_A_TENANT, VENDOR_B));
        // FK-PROOF: fk_service_sla_policy_actor foreign-parent UPDATE
        rejects("SLA policy UPDATE foreign updater", () -> db.update(
            "UPDATE service_sla_policies SET updated_by=? WHERE tenant_id=? AND case_type='SERVICE_REQUEST' AND priority='NORMAL'",
            VENDOR_B, VENDOR_A_TENANT));
        // FK-PROOF: fk_service_sla_policy_actor tenant-substitution UPDATE
        rejects("SLA policy UPDATE tenant substitution", () -> db.update(
            "UPDATE service_sla_policies SET tenant_id=? WHERE tenant_id=? AND case_type='SERVICE_REQUEST' AND priority='NORMAL'",
            VENDOR_B_TENANT, VENDOR_A_TENANT));
        String slaPolicyAudit = """
            INSERT INTO service_sla_policy_audit(tenant_id,case_type,priority,change_type,
                previous_response_target_minutes,previous_resolution_target_minutes,response_target_minutes,
                resolution_target_minutes,actor_username,reason,occurred_at)
            VALUES(?,'SERVICE_REQUEST','NORMAL','UPDATED',60,240,60,240,?,'P007 audit',CURRENT_TIMESTAMP(6))
            """;
        // FK-PROOF: fk_service_sla_policy_audit_policy same-tenant positive INSERT
        // FK-PROOF: fk_service_sla_policy_audit_actor same-tenant positive INSERT
        db.update(slaPolicyAudit, VENDOR_A_TENANT, VENDOR_A);
        db.update(slaPolicyAudit, VENDOR_B_TENANT, VENDOR_B);
        // FK-PROOF: fk_service_sla_policy_audit_policy foreign-parent INSERT
        rejects("SLA policy audit foreign policy", () -> db.update("""
            INSERT INTO service_sla_policy_audit(tenant_id,case_type,priority,change_type,
                previous_response_target_minutes,previous_resolution_target_minutes,response_target_minutes,
                resolution_target_minutes,actor_username,reason,occurred_at)
            VALUES(?,'SERVICE_REQUEST','HIGH','UPDATED',60,240,60,240,?,'P007 foreign policy',CURRENT_TIMESTAMP(6))
            """, VENDOR_A_TENANT, VENDOR_A));
        Long slaPolicyAuditA = db.queryForObject(
            "SELECT id FROM service_sla_policy_audit WHERE tenant_id=? AND actor_username=? ORDER BY id DESC LIMIT 1",
            Long.class, VENDOR_A_TENANT, VENDOR_A);
        // This audit row is append-only: its composite policy parent and actor
        // cannot be rewritten after creation, even to another same-tenant value.
        rejects("SLA policy audit immutable policy-key UPDATE", () -> db.update(
            "UPDATE service_sla_policy_audit SET priority='HIGH' WHERE tenant_id=? AND id=?",
            VENDOR_A_TENANT, slaPolicyAuditA));
        rejects("SLA policy audit immutable UPDATE", () -> db.update(
            "UPDATE service_sla_policy_audit SET actor_username=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, slaPolicyAuditA));
        // FK-PROOF: fk_service_sla_policy_audit_policy immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_service_sla_policy_audit_actor immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "service_sla_policy_audit",
            "tenant_id=? AND id=?", VENDOR_A_TENANT, slaPolicyAuditA);
        // FK-PROOF: fk_service_sla_policy_audit_actor foreign-parent INSERT
        rejects("SLA policy audit foreign actor", () -> db.update(slaPolicyAudit, VENDOR_A_TENANT, VENDOR_B));
        assertThat(db.queryForObject("SELECT COUNT(*) FROM report_export_audit WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM receipt_document_audit WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM vendor_access_audit_events WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
    }

    private long createQuotation(long tenant, long enquiry, long customer, String actor) {
        db.update("""
            INSERT INTO quotations(tenant_id,enquiry_id,customer_id,latest_revision_number,status,
                created_by,updated_by,created_at,updated_at)
            VALUES(?,?,?,1,'OPEN',?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """, tenant, enquiry, customer, actor, actor);
        return db.queryForObject("""
            SELECT id FROM quotations
            WHERE tenant_id=? AND enquiry_id=? AND customer_id=?
            ORDER BY id DESC LIMIT 1
            """, Long.class, tenant, enquiry, customer);
    }

    private long createRevision(long tenant, long quotation, String actor) {
        db.update("""
            INSERT INTO quotation_revisions(tenant_id,quotation_id,revision_number,status,currency,valid_until,
                subtotal,tax_total,total,terms,created_by,created_at)
            VALUES(?, ?,1,'DRAFT','INR',?,100.00,0.00,100.00,'P007 terms',?,CURRENT_TIMESTAMP)
            """, tenant, quotation, futureTimestamp(), actor);
        return db.queryForObject("SELECT id FROM quotation_revisions WHERE tenant_id=? AND quotation_id=?",
            Long.class, tenant, quotation);
    }

    private void createQuotationLine(long tenant, long quotation, long revision, long product) {
        db.update("""
            INSERT INTO quotation_lines(tenant_id,quotation_revision_id,quotation_id,revision_number,line_number,
                product_id,product_name_snapshot,quantity,list_price,unit_price,discount_percent,tax_rate,tax_amount,line_total)
            VALUES(?,?,?,?,1,?,'P007 product',1,100.00,100.00,0.00,0.00,0.00,100.00)
            """, tenant, revision, quotation, 1, product);
    }

    private void seedPosOrder(String id, long tenant, long branch, String cashier, String session,
            String key, String hash, long receiptNumber) {
        db.update("""
            INSERT INTO orders(id,tenant_id,branch_id,cashier,session_id,sales_channel,idempotency_key,
                request_hash,total,cash_received,change_given,receipt_number,tax_invoice,status,stock_branch_id,payment_method)
            VALUES(?,?,?,?,?,'IN_STORE',?,?,100.00,100.00,0.00,?,FALSE,'PAID',?,'CASH')
            """, id, tenant, branch, cashier, session, key, hash, receiptNumber, branch);
    }

    private static Timestamp futureTimestamp() {
        return Timestamp.from(Instant.now().plusSeconds(86_400));
    }

    private static void rejects(String assertion, org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        assertThatThrownBy(operation)
            .as(assertion + " must be rejected by the tenant-owned schema")
            .isInstanceOf(org.springframework.dao.DataAccessException.class)
            .satisfies(error -> {
                Throwable cause = error.getCause();
                while (cause != null && !(cause instanceof java.sql.SQLException)) {
                    cause = cause.getCause();
                }
                assertThat(cause)
                    .as("database constraint violation cause for " + assertion)
                    .isInstanceOf(java.sql.SQLException.class);
                var sql = (java.sql.SQLException) cause;
                String state = sql.getSQLState();
                boolean integrityState = state != null && state.startsWith("23");
                boolean mysqlCheckConstraint = "HY000".equals(state) && sql.getErrorCode() == 3819;
                boolean mysqlTriggerSignal = "45000".equals(state) && sql.getErrorCode() == 1644;
                boolean h2ExpectedEnquiryAssigneeFk = sql.getErrorCode() == 90012
                    && sql.getMessage() != null
                    && sql.getMessage().toLowerCase(java.util.Locale.ROOT)
                        .contains("fk_marketplace_enquiry_assignee");
                assertThat(integrityState || mysqlCheckConstraint || mysqlTriggerSignal
                        || h2ExpectedEnquiryAssigneeFk)
                    .as("expected SQL integrity/check-constraint state, got SQLState=%s errorCode=%s message=%s",
                        state, sql.getErrorCode(), sql.getMessage())
                    .isTrue();
            });
    }
}
