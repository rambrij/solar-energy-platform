package com.saumya.pos;

import com.saumya.pos.isolation.TenantIsolationFixture;
import com.saumya.pos.isolation.ImmutableTenantAuditAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;

import static com.saumya.pos.isolation.TenantIsolationFixture.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Supplemental schema-derived tenant DML probes for catalog/package snapshots,
 * POS projections, return dispositions, warehouse/SLA audit rows and integration
 * event envelopes. Uses the real Flyway schema under both H2 and MySQL 8.4.
 */
@SpringBootTest(properties = {
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:p008-tenant-dml;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}",
    "spring.datasource.password=${TEST_DB_PASSWORD:}",
    "checkout.cleanup-enabled=false"
})
@ActiveProfiles("test")
@Transactional
class P008SupplementalTenantDmlIsolationTest {
    @Autowired JdbcTemplate db;
    @Autowired PasswordEncoder passwords;

    private static final String ONLINE_A = "p008-online-order-a";
    private static final String ONLINE_B = "p008-online-order-b";
    private static final String POS_A = "p008-pos-order-a";
    private static final String POS_B = "p008-pos-order-b";
    private static final String SESSION_A = "p008-session-a";
    private static final String SESSION_B = "p008-session-b";
    private static final String CART_A = "p008-cart-a";
    private static final String CART_B = "p008-cart-b";
    private static final long REGISTER_A = 9_872_101L;
    private static final long REGISTER_B = 9_872_102L;
    private static final long CATEGORY_A = 9_872_201L;
    private static final long CATEGORY_B = 9_872_202L;
    private static final long PACKAGE_A = 9_872_301L;
    private static final long PACKAGE_B = 9_872_302L;

    @BeforeEach
    void seedTwoVendorCommerceAndPosGraphs() {
        new TenantIsolationFixture(db, passwords).seed();
        seedOnlineOrder(ONLINE_A, VENDOR_A_TENANT, CUSTOMER_A_ID, VENDOR_A_BRANCH, "p008-online-a-key");
        seedOnlineOrder(ONLINE_B, VENDOR_B_TENANT, CUSTOMER_B_ID, VENDOR_B_BRANCH, "p008-online-b-key");
        seedOrderItem(ONLINE_A, VENDOR_A_TENANT, VENDOR_A_PRODUCT_ID);
        seedOrderItem(ONLINE_B, VENDOR_B_TENANT, VENDOR_B_PRODUCT_ID);
        db.update("INSERT INTO carts(id,tenant_id,customer_id,state) VALUES(?,?,?,'ACTIVE'),(?,?,?,'ACTIVE')",
            CART_A, VENDOR_A_TENANT, CUSTOMER_A_ID, CART_B, VENDOR_B_TENANT, CUSTOMER_B_ID);

        seedPosContext(VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, REGISTER_A, SESSION_A);
        seedPosContext(VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B, REGISTER_B, SESSION_B);
        seedEmployee("p008-supervisor-a@example.test", 9_872_401L, VENDOR_A_TENANT, VENDOR_A_BRANCH);
        seedEmployee("p008-supervisor-b@example.test", 9_872_402L, VENDOR_B_TENANT, VENDOR_B_BRANCH);
        seedPosOrder(POS_A, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, SESSION_A,
            "p008-pos-a-key", "a".repeat(64), 8701L);
        seedPosOrder(POS_B, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B, SESSION_B,
            "p008-pos-b-key", "b".repeat(64), 8702L);
        seedOrderItem(POS_A, VENDOR_A_TENANT, VENDOR_A_PRODUCT_ID);
        seedOrderItem(POS_B, VENDOR_B_TENANT, VENDOR_B_PRODUCT_ID);
    }

    @Test
    void catalogPackageCartAndOrderSnapshotsRejectForeignTenantParents() {
        String category = """
            INSERT INTO catalog_categories(id,tenant_id,name,slug,active,version)
            VALUES(?,?,?,?,TRUE,1)
            """;
        db.update(category, CATEGORY_A, VENDOR_A_TENANT, "Vendor A Category", "p008-a-category");
        db.update(category, CATEGORY_B, VENDOR_B_TENANT, "Vendor B Category", "p008-b-category");
        rejects("catalog category invalid tenant", () -> db.update(category,
            9_879_921L, 9_879_999L, "Invalid tenant category", "p008-invalid-category"));

        String productCategory = """
            INSERT INTO product_categories(tenant_id,product_id,category_id) VALUES(?,?,?)
            """;
        // FK-PROOF: product_categories_ibfk_1 same-tenant positive INSERT
        // FK-PROOF: product_categories_ibfk_2 same-tenant positive INSERT
        db.update(productCategory, VENDOR_A_TENANT, VENDOR_A_PRODUCT_ID, CATEGORY_A);
        db.update(productCategory, VENDOR_B_TENANT, VENDOR_B_PRODUCT_ID, CATEGORY_B);
        // FK-PROOF: product_categories_ibfk_1 foreign-parent INSERT
        rejects("product category foreign product", () -> db.update(productCategory,
            VENDOR_A_TENANT, VENDOR_B_PRODUCT_ID, CATEGORY_A));
        // FK-PROOF: product_categories_ibfk_2 foreign-parent INSERT
        rejects("product category foreign category", () -> db.update(productCategory,
            VENDOR_A_TENANT, VENDOR_A_PRODUCT_ID, CATEGORY_B));
        rejects("product category orphan category", () -> db.update(productCategory,
            VENDOR_A_TENANT, VENDOR_A_PRODUCT_ID, 9_879_920L));
        // FK-PROOF: product_categories_ibfk_1 foreign-parent UPDATE
        rejects("product category UPDATE foreign product", () -> db.update(
            "UPDATE product_categories SET product_id=? WHERE tenant_id=? AND product_id=? AND category_id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, VENDOR_A_PRODUCT_ID, CATEGORY_A));
        // FK-PROOF: product_categories_ibfk_2 foreign-parent UPDATE
        rejects("product category UPDATE foreign category", () -> db.update(
            "UPDATE product_categories SET category_id=? WHERE tenant_id=? AND product_id=? AND category_id=?",
            CATEGORY_B, VENDOR_A_TENANT, VENDOR_A_PRODUCT_ID, CATEGORY_A));
        // FK-PROOF: product_categories_ibfk_1 tenant-substitution UPDATE
        rejects("product category product tenant substitution", () -> db.update("""
            UPDATE product_categories SET tenant_id=?,category_id=?
            WHERE tenant_id=? AND product_id=? AND category_id=?
            """, VENDOR_B_TENANT, CATEGORY_B, VENDOR_A_TENANT, VENDOR_A_PRODUCT_ID, CATEGORY_A));
        // FK-PROOF: product_categories_ibfk_2 tenant-substitution UPDATE
        rejects("product category category tenant substitution", () -> db.update("""
            UPDATE product_categories SET tenant_id=?,product_id=?
            WHERE tenant_id=? AND product_id=? AND category_id=?
            """, VENDOR_B_TENANT, VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, VENDOR_A_PRODUCT_ID, CATEGORY_A));

        String promotion = """
            INSERT INTO catalog_promotions(tenant_id,product_id,percent,updated_by,reason,updated_at)
            VALUES(?,?,? ,?,'P008 promotion ownership probe',CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: catalog_promotions_ibfk_1 same-tenant positive INSERT
        db.update(promotion, VENDOR_A_TENANT, VENDOR_A_PRODUCT_ID, new java.math.BigDecimal("10.00"), VENDOR_A);
        db.update(promotion, VENDOR_B_TENANT, VENDOR_B_PRODUCT_ID, new java.math.BigDecimal("15.00"), VENDOR_B);
        // FK-PROOF: catalog_promotions_ibfk_1 foreign-parent INSERT
        rejects("catalog promotion foreign product", () -> db.update(promotion,
            VENDOR_A_TENANT, VENDOR_B_PRODUCT_ID, new java.math.BigDecimal("10.00"), VENDOR_A));
        rejects("catalog promotion orphan product", () -> db.update(promotion,
            VENDOR_A_TENANT, 9_879_912L, new java.math.BigDecimal("10.00"), VENDOR_A));
        // FK-PROOF: catalog_promotions_ibfk_1 foreign-parent UPDATE
        rejects("catalog promotion UPDATE foreign product", () -> db.update(
            "UPDATE catalog_promotions SET product_id=? WHERE tenant_id=? AND product_id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, VENDOR_A_PRODUCT_ID));
        // FK-PROOF: catalog_promotions_ibfk_1 tenant-substitution UPDATE
        rejects("catalog promotion UPDATE tenant substitution", () -> db.update(
            "UPDATE catalog_promotions SET tenant_id=? WHERE tenant_id=? AND product_id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, VENDOR_A_PRODUCT_ID));

        String stock = "INSERT INTO catalog_stock(tenant_id,branch_id,product_id,available) VALUES(?,?,?,?)";
        db.update(stock, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID, 5);
        db.update(stock, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B_PRODUCT_ID, 7);
        rejects("catalog stock foreign product", () -> db.update(stock,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_B_PRODUCT_ID, 5));
        rejects("catalog stock foreign branch", () -> db.update(stock,
            VENDOR_A_TENANT, VENDOR_B_BRANCH, VENDOR_A_PRODUCT_ID, 5));
        rejects("catalog stock orphan product", () -> db.update(stock,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, 9_879_919L, 5));
        rejects("catalog stock UPDATE foreign product", () -> db.update(
            "UPDATE catalog_stock SET product_id=? WHERE tenant_id=? AND branch_id=? AND product_id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID));
        rejects("catalog stock UPDATE foreign branch", () -> db.update(
            "UPDATE catalog_stock SET branch_id=? WHERE tenant_id=? AND branch_id=? AND product_id=?",
            VENDOR_B_BRANCH, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID));
        rejects("catalog stock UPDATE tenant substitution", () -> db.update(
            "UPDATE catalog_stock SET tenant_id=? WHERE tenant_id=? AND branch_id=? AND product_id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID));

        String discount = "INSERT INTO catalog_discount_policy(tenant_id,maximum_percent) VALUES(?,?)";
        db.update(discount, VENDOR_A_TENANT, new java.math.BigDecimal("25.00"));
        db.update(discount, VENDOR_B_TENANT, new java.math.BigDecimal("35.00"));
        rejects("catalog discount policy invalid tenant", () -> db.update(discount, 9_879_918L, 20));

        String pkg = """
            INSERT INTO solar_packages(id,tenant_id,sku,name,description,system_capacity_kw,
                package_price,tax_rate,published,version)
            VALUES(?,?,?,?,?,5.000,100000.00,5.00,TRUE,1)
            """;
        db.update(pkg, PACKAGE_A, VENDOR_A_TENANT, "P008-A-PACK", "Vendor A Solar Package",
            "P008 vendor A package");
        db.update(pkg, PACKAGE_B, VENDOR_B_TENANT, "P008-B-PACK", "Vendor B Solar Package",
            "P008 vendor B package");
        rejects("solar package invalid tenant", () -> db.update(pkg,
            9_872_399L, 9_879_917L, "P008-X-PACK", "Invalid Package", "Invalid tenant"));

        String packageItem = """
            INSERT INTO solar_package_items(tenant_id,package_id,product_id,quantity,
                product_sku_snapshot,product_name_snapshot,unit_price_snapshot,tax_rate_snapshot)
            VALUES(?,?,?,1,?,?,100.00,0.00)
            """;
        // FK-PROOF: fk_solar_package_item_package same-tenant positive INSERT
        // FK-PROOF: fk_solar_package_item_product same-tenant positive INSERT
        db.update(packageItem, VENDOR_A_TENANT, PACKAGE_A, VENDOR_A_PRODUCT_ID,
            "P008-A-ITEM", "Vendor A component");
        db.update(packageItem, VENDOR_B_TENANT, PACKAGE_B, VENDOR_B_PRODUCT_ID,
            "P008-B-ITEM", "Vendor B component");
        // FK-PROOF: fk_solar_package_item_package foreign-parent INSERT
        rejects("package item foreign package", () -> db.update(packageItem,
            VENDOR_A_TENANT, PACKAGE_B, VENDOR_A_PRODUCT_ID, "P008-A-FOREIGN", "Foreign package"));
        // FK-PROOF: fk_solar_package_item_product foreign-parent INSERT
        rejects("package item foreign product", () -> db.update(packageItem,
            VENDOR_A_TENANT, PACKAGE_A, VENDOR_B_PRODUCT_ID, "P008-A-FOREIGN", "Foreign product"));
        // FK-PROOF: fk_solar_package_item_package foreign-parent UPDATE
        rejects("package item UPDATE foreign package", () -> db.update(
            "UPDATE solar_package_items SET package_id=? WHERE tenant_id=? AND package_id=? AND product_id=?",
            PACKAGE_B, VENDOR_A_TENANT, PACKAGE_A, VENDOR_A_PRODUCT_ID));
        // FK-PROOF: fk_solar_package_item_product foreign-parent UPDATE
        rejects("package item UPDATE foreign product", () -> db.update(
            "UPDATE solar_package_items SET product_id=? WHERE tenant_id=? AND package_id=? AND product_id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, PACKAGE_A, VENDOR_A_PRODUCT_ID));
        // FK-PROOF: fk_solar_package_item_package tenant-substitution UPDATE
        rejects("package item package tenant substitution", () -> db.update("""
            UPDATE solar_package_items SET tenant_id=?,product_id=?
            WHERE tenant_id=? AND package_id=? AND product_id=?
            """, VENDOR_B_TENANT, VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, PACKAGE_A, VENDOR_A_PRODUCT_ID));
        // FK-PROOF: fk_solar_package_item_product tenant-substitution UPDATE
        rejects("package item product tenant substitution", () -> db.update("""
            UPDATE solar_package_items SET tenant_id=?,package_id=?
            WHERE tenant_id=? AND package_id=? AND product_id=?
            """, VENDOR_B_TENANT, PACKAGE_B, VENDOR_A_TENANT, PACKAGE_A, VENDOR_A_PRODUCT_ID));

        String cartPackage = """
            INSERT INTO cart_package_items(tenant_id,cart_id,package_id,quantity,package_version_snapshot,
                package_sku_snapshot,package_name_snapshot,package_price_snapshot,tax_rate_snapshot)
            VALUES(?,?,?,1,1,?,?,100000.00,5.00)
            """;
        // FK-PROOF: fk_cart_package_cart same-tenant positive INSERT
        // FK-PROOF: fk_cart_package_package same-tenant positive INSERT
        db.update(cartPackage, VENDOR_A_TENANT, CART_A, PACKAGE_A, "P008-A-PACK", "Vendor A Solar Package");
        db.update(cartPackage, VENDOR_B_TENANT, CART_B, PACKAGE_B, "P008-B-PACK", "Vendor B Solar Package");
        // FK-PROOF: fk_cart_package_cart foreign-parent INSERT
        rejects("cart package foreign cart", () -> db.update(cartPackage,
            VENDOR_A_TENANT, CART_B, PACKAGE_A, "P008-A-PACK-FOREIGN", "Foreign cart"));
        // FK-PROOF: fk_cart_package_package foreign-parent INSERT
        rejects("cart package foreign package", () -> db.update(cartPackage,
            VENDOR_A_TENANT, CART_A, PACKAGE_B, "P008-A-PACK-FOREIGN", "Foreign package"));
        // FK-PROOF: fk_cart_package_cart foreign-parent UPDATE
        rejects("cart package UPDATE foreign cart", () -> db.update(
            "UPDATE cart_package_items SET cart_id=? WHERE tenant_id=? AND cart_id=? AND package_id=?",
            CART_B, VENDOR_A_TENANT, CART_A, PACKAGE_A));
        // FK-PROOF: fk_cart_package_package foreign-parent UPDATE
        rejects("cart package UPDATE foreign package", () -> db.update(
            "UPDATE cart_package_items SET package_id=? WHERE tenant_id=? AND cart_id=? AND package_id=?",
            PACKAGE_B, VENDOR_A_TENANT, CART_A, PACKAGE_A));
        // FK-PROOF: fk_cart_package_cart tenant-substitution UPDATE
        rejects("cart package cart tenant substitution", () -> db.update("""
            UPDATE cart_package_items SET tenant_id=?,package_id=?
            WHERE tenant_id=? AND cart_id=? AND package_id=?
            """, VENDOR_B_TENANT, PACKAGE_B, VENDOR_A_TENANT, CART_A, PACKAGE_A));
        // FK-PROOF: fk_cart_package_package tenant-substitution UPDATE
        rejects("cart package package tenant substitution", () -> db.update("""
            UPDATE cart_package_items SET tenant_id=?,cart_id=?
            WHERE tenant_id=? AND cart_id=? AND package_id=?
            """, VENDOR_B_TENANT, CART_B, VENDOR_A_TENANT, CART_A, PACKAGE_A));

        String packageLine = """
            INSERT INTO order_package_lines(tenant_id,order_id,package_id,package_version,sku,name,brand,
                system_type,battery_included,warranty_summary,technical_specifications,description,
                system_capacity_kw,quantity,unit_price,tax_rate,tax,total)
            VALUES(?,?,?,?,? ,?,'P008 Brand','ON_GRID',FALSE,'P008 warranty','P008 specifications',
                'P008 snapshot',5.000,1,100000.00,5.00,5000.00,105000.00)
            """;
        // FK-PROOF: fk_order_package_order same-tenant positive INSERT
        // FK-PROOF: fk_order_package_catalogue same-tenant positive INSERT
        db.update(packageLine, VENDOR_A_TENANT, ONLINE_A, PACKAGE_A, 1, "P008-A-PACK",
            "Vendor A Solar Package");
        db.update(packageLine, VENDOR_B_TENANT, ONLINE_B, PACKAGE_B, 1, "P008-B-PACK",
            "Vendor B Solar Package");
        // FK-PROOF: fk_order_package_order foreign-parent INSERT
        rejects("order package line foreign order", () -> db.update(packageLine,
            VENDOR_A_TENANT, ONLINE_B, PACKAGE_A, 1, "P008-A-PACK-X", "Foreign order"));
        // FK-PROOF: fk_order_package_catalogue foreign-parent INSERT
        rejects("order package line foreign package", () -> db.update(packageLine,
            VENDOR_A_TENANT, ONLINE_A, PACKAGE_B, 1, "P008-A-PACK-X", "Foreign package"));
        // FK-PROOF: fk_order_package_order foreign-parent UPDATE
        rejects("order package line UPDATE foreign order", () -> db.update(
            "UPDATE order_package_lines SET order_id=? WHERE tenant_id=? AND order_id=? AND package_id=?",
            ONLINE_B, VENDOR_A_TENANT, ONLINE_A, PACKAGE_A));
        // FK-PROOF: fk_order_package_catalogue foreign-parent UPDATE
        rejects("order package line UPDATE foreign package", () -> db.update(
            "UPDATE order_package_lines SET package_id=? WHERE tenant_id=? AND order_id=? AND package_id=?",
            PACKAGE_B, VENDOR_A_TENANT, ONLINE_A, PACKAGE_A));
        // FK-PROOF: fk_order_package_order tenant-substitution UPDATE
        rejects("order package order tenant substitution", () -> db.update("""
            UPDATE order_package_lines SET tenant_id=?,package_id=?
            WHERE tenant_id=? AND order_id=? AND package_id=?
            """, VENDOR_B_TENANT, PACKAGE_B, VENDOR_A_TENANT, ONLINE_A, PACKAGE_A));
        // FK-PROOF: fk_order_package_catalogue tenant-substitution UPDATE
        rejects("order package catalogue tenant substitution", () -> db.update("""
            UPDATE order_package_lines SET tenant_id=?,order_id=?
            WHERE tenant_id=? AND order_id=? AND package_id=?
            """, VENDOR_B_TENANT, ONLINE_B, VENDOR_A_TENANT, ONLINE_A, PACKAGE_A));

        String component = """
            INSERT INTO order_package_components(tenant_id,order_id,package_id,product_id,component_role,
                product_sku_snapshot,product_name_snapshot,quantity_per_package,unit_price_snapshot,tax_rate_snapshot)
            VALUES(?,?,?,?,? ,?,?,1,100.00,0.00)
            """;
        // FK-PROOF: fk_order_package_component_line same-tenant positive INSERT
        // FK-PROOF: fk_order_package_component_product same-tenant positive INSERT
        db.update(component, VENDOR_A_TENANT, ONLINE_A, PACKAGE_A, VENDOR_A_PRODUCT_ID,
            "PANEL", "P008-A-ITEM", "Vendor A component");
        db.update(component, VENDOR_B_TENANT, ONLINE_B, PACKAGE_B, VENDOR_B_PRODUCT_ID,
            "PANEL", "P008-B-ITEM", "Vendor B component");
        // FK-PROOF: fk_order_package_component_line foreign-parent INSERT
        rejects("order package component foreign package line", () -> db.update(component,
            VENDOR_A_TENANT, ONLINE_B, PACKAGE_A, VENDOR_A_PRODUCT_ID,
            "PANEL", "P008-A-FOREIGN", "Foreign order line"));
        // FK-PROOF: fk_order_package_component_product foreign-parent INSERT
        rejects("order package component foreign product", () -> db.update(component,
            VENDOR_A_TENANT, ONLINE_A, PACKAGE_A, VENDOR_B_PRODUCT_ID,
            "PANEL", "P008-A-FOREIGN", "Foreign product"));
        // FK-PROOF: fk_order_package_component_line foreign-parent UPDATE
        rejects("order package component UPDATE foreign order/package parent", () -> db.update(
            "UPDATE order_package_components SET order_id=? WHERE tenant_id=? AND order_id=? AND package_id=? AND product_id=?",
            ONLINE_B, VENDOR_A_TENANT, ONLINE_A, PACKAGE_A, VENDOR_A_PRODUCT_ID));
        // FK-PROOF: fk_order_package_component_product foreign-parent UPDATE
        rejects("order package component UPDATE foreign product", () -> db.update(
            "UPDATE order_package_components SET product_id=? WHERE tenant_id=? AND order_id=? AND package_id=? AND product_id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, ONLINE_A, PACKAGE_A, VENDOR_A_PRODUCT_ID));
        // FK-PROOF: fk_order_package_component_line tenant-substitution UPDATE
        rejects("order package component line tenant substitution", () -> db.update("""
            UPDATE order_package_components SET tenant_id=?,product_id=?
            WHERE tenant_id=? AND order_id=? AND package_id=? AND product_id=?
            """, VENDOR_B_TENANT, VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, ONLINE_A, PACKAGE_A, VENDOR_A_PRODUCT_ID));
        // FK-PROOF: fk_order_package_component_product tenant-substitution UPDATE
        rejects("order package component product tenant substitution", () -> db.update("""
            UPDATE order_package_components SET tenant_id=?,order_id=?,package_id=?
            WHERE tenant_id=? AND order_id=? AND package_id=? AND product_id=?
            """, VENDOR_B_TENANT, ONLINE_B, PACKAGE_B, VENDOR_A_TENANT, ONLINE_A, PACKAGE_A, VENDOR_A_PRODUCT_ID));

        assertThat(db.queryForObject("SELECT COUNT(*) FROM order_package_lines WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM cart_package_items WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
    }

    @Test
    void posCashShiftInventoryLedgerBuyerSnapshotChallengesAndReturnDispositionAreTenantScoped() {
        String cashMovement = """
            INSERT INTO pos_cash_movements(id,tenant_id,branch_id,cashier,session_id,movement_type,
                amount,reason,idempotency_key)
            VALUES(?,?,?,?,?,'CASH_IN',10.00,'P008 verified cash movement',?)
            """;
        // FK-PROOF: fk_cash_movement_session same-tenant positive INSERT
        db.update(cashMovement, "p008-cash-a", VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, SESSION_A, "p008-cash-a-key");
        db.update(cashMovement, "p008-cash-b", VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B, SESSION_B, "p008-cash-b-key");
        // FK-PROOF: fk_cash_movement_session foreign-parent INSERT
        rejects("POS cash movement foreign session", () -> db.update(cashMovement,
            "p008-cash-a-foreign", VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, SESSION_B, "p008-cash-a-foreign-key"));
        rejects("POS cash movement foreign cashier", () -> db.update(cashMovement,
            "p008-cash-a-foreign-cashier", VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_B, SESSION_A, "p008-cash-a-foreign-cashier-key"));
        rejects("POS cash movement duplicate idempotency", () -> db.update(cashMovement,
            "p008-cash-a-duplicate", VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, SESSION_A, "p008-cash-a-key"));
        // FK-PROOF: fk_cash_movement_session foreign-parent UPDATE
        rejects("POS cash movement UPDATE foreign session", () -> db.update(
            "UPDATE pos_cash_movements SET session_id=? WHERE id=?", SESSION_B, "p008-cash-a"));
        rejects("POS cash movement UPDATE foreign cashier", () -> db.update(
            "UPDATE pos_cash_movements SET cashier=? WHERE id=?", VENDOR_B, "p008-cash-a"));
        // FK-PROOF: fk_cash_movement_session tenant-substitution UPDATE
        rejects("POS cash movement UPDATE tenant substitution", () -> db.update(
            "UPDATE pos_cash_movements SET tenant_id=? WHERE id=?", VENDOR_B_TENANT, "p008-cash-a"));

        String shiftReview = """
            INSERT INTO pos_shift_reviews(id,tenant_id,branch_id,cashier,session_id,close_request_id,
                reviewer,decision,reason,variance_reason,expected_cash,counted_cash,cash_variance)
            VALUES(?,?,?,?,?,? ,?,'APPROVE','P008 review reason','P008 variance reason',100.00,100.00,0.00)
            """;
        // FK-PROOF: pos_shift_reviews_ibfk_1 same-tenant positive INSERT
        // FK-PROOF: pos_shift_reviews_ibfk_2 same-tenant positive INSERT
        db.update(shiftReview, "p008-review-a", VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, SESSION_A,
            "p008-close-a", "p008-supervisor-a@example.test");
        db.update(shiftReview, "p008-review-b", VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B, SESSION_B,
            "p008-close-b", "p008-supervisor-b@example.test");
        // FK-PROOF: pos_shift_reviews_ibfk_1 foreign-parent INSERT
        rejects("POS shift review foreign session", () -> db.update(shiftReview,
            "p008-review-a-foreign", VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, SESSION_B,
            "p008-close-a-foreign", "p008-supervisor-a@example.test"));
        // FK-PROOF: pos_shift_reviews_ibfk_2 foreign-parent INSERT
        rejects("POS shift review foreign reviewer", () -> db.update(shiftReview,
            "p008-review-a-foreign-reviewer", VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, SESSION_A,
            "p008-close-a-foreign-reviewer", "p008-supervisor-b@example.test"));
        // FK-PROOF: pos_shift_reviews_ibfk_1 foreign-parent UPDATE
        rejects("POS shift review UPDATE foreign session", () -> db.update(
            "UPDATE pos_shift_reviews SET session_id=? WHERE id=?", SESSION_B, "p008-review-a"));
        // FK-PROOF: pos_shift_reviews_ibfk_2 foreign-parent UPDATE
        rejects("POS shift review UPDATE foreign reviewer", () -> db.update(
            "UPDATE pos_shift_reviews SET reviewer=? WHERE id=?", "p008-supervisor-b@example.test", "p008-review-a"));
        // FK-PROOF: pos_shift_reviews_ibfk_1 tenant-substitution UPDATE
        rejects("POS shift review session tenant substitution", () -> db.update("""
            UPDATE pos_shift_reviews SET tenant_id=?,branch_id=?,cashier=?,reviewer=?
            WHERE id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B, "p008-supervisor-b@example.test", "p008-review-a"));
        // FK-PROOF: pos_shift_reviews_ibfk_2 tenant-substitution UPDATE
        rejects("POS shift review reviewer tenant substitution", () -> db.update("""
            UPDATE pos_shift_reviews SET tenant_id=?,branch_id=?,cashier=?,session_id=?
            WHERE id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B, SESSION_B, "p008-review-a"));

        // Create a second valid POS stock location per tenant. Orders on these
        // branches allow the ledger/reservation order-stock-branch FK to be
        // tested independently from the ordinary tenant/order and inventory FKs.
        long alternateBranchA = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM branches", Long.class);
        long alternateBranchB = alternateBranchA + 1;
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(?,?,?),(?,?,?)",
            alternateBranchA, VENDOR_A_TENANT, "P008 alternate stock branch A",
            alternateBranchB, VENDOR_B_TENANT, "P008 alternate stock branch B");
        db.update("""
            INSERT INTO pos_stock_locations(tenant_id,branch_id,stock_location_id,location_code,display_name,active)
            VALUES(?,?,?,'POS_DEFAULT',?,TRUE),(?,?,?,'POS_DEFAULT',?,TRUE)
            """, VENDOR_A_TENANT, alternateBranchA, alternateBranchA, "P008 alternate A",
            VENDOR_B_TENANT, alternateBranchB, alternateBranchB, "P008 alternate B");
        String alternateOrderA = "p008-alt-stock-order-a";
        String alternateOrderB = "p008-alt-stock-order-b";
        seedOnlineOrder(alternateOrderA, VENDOR_A_TENANT, CUSTOMER_A_ID, alternateBranchA, "p008-alt-stock-a-key");
        seedOnlineOrder(alternateOrderB, VENDOR_B_TENANT, CUSTOMER_B_ID, alternateBranchB, "p008-alt-stock-b-key");

        String ledger = """
            INSERT INTO inventory_ledger(tenant_id,branch_id,product_id,order_id,quantity_delta)
            VALUES(?,?,?,?,-1)
            """;
        // FK-PROOF: fk_inventory_ledger_order_stock_branch same-tenant positive INSERT
        // FK-PROOF: fk_inventory_ledger_pos_stock_location same-tenant positive INSERT
        // FK-PROOF: inventory_ledger_ibfk_1 same-tenant positive INSERT
        // FK-PROOF: inventory_ledger_ibfk_2 same-tenant positive INSERT
        db.update(ledger, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID, ONLINE_A);
        db.update(ledger, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B_PRODUCT_ID, ONLINE_B);
        // FK-PROOF: fk_inventory_ledger_order_stock_branch foreign-parent INSERT
        rejects("inventory ledger stock branch must match order stock branch", () -> db.update(ledger,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID, alternateOrderA));
        // FK-PROOF: fk_inventory_ledger_order_stock_branch foreign-parent UPDATE
        rejects("inventory ledger UPDATE mismatched order stock branch", () -> db.update(
            "UPDATE inventory_ledger SET order_id=? WHERE tenant_id=? AND branch_id=? AND product_id=?",
            alternateOrderA, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID));
        // Keep tenant-B branch, product and POS location valid; only order.stock_branch_id differs.
        // FK-PROOF: fk_inventory_ledger_order_stock_branch tenant-substitution UPDATE
        rejects("inventory ledger stock branch tenant substitution", () -> db.update("""
            UPDATE inventory_ledger SET tenant_id=?,branch_id=?,product_id=?,order_id=?
            WHERE tenant_id=? AND branch_id=? AND product_id=? AND order_id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B_PRODUCT_ID, alternateOrderB,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID, ONLINE_A));
        // FK-PROOF: inventory_ledger_ibfk_2 foreign-parent INSERT
        rejects("inventory ledger foreign inventory product", () -> db.update(ledger,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_B_PRODUCT_ID, ONLINE_A));
        // FK-PROOF: inventory_ledger_ibfk_2 foreign-parent UPDATE
        rejects("inventory ledger UPDATE foreign inventory product", () -> db.update(
            "UPDATE inventory_ledger SET product_id=? WHERE tenant_id=? AND branch_id=? AND order_id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, VENDOR_A_BRANCH, ONLINE_A));
        // Keep the ledger order and location valid for tenant B; only the inventory
        // parent still belongs to tenant A.
        // FK-PROOF: inventory_ledger_ibfk_2 tenant-substitution UPDATE
        rejects("inventory ledger inventory tenant substitution", () -> db.update("""
            UPDATE inventory_ledger SET tenant_id=?,branch_id=?,order_id=?
            WHERE tenant_id=? AND branch_id=? AND product_id=? AND order_id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, ONLINE_B,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID, ONLINE_A));

        String reservation = """
            INSERT INTO stock_reservations(tenant_id,order_id,product_id,branch_id,quantity,state,expires_at)
            VALUES(?,?,?, ?,1,'HELD',CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_stock_reservations_order_stock_branch same-tenant positive INSERT
        // FK-PROOF: fk_stock_reservations_pos_stock_location same-tenant positive INSERT
        // FK-PROOF: stock_reservations_ibfk_1 same-tenant positive INSERT
        // FK-PROOF: stock_reservations_ibfk_2 same-tenant positive INSERT
        db.update(reservation, VENDOR_A_TENANT, ONLINE_A, VENDOR_A_PRODUCT_ID, VENDOR_A_BRANCH);
        db.update(reservation, VENDOR_B_TENANT, ONLINE_B, VENDOR_B_PRODUCT_ID, VENDOR_B_BRANCH);
        // FK-PROOF: fk_stock_reservations_order_stock_branch foreign-parent INSERT
        rejects("reservation order stock branch mismatch", () -> db.update(reservation,
            VENDOR_A_TENANT, alternateOrderA, VENDOR_A_PRODUCT_ID, VENDOR_A_BRANCH));
        // FK-PROOF: fk_stock_reservations_order_stock_branch foreign-parent UPDATE
        rejects("reservation UPDATE mismatched order stock branch", () -> db.update("""
            UPDATE stock_reservations SET order_id=? WHERE tenant_id=? AND order_id=? AND product_id=?
            """, alternateOrderA, VENDOR_A_TENANT, ONLINE_A, VENDOR_A_PRODUCT_ID));
        // Tenant-B branch, product and POS stock-location parents remain valid.
        // FK-PROOF: fk_stock_reservations_order_stock_branch tenant-substitution UPDATE
        rejects("reservation stock branch tenant substitution", () -> db.update("""
            UPDATE stock_reservations SET tenant_id=?,branch_id=?,order_id=?,product_id=?
            WHERE tenant_id=? AND order_id=? AND product_id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, alternateOrderB, VENDOR_B_PRODUCT_ID,
            VENDOR_A_TENANT, ONLINE_A, VENDOR_A_PRODUCT_ID));
        // FK-PROOF: stock_reservations_ibfk_2 foreign-parent INSERT
        rejects("reservation foreign inventory product", () -> db.update(reservation,
            VENDOR_A_TENANT, ONLINE_A, VENDOR_B_PRODUCT_ID, VENDOR_A_BRANCH));
        // FK-PROOF: stock_reservations_ibfk_2 foreign-parent UPDATE
        rejects("reservation UPDATE foreign inventory product", () -> db.update("""
            UPDATE stock_reservations SET product_id=? WHERE tenant_id=? AND order_id=? AND product_id=?
            """, VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, ONLINE_A, VENDOR_A_PRODUCT_ID));
        // The stock branch and order are moved to valid tenant-B parents so only
        // the inventory row, which remains tenant-A-owned, rejects substitution.
        // FK-PROOF: stock_reservations_ibfk_2 tenant-substitution UPDATE
        rejects("reservation inventory tenant substitution", () -> db.update("""
            UPDATE stock_reservations SET tenant_id=?,branch_id=?,order_id=?
            WHERE tenant_id=? AND order_id=? AND product_id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, ONLINE_B,
            VENDOR_A_TENANT, ONLINE_A, VENDOR_A_PRODUCT_ID));

        String buyerSnapshot = """
            INSERT INTO order_buyer_snapshots(tenant_id,order_id,name,contact,tax_id,address,captured_at)
            VALUES(?,?, 'P008 Customer','P008 Contact','P008-TAX','P008 Address',CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: order_buyer_snapshots_ibfk_1 same-tenant positive INSERT
        db.update(buyerSnapshot, VENDOR_A_TENANT, ONLINE_A);
        db.update(buyerSnapshot, VENDOR_B_TENANT, ONLINE_B);
        // FK-PROOF: order_buyer_snapshots_ibfk_1 foreign-parent INSERT
        rejects("order buyer snapshot foreign order", () -> db.update(buyerSnapshot, VENDOR_A_TENANT, ONLINE_B));
        rejects("order buyer snapshot orphan", () -> db.update(buyerSnapshot, VENDOR_A_TENANT, "p008-missing-order"));
        // FK-PROOF: order_buyer_snapshots_ibfk_1 foreign-parent UPDATE
        rejects("order buyer snapshot UPDATE foreign order", () -> db.update(
            "UPDATE order_buyer_snapshots SET order_id=? WHERE tenant_id=? AND order_id=?",
            ONLINE_B, VENDOR_A_TENANT, ONLINE_A));
        // FK-PROOF: order_buyer_snapshots_ibfk_1 tenant-substitution UPDATE
        rejects("order buyer snapshot UPDATE tenant substitution", () -> db.update(
            "UPDATE order_buyer_snapshots SET tenant_id=? WHERE tenant_id=? AND order_id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, ONLINE_A));

        String challenge = """
            INSERT INTO pos_customer_challenges(token_hash,tenant_id,order_id,expires_at,approved_customer_id)
            VALUES(?,?,?,CURRENT_TIMESTAMP,?)
            """;
        // FK-PROOF: pos_customer_challenges_ibfk_1 same-tenant positive INSERT
        db.update(challenge, "a".repeat(64), VENDOR_A_TENANT, POS_A, CUSTOMER_A_ID);
        db.update(challenge, "b".repeat(64), VENDOR_B_TENANT, POS_B, CUSTOMER_B_ID);
        // FK-PROOF: pos_customer_challenges_ibfk_1 foreign-parent INSERT
        rejects("POS customer challenge foreign order", () -> db.update(challenge,
            "c".repeat(64), VENDOR_A_TENANT, POS_B, CUSTOMER_A_ID));
        rejects("POS customer challenge orphan", () -> db.update(challenge,
            "d".repeat(64), VENDOR_A_TENANT, "p008-missing-pos-order", CUSTOMER_A_ID));
        // FK-PROOF: pos_customer_challenges_ibfk_1 foreign-parent UPDATE
        rejects("POS customer challenge UPDATE foreign order", () -> db.update(
            "UPDATE pos_customer_challenges SET order_id=? WHERE token_hash=?", POS_B, "a".repeat(64)));
        // FK-PROOF: pos_customer_challenges_ibfk_1 tenant-substitution UPDATE
        rejects("POS customer challenge UPDATE tenant substitution", () -> db.update(
            "UPDATE pos_customer_challenges SET tenant_id=? WHERE token_hash=?", VENDOR_B_TENANT, "a".repeat(64)));

        String posReturn = """
            INSERT INTO pos_returns(id,tenant_id,branch_id,order_id,requester,session_id,idempotency_key,
                request_hash,reason,proof,proof_note,state,created_at)
            VALUES(?,?,?,?,?,?,?,?,'P008 verified return','ORDER_AND_ITEM_VERIFIED',
                'P008 verified original order and item','REQUESTED',CURRENT_TIMESTAMP)
            """;
        db.update(posReturn, "p008-return-a", VENDOR_A_TENANT, VENDOR_A_BRANCH, POS_A, VENDOR_A,
            SESSION_A, "p008-return-a-key", "c".repeat(64));
        db.update(posReturn, "p008-return-b", VENDOR_B_TENANT, VENDOR_B_BRANCH, POS_B, VENDOR_B,
            SESSION_B, "p008-return-b-key", "d".repeat(64));
        rejects("POS return UPDATE foreign order", () -> db.update(
            "UPDATE pos_returns SET order_id=? WHERE id=?", POS_B, "p008-return-a"));
        rejects("POS return UPDATE foreign session", () -> db.update(
            "UPDATE pos_returns SET session_id=? WHERE id=?", SESSION_B, "p008-return-a"));
        rejects("POS return UPDATE tenant substitution", () -> db.update(
            "UPDATE pos_returns SET tenant_id=? WHERE id=?", VENDOR_B_TENANT, "p008-return-a"));
        String returnItem = """
            INSERT INTO pos_return_items(tenant_id,return_id,order_id,product_id,name,quantity)
            VALUES(?,?,?,?,?,1)
            """;
        db.update(returnItem, VENDOR_A_TENANT, "p008-return-a", POS_A, VENDOR_A_PRODUCT_ID, "Vendor A item");
        db.update(returnItem, VENDOR_B_TENANT, "p008-return-b", POS_B, VENDOR_B_PRODUCT_ID, "Vendor B item");
        rejects("POS return item UPDATE foreign return", () -> db.update(
            "UPDATE pos_return_items SET return_id=? WHERE tenant_id=? AND return_id=? AND product_id=?",
            "p008-return-b", VENDOR_A_TENANT, "p008-return-a", VENDOR_A_PRODUCT_ID));
        rejects("POS return item UPDATE foreign order item", () -> db.update(
            "UPDATE pos_return_items SET product_id=? WHERE tenant_id=? AND return_id=? AND product_id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, "p008-return-a", VENDOR_A_PRODUCT_ID));
        rejects("POS return item UPDATE tenant substitution", () -> db.update(
            "UPDATE pos_return_items SET tenant_id=? WHERE tenant_id=? AND return_id=? AND product_id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, "p008-return-a", VENDOR_A_PRODUCT_ID));

        // Seed valid same-tenant alternate returns on a different branch. These
        // rows isolate the (tenant,branch,return) parent from the return-item and
        // inventory parents on the disposition row.
        long returnRegisterA = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM registers", Long.class);
        long returnRegisterB = returnRegisterA + 1;
        String returnSessionA = "p008-return-session-alt-a";
        String returnSessionB = "p008-return-session-alt-b";
        String alternateCashierA = "p008-alt-cashier-a@example.test";
        seedPosContext(VENDOR_A_TENANT, alternateBranchA, alternateCashierA, returnRegisterA, returnSessionA);
        String alternateCashierB = "p008-alt-cashier-b@example.test";
        seedPosContext(VENDOR_B_TENANT, alternateBranchB, alternateCashierB, returnRegisterB, returnSessionB);
        String alternatePosOrderA = "p008-pos-order-alt-a";
        String alternatePosOrderB = "p008-pos-order-alt-b";
        seedPosOrder(alternatePosOrderA, VENDOR_A_TENANT, alternateBranchA, alternateCashierA, returnSessionA,
            "p008-pos-alt-a-key", "f".repeat(64), 8703L);
        seedPosOrder(alternatePosOrderB, VENDOR_B_TENANT, alternateBranchB, alternateCashierB, returnSessionB,
            "p008-pos-alt-b-key", "g".repeat(64), 8704L);
        seedOrderItem(alternatePosOrderA, VENDOR_A_TENANT, VENDOR_A_PRODUCT_ID);
        seedOrderItem(alternatePosOrderB, VENDOR_B_TENANT, VENDOR_B_PRODUCT_ID);
        String alternateReturnA = "p008-return-alt-a";
        String alternateReturnB = "p008-return-alt-b";
        db.update(posReturn, alternateReturnA, VENDOR_A_TENANT, alternateBranchA, alternatePosOrderA,
            alternateCashierA, returnSessionA, "p008-return-alt-a-key", "h".repeat(64));
        db.update(posReturn, alternateReturnB, VENDOR_B_TENANT, alternateBranchB, alternatePosOrderB,
            alternateCashierB, returnSessionB, "p008-return-alt-b-key", "i".repeat(64));
        db.update(returnItem, VENDOR_A_TENANT, alternateReturnA, alternatePosOrderA, VENDOR_A_PRODUCT_ID,
            "Vendor A alternate branch return item");
        db.update(returnItem, VENDOR_B_TENANT, alternateReturnB, alternatePosOrderB, VENDOR_B_PRODUCT_ID,
            "Vendor B alternate branch return item");

        long productAWithoutReturnItem = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM products", Long.class);
        long productBWithoutReturnItem = productAWithoutReturnItem + 1;
        long productAWithoutInventory = productAWithoutReturnItem + 2;
        long productBWithoutInventory = productAWithoutReturnItem + 3;
        db.update("""
            INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published,version)
            VALUES(?,?,?,'P008 return-only product A',100.00,0.00,TRUE,0),
                  (?,?,?,'P008 return-only product B',100.00,0.00,TRUE,0),
                  (?,?,?,'P008 no-inventory product A',100.00,0.00,TRUE,0),
                  (?,?,?,'P008 no-inventory product B',100.00,0.00,TRUE,0)
            """,
            productAWithoutReturnItem, VENDOR_A_TENANT, "P008-RETURN-ONLY-A",
            productBWithoutReturnItem, VENDOR_B_TENANT, "P008-RETURN-ONLY-B",
            productAWithoutInventory, VENDOR_A_TENANT, "P008-NO-INVENTORY-A",
            productBWithoutInventory, VENDOR_B_TENANT, "P008-NO-INVENTORY-B");
        seedOrderItem(POS_A, VENDOR_A_TENANT, productAWithoutReturnItem);
        seedOrderItem(POS_B, VENDOR_B_TENANT, productBWithoutReturnItem);
        seedOrderItem(POS_A, VENDOR_A_TENANT, productAWithoutInventory);
        seedOrderItem(POS_B, VENDOR_B_TENANT, productBWithoutInventory);
        db.update("INSERT INTO inventory(tenant_id,branch_id,product_id,quantity,reserved) VALUES(?,?,?,10,0),(?,?,?,10,0)",
            VENDOR_A_TENANT, VENDOR_A_BRANCH, productAWithoutReturnItem,
            VENDOR_B_TENANT, VENDOR_B_BRANCH, productBWithoutReturnItem);
        // These two return items exist, but the corresponding inventory rows do not.
        db.update(returnItem, VENDOR_A_TENANT, "p008-return-a", POS_A, productAWithoutInventory,
            "Vendor A no-inventory return item");
        db.update(returnItem, VENDOR_B_TENANT, "p008-return-b", POS_B, productBWithoutInventory,
            "Vendor B no-inventory return item");

        String disposition = """
            INSERT INTO inventory_return_dispositions(tenant_id,branch_id,return_id,product_id,quantity,
                disposition,received_condition,actor,created_at)
            VALUES(?,?,?,?,1,'RESTOCK','SELLABLE',?,CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_return_dispositions_pos_stock_location same-tenant positive INSERT
        // FK-PROOF: inventory_return_dispositions_ibfk_1 same-tenant positive INSERT
        // FK-PROOF: inventory_return_dispositions_ibfk_2 same-tenant positive INSERT
        // FK-PROOF: inventory_return_dispositions_ibfk_3 same-tenant positive INSERT
        db.update(disposition, VENDOR_A_TENANT, VENDOR_A_BRANCH, "p008-return-a", VENDOR_A_PRODUCT_ID, VENDOR_A);
        db.update(disposition, VENDOR_B_TENANT, VENDOR_B_BRANCH, "p008-return-b", VENDOR_B_PRODUCT_ID, VENDOR_B);

        // FK-PROOF: inventory_return_dispositions_ibfk_1 foreign-parent INSERT
        rejects("return disposition branch must match return INSERT", () -> db.update(disposition,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, alternateReturnA, VENDOR_A_PRODUCT_ID, VENDOR_A));
        // FK-PROOF: inventory_return_dispositions_ibfk_1 foreign-parent UPDATE
        rejects("return disposition UPDATE mismatched return branch", () -> db.update("""
            UPDATE inventory_return_dispositions SET return_id=?
            WHERE tenant_id=? AND branch_id=? AND return_id=? AND product_id=?
            """, alternateReturnA, VENDOR_A_TENANT, VENDOR_A_BRANCH, "p008-return-a", VENDOR_A_PRODUCT_ID));
        // Keep tenant-B inventory and return-item parents valid; only return.branch differs.
        // FK-PROOF: inventory_return_dispositions_ibfk_1 tenant-substitution UPDATE
        rejects("return disposition return-branch tenant substitution", () -> db.update("""
            UPDATE inventory_return_dispositions SET tenant_id=?,branch_id=?,return_id=?,product_id=?,actor=?
            WHERE tenant_id=? AND branch_id=? AND return_id=? AND product_id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, alternateReturnB, VENDOR_B_PRODUCT_ID, VENDOR_B,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, "p008-return-a", VENDOR_A_PRODUCT_ID));

        // FK-PROOF: inventory_return_dispositions_ibfk_2 foreign-parent INSERT
        rejects("return disposition missing return item INSERT", () -> db.update(disposition,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, "p008-return-a", productAWithoutReturnItem, VENDOR_A));
        // FK-PROOF: inventory_return_dispositions_ibfk_2 foreign-parent UPDATE
        rejects("return disposition UPDATE missing return item", () -> db.update("""
            UPDATE inventory_return_dispositions SET product_id=?
            WHERE tenant_id=? AND branch_id=? AND return_id=? AND product_id=?
            """, productAWithoutReturnItem, VENDOR_A_TENANT, VENDOR_A_BRANCH, "p008-return-a", VENDOR_A_PRODUCT_ID));
        // Keep the inventory and return parent valid for tenant B; the B return
        // has no matching B return-item row for productAWithoutReturnItem.
        // FK-PROOF: inventory_return_dispositions_ibfk_2 tenant-substitution UPDATE
        rejects("return disposition return-item tenant substitution", () -> db.update("""
            UPDATE inventory_return_dispositions SET tenant_id=?,branch_id=?,return_id=?,product_id=?,actor=?
            WHERE tenant_id=? AND branch_id=? AND return_id=? AND product_id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, "p008-return-b", productBWithoutReturnItem, VENDOR_B,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, "p008-return-a", VENDOR_A_PRODUCT_ID));

        // FK-PROOF: inventory_return_dispositions_ibfk_3 foreign-parent INSERT
        rejects("return disposition missing inventory row INSERT", () -> db.update(disposition,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, "p008-return-a", productAWithoutInventory, VENDOR_A));
        // FK-PROOF: inventory_return_dispositions_ibfk_3 foreign-parent UPDATE
        rejects("return disposition UPDATE missing inventory row", () -> db.update("""
            UPDATE inventory_return_dispositions SET product_id=?
            WHERE tenant_id=? AND branch_id=? AND return_id=? AND product_id=?
            """, productAWithoutInventory, VENDOR_A_TENANT, VENDOR_A_BRANCH, "p008-return-a", VENDOR_A_PRODUCT_ID));
        // The B return-item exists, but B inventory for this product does not.
        // FK-PROOF: inventory_return_dispositions_ibfk_3 tenant-substitution UPDATE
        rejects("return disposition inventory tenant substitution", () -> db.update("""
            UPDATE inventory_return_dispositions SET tenant_id=?,branch_id=?,return_id=?,product_id=?,actor=?
            WHERE tenant_id=? AND branch_id=? AND return_id=? AND product_id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, "p008-return-b", productBWithoutInventory, VENDOR_B,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, "p008-return-a", VENDOR_A_PRODUCT_ID));


        assertThat(db.queryForObject("SELECT COUNT(*) FROM pos_cash_movements WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM inventory_return_dispositions WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
    }

    @Test
    void warehouseOnlineReturnAndServiceSlaChildrenRejectForeignTenantParentsAndActors() {
        String warehouseInsert = """
            INSERT INTO warehouses(tenant_id,branch_id,code,name,active,created_by,updated_by,
                created_at,updated_at,version)
            VALUES(?,?,?,'P008 warehouse DML probe',TRUE,?,?,CURRENT_TIMESTAMP(6),CURRENT_TIMESTAMP(6),0)
            """;
        // FK-PROOF: fk_warehouses_branch foreign-parent INSERT
        rejects("warehouse foreign branch INSERT", () -> db.update(warehouseInsert,
            VENDOR_A_TENANT, VENDOR_B_BRANCH, "P008-WH-FOREIGN-BRANCH", VENDOR_A, VENDOR_A));
        // FK-PROOF: fk_warehouses_created_by foreign-parent INSERT
        rejects("warehouse foreign creator INSERT", () -> db.update(warehouseInsert,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, "P008-WH-FOREIGN-CREATOR", VENDOR_B, VENDOR_A));
        // FK-PROOF: fk_warehouses_updated_by foreign-parent INSERT
        rejects("warehouse foreign updater INSERT", () -> db.update(warehouseInsert,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, "P008-WH-FOREIGN-UPDATER", VENDOR_A, VENDOR_B));
        // FK-PROOF: fk_warehouses_branch same-tenant positive INSERT
        // FK-PROOF: fk_warehouses_created_by same-tenant positive INSERT
        // FK-PROOF: fk_warehouses_updated_by same-tenant positive INSERT
        long warehouseA = createWarehouse(VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, "P008-WH-A");
        // FK-PROOF: fk_warehouses_branch foreign-parent UPDATE
        rejects("warehouse UPDATE foreign branch", () -> db.update(
            "UPDATE warehouses SET branch_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_BRANCH, VENDOR_A_TENANT, warehouseA));
        // FK-PROOF: fk_warehouses_created_by foreign-parent UPDATE
        rejects("warehouse UPDATE foreign creator", () -> db.update(
            "UPDATE warehouses SET created_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, warehouseA));
        // FK-PROOF: fk_warehouses_updated_by foreign-parent UPDATE
        rejects("warehouse UPDATE foreign updater", () -> db.update(
            "UPDATE warehouses SET updated_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, warehouseA));
        // FK-PROOF: fk_warehouses_branch tenant-substitution UPDATE
        rejects("warehouse branch tenant substitution", () -> db.update("""
            UPDATE warehouses SET tenant_id=?,created_by=?,updated_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B, VENDOR_B, VENDOR_A_TENANT, warehouseA));
        // FK-PROOF: fk_warehouses_created_by tenant-substitution UPDATE
        rejects("warehouse creator tenant substitution", () -> db.update("""
            UPDATE warehouses SET tenant_id=?,branch_id=?,updated_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B, VENDOR_A_TENANT, warehouseA));
        // FK-PROOF: fk_warehouses_updated_by tenant-substitution UPDATE
        rejects("warehouse updater tenant substitution", () -> db.update("""
            UPDATE warehouses SET tenant_id=?,branch_id=?,created_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B, VENDOR_A_TENANT, warehouseA));
        long warehouseB = createWarehouse(VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B, "P008-WH-B");
        String warehouseEvent = """
            INSERT INTO warehouse_audit_events(id,tenant_id,warehouse_id,actor_username,action,reason,
                before_state,after_state,occurred_at)
            VALUES(?,?,?,?,'CREATED','P008 audit','{}','{}',CURRENT_TIMESTAMP(6))
            """;
        // FK-PROOF: fk_warehouse_audit_warehouse same-tenant positive INSERT
        // FK-PROOF: fk_warehouse_audit_actor same-tenant positive INSERT
        db.update(warehouseEvent, "p008-warehouse-audit-a", VENDOR_A_TENANT, warehouseA, VENDOR_A);
        db.update(warehouseEvent, "p008-warehouse-audit-b", VENDOR_B_TENANT, warehouseB, VENDOR_B);
        // FK-PROOF: fk_warehouse_audit_warehouse foreign-parent INSERT
        rejects("warehouse audit foreign warehouse", () -> db.update(warehouseEvent,
            "p008-warehouse-audit-a-foreign", VENDOR_A_TENANT, warehouseB, VENDOR_A));
        // FK-PROOF: fk_warehouse_audit_actor foreign-parent INSERT
        rejects("warehouse audit foreign employee", () -> db.update(warehouseEvent,
            "p008-warehouse-audit-a-actor", VENDOR_A_TENANT, warehouseA, VENDOR_B));
        rejects("warehouse audit UPDATE foreign warehouse", () -> db.update(
            "UPDATE warehouse_audit_events SET warehouse_id=? WHERE id=?", warehouseB, "p008-warehouse-audit-a"));
        rejects("warehouse audit UPDATE foreign actor", () -> db.update(
            "UPDATE warehouse_audit_events SET actor_username=? WHERE id=?", VENDOR_B, "p008-warehouse-audit-a"));
        rejects("warehouse audit UPDATE tenant substitution", () -> db.update(
            "UPDATE warehouse_audit_events SET tenant_id=? WHERE id=?", VENDOR_B_TENANT, "p008-warehouse-audit-a"));
        // FK-PROOF: fk_warehouse_audit_warehouse immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_warehouse_audit_actor immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "warehouse_audit_events",
            "tenant_id=? AND id=?", VENDOR_A_TENANT, "p008-warehouse-audit-a");

        String returnPolicy = """
            INSERT INTO online_return_policies(tenant_id,return_window_days,version,updated_by,updated_at)
            VALUES(?,30,1,?,CURRENT_TIMESTAMP(6))
            """;
        // FK-PROOF: fk_online_return_policy_actor same-tenant positive INSERT
        db.update(returnPolicy, VENDOR_A_TENANT, VENDOR_A);
        db.update(returnPolicy, VENDOR_B_TENANT, VENDOR_B);
        // FK-PROOF: fk_online_return_policy_actor foreign-parent INSERT
        rejects("online return policy foreign employee", () -> db.update(returnPolicy, VENDOR_A_TENANT, VENDOR_B));
        // FK-PROOF: fk_online_return_policy_actor foreign-parent UPDATE
        rejects("online return policy UPDATE foreign actor", () -> db.update(
            "UPDATE online_return_policies SET updated_by=? WHERE tenant_id=?", VENDOR_B, VENDOR_A_TENANT));
        // FK-PROOF: fk_online_return_policy_actor tenant-substitution UPDATE
        rejects("online return policy UPDATE tenant substitution", () -> db.update(
            "UPDATE online_return_policies SET tenant_id=? WHERE tenant_id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT));

        String returnPolicyEvent = """
            INSERT INTO online_return_policy_events(tenant_id,actor_username,before_days,after_days,reason,occurred_at)
            VALUES(?,?,30,45,'P008 policy update',CURRENT_TIMESTAMP(6))
            """;
        // FK-PROOF: fk_online_return_policy_event_actor same-tenant positive INSERT
        db.update(returnPolicyEvent, VENDOR_A_TENANT, VENDOR_A);
        db.update(returnPolicyEvent, VENDOR_B_TENANT, VENDOR_B);
        // FK-PROOF: fk_online_return_policy_event_actor foreign-parent INSERT
        rejects("online return policy event foreign employee", () -> db.update(returnPolicyEvent, VENDOR_A_TENANT, VENDOR_B));
        rejects("online return policy event UPDATE foreign actor", () -> db.update(
            "UPDATE online_return_policy_events SET actor_username=? WHERE tenant_id=?", VENDOR_B, VENDOR_A_TENANT));
        rejects("online return policy event UPDATE tenant substitution", () -> db.update(
            "UPDATE online_return_policy_events SET tenant_id=? WHERE tenant_id=?", VENDOR_B_TENANT, VENDOR_A_TENANT));
        // FK-PROOF: fk_online_return_policy_event_actor immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "online_return_policy_events",
            "tenant_id=? AND actor_username=?", VENDOR_A_TENANT, VENDOR_A);

        long requestA = createServiceRequest(VENDOR_A_TENANT, ONLINE_A, VENDOR_A, "p008-service-a");
        long requestB = createServiceRequest(VENDOR_B_TENANT, ONLINE_B, VENDOR_B, "p008-service-b");
        // FK-PROOF: fk_service_case_sla_claim nullable-reference accepted
        long slaA = createSla(VENDOR_A_TENANT, requestA);
        long slaB = createSla(VENDOR_B_TENANT, requestB);

        // A warranty-claim SLA is the permitted case type with a NULL service
        // request; it exercises the nullable request FK without violating the
        // service_case_sla parent-shape check.
        db.update("""
            INSERT INTO warranty_records(tenant_id,order_id,product_id,coverage_start_date,coverage_end_date,
                terms_summary,registration_reason,registered_by,registered_at)
            VALUES(?,?,?,'2026-01-01','2027-01-01','P008 warranty coverage','P008 SLA fixture',?,CURRENT_TIMESTAMP(6))
            """, VENDOR_A_TENANT, ONLINE_A, VENDOR_A_PRODUCT_ID, VENDOR_A);
        Long warrantyId = db.queryForObject(
            "SELECT id FROM warranty_records WHERE tenant_id=? AND order_id=? AND product_id=?",
            Long.class, VENDOR_A_TENANT, ONLINE_A, VENDOR_A_PRODUCT_ID);
        db.update("""
            INSERT INTO warranty_claims(tenant_id,warranty_id,submitted_by,claim_key,subject,description,
                submitted_at,updated_at)
            VALUES(?,?,'customer-a@example.test','p008-warranty-claim-sla','P008 claim','P008 SLA fixture',
                CURRENT_TIMESTAMP(6),CURRENT_TIMESTAMP(6))
            """, VENDOR_A_TENANT, warrantyId);
        Long warrantyClaimId = db.queryForObject(
            "SELECT id FROM warranty_claims WHERE tenant_id=? AND claim_key=?",
            Long.class, VENDOR_A_TENANT, "p008-warranty-claim-sla");
        Timestamp slaOpened = Timestamp.from(Instant.now());
        Timestamp slaResponseDue = Timestamp.from(Instant.now().plusSeconds(3600));
        Timestamp slaResolutionDue = Timestamp.from(Instant.now().plusSeconds(14400));
        // FK-PROOF: fk_service_case_sla_request nullable-reference accepted
        db.update("""
            INSERT INTO service_case_sla(tenant_id,case_type,service_request_id,warranty_claim_id,priority,
                response_target_minutes,resolution_target_minutes,opened_at,response_due_at,resolution_due_at,
                created_at,updated_at)
            VALUES(?,'WARRANTY_CLAIM',NULL,?,'NORMAL',60,240,?,?,?,CURRENT_TIMESTAMP(6),CURRENT_TIMESTAMP(6))
            """, VENDOR_A_TENANT, warrantyClaimId, slaOpened, slaResponseDue, slaResolutionDue);
        assertThat(db.queryForObject("""
            SELECT service_request_id FROM service_case_sla
            WHERE tenant_id=? AND warranty_claim_id=?
            """, Long.class, VENDOR_A_TENANT, warrantyClaimId)).isNull();
        rejects("service case SLA UPDATE tenant substitution", () -> db.update(
            "UPDATE service_case_sla SET tenant_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, slaA));
        long policyA = createEscalationPolicy(VENDOR_A_TENANT, VENDOR_A);
        String policyInsert = """
            INSERT INTO service_sla_escalation_policies(tenant_id,case_type,priority,breach_type,
                escalation_level,after_minutes,recipient_role_key,enabled,created_by,updated_by,created_at,updated_at)
            VALUES(?,'SERVICE_REQUEST','HIGH','RESPONSE',5,90,'SERVICE_MANAGER',TRUE,?,?,CURRENT_TIMESTAMP(6),CURRENT_TIMESTAMP(6))
            """;
        // FK-PROOF: fk_service_sla_escalation_policy_creator same-tenant positive INSERT
        // FK-PROOF: fk_service_sla_escalation_policy_updater same-tenant positive INSERT
        db.update(policyInsert, VENDOR_A_TENANT, VENDOR_A, VENDOR_A);
        // FK-PROOF: fk_service_sla_escalation_policy_creator foreign-parent INSERT
        rejects("SLA escalation policy foreign creator INSERT", () -> db.update(policyInsert,
            VENDOR_A_TENANT, VENDOR_B, VENDOR_A));
        // FK-PROOF: fk_service_sla_escalation_policy_updater foreign-parent INSERT
        rejects("SLA escalation policy foreign updater INSERT", () -> db.update(policyInsert,
            VENDOR_A_TENANT, VENDOR_A, VENDOR_B));
        // FK-PROOF: fk_service_sla_escalation_policy_creator foreign-parent UPDATE
        rejects("SLA escalation policy UPDATE foreign creator", () -> db.update(
            "UPDATE service_sla_escalation_policies SET created_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, policyA));
        // FK-PROOF: fk_service_sla_escalation_policy_updater foreign-parent UPDATE
        rejects("SLA escalation policy UPDATE foreign updater", () -> db.update(
            "UPDATE service_sla_escalation_policies SET updated_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, policyA));
        // FK-PROOF: fk_service_sla_escalation_policy_creator tenant-substitution UPDATE
        rejects("SLA escalation policy creator tenant substitution", () -> db.update("""
            UPDATE service_sla_escalation_policies SET tenant_id=?,updated_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B, VENDOR_A_TENANT, policyA));
        // FK-PROOF: fk_service_sla_escalation_policy_updater tenant-substitution UPDATE
        rejects("SLA escalation policy updater tenant substitution", () -> db.update("""
            UPDATE service_sla_escalation_policies SET tenant_id=?,created_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B, VENDOR_A_TENANT, policyA));
        long policyB = createEscalationPolicy(VENDOR_B_TENANT, VENDOR_B);

        String escalation = """
            INSERT INTO service_sla_escalations(tenant_id,service_case_sla_id,breach_type,escalation_level,
                recipient_role_key,status,escalated_at)
            VALUES(?,?,'RESPONSE',1,'SERVICE_MANAGER','OPEN',CURRENT_TIMESTAMP(6))
            """;
        // FK-PROOF: fk_service_sla_escalation_clock same-tenant positive INSERT
        db.update(escalation, VENDOR_A_TENANT, slaA);
        db.update(escalation, VENDOR_B_TENANT, slaB);
        Long escalationA = db.queryForObject("""
            SELECT id FROM service_sla_escalations WHERE tenant_id=? AND service_case_sla_id=?
            """, Long.class, VENDOR_A_TENANT, slaA);
        Long escalationB = db.queryForObject("""
            SELECT id FROM service_sla_escalations WHERE tenant_id=? AND service_case_sla_id=?
            """, Long.class, VENDOR_B_TENANT, slaB);
        String acknowledgedEscalationInsert = """
            INSERT INTO service_sla_escalations(tenant_id,service_case_sla_id,breach_type,escalation_level,
                recipient_role_key,status,escalated_at,acknowledged_by,acknowledged_at,acknowledgement_note)
            VALUES(?,?,'RESOLUTION',2,'SERVICE_MANAGER','ACKNOWLEDGED',CURRENT_TIMESTAMP(6),?,CURRENT_TIMESTAMP(6),'P008 accepted acknowledgement')
            """;
        // FK-PROOF: fk_service_sla_escalation_ack_actor same-tenant positive INSERT
        db.update(acknowledgedEscalationInsert, VENDOR_A_TENANT, slaA, VENDOR_A);
        Long acknowledgedEscalationA = db.queryForObject("""
            SELECT id FROM service_sla_escalations
            WHERE tenant_id=? AND service_case_sla_id=? AND acknowledged_by=?
            ORDER BY id DESC LIMIT 1
            """, Long.class, VENDOR_A_TENANT, slaA, VENDOR_A);
        // FK-PROOF: fk_service_sla_escalation_ack_actor foreign-parent INSERT
        rejects("SLA escalation foreign acknowledgement actor INSERT", () -> db.update("""
            INSERT INTO service_sla_escalations(tenant_id,service_case_sla_id,breach_type,escalation_level,
                recipient_role_key,status,escalated_at,acknowledged_by,acknowledged_at,acknowledgement_note)
            VALUES(?,?,'RESOLUTION',3,'SERVICE_MANAGER','ACKNOWLEDGED',CURRENT_TIMESTAMP(6),?,CURRENT_TIMESTAMP(6),'P008 foreign acknowledgement')
            """, VENDOR_A_TENANT, slaA, VENDOR_B));
        // FK-PROOF: fk_service_sla_escalation_clock foreign-parent INSERT
        rejects("SLA escalation foreign service clock", () -> db.update(escalation, VENDOR_A_TENANT, slaB));
        // The nullable acknowledgement FK accepts NULL for OPEN rows and a
        // valid same-tenant employee for an ACKNOWLEDGED row.
        db.update("""
            UPDATE service_sla_escalations SET status='ACKNOWLEDGED',acknowledged_by=?,
                acknowledged_at=CURRENT_TIMESTAMP(6),acknowledgement_note='P008 same-tenant acknowledgement'
            WHERE tenant_id=? AND id=?
            """, VENDOR_A, VENDOR_A_TENANT, escalationA);
        assertThat(db.queryForObject("SELECT acknowledged_by FROM service_sla_escalations WHERE tenant_id=? AND id=?",
            String.class, VENDOR_A_TENANT, escalationA)).isEqualTo(VENDOR_A);
        db.update("""
            UPDATE service_sla_escalations SET status='OPEN',acknowledged_by=NULL,
                acknowledged_at=NULL,acknowledgement_note=NULL WHERE tenant_id=? AND id=?
            """, VENDOR_A_TENANT, escalationA);
        // FK-PROOF: fk_service_sla_escalation_ack_actor nullable-reference accepted
        assertThat(db.queryForObject("SELECT acknowledged_by FROM service_sla_escalations WHERE tenant_id=? AND id=?",
            String.class, VENDOR_A_TENANT, escalationA)).isNull();
        // FK-PROOF: fk_service_sla_escalation_ack_actor foreign-parent UPDATE
        rejects("SLA escalation UPDATE foreign acknowledgement actor", () -> db.update("""
            UPDATE service_sla_escalations SET status='ACKNOWLEDGED',acknowledged_by=?,
                acknowledged_at=CURRENT_TIMESTAMP(6),acknowledgement_note='P008 foreign actor'
            WHERE tenant_id=? AND id=?
            """, VENDOR_B, VENDOR_A_TENANT, escalationA));
        // FK-PROOF: fk_service_sla_escalation_clock foreign-parent UPDATE
        rejects("SLA escalation UPDATE foreign service clock", () -> db.update(
            "UPDATE service_sla_escalations SET service_case_sla_id=? WHERE tenant_id=? AND id=?",
            slaB, VENDOR_A_TENANT, escalationA));
        // FK-PROOF: fk_service_sla_escalation_clock tenant-substitution UPDATE
        rejects("SLA escalation clock tenant substitution", () -> db.update("""
            UPDATE service_sla_escalations SET tenant_id=?,acknowledged_by=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_B, VENDOR_A_TENANT, acknowledgedEscalationA));
        // FK-PROOF: fk_service_sla_escalation_ack_actor tenant-substitution UPDATE
        rejects("SLA escalation actor tenant substitution", () -> db.update("""
            UPDATE service_sla_escalations SET tenant_id=?,service_case_sla_id=?
            WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, slaB, VENDOR_A_TENANT, acknowledgedEscalationA));

        String escalationEvent = """
            INSERT INTO service_sla_escalation_events(tenant_id,escalation_id,event_type,actor_type,actor_id,
                detail,occurred_at)
            VALUES(?,?,'CREATED','SYSTEM','p008-scheduler','P008 escalation event',CURRENT_TIMESTAMP(6))
            """;
        // FK-PROOF: fk_service_sla_escalation_event same-tenant positive INSERT
        db.update(escalationEvent, VENDOR_A_TENANT, escalationA);
        db.update(escalationEvent, VENDOR_B_TENANT, escalationB);
        // FK-PROOF: fk_service_sla_escalation_event foreign-parent INSERT
        rejects("SLA escalation event foreign parent", () -> db.update(escalationEvent, VENDOR_A_TENANT, escalationB));
        Long eventA = db.queryForObject("SELECT id FROM service_sla_escalation_events WHERE tenant_id=? AND escalation_id=?",
            Long.class, VENDOR_A_TENANT, escalationA);
        rejects("SLA escalation event UPDATE foreign parent", () -> db.update(
            "UPDATE service_sla_escalation_events SET escalation_id=? WHERE tenant_id=? AND id=?",
            escalationB, VENDOR_A_TENANT, eventA));
        // FK-PROOF: fk_service_sla_escalation_event immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "service_sla_escalation_events",
            "tenant_id=? AND id=?", VENDOR_A_TENANT, eventA);

        String policyAudit = """
            INSERT INTO service_sla_escalation_policy_audit(tenant_id,policy_id,case_type,priority,breach_type,
                escalation_level,change_type,previous_after_minutes,previous_recipient_role_key,previous_enabled,
                after_minutes,recipient_role_key,enabled,actor_username,reason,occurred_at)
            VALUES(?,?,'SERVICE_REQUEST','NORMAL','RESPONSE',1,'CREATED',NULL,NULL,NULL,
                60,'SERVICE_MANAGER',TRUE,?,'P008 policy audit',CURRENT_TIMESTAMP(6))
            """;
        // FK-PROOF: fk_service_sla_escalation_policy_audit_policy same-tenant positive INSERT
        // FK-PROOF: fk_service_sla_escalation_policy_audit_actor same-tenant positive INSERT
        db.update(policyAudit, VENDOR_A_TENANT, policyA, VENDOR_A);
        db.update(policyAudit, VENDOR_B_TENANT, policyB, VENDOR_B);
        // FK-PROOF: fk_service_sla_escalation_policy_audit_policy foreign-parent INSERT
        rejects("SLA escalation policy audit foreign policy", () -> db.update(policyAudit,
            VENDOR_A_TENANT, policyB, VENDOR_A));
        // FK-PROOF: fk_service_sla_escalation_policy_audit_actor foreign-parent INSERT
        rejects("SLA escalation policy audit foreign employee", () -> db.update(policyAudit,
            VENDOR_A_TENANT, policyA, VENDOR_B));
        Long policyAuditA = db.queryForObject("SELECT id FROM service_sla_escalation_policy_audit WHERE tenant_id=? AND policy_id=? ORDER BY id DESC LIMIT 1",
            Long.class, VENDOR_A_TENANT, policyA);
        rejects("SLA escalation policy audit UPDATE foreign policy", () -> db.update(
            "UPDATE service_sla_escalation_policy_audit SET policy_id=? WHERE tenant_id=? AND id=?",
            policyB, VENDOR_A_TENANT, policyAuditA));
        rejects("SLA escalation policy audit UPDATE foreign actor", () -> db.update(
            "UPDATE service_sla_escalation_policy_audit SET actor_username=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, policyAuditA));
        rejects("SLA escalation policy audit UPDATE tenant substitution", () -> db.update(
            "UPDATE service_sla_escalation_policy_audit SET tenant_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, policyAuditA));
        // FK-PROOF: fk_service_sla_escalation_policy_audit_policy immutable audit/event UPDATE DELETE rejection
        // FK-PROOF: fk_service_sla_escalation_policy_audit_actor immutable audit/event UPDATE DELETE rejection
        ImmutableTenantAuditAssertions.assertAppendOnly(db, "service_sla_escalation_policy_audit",
            "tenant_id=? AND id=?", VENDOR_A_TENANT, policyAuditA);

        assertThat(db.queryForObject("SELECT COUNT(*) FROM service_sla_escalations WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(3);
    }

    @Test
    void tenantScopedAuditAndIntegrationEnvelopesValidateTenantButKeepPolymorphicReferencesIntact() {
        String catalogEvent = """
            INSERT INTO catalog_change_events(id,tenant_id,actor,action,resource_id,reason,before_state,
                after_state,created_at)
            VALUES(?,?,?,?,?,'P008 catalog audit','{}','{}',CURRENT_TIMESTAMP)
            """;
        db.update(catalogEvent, "p008-catalog-event-a", VENDOR_A_TENANT, VENDOR_A, "PRODUCT_UPDATED", VENDOR_A_PRODUCT_ID);
        db.update(catalogEvent, "p008-catalog-event-b", VENDOR_B_TENANT, VENDOR_B, "PRODUCT_UPDATED", VENDOR_B_PRODUCT_ID);
        rejects("catalog change event invalid tenant", () -> db.update(catalogEvent,
            "p008-catalog-event-invalid", 9_879_916L, VENDOR_A, "PRODUCT_UPDATED", VENDOR_A_PRODUCT_ID));

        String posAudit = """
            INSERT INTO pos_audit(id,tenant_id,actor,action,resource_id,created_at)
            VALUES(?,?,?,?,?,CURRENT_TIMESTAMP)
            """;
        db.update(posAudit, "p008-pos-audit-a", VENDOR_A_TENANT, VENDOR_A, "SALE_CREATED", POS_A);
        db.update(posAudit, "p008-pos-audit-b", VENDOR_B_TENANT, VENDOR_B, "SALE_CREATED", POS_B);
        rejects("POS audit invalid tenant", () -> db.update(posAudit,
            "p008-pos-audit-invalid", 9_879_915L, VENDOR_A, "SALE_CREATED", POS_A));

        String outbox = """
            INSERT INTO integration_outbox(event_id,tenant_id,actor,aggregate_type,aggregate_id,event_type,
                schema_version,correlation_id,payload_json,state,attempt_count,available_at,created_at)
            VALUES(?,?,?,?,?,?,1,?,'{}','PENDING',0,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """;
        db.update(outbox, "p008-outbox-a", VENDOR_A_TENANT, VENDOR_A, "ORDER", ONLINE_A, "ORDER_CREATED", "p008-corr-a");
        db.update(outbox, "p008-outbox-b", VENDOR_B_TENANT, VENDOR_B, "ORDER", ONLINE_B, "ORDER_CREATED", "p008-corr-b");
        db.update(outbox, "p008-outbox-global", null, "platform", "PLATFORM", "p008-platform", "PLATFORM_EVENT", "p008-corr-global");
        rejects("outbox invalid tenant", () -> db.update(outbox,
            "p008-outbox-invalid", 9_879_914L, VENDOR_A, "ORDER", ONLINE_A, "ORDER_CREATED", "p008-corr-invalid"));

        String inbox = """
            INSERT INTO integration_inbox(consumer_key,provider_event_id,tenant_id,event_type,payload_json,
                state,duplicate_count,received_at)
            VALUES(?,?,?,?,?,'PROCESSED',0,CURRENT_TIMESTAMP)
            """;
        db.update(inbox, "p008-consumer-a", "p008-provider-event-a", VENDOR_A_TENANT, "ORDER_UPDATED", "{}");
        db.update(inbox, "p008-consumer-b", "p008-provider-event-b", VENDOR_B_TENANT, "ORDER_UPDATED", "{}");
        db.update(inbox, "p008-consumer-platform", "p008-provider-event-platform", null, "PLATFORM_EVENT", "{}");
        rejects("inbox invalid tenant", () -> db.update(inbox,
            "p008-consumer-invalid", "p008-provider-event-invalid", 9_879_913L, "ORDER_UPDATED", "{}"));

        assertThat(db.queryForObject("SELECT COUNT(*) FROM integration_outbox WHERE event_id LIKE 'p008-outbox-%'",
            Integer.class)).isEqualTo(3);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM integration_inbox WHERE provider_event_id LIKE 'p008-provider-event-%'",
            Integer.class)).isEqualTo(3);
    }

    private void seedOnlineOrder(String id, long tenant, long customer, long stockBranch, String idempotencyKey) {
        db.update("""
            INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,request_hash,total,
                tax_invoice,stock_branch_id)
            VALUES(?,?,?,'ONLINE',?,?,100.00,FALSE,?)
            """, id, tenant, customer, idempotencyKey, "a".repeat(64), stockBranch);
    }

    private void seedOrderItem(String order, long tenant, long product) {
        db.update("""
            INSERT INTO order_items(tenant_id,order_id,product_id,name,quantity,price,tax_rate,tax,total,
                list_price,discount,discount_percent,manual_discount)
            VALUES(?,?,?,'P008 product',1,100.00,0.00,0.00,100.00,100.00,0.00,0.00,0.00)
            """, tenant, order, product);
    }

    private void seedPosContext(long tenant, long branch, String cashier, long register, String session) {
        // Keep the fixture self-contained: both the cashier and register must
        // resolve through their tenant/branch composite parents.
        Integer employeeCount = db.queryForObject(
            "SELECT COUNT(*) FROM employees WHERE tenant_id=? AND branch_id=? AND username=?",
            Integer.class, tenant, branch, cashier);
        if (employeeCount == null || employeeCount == 0) {
            Integer userCount = db.queryForObject(
                "SELECT COUNT(*) FROM users WHERE username=?", Integer.class, cashier);
            if (userCount == null || userCount == 0) {
                long userId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
                db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
                    userId, cashier, passwords.encode("p008-pos-cashier-password"));
            }
            db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,?,?,TRUE)",
                cashier, tenant, branch);
        }
        db.update("""
            INSERT INTO pos_stock_locations(tenant_id,branch_id,stock_location_id,location_code,display_name,active)
            SELECT ?,?,?,?, ?,TRUE WHERE NOT EXISTS (
                SELECT 1 FROM pos_stock_locations WHERE tenant_id=? AND branch_id=?
            )
            """, tenant, branch, branch, "POS_DEFAULT", "P008 session stock location",
            tenant, branch);
        db.update("INSERT INTO registers(id,tenant_id,branch_id) VALUES(?,?,?)", register, tenant, branch);
        db.update("""
            INSERT INTO pos_sessions(id,tenant_id,branch_id,cashier,register_id,state,opening_float)
            VALUES(?,?,?,?,?,'OPEN',0)
            """, session, tenant, branch, cashier, register);
    }

    private void seedEmployee(String username, long userId, long tenant, long branch) {
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            userId, username, passwords.encode("p008-test-password"));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,?,?,TRUE)",
            username, tenant, branch);
    }

    private void seedPosOrder(String id, long tenant, long branch, String cashier, String session,
            String key, String hash, long receiptNumber) {
        db.update("""
            INSERT INTO orders(id,tenant_id,branch_id,cashier,session_id,sales_channel,idempotency_key,
                request_hash,total,cash_received,change_given,receipt_number,tax_invoice,status,stock_branch_id,payment_method)
            VALUES(?,?,?,?,?,'IN_STORE',?,?,100.00,100.00,0.00,?,FALSE,'PAID',?,'CASH')
            """, id, tenant, branch, cashier, session, key, hash, receiptNumber, branch);
    }

    private long createWarehouse(long tenant, long branch, String actor, String code) {
        db.update("""
            INSERT INTO warehouses(tenant_id,branch_id,code,name,active,created_by,updated_by,created_at,updated_at)
            VALUES(?,?,?,'P008 warehouse',TRUE,?,?,CURRENT_TIMESTAMP(6),CURRENT_TIMESTAMP(6))
            """, tenant, branch, code, actor, actor);
        return db.queryForObject("SELECT id FROM warehouses WHERE tenant_id=? AND branch_id=? AND code=?",
            Long.class, tenant, branch, code);
    }

    private long createServiceRequest(long tenant, String order, String actor, String requestKey) {
        db.update("""
            INSERT INTO service_requests(request_key,tenant_id,order_id,installation_id,subject,description,
                priority,status,assigned_to,created_by,created_by_actor,updated_by,updated_by_actor,created_at,updated_at)
            VALUES(?,?,?,NULL,'P008 service request','P008 tenant fixture','NORMAL','OPEN',?,?,'VENDOR',?,'VENDOR',
                CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """, requestKey, tenant, order, actor, actor, actor);
        return db.queryForObject("SELECT id FROM service_requests WHERE tenant_id=? AND request_key=?",
            Long.class, tenant, requestKey);
    }

    private long createSla(long tenant, long request) {
        Timestamp opened = Timestamp.from(Instant.now());
        Timestamp responseDue = Timestamp.from(Instant.now().plusSeconds(3600));
        Timestamp resolutionDue = Timestamp.from(Instant.now().plusSeconds(14400));
        db.update("""
            INSERT INTO service_case_sla(tenant_id,case_type,service_request_id,priority,response_target_minutes,
                resolution_target_minutes,opened_at,response_due_at,resolution_due_at,created_at,updated_at)
            VALUES(?,'SERVICE_REQUEST',?,'NORMAL',60,240,?,?,?,CURRENT_TIMESTAMP(6),CURRENT_TIMESTAMP(6))
            """, tenant, request, opened, responseDue, resolutionDue);
        return db.queryForObject("SELECT id FROM service_case_sla WHERE tenant_id=? AND service_request_id=?",
            Long.class, tenant, request);
    }

    private long createEscalationPolicy(long tenant, String actor) {
        db.update("""
            INSERT INTO service_sla_escalation_policies(tenant_id,case_type,priority,breach_type,escalation_level,
                after_minutes,recipient_role_key,enabled,created_by,updated_by,created_at,updated_at)
            VALUES(?,'SERVICE_REQUEST','NORMAL','RESPONSE',1,60,'SERVICE_MANAGER',TRUE,?,?,CURRENT_TIMESTAMP(6),CURRENT_TIMESTAMP(6))
            """, tenant, actor, actor);
        return db.queryForObject("""
            SELECT id FROM service_sla_escalation_policies WHERE tenant_id=? AND case_type='SERVICE_REQUEST'
                AND priority='NORMAL' AND breach_type='RESPONSE' AND escalation_level=1
            """, Long.class, tenant);
    }

    private static void rejects(String assertion, org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        assertThatThrownBy(operation)
            .as(assertion + " must be rejected by the tenant-owned schema")
            .isInstanceOf(DataAccessException.class)
            .satisfies(error -> {
                Throwable cause = error.getCause();
                while (cause != null && !(cause instanceof SQLException)) cause = cause.getCause();
                assertThat(cause).isInstanceOf(SQLException.class);
                var sql = (SQLException) cause;
                String state = sql.getSQLState();
                boolean integrityState = state != null && state.startsWith("23");
                boolean mysqlCheckConstraint = "HY000".equals(state) && sql.getErrorCode() == 3819;
                boolean mysqlTriggerSignal = "45000".equals(state) && sql.getErrorCode() == 1644;
                assertThat(integrityState || mysqlCheckConstraint || mysqlTriggerSignal)
                    .as("expected SQL integrity/check-constraint state, got SQLState=%s errorCode=%s",
                        state, sql.getErrorCode())
                    .isTrue();
            });
    }

    @Test
    void branchEmployeeAndPosStockLocationEdgesRejectForeignParentInsertUpdateAndTenantSubstitution() {
        long missingBranch = 9_872_888L;
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            9_872_889L, "p008-invalid-branch-employee@example.test",
            passwords.encode("p008-invalid-branch-password"));
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            9_872_890L, "p008-valid-branch-employee@example.test",
            passwords.encode("p008-valid-branch-password"));
        // FK-PROOF: employees_ibfk_1 same-tenant positive INSERT
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,?,?,TRUE)",
            "p008-valid-branch-employee@example.test", VENDOR_A_TENANT, VENDOR_A_BRANCH);
        // FK-PROOF: employees_ibfk_1 foreign-parent INSERT
        rejects("employee INSERT foreign branch parent", () -> db.update("""
            INSERT INTO employees(username,tenant_id,branch_id,enabled)
            VALUES('p008-invalid-branch-employee@example.test',?,?,TRUE)
            """, VENDOR_A_TENANT, VENDOR_B_BRANCH));
        // FK-PROOF: employees_ibfk_1 foreign-parent UPDATE
        rejects("employee UPDATE foreign branch parent", () -> db.update("""
            UPDATE employees SET branch_id=? WHERE tenant_id=? AND username=?
            """, VENDOR_B_BRANCH, VENDOR_A_TENANT, VENDOR_A));
        // FK-PROOF: employees_ibfk_1 tenant-substitution UPDATE
        rejects("employee UPDATE tenant substitution", () -> db.update("""
            UPDATE employees SET tenant_id=? WHERE tenant_id=? AND username=?
            """, VENDOR_B_TENANT, VENDOR_A_TENANT, VENDOR_A));

        long validBranch = 9_872_891L;
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(?,?,?)",
            validBranch, VENDOR_A_TENANT, "P008 valid stock-location branch");
        String stockLocation = """
            INSERT INTO pos_stock_locations(tenant_id,branch_id,stock_location_id,location_code,display_name,active)
            VALUES(?,?,?,?,?,TRUE)
            """;
        // FK-PROOF: fk_pos_stock_location_branch same-tenant positive INSERT
        db.update(stockLocation, VENDOR_A_TENANT, validBranch, validBranch,
            "POS_DEFAULT", "P008 valid branch location");
        // FK-PROOF: fk_pos_stock_location_branch foreign-parent INSERT
        rejects("POS stock location INSERT foreign branch parent", () -> db.update(stockLocation,
            VENDOR_A_TENANT, missingBranch, missingBranch, "POS_DEFAULT", "P008 foreign branch location"));
        // FK-PROOF: fk_pos_stock_location_branch foreign-parent UPDATE
        rejects("POS stock location UPDATE foreign branch parent", () -> db.update("""
            UPDATE pos_stock_locations SET branch_id=?,stock_location_id=?
            WHERE tenant_id=? AND branch_id=?
            """, VENDOR_B_BRANCH, VENDOR_B_BRANCH, VENDOR_A_TENANT, VENDOR_A_BRANCH));
        // FK-PROOF: fk_pos_stock_location_branch tenant-substitution UPDATE
        rejects("POS stock location UPDATE tenant substitution", () -> db.update("""
            UPDATE pos_stock_locations SET tenant_id=? WHERE tenant_id=? AND branch_id=?
            """, VENDOR_B_TENANT, VENDOR_A_TENANT, VENDOR_A_BRANCH));
    }

    @Test
    void cartItemAndWarehouseInventoryRelationshipsRejectForeignParentInsertAndUpdate() {
        String cartItem = "INSERT INTO cart_items(tenant_id,cart_id,product_id,quantity) VALUES(?,?,?,1)";
        db.update(cartItem, VENDOR_A_TENANT, CART_A, VENDOR_A_PRODUCT_ID);
        db.update(cartItem, VENDOR_B_TENANT, CART_B, VENDOR_B_PRODUCT_ID);
        rejects("cart item INSERT foreign cart parent", () -> db.update(cartItem,
            VENDOR_A_TENANT, CART_B, VENDOR_A_PRODUCT_ID));
        rejects("cart item INSERT foreign product parent", () -> db.update(cartItem,
            VENDOR_A_TENANT, CART_A, VENDOR_B_PRODUCT_ID));
        rejects("cart item INSERT orphan cart parent", () -> db.update(cartItem,
            VENDOR_A_TENANT, "p008-missing-cart", VENDOR_A_PRODUCT_ID));
        rejects("cart item UPDATE foreign cart parent", () -> db.update("""
            UPDATE cart_items SET cart_id=? WHERE tenant_id=? AND cart_id=? AND product_id=?
            """, CART_B, VENDOR_A_TENANT, CART_A, VENDOR_A_PRODUCT_ID));
        rejects("cart item UPDATE foreign product parent", () -> db.update("""
            UPDATE cart_items SET product_id=? WHERE tenant_id=? AND cart_id=? AND product_id=?
            """, VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, CART_A, VENDOR_A_PRODUCT_ID));
        rejects("cart item UPDATE tenant substitution", () -> db.update("""
            UPDATE cart_items SET tenant_id=? WHERE tenant_id=? AND cart_id=? AND product_id=?
            """, VENDOR_B_TENANT, VENDOR_A_TENANT, CART_A, VENDOR_A_PRODUCT_ID));

        long warehouseA = createWarehouse(VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, "P008-A-WH-FK");
        long warehouseB = createWarehouse(VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B, "P008-B-WH-FK");
        String warehouseStock = """
            INSERT INTO warehouse_inventory(tenant_id,warehouse_id,product_id,on_hand,reserved,damaged)
            VALUES(?,?,?,5,0,0)
            """;
        db.update(warehouseStock, VENDOR_A_TENANT, warehouseA, VENDOR_A_PRODUCT_ID);
        db.update(warehouseStock, VENDOR_B_TENANT, warehouseB, VENDOR_B_PRODUCT_ID);
        rejects("warehouse inventory INSERT foreign warehouse parent", () -> db.update(warehouseStock,
            VENDOR_A_TENANT, warehouseB, VENDOR_A_PRODUCT_ID));
        rejects("warehouse inventory INSERT foreign product parent", () -> db.update(warehouseStock,
            VENDOR_A_TENANT, warehouseA, VENDOR_B_PRODUCT_ID));
        rejects("warehouse inventory UPDATE foreign warehouse parent", () -> db.update("""
            UPDATE warehouse_inventory SET warehouse_id=?
            WHERE tenant_id=? AND warehouse_id=? AND product_id=?
            """, warehouseB, VENDOR_A_TENANT, warehouseA, VENDOR_A_PRODUCT_ID));
        rejects("warehouse inventory UPDATE foreign product parent", () -> db.update("""
            UPDATE warehouse_inventory SET product_id=?
            WHERE tenant_id=? AND warehouse_id=? AND product_id=?
            """, VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, warehouseA, VENDOR_A_PRODUCT_ID));
        rejects("warehouse inventory UPDATE tenant substitution", () -> db.update("""
            UPDATE warehouse_inventory SET tenant_id=?
            WHERE tenant_id=? AND warehouse_id=? AND product_id=?
            """, VENDOR_B_TENANT, VENDOR_A_TENANT, warehouseA, VENDOR_A_PRODUCT_ID));
    }

    @Test
    void roleAndEmployeeAssignmentsRejectForeignEmployeeRoleRegisterAndAuditActors() {
        String roleSql = """
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(?,?,?,TRUE,?,?)
            """;
        rejects("vendor role INSERT foreign creator", () -> db.update(roleSql,
            VENDOR_A_TENANT, "p008-invalid-created-by", "Invalid creator", VENDOR_B, VENDOR_A));
        rejects("vendor role INSERT foreign updater", () -> db.update(roleSql,
            VENDOR_A_TENANT, "p008-invalid-updated-by", "Invalid updater", VENDOR_A, VENDOR_B));
        db.update(roleSql, VENDOR_A_TENANT, "p008-valid-assignment-role", "Valid assignment role",
            VENDOR_A, VENDOR_A);
        long roleA = db.queryForObject("""
            SELECT id FROM vendor_roles WHERE tenant_id=? AND role_key=?
            """, Long.class, VENDOR_A_TENANT, "p008-valid-assignment-role");
        long roleB = db.queryForObject("""
            SELECT id FROM vendor_roles WHERE tenant_id=? AND role_key='p004-vendor-admin'
            """, Long.class, VENDOR_B_TENANT);
        rejects("vendor role UPDATE foreign creator", () -> db.update("""
            UPDATE vendor_roles SET created_by=? WHERE tenant_id=? AND id=?
            """, VENDOR_B, VENDOR_A_TENANT, roleA));
        rejects("vendor role UPDATE foreign updater", () -> db.update("""
            UPDATE vendor_roles SET updated_by=? WHERE tenant_id=? AND id=?
            """, VENDOR_B, VENDOR_A_TENANT, roleA));

        String roleAssignment = """
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by,revoked_by)
            VALUES(?,?,?,?,TRUE,?,?)
            """;
        rejects("employee role assignment INSERT foreign employee", () -> db.update(roleAssignment,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_B, roleA, VENDOR_A, null));
        rejects("employee role assignment INSERT foreign role", () -> db.update(roleAssignment,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, roleB, VENDOR_A, null));
        rejects("employee role assignment INSERT foreign assigner", () -> db.update(roleAssignment,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, roleA, VENDOR_B, null));
        rejects("employee role assignment INSERT foreign revoker", () -> db.update(roleAssignment,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, roleA, VENDOR_A, VENDOR_B));
        db.update(roleAssignment, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, roleA, VENDOR_A, null);
        // revoker is optional: NULL and a same-tenant employee are both valid.
        db.update("UPDATE employee_role_assignments SET active=FALSE,revoked_by=?,revoked_at=CURRENT_TIMESTAMP WHERE tenant_id=? AND username=? AND role_id=?",
            VENDOR_A, VENDOR_A_TENANT, VENDOR_A, roleA);
        assertThat(db.queryForObject("SELECT revoked_by FROM employee_role_assignments WHERE tenant_id=? AND username=? AND role_id=?",
            String.class, VENDOR_A_TENANT, VENDOR_A, roleA)).isEqualTo(VENDOR_A);
        db.update("UPDATE employee_role_assignments SET active=TRUE,revoked_by=NULL,revoked_at=NULL WHERE tenant_id=? AND username=? AND role_id=?",
            VENDOR_A_TENANT, VENDOR_A, roleA);
        assertThat(db.queryForObject("SELECT revoked_by FROM employee_role_assignments WHERE tenant_id=? AND username=? AND role_id=?",
            String.class, VENDOR_A_TENANT, VENDOR_A, roleA)).isNull();
        rejects("employee role assignment UPDATE foreign employee", () -> db.update("""
            UPDATE employee_role_assignments SET username=?
            WHERE tenant_id=? AND username=? AND role_id=?
            """, VENDOR_B, VENDOR_A_TENANT, VENDOR_A, roleA));
        rejects("employee role assignment UPDATE foreign role", () -> db.update("""
            UPDATE employee_role_assignments SET role_id=?
            WHERE tenant_id=? AND username=? AND role_id=?
            """, roleB, VENDOR_A_TENANT, VENDOR_A, roleA));
        rejects("employee role assignment UPDATE foreign assigner", () -> db.update("""
            UPDATE employee_role_assignments SET assigned_by=?
            WHERE tenant_id=? AND username=? AND role_id=?
            """, VENDOR_B, VENDOR_A_TENANT, VENDOR_A, roleA));
        rejects("employee role assignment UPDATE foreign revoker", () -> db.update("""
            UPDATE employee_role_assignments SET revoked_by=?
            WHERE tenant_id=? AND username=? AND role_id=?
            """, VENDOR_B, VENDOR_A_TENANT, VENDOR_A, roleA));
        rejects("employee role assignment UPDATE tenant substitution", () -> db.update("""
            UPDATE employee_role_assignments SET tenant_id=?
            WHERE tenant_id=? AND username=? AND role_id=?
            """, VENDOR_B_TENANT, VENDOR_A_TENANT, VENDOR_A, roleA));

        String registerAssignment = """
            INSERT INTO employee_register_assignments(tenant_id,branch_id,username,register_id,active,assigned_by,revoked_by)
            VALUES(?,?,?,?,TRUE,?,?)
            """;
        rejects("employee register assignment INSERT foreign employee", () -> db.update(registerAssignment,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_B, REGISTER_A, VENDOR_A, null));
        rejects("employee register assignment INSERT foreign register", () -> db.update(registerAssignment,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, REGISTER_B, VENDOR_A, null));
        rejects("employee register assignment INSERT foreign assigner", () -> db.update(registerAssignment,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, REGISTER_A, VENDOR_B, null));
        rejects("employee register assignment INSERT foreign revoker", () -> db.update(registerAssignment,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, REGISTER_A, VENDOR_A, VENDOR_B));
        db.update(registerAssignment, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, REGISTER_A, VENDOR_A, null);
        // The optional revoker has the same nullable / same-tenant contract.
        db.update("UPDATE employee_register_assignments SET active=FALSE,revoked_by=?,revoked_at=CURRENT_TIMESTAMP WHERE tenant_id=? AND username=? AND register_id=?",
            VENDOR_A, VENDOR_A_TENANT, VENDOR_A, REGISTER_A);
        assertThat(db.queryForObject("SELECT revoked_by FROM employee_register_assignments WHERE tenant_id=? AND username=? AND register_id=?",
            String.class, VENDOR_A_TENANT, VENDOR_A, REGISTER_A)).isEqualTo(VENDOR_A);
        db.update("UPDATE employee_register_assignments SET active=TRUE,revoked_by=NULL,revoked_at=NULL WHERE tenant_id=? AND username=? AND register_id=?",
            VENDOR_A_TENANT, VENDOR_A, REGISTER_A);
        assertThat(db.queryForObject("SELECT revoked_by FROM employee_register_assignments WHERE tenant_id=? AND username=? AND register_id=?",
            String.class, VENDOR_A_TENANT, VENDOR_A, REGISTER_A)).isNull();
        rejects("employee register assignment UPDATE foreign register", () -> db.update("""
            UPDATE employee_register_assignments SET register_id=?
            WHERE tenant_id=? AND username=? AND register_id=?
            """, REGISTER_B, VENDOR_A_TENANT, VENDOR_A, REGISTER_A));
        rejects("employee register assignment UPDATE foreign assigner", () -> db.update("""
            UPDATE employee_register_assignments SET assigned_by=?
            WHERE tenant_id=? AND username=? AND register_id=?
            """, VENDOR_B, VENDOR_A_TENANT, VENDOR_A, REGISTER_A));
        rejects("employee register assignment UPDATE foreign revoker", () -> db.update("""
            UPDATE employee_register_assignments SET revoked_by=?
            WHERE tenant_id=? AND username=? AND register_id=?
            """, VENDOR_B, VENDOR_A_TENANT, VENDOR_A, REGISTER_A));
        rejects("employee register assignment UPDATE tenant substitution", () -> db.update("""
            UPDATE employee_register_assignments SET tenant_id=?
            WHERE tenant_id=? AND username=? AND register_id=?
            """, VENDOR_B_TENANT, VENDOR_A_TENANT, VENDOR_A, REGISTER_A));
    }



    @Test
    void subscriptionEventsInvoicesAndPaymentsRejectForeignSubscriptionAndInvoiceParents() {
        Long subscriptionA = db.queryForObject(
            "SELECT id FROM tenant_subscriptions WHERE tenant_id=?", Long.class, VENDOR_A_TENANT);
        Long subscriptionB = db.queryForObject(
            "SELECT id FROM tenant_subscriptions WHERE tenant_id=?", Long.class, VENDOR_B_TENANT);

        String eventSql = """
            INSERT INTO subscription_events(tenant_id,subscription_id,old_status,new_status,actor_username,reason,occurred_at)
            VALUES(?, ?, NULL, 'ACTIVE', ?, 'P008 subscription ownership probe', CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_sub_event_subscription_owner same-tenant positive INSERT
        db.update(eventSql, VENDOR_A_TENANT, subscriptionA, VENDOR_A);
        db.update(eventSql, VENDOR_B_TENANT, subscriptionB, VENDOR_B);
        Long eventA = db.queryForObject("""
            SELECT id FROM subscription_events WHERE tenant_id=? AND subscription_id=?
            ORDER BY id DESC LIMIT 1
            """, Long.class, VENDOR_A_TENANT, subscriptionA);
        // FK-PROOF: fk_sub_event_subscription_owner foreign-parent INSERT
        rejects("subscription event INSERT foreign subscription", () -> db.update(
            eventSql, VENDOR_A_TENANT, subscriptionB, VENDOR_A));
        // FK-PROOF: fk_sub_event_subscription_owner foreign-parent UPDATE
        rejects("subscription event UPDATE foreign subscription", () -> db.update("""
            UPDATE subscription_events SET subscription_id=? WHERE tenant_id=? AND id=?
            """, subscriptionB, VENDOR_A_TENANT, eventA));
        // FK-PROOF: fk_sub_event_subscription_owner tenant-substitution UPDATE
        rejects("subscription event UPDATE tenant substitution", () -> db.update("""
            UPDATE subscription_events SET tenant_id=? WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_A_TENANT, eventA));

        String invoiceSql = """
            INSERT INTO subscription_invoices(tenant_id,subscription_id,invoice_number,
                billing_period_start,billing_period_end,currency,plan_snapshot,subtotal,tax_amount,total,
                status,due_at,issued_at)
            VALUES(?,?,?,'2026-01-01','2026-12-31','INR',CAST('{}' AS JSON),100.00,18.00,118.00,
                'OPEN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """;
        // FK-PROOF: fk_sub_invoice_subscription_owner same-tenant positive INSERT
        db.update(invoiceSql, VENDOR_A_TENANT, subscriptionA, "P008-SUB-A-INVOICE");
        db.update(invoiceSql, VENDOR_B_TENANT, subscriptionB, "P008-SUB-B-INVOICE");
        Long invoiceA = db.queryForObject("""
            SELECT id FROM subscription_invoices WHERE tenant_id=? AND invoice_number=?
            """, Long.class, VENDOR_A_TENANT, "P008-SUB-A-INVOICE");
        Long invoiceB = db.queryForObject("""
            SELECT id FROM subscription_invoices WHERE tenant_id=? AND invoice_number=?
            """, Long.class, VENDOR_B_TENANT, "P008-SUB-B-INVOICE");
        // FK-PROOF: fk_sub_invoice_subscription_owner foreign-parent INSERT
        rejects("subscription invoice INSERT foreign subscription", () -> db.update(
            invoiceSql, VENDOR_A_TENANT, subscriptionB, "P008-SUB-A-FOREIGN-INVOICE"));
        // FK-PROOF: fk_sub_invoice_subscription_owner foreign-parent UPDATE
        rejects("subscription invoice UPDATE foreign subscription", () -> db.update("""
            UPDATE subscription_invoices SET subscription_id=?
            WHERE tenant_id=? AND id=?
            """, subscriptionB, VENDOR_A_TENANT, invoiceA));
        // FK-PROOF: fk_sub_invoice_subscription_owner tenant-substitution UPDATE
        rejects("subscription invoice UPDATE tenant substitution", () -> db.update("""
            UPDATE subscription_invoices SET tenant_id=? WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_A_TENANT, invoiceA));

        String paymentSql = """
            INSERT INTO subscription_payments(tenant_id,subscription_invoice_id,provider,
                platform_merchant_reference,provider_payment_reference,idempotency_key,amount,currency,status)
            VALUES(?,?,'P008_TEST','P008_PLATFORM_MERCHANT',NULL,?,118.00,'INR','CREATED')
            """;
        // FK-PROOF: fk_sub_payment_invoice_owner same-tenant positive INSERT
        db.update(paymentSql, VENDOR_A_TENANT, invoiceA, "P008-SUB-A-PAYMENT");
        db.update(paymentSql, VENDOR_B_TENANT, invoiceB, "P008-SUB-B-PAYMENT");
        Long paymentA = db.queryForObject("""
            SELECT id FROM subscription_payments WHERE tenant_id=? AND idempotency_key=?
            """, Long.class, VENDOR_A_TENANT, "P008-SUB-A-PAYMENT");
        // FK-PROOF: fk_sub_payment_invoice_owner foreign-parent INSERT
        rejects("subscription payment INSERT foreign invoice", () -> db.update(
            paymentSql, VENDOR_A_TENANT, invoiceB, "P008-SUB-A-FOREIGN-PAYMENT"));
        // FK-PROOF: fk_sub_payment_invoice_owner foreign-parent UPDATE
        rejects("subscription payment UPDATE foreign invoice", () -> db.update("""
            UPDATE subscription_payments SET subscription_invoice_id=?
            WHERE tenant_id=? AND id=?
            """, invoiceB, VENDOR_A_TENANT, paymentA));
        // FK-PROOF: fk_sub_payment_invoice_owner tenant-substitution UPDATE
        rejects("subscription payment UPDATE tenant substitution", () -> db.update("""
            UPDATE subscription_payments SET tenant_id=? WHERE tenant_id=? AND id=?
            """, VENDOR_B_TENANT, VENDOR_A_TENANT, paymentA));
    }


}
