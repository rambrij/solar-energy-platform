package com.saumya.pos;

import com.saumya.pos.customer.internal.VendorCustomerRepository;
import com.saumya.pos.identity.CustomerAccess;
import com.saumya.pos.identity.AuthenticationService;
import com.saumya.pos.security.AuthorizationContext;
import com.saumya.pos.security.ActorSessionDetails;
import com.saumya.pos.inventory.InventoryService;
import com.saumya.pos.isolation.TenantIsolationFixture;
import com.saumya.pos.isolation.TenantIsolationFixture.Seed;
import com.saumya.pos.membership.VendorRoleService;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static com.saumya.pos.isolation.TenantIsolationFixture.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Focused P0-04 runtime proof. The wider POS integration suite complements
 * this fixture with HTTP, checkout, payment, receipt, return and export cases.
 */
@SpringBootTest(properties = {
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:pos;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}",
    "spring.datasource.password=${TEST_DB_PASSWORD:}",
    "checkout.cleanup-enabled=false"
})
@ActiveProfiles("test")
@TestPropertySource(properties = "payments.mock-enabled=true")
@Transactional
@DisplayName("P0-04 — Vendor and global customer isolation")
class P004TenantIsolationTest {
    @Autowired JdbcTemplate db;
    @Autowired PasswordEncoder passwords;
    @Autowired VendorRoleService roles;
    @Autowired CustomerAccess customers;
    @Autowired VendorCustomerRepository vendorCustomers;
    @Autowired InventoryService inventory;

    private Seed seed;

    @BeforeEach
    void seedTwoVendorsAndTwoCustomers() {
        seed = new TenantIsolationFixture(db, passwords).seed();
    }

    @AfterEach
    void clearActor() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Vendor A and Vendor B cannot list, read, update or deactivate each other's roles or employees")
    void vendorEmployeeAndRoleOperationsAreTenantScopedInBothDirections() {
        var aRoles = asVendorA(() -> roles.roles());
        var bRoles = asVendorB(() -> roles.roles());

        assertThat(aRoles).extracting(VendorRoleService.Role::id).containsExactly(seed.vendorARoleId());
        assertThat(bRoles).extracting(VendorRoleService.Role::id).containsExactly(seed.vendorBRoleId());
        assertThat(asVendorA(() -> roles.employees()))
            .extracting(VendorRoleService.Employee::username).containsExactly(VENDOR_A);
        assertThat(asVendorB(() -> roles.employees()))
            .extracting(VendorRoleService.Employee::username).containsExactly(VENDOR_B);

        notFound(() -> asVendorA(() -> roles.role(seed.vendorBRoleId())));
        notFound(() -> asVendorB(() -> roles.role(seed.vendorARoleId())));
        notFound(() -> asVendorA(() -> roles.update(
            seed.vendorBRoleId(), 0, "Forged Vendor B Role", List.of("ROLE_VIEW"), "P004 cross-tenant probe")));
        notFound(() -> asVendorB(() -> roles.update(
            seed.vendorARoleId(), 0, "Forged Vendor A Role", List.of("ROLE_VIEW"), "P004 cross-tenant probe")));
        notFound(() -> asVendorA(() -> {
            roles.deactivate(seed.vendorBRoleId(), "P004 cross-tenant probe");
            return null;
        }));
        notFound(() -> asVendorB(() -> {
            roles.deactivate(seed.vendorARoleId(), "P004 cross-tenant probe");
            return null;
        }));

        // Employee targets are tenant-scoped independently of the supplied
        // username, role ID, branch ID or register ID.
        notFound(() -> asVendorA(() -> roles.effectivePermissions(VENDOR_B)));
        notFound(() -> asVendorB(() -> roles.effectivePermissions(VENDOR_A)));
        notFound(() -> asVendorA(() -> roles.assignRoles(
            VENDOR_B, List.of(seed.vendorARoleId()), "P004 cross-tenant probe")));
        notFound(() -> asVendorB(() -> roles.assignRoles(
            VENDOR_A, List.of(seed.vendorBRoleId()), "P004 cross-tenant probe")));
        notFound(() -> asVendorA(() -> roles.updateBranch(
            VENDOR_B, VENDOR_A_BRANCH, "P004 cross-tenant probe")));
        notFound(() -> asVendorB(() -> roles.updateBranch(
            VENDOR_A, VENDOR_B_BRANCH, "P004 cross-tenant probe")));
        notFound(() -> asVendorA(() -> roles.assignRegisters(
            VENDOR_B, List.of(), "P004 cross-tenant probe")));
        notFound(() -> asVendorB(() -> roles.assignRegisters(
            VENDOR_A, List.of(), "P004 cross-tenant probe")));
        notFound(() -> asVendorA(() -> {
            roles.disableEmployee(VENDOR_B, "P004 cross-tenant probe");
            return null;
        }));
        notFound(() -> asVendorB(() -> {
            roles.disableEmployee(VENDOR_A, "P004 cross-tenant probe");
            return null;
        }));

        assertThat(db.queryForObject(
            "SELECT display_name FROM vendor_roles WHERE tenant_id=? AND id=?",
            String.class, VENDOR_A_TENANT, seed.vendorARoleId())).isEqualTo("P004 Vendor A Admin");
        assertThat(db.queryForObject(
            "SELECT display_name FROM vendor_roles WHERE tenant_id=? AND id=?",
            String.class, VENDOR_B_TENANT, seed.vendorBRoleId())).isEqualTo("P004 Vendor B Admin");
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM vendor_access_audit_events WHERE tenant_id=? AND resource_id=?",
            Integer.class, VENDOR_A_TENANT, Long.toString(seed.vendorARoleId()))).isZero();
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM vendor_access_audit_events WHERE tenant_id=? AND resource_id=?",
            Integer.class, VENDOR_B_TENANT, Long.toString(seed.vendorBRoleId()))).isZero();
    }

    @Test
    @DisplayName("Customer identity and profile ownership come only from the authenticated customer")
    void customerIdentityCannotBeSubstitutedWithAnotherUsernameOrProfileId() {
        assertThat(asCustomerA(() -> customers.resolve(CUSTOMER_A))).isEqualTo(CUSTOMER_A_ID);
        assertThat(asCustomerB(() -> customers.resolve(CUSTOMER_B))).isEqualTo(CUSTOMER_B_ID);

        forbidden(() -> asCustomerA(() -> customers.resolve(CUSTOMER_B)));
        forbidden(() -> asCustomerB(() -> customers.resolve(CUSTOMER_A)));
        notFound(() -> asCustomerA(() -> {
            customers.lock(CUSTOMER_B_ID);
            return null;
        }));
        notFound(() -> asCustomerB(() -> {
            customers.lock(CUSTOMER_A_ID);
            return null;
        }));

        asCustomerA(() -> { customers.lock(CUSTOMER_A_ID); return null; });
        asCustomerB(() -> { customers.lock(CUSTOMER_B_ID); return null; });

        forbidden(() -> asVendorA(() -> customers.resolve(CUSTOMER_A)));
        forbidden(() -> asVendorB(() -> customers.resolve(CUSTOMER_B)));
        forbidden(() -> asCustomerA(() -> roles.roles()));

        // Customer A is one global identity with two independent vendor links;
        // Vendor A cannot substitute Customer B's Vendor B-only relationship.
        assertThat(vendorCustomers.existsByTenantAndCustomer(VENDOR_A_TENANT, CUSTOMER_A_ID)).isTrue();
        assertThat(vendorCustomers.existsByTenantAndCustomer(VENDOR_B_TENANT, CUSTOMER_A_ID)).isTrue();
        assertThat(vendorCustomers.existsByTenantAndCustomer(VENDOR_A_TENANT, CUSTOMER_B_ID)).isFalse();
        assertThat(vendorCustomers.existsByTenantAndCustomer(VENDOR_B_TENANT, CUSTOMER_B_ID)).isTrue();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM tenant_customers WHERE tenant_id IN (?,?)",
            Integer.class,VENDOR_A_TENANT,VENDOR_B_TENANT)).isEqualTo(3);
    }

    @Test
    @DisplayName("Forged tenant and resource identifiers cannot read or mutate another vendor's inventory")
    void inventoryScopeAndCompositeDatabaseOwnershipRejectCrossTenantProbesWithoutSideEffects() {
        assertThat(asVendorA(() -> inventory.atBranch(
            VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID))).isEqualTo(5);
        assertThat(asVendorB(() -> inventory.atBranch(
            VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B_PRODUCT_ID))).isEqualTo(7);

        forbidden(() -> asVendorA(() -> inventory.atBranch(
            VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B_PRODUCT_ID)));
        forbidden(() -> asVendorB(() -> inventory.atBranch(
            VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID)));
        forbidden(() -> asVendorA(() -> {
            inventory.issue(VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B_PRODUCT_ID, 1);
            return null;
        }));
        forbidden(() -> asVendorB(() -> {
            inventory.issue(VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID, 1);
            return null;
        }));

        // A foreign product ID under the caller's authenticated tenant returns
        // the same zero aggregate as any absent stock row, not foreign metadata.
        assertThat(asVendorA(() -> inventory.atBranch(
            VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_B_PRODUCT_ID))).isZero();
        assertThat(asVendorB(() -> inventory.atBranch(
            VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_A_PRODUCT_ID))).isZero();

        assertThatThrownBy(() -> db.update(
            "INSERT INTO inventory(tenant_id,branch_id,product_id,quantity) VALUES(?,?,?,99)",
            VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_B_PRODUCT_ID))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(
            "INSERT INTO inventory(tenant_id,branch_id,product_id,quantity) VALUES(?,?,?,99)",
            VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_A_PRODUCT_ID))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(?,?,?, ?,TRUE,?)
            """, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A,
            seed.vendorBRoleId(), VENDOR_A))
            .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(db.queryForObject(
            "SELECT quantity FROM inventory WHERE tenant_id=? AND branch_id=? AND product_id=?",
            Integer.class, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID)).isEqualTo(5);
        assertThat(db.queryForObject(
            "SELECT quantity FROM inventory WHERE tenant_id=? AND branch_id=? AND product_id=?",
            Integer.class, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B_PRODUCT_ID)).isEqualTo(7);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory WHERE quantity=99 AND tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isZero();
    }

    @Test
    @DisplayName("A vendor cannot use another branch in the same tenant to read or mutate inventory")
    void sameTenantWrongBranchInventoryIsDeniedBeforeRepositoryAccessAndLeavesStockUnchanged() {
        long secondBranch = 9_881_101L;
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(?,?,?)",
            secondBranch, VENDOR_A_TENANT, "P004 Vendor A Second Branch");
        db.update("""
            INSERT INTO pos_stock_locations(tenant_id,branch_id,stock_location_id,location_code,display_name,active)
            VALUES(?,?,?,'POS_DEFAULT','P004 Vendor A Second Branch POS stock room',TRUE)
            """, VENDOR_A_TENANT, secondBranch, secondBranch);
        db.update("INSERT INTO inventory(tenant_id,branch_id,product_id,quantity) VALUES(?,?,?,3)",
            VENDOR_A_TENANT, secondBranch, VENDOR_A_PRODUCT_ID);

        forbidden(() -> asVendorA(() -> inventory.atBranch(
            VENDOR_A_TENANT, secondBranch, VENDOR_A_PRODUCT_ID)));
        forbidden(() -> asVendorA(() -> {
            inventory.issue(VENDOR_A_TENANT, secondBranch, VENDOR_A_PRODUCT_ID, 1);
            return null;
        }));

        assertThat(db.queryForObject(
            "SELECT quantity FROM inventory WHERE tenant_id=? AND branch_id=? AND product_id=?",
            Integer.class, VENDOR_A_TENANT, secondBranch, VENDOR_A_PRODUCT_ID)).isEqualTo(3);
    }


    @Test
    @DisplayName("Critical tenant-owned child tables reject cross-tenant, orphan, null-scope and duplicate writes")
    void criticalTenantChildFamiliesEnforceDatabaseOwnershipInBothDirections() {
        // A branch and stock location are separate tenant-owned parents.
        // Keep a real same-tenant branch without a POS stock location so the
        // inventory/register probes distinguish the two composite relationships.
        long stocklessBranch = 9_881_120L;
        long foreignBranch = 9_881_119L;
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(?,?,?)",
            stocklessBranch, VENDOR_A_TENANT, "P004 stockless branch");
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(?,?,?)",
            foreignBranch, VENDOR_B_TENANT, "P004 foreign branch");

        assertThatThrownBy(() -> db.update(
            "UPDATE employees SET branch_id=? WHERE tenant_id=? AND username=?",
            foreignBranch, VENDOR_A_TENANT, VENDOR_A))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update("""
            UPDATE pos_stock_locations SET branch_id=?,stock_location_id=?
            WHERE tenant_id=? AND branch_id=?
            """, foreignBranch, foreignBranch, VENDOR_A_TENANT, VENDOR_A_BRANCH))
            .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> db.update(
            "UPDATE inventory SET branch_id=? WHERE tenant_id=? AND branch_id=? AND product_id=?",
            stocklessBranch, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(
            "UPDATE inventory SET product_id=? WHERE tenant_id=? AND branch_id=? AND product_id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID))
            .isInstanceOf(DataIntegrityViolationException.class);

        long registerWithoutStockLocation = 9_881_121L;
        db.update("INSERT INTO registers(id,tenant_id,branch_id) VALUES(?,?,?)",
            registerWithoutStockLocation, VENDOR_A_TENANT, VENDOR_A_BRANCH);
        assertThatThrownBy(() -> db.update("INSERT INTO registers(id,tenant_id,branch_id) VALUES(?,?,?)",
            9_881_122L, VENDOR_A_TENANT, stocklessBranch))
            .as("register insert requires an owned POS stock location")
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(
            "UPDATE registers SET branch_id=? WHERE tenant_id=? AND id=?",
            stocklessBranch, VENDOR_A_TENANT, registerWithoutStockLocation))
            .isInstanceOf(DataIntegrityViolationException.class);

        // Product SKU uniqueness is tenant-scoped: the same SKU may exist in
        // another vendor, but a duplicate inside the owning tenant is rejected.
        db.update("""
            INSERT INTO products(id,tenant_id,sku,barcode,name,price,tax_rate,published)
            VALUES(?,?,?,?,?,100,0,TRUE)
            """, 9_871_403L, VENDOR_B_TENANT, "P004-A-ITEM", null, "Vendor B reused SKU");
        assertThatThrownBy(() -> db.update("""
            INSERT INTO products(id,tenant_id,sku,barcode,name,price,tax_rate,published)
            VALUES(?,?,?,?,?,100,0,TRUE)
            """, 9_871_404L, VENDOR_A_TENANT, "P004-A-ITEM", null, "Vendor A duplicate SKU"))
            .isInstanceOf(DataIntegrityViolationException.class);

        String cartA = "p004-cart-a";
        String cartB = "p004-cart-b";
        db.update("INSERT INTO carts(id,tenant_id,customer_id,state) VALUES(?,?,?,'ACTIVE')",
            cartA, VENDOR_A_TENANT, CUSTOMER_A_ID);
        db.update("INSERT INTO carts(id,tenant_id,customer_id,state) VALUES(?,?,?,'ACTIVE')",
            cartB, VENDOR_B_TENANT, CUSTOMER_B_ID);
        // FK-PROOF: cart_items_ibfk_1 same-tenant positive INSERT
        // FK-PROOF: cart_items_ibfk_2 same-tenant positive INSERT
        db.update("""
            INSERT INTO cart_items(tenant_id,cart_id,product_id,quantity) VALUES(?,?,?,1)
            """, VENDOR_A_TENANT, cartA, VENDOR_A_PRODUCT_ID);
        db.update("""
            INSERT INTO cart_items(tenant_id,cart_id,product_id,quantity) VALUES(?,?,?,1)
            """, VENDOR_B_TENANT, cartB, VENDOR_B_PRODUCT_ID);

        // A child must belong to both its tenant-scoped cart and its
        // tenant-scoped product. Global customer identity does not weaken either FK.
        // FK-PROOF: cart_items_ibfk_2 foreign-parent INSERT; cart edge remains valid
        assertThatThrownBy(() -> db.update("""
            INSERT INTO cart_items(tenant_id,cart_id,product_id,quantity) VALUES(?,?,?,1)
            """, VENDOR_A_TENANT, cartA, VENDOR_B_PRODUCT_ID))
            .isInstanceOf(DataIntegrityViolationException.class);
        // FK-PROOF: cart_items_ibfk_1 foreign-parent INSERT; product edge remains valid
        assertThatThrownBy(() -> db.update("""
            INSERT INTO cart_items(tenant_id,cart_id,product_id,quantity) VALUES(?,?,?,1)
            """, VENDOR_A_TENANT, cartB, VENDOR_A_PRODUCT_ID))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update("""
            INSERT INTO cart_items(tenant_id,cart_id,product_id,quantity) VALUES(?,?,?,1)
            """, VENDOR_A_TENANT, "p004-missing-cart", VENDOR_A_PRODUCT_ID))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update("""
            INSERT INTO cart_items(tenant_id,cart_id,product_id,quantity) VALUES(?,?,?,1)
            """, new Object[] {null, cartA, VENDOR_A_PRODUCT_ID}))
            .isInstanceOf(DataIntegrityViolationException.class);
        // FK-PROOF: cart_items_ibfk_1 foreign-parent UPDATE
        assertThatThrownBy(() -> db.update(
            "UPDATE cart_items SET cart_id=? WHERE tenant_id=? AND product_id=?",
            cartB, VENDOR_A_TENANT, VENDOR_A_PRODUCT_ID))
            .isInstanceOf(DataIntegrityViolationException.class);
        // FK-PROOF: cart_items_ibfk_2 foreign-parent UPDATE
        assertThatThrownBy(() -> db.update(
            "UPDATE cart_items SET product_id=? WHERE tenant_id=? AND cart_id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, cartA))
            .isInstanceOf(DataIntegrityViolationException.class);
        // Tenant substitution keeps the other composite parent valid so
        // each failure is attributable to the FK named by the marker.
        // FK-PROOF: cart_items_ibfk_1 tenant-substitution UPDATE
        assertThatThrownBy(() -> db.update(
            "UPDATE cart_items SET tenant_id=?,product_id=? WHERE tenant_id=? AND cart_id=? AND product_id=?",
            VENDOR_B_TENANT, VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, cartA, VENDOR_A_PRODUCT_ID))
            .as("cart_items_ibfk_1 rejects tenant substitution while product ownership remains valid")
            .isInstanceOf(DataIntegrityViolationException.class);
        // FK-PROOF: cart_items_ibfk_2 tenant-substitution UPDATE
        assertThatThrownBy(() -> db.update(
            "UPDATE cart_items SET tenant_id=?,cart_id=? WHERE tenant_id=? AND cart_id=? AND product_id=?",
            VENDOR_B_TENANT, cartB, VENDOR_A_TENANT, cartA, VENDOR_A_PRODUCT_ID))
            .as("cart_items_ibfk_2 rejects tenant substitution while cart ownership remains valid")
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update("""
            INSERT INTO cart_items(tenant_id,cart_id,product_id,quantity) VALUES(?,?,?,1)
            """, VENDOR_A_TENANT, cartA, VENDOR_A_PRODUCT_ID))
            .isInstanceOf(DataIntegrityViolationException.class);

        String orderA = "p004-order-a";
        String orderB = "p004-order-b";
        db.update("""
            INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,request_hash,total,tax_invoice)
            VALUES(?,?,?,'ONLINE',?,?,100.00,FALSE)
            """, orderA, VENDOR_A_TENANT, CUSTOMER_A_ID, "p004-order-a-key", "a".repeat(64));
        db.update("""
            INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,request_hash,total,tax_invoice)
            VALUES(?,?,?,'ONLINE',?,?,200.00,FALSE)
            """, orderB, VENDOR_B_TENANT, CUSTOMER_B_ID, "p004-order-b-key", "b".repeat(64));

        // Financial records must remain attached to the vendor-owned order in both tenants.
        // FK-PROOF: vendor_payment_attempts_ibfk_1 same-tenant positive INSERT
        String insertPaymentAttempt = """
            INSERT INTO vendor_payment_attempts
                (id,tenant_id,order_id,method,merchant_account,state,amount,created_at,confirmed_at,
                 origin,idempotency_key,request_hash,payment_mode,provider_key,order_total)
            VALUES(?,?,?,'UPI',?,'CONFIRMED',100.00,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,
                   'ONLINE_MOCK',?,?,'MOCK','MOCK',100.00)
            """;
        db.update(insertPaymentAttempt,"p004-payment-a",VENDOR_A_TENANT,orderA,
            "mock-vendor-"+VENDOR_A_TENANT,"p004-payment-a-key","d".repeat(64));
        db.update(insertPaymentAttempt,"p004-payment-b",VENDOR_B_TENANT,orderB,
            "mock-vendor-"+VENDOR_B_TENANT,"p004-payment-b-key","e".repeat(64));
        // FK-PROOF: vendor_payment_attempts_ibfk_1 foreign-parent INSERT
        assertThatThrownBy(() -> db.update(insertPaymentAttempt,"p004-payment-a-foreign",VENDOR_A_TENANT,orderB,
            "mock-vendor-"+VENDOR_A_TENANT,"p004-payment-a-foreign-key","f".repeat(64)))
            .isInstanceOf(DataIntegrityViolationException.class);
        // FK-PROOF: vendor_payment_attempts_ibfk_1 foreign-parent UPDATE
        assertThatThrownBy(() -> db.update(
            "UPDATE vendor_payment_attempts SET order_id=? WHERE tenant_id=? AND id=?",
            orderB, VENDOR_A_TENANT, "p004-payment-a"))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(insertPaymentAttempt,"p004-payment-b-foreign",VENDOR_B_TENANT,orderA,
            "mock-vendor-"+VENDOR_B_TENANT,"p004-payment-b-foreign-key","g".repeat(64)))
            .isInstanceOf(DataIntegrityViolationException.class);

        // FK-PROOF: vendor_invoices_ibfk_1 same-tenant positive INSERT
        String insertVendorInvoice = """
            INSERT INTO vendor_invoices(tenant_id,order_id,invoice_number,seller_name,outlet_name,total)
            VALUES(?,?,?,?,?,100.00)
            """;
        db.update(insertVendorInvoice,VENDOR_A_TENANT,orderA,"P004-A-INVOICE","Vendor A","Outlet A");
        db.update(insertVendorInvoice,VENDOR_B_TENANT,orderB,"P004-B-INVOICE","Vendor B","Outlet B");
        // FK-PROOF: vendor_invoices_ibfk_1 foreign-parent INSERT
        assertThatThrownBy(() -> db.update(insertVendorInvoice,VENDOR_A_TENANT,orderB,
            "P004-A-FOREIGN-INVOICE","Vendor A","Outlet A"))
            .isInstanceOf(DataIntegrityViolationException.class);
        // FK-PROOF: vendor_invoices_ibfk_1 foreign-parent UPDATE
        assertThatThrownBy(() -> db.update(
            "UPDATE vendor_invoices SET order_id=? WHERE tenant_id=? AND invoice_number=?",
            orderB, VENDOR_A_TENANT, "P004-A-INVOICE"))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(insertVendorInvoice,VENDOR_B_TENANT,orderA,
            "P004-B-FOREIGN-INVOICE","Vendor B","Outlet B"))
            .isInstanceOf(DataIntegrityViolationException.class);
        // FK-PROOF: vendor_payment_attempts_ibfk_1 tenant-substitution UPDATE
        assertThatThrownBy(() -> db.update(
            "UPDATE vendor_payment_attempts SET tenant_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, "p004-payment-a"))
            .as("payment attempt tenant substitution must not detach its order")
            .isInstanceOf(DataIntegrityViolationException.class);
        // FK-PROOF: vendor_invoices_ibfk_1 tenant-substitution UPDATE
        assertThatThrownBy(() -> db.update(
            "UPDATE vendor_invoices SET tenant_id=? WHERE tenant_id=? AND invoice_number=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, "P004-A-INVOICE"))
            .as("invoice tenant substitution must not detach its order")
            .isInstanceOf(DataIntegrityViolationException.class);

        // FK-PROOF: order_items_ibfk_1 same-tenant positive INSERT
        // FK-PROOF: order_items_ibfk_2 same-tenant positive INSERT
        String insertOrderItem = """
            INSERT INTO order_items
                (tenant_id,order_id,product_id,name,quantity,price,tax_rate,tax,total,
                 list_price,discount,discount_percent,manual_discount)
            VALUES(?,?,?,?,1,100.00,0.00,0.00,100.00,100.00,0.00,0.00,0.00)
            """;
        db.update(insertOrderItem, VENDOR_A_TENANT, orderA, VENDOR_A_PRODUCT_ID, "Vendor A item");
        db.update(insertOrderItem, VENDOR_B_TENANT, orderB, VENDOR_B_PRODUCT_ID, "Vendor B item");

        // FK-PROOF: order_items_ibfk_2 foreign-parent INSERT; the order edge remains valid
        assertThatThrownBy(() -> db.update(insertOrderItem,
            VENDOR_A_TENANT, orderA, VENDOR_B_PRODUCT_ID, "Foreign product"))
            .isInstanceOf(DataIntegrityViolationException.class);
        // FK-PROOF: order_items_ibfk_1 foreign-parent INSERT; the product edge remains valid
        assertThatThrownBy(() -> db.update(insertOrderItem,
            VENDOR_A_TENANT, orderB, VENDOR_A_PRODUCT_ID, "Foreign order"))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(insertOrderItem,
            VENDOR_A_TENANT, "p004-missing-order", VENDOR_A_PRODUCT_ID, "Orphan order"))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update("""
            INSERT INTO order_items
                (tenant_id,order_id,product_id,name,quantity,price,tax_rate,tax,total,
                 list_price,discount,discount_percent,manual_discount)
            VALUES(NULL,?,?,?,1,100.00,0.00,0.00,100.00,100.00,0.00,0.00,0.00)
            """, orderA, VENDOR_A_PRODUCT_ID, "Null tenant"))
            .isInstanceOf(DataIntegrityViolationException.class);
        // FK-PROOF: order_items_ibfk_1 foreign-parent UPDATE
        assertThatThrownBy(() -> db.update(
            "UPDATE order_items SET order_id=? WHERE tenant_id=? AND order_id=? AND product_id=?",
            orderB, VENDOR_A_TENANT, orderA, VENDOR_A_PRODUCT_ID))
            .isInstanceOf(DataIntegrityViolationException.class);
        // FK-PROOF: order_items_ibfk_2 foreign-parent UPDATE
        assertThatThrownBy(() -> db.update(
            "UPDATE order_items SET product_id=? WHERE tenant_id=? AND order_id=? AND product_id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, orderA, VENDOR_A_PRODUCT_ID))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(insertOrderItem,
            VENDOR_A_TENANT, orderA, VENDOR_A_PRODUCT_ID, "Duplicate order item"))
            .isInstanceOf(DataIntegrityViolationException.class);
        // Keep the sibling FK valid while substituting tenant so each
        // tenant-qualified relationship is independently responsible.
        // FK-PROOF: order_items_ibfk_1 tenant-substitution UPDATE
        assertThatThrownBy(() -> db.update(
            "UPDATE order_items SET tenant_id=?,product_id=? WHERE tenant_id=? AND order_id=? AND product_id=?",
            VENDOR_B_TENANT, VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, orderA, VENDOR_A_PRODUCT_ID))
            .as("order_items_ibfk_1 rejects tenant substitution while product ownership remains valid")
            .isInstanceOf(DataIntegrityViolationException.class);
        // FK-PROOF: order_items_ibfk_2 tenant-substitution UPDATE
        assertThatThrownBy(() -> db.update(
            "UPDATE order_items SET tenant_id=?,order_id=? WHERE tenant_id=? AND order_id=? AND product_id=?",
            VENDOR_B_TENANT, orderB, VENDOR_A_TENANT, orderA, VENDOR_A_PRODUCT_ID))
            .as("order_items_ibfk_2 rejects tenant substitution while order ownership remains valid")
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(
            "UPDATE order_items SET tenant_id=? WHERE tenant_id=? AND order_id=? AND product_id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, orderA, VENDOR_A_PRODUCT_ID))
            .as("order line tenant substitution must not detach its order or product")
            .isInstanceOf(DataIntegrityViolationException.class);

        db.update("""
            INSERT INTO warehouses
                (tenant_id,branch_id,code,name,active,created_by,updated_by,created_at,updated_at)
            VALUES(?,?,?, ?,TRUE,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """, VENDOR_A_TENANT, VENDOR_A_BRANCH, "P004-WH-A", "Vendor A warehouse", VENDOR_A, VENDOR_A);
        db.update("""
            INSERT INTO warehouses
                (tenant_id,branch_id,code,name,active,created_by,updated_by,created_at,updated_at)
            VALUES(?,?,?, ?,TRUE,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """, VENDOR_B_TENANT, VENDOR_B_BRANCH, "P004-WH-B", "Vendor B warehouse", VENDOR_B, VENDOR_B);
        assertThatThrownBy(() -> db.update("""
            INSERT INTO warehouses(tenant_id,branch_id,code,name,active,created_by,updated_by,created_at,updated_at)
            VALUES(?,?,?,'P004 invalid foreign branch',TRUE,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """, VENDOR_A_TENANT, VENDOR_B_BRANCH, "P004-WH-FOREIGN-BRANCH", VENDOR_A, VENDOR_A))
            .as("warehouse branch parent is tenant-scoped")
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update("""
            INSERT INTO warehouses(tenant_id,branch_id,code,name,active,created_by,updated_by,created_at,updated_at)
            VALUES(?,?,?,'P004 invalid foreign creator',TRUE,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """, VENDOR_A_TENANT, VENDOR_A_BRANCH, "P004-WH-FOREIGN-CREATOR", VENDOR_B, VENDOR_A))
            .as("warehouse creator must belong to the tenant")
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update("""
            INSERT INTO warehouses(tenant_id,branch_id,code,name,active,created_by,updated_by,created_at,updated_at)
            VALUES(?,?,?,'P004 invalid foreign updater',TRUE,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """, VENDOR_A_TENANT, VENDOR_A_BRANCH, "P004-WH-FOREIGN-UPDATER", VENDOR_A, VENDOR_B))
            .as("warehouse updater must belong to the tenant")
            .isInstanceOf(DataIntegrityViolationException.class);
        Long warehouseA = db.queryForObject(
            "SELECT id FROM warehouses WHERE tenant_id=? AND code='P004-WH-A'", Long.class, VENDOR_A_TENANT);
        Long warehouseB = db.queryForObject(
            "SELECT id FROM warehouses WHERE tenant_id=? AND code='P004-WH-B'", Long.class, VENDOR_B_TENANT);
        assertThatThrownBy(() -> db.update(
            "UPDATE warehouses SET tenant_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, warehouseA))
            .as("warehouse tenant substitution must not detach its branch and employee parents")
            .isInstanceOf(DataIntegrityViolationException.class);

        String insertWarehouseStock = """
            INSERT INTO warehouse_inventory(tenant_id,warehouse_id,product_id,on_hand,reserved,damaged)
            VALUES(?,?,?,10,0,0)
            """;
        // FK-PROOF: fk_warehouse_inventory_warehouse same-tenant positive INSERT
        // FK-PROOF: fk_warehouse_inventory_product same-tenant positive INSERT
        db.update(insertWarehouseStock, VENDOR_A_TENANT, warehouseA, VENDOR_A_PRODUCT_ID);
        db.update(insertWarehouseStock, VENDOR_B_TENANT, warehouseB, VENDOR_B_PRODUCT_ID);
        // FK-PROOF: fk_warehouse_inventory_warehouse foreign-parent INSERT
        assertThatThrownBy(() -> db.update(insertWarehouseStock,
            VENDOR_A_TENANT, warehouseB, VENDOR_A_PRODUCT_ID))
            .isInstanceOf(DataIntegrityViolationException.class);
        // FK-PROOF: fk_warehouse_inventory_product foreign-parent INSERT
        assertThatThrownBy(() -> db.update(insertWarehouseStock,
            VENDOR_A_TENANT, warehouseA, VENDOR_B_PRODUCT_ID))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(insertWarehouseStock,
            VENDOR_A_TENANT, 9_879_999L, VENDOR_A_PRODUCT_ID))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update("""
            INSERT INTO warehouse_inventory(tenant_id,warehouse_id,product_id,on_hand,reserved,damaged)
            VALUES(NULL,?,?,10,0,0)
            """, warehouseA, VENDOR_A_PRODUCT_ID))
            .isInstanceOf(DataIntegrityViolationException.class);
        // FK-PROOF: fk_warehouse_inventory_warehouse foreign-parent UPDATE
        assertThatThrownBy(() -> db.update(
            "UPDATE warehouse_inventory SET warehouse_id=? WHERE tenant_id=? AND warehouse_id=? AND product_id=?",
            warehouseB, VENDOR_A_TENANT, warehouseA, VENDOR_A_PRODUCT_ID))
            .isInstanceOf(DataIntegrityViolationException.class);
        // FK-PROOF: fk_warehouse_inventory_product foreign-parent UPDATE
        assertThatThrownBy(() -> db.update(
            "UPDATE warehouse_inventory SET product_id=? WHERE tenant_id=? AND warehouse_id=? AND product_id=?",
            VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, warehouseA, VENDOR_A_PRODUCT_ID))
            .isInstanceOf(DataIntegrityViolationException.class);
        // Tenant substitution probes keep the sibling parent valid.
        // FK-PROOF: fk_warehouse_inventory_warehouse tenant-substitution UPDATE
        assertThatThrownBy(() -> db.update(
            "UPDATE warehouse_inventory SET tenant_id=?,product_id=? WHERE tenant_id=? AND warehouse_id=? AND product_id=?",
            VENDOR_B_TENANT, VENDOR_B_PRODUCT_ID, VENDOR_A_TENANT, warehouseA, VENDOR_A_PRODUCT_ID))
            .as("warehouse_inventory warehouse FK rejects tenant substitution independently")
            .isInstanceOf(DataIntegrityViolationException.class);
        // FK-PROOF: fk_warehouse_inventory_product tenant-substitution UPDATE
        assertThatThrownBy(() -> db.update(
            "UPDATE warehouse_inventory SET tenant_id=?,warehouse_id=? WHERE tenant_id=? AND warehouse_id=? AND product_id=?",
            VENDOR_B_TENANT, warehouseB, VENDOR_A_TENANT, warehouseA, VENDOR_A_PRODUCT_ID))
            .as("warehouse_inventory product FK rejects tenant substitution independently")
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(insertWarehouseStock,
            VENDOR_A_TENANT, warehouseA, VENDOR_A_PRODUCT_ID))
            .isInstanceOf(DataIntegrityViolationException.class);

        // Pre-existing inventory rows and all positive controls remain intact
        // after the rejected statements; no failed write leaves a partial child.
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM cart_items WHERE (tenant_id=? AND cart_id=?) OR (tenant_id=? AND cart_id=?)",
            Integer.class, VENDOR_A_TENANT, cartA, VENDOR_B_TENANT, cartB)).isEqualTo(2);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM order_items WHERE (tenant_id=? AND order_id=?) OR (tenant_id=? AND order_id=?)",
            Integer.class, VENDOR_A_TENANT, orderA, VENDOR_B_TENANT, orderB)).isEqualTo(2);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM vendor_payment_attempts WHERE id IN ('p004-payment-a','p004-payment-b')",
            Integer.class)).isEqualTo(2);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM vendor_invoices WHERE invoice_number IN ('P004-A-INVOICE','P004-B-INVOICE')",
            Integer.class)).isEqualTo(2);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM warehouse_inventory WHERE (tenant_id=? AND warehouse_id=?) OR (tenant_id=? AND warehouse_id=?)",
            Integer.class, VENDOR_A_TENANT, warehouseA, VENDOR_B_TENANT, warehouseB)).isEqualTo(2);
        assertThat(db.queryForObject(
            "SELECT quantity FROM inventory WHERE tenant_id=? AND branch_id=? AND product_id=?",
            Integer.class, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A_PRODUCT_ID)).isEqualTo(5);
        assertThat(db.queryForObject(
            "SELECT quantity FROM inventory WHERE tenant_id=? AND branch_id=? AND product_id=?",
            Integer.class, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B_PRODUCT_ID)).isEqualTo(7);
    }


    @Test
    @DisplayName("Mutable role and branch/register assignment references reject foreign tenant parents on update")
    void mutableIdentityRoleAndRegisterCompositeForeignKeysRejectUpdates() {
        long roleA = seed.vendorARoleId();
        long roleB = seed.vendorBRoleId();

        String rolePermissionInsert = """
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(?,?,?,?)
            """;
        db.update(rolePermissionInsert, VENDOR_A_TENANT, roleA, "INVENTORY_RECEIVE", VENDOR_A);
        db.update(rolePermissionInsert, VENDOR_B_TENANT, roleB, "INVENTORY_RECEIVE", VENDOR_B);
        assertThatThrownBy(() -> db.update(rolePermissionInsert,
            VENDOR_A_TENANT, roleB, "INVENTORY_RECEIVE", VENDOR_A))
            .as("vendor role permission must reference a role in the same tenant")
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(rolePermissionInsert,
            VENDOR_A_TENANT, roleA, "INVENTORY_TRANSFER", VENDOR_B))
            .as("vendor role permission creator must belong to the same tenant")
            .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> db.update(
            "UPDATE vendor_roles SET created_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, roleA))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(
            "UPDATE vendor_roles SET updated_by=? WHERE tenant_id=? AND id=?",
            VENDOR_B, VENDOR_A_TENANT, roleA))
            .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> db.update(
            "UPDATE employee_role_assignments SET username=? WHERE tenant_id=? AND username=? AND role_id=?",
            VENDOR_B, VENDOR_A_TENANT, VENDOR_A, roleA))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(
            "UPDATE employee_role_assignments SET branch_id=? WHERE tenant_id=? AND username=? AND role_id=?",
            VENDOR_B_BRANCH, VENDOR_A_TENANT, VENDOR_A, roleA))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(
            "UPDATE employee_role_assignments SET role_id=? WHERE tenant_id=? AND username=? AND role_id=?",
            roleB, VENDOR_A_TENANT, VENDOR_A, roleA))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(
            "UPDATE employee_role_assignments SET assigned_by=? WHERE tenant_id=? AND username=? AND role_id=?",
            VENDOR_B, VENDOR_A_TENANT, VENDOR_A, roleA))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(
            "UPDATE employee_role_assignments SET revoked_by=? WHERE tenant_id=? AND username=? AND role_id=?",
            VENDOR_B, VENDOR_A_TENANT, VENDOR_A, roleA))
            .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> db.update(
            "UPDATE vendor_role_permissions SET role_id=? WHERE tenant_id=? AND role_id=? AND permission='ROLE_VIEW'",
            roleB, VENDOR_A_TENANT, roleA))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(
            "UPDATE vendor_role_permissions SET created_by=? WHERE tenant_id=? AND role_id=? AND permission='ROLE_VIEW'",
            VENDOR_B, VENDOR_A_TENANT, roleA))
            .isInstanceOf(DataIntegrityViolationException.class);

        long registerA = 9_882_101L;
        long registerB = 9_882_102L;
        db.update("INSERT INTO registers(id,tenant_id,branch_id) VALUES(?,?,?),(?,?,?)",
            registerA, VENDOR_A_TENANT, VENDOR_A_BRANCH,
            registerB, VENDOR_B_TENANT, VENDOR_B_BRANCH);
        String registerAssignment = """
            INSERT INTO employee_register_assignments(tenant_id,branch_id,username,register_id,active,assigned_by)
            VALUES(?,?,?, ?,TRUE,?)
            """;
        db.update(registerAssignment, VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A, registerA, VENDOR_A);
        db.update(registerAssignment, VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B, registerB, VENDOR_B);

        assertThatThrownBy(() -> db.update(
            "UPDATE employee_register_assignments SET username=? WHERE tenant_id=? AND username=? AND register_id=?",
            VENDOR_B, VENDOR_A_TENANT, VENDOR_A, registerA))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(
            "UPDATE employee_register_assignments SET branch_id=? WHERE tenant_id=? AND username=? AND register_id=?",
            VENDOR_B_BRANCH, VENDOR_A_TENANT, VENDOR_A, registerA))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(
            "UPDATE employee_register_assignments SET register_id=? WHERE tenant_id=? AND username=? AND register_id=?",
            registerB, VENDOR_A_TENANT, VENDOR_A, registerA))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(
            "UPDATE employee_register_assignments SET assigned_by=? WHERE tenant_id=? AND username=? AND register_id=?",
            VENDOR_B, VENDOR_A_TENANT, VENDOR_A, registerA))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(
            "UPDATE employee_register_assignments SET revoked_by=? WHERE tenant_id=? AND username=? AND register_id=?",
            VENDOR_B, VENDOR_A_TENANT, VENDOR_A, registerA))
            .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM employee_role_assignments WHERE tenant_id=? AND username=? AND role_id=?",
            Integer.class, VENDOR_A_TENANT, VENDOR_A, roleA)).isEqualTo(1);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM employee_register_assignments WHERE tenant_id=? AND username=? AND register_id=?",
            Integer.class, VENDOR_A_TENANT, VENDOR_A, registerA)).isEqualTo(1);
    }


    @Test
    @DisplayName("Subscription events, invoices and payments reject tenant-substituted parent rows")
    void subscriptionChildCompositeParentsRejectForeignTenantInsertAndUpdate() {
        Long subscriptionA = db.queryForObject(
            "SELECT id FROM tenant_subscriptions WHERE tenant_id=?", Long.class, VENDOR_A_TENANT);
        Long subscriptionB = db.queryForObject(
            "SELECT id FROM tenant_subscriptions WHERE tenant_id=?", Long.class, VENDOR_B_TENANT);

        String eventSql = """
            INSERT INTO subscription_events(tenant_id,subscription_id,old_status,new_status,
                actor_username,reason,occurred_at)
            VALUES(?,?,NULL,'ACTIVE',?,'P004 tenant FK probe',CURRENT_TIMESTAMP)
            """;
        db.update(eventSql, VENDOR_A_TENANT, subscriptionA, VENDOR_A);
        db.update(eventSql, VENDOR_B_TENANT, subscriptionB, VENDOR_B);
        assertThatThrownBy(() -> db.update(eventSql, VENDOR_A_TENANT, subscriptionB, VENDOR_A))
            .isInstanceOf(DataIntegrityViolationException.class);
        Long eventA = db.queryForObject(
            "SELECT id FROM subscription_events WHERE tenant_id=? AND subscription_id=?",
            Long.class, VENDOR_A_TENANT, subscriptionA);
        assertThatThrownBy(() -> db.update(
            "UPDATE subscription_events SET subscription_id=? WHERE tenant_id=? AND id=?",
            subscriptionB, VENDOR_A_TENANT, eventA))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(
            "UPDATE subscription_events SET tenant_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, eventA))
            .isInstanceOf(DataIntegrityViolationException.class);

        String invoiceSql = """
            INSERT INTO subscription_invoices(tenant_id,subscription_id,invoice_number,
                billing_period_start,billing_period_end,currency,plan_snapshot,subtotal,tax_amount,
                total,status,due_at)
            VALUES(?,?,?,DATE '2026-01-01',DATE '2026-01-31','INR','{}',100.00,0.00,100.00,'OPEN',CURRENT_TIMESTAMP)
            """;
        db.update(invoiceSql, VENDOR_A_TENANT, subscriptionA, "P004-A-SUB-INVOICE");
        db.update(invoiceSql, VENDOR_B_TENANT, subscriptionB, "P004-B-SUB-INVOICE");
        assertThatThrownBy(() -> db.update(invoiceSql,
            VENDOR_A_TENANT, subscriptionB, "P004-A-FOREIGN-SUB-INVOICE"))
            .isInstanceOf(DataIntegrityViolationException.class);
        Long invoiceA = db.queryForObject(
            "SELECT id FROM subscription_invoices WHERE tenant_id=? AND invoice_number=?",
            Long.class, VENDOR_A_TENANT, "P004-A-SUB-INVOICE");
        Long invoiceB = db.queryForObject(
            "SELECT id FROM subscription_invoices WHERE tenant_id=? AND invoice_number=?",
            Long.class, VENDOR_B_TENANT, "P004-B-SUB-INVOICE");
        assertThatThrownBy(() -> db.update(
            "UPDATE subscription_invoices SET subscription_id=? WHERE tenant_id=? AND id=?",
            subscriptionB, VENDOR_A_TENANT, invoiceA))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(
            "UPDATE subscription_invoices SET tenant_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, invoiceA))
            .isInstanceOf(DataIntegrityViolationException.class);

        String paymentSql = """
            INSERT INTO subscription_payments(tenant_id,subscription_invoice_id,provider,
                platform_merchant_reference,provider_payment_reference,idempotency_key,amount,currency,
                status,created_at)
            VALUES(?,?,'P004_TEST',?,NULL,?,100.00,'INR','CREATED',CURRENT_TIMESTAMP)
            """;
        db.update(paymentSql, VENDOR_A_TENANT, invoiceA, "P004-platform-A", "P004-payment-A-key");
        db.update(paymentSql, VENDOR_B_TENANT, invoiceB, "P004-platform-B", "P004-payment-B-key");
        assertThatThrownBy(() -> db.update(paymentSql,
            VENDOR_A_TENANT, invoiceB, "P004-platform-A-foreign", "P004-payment-A-foreign-key"))
            .isInstanceOf(DataIntegrityViolationException.class);
        Long paymentA = db.queryForObject(
            "SELECT id FROM subscription_payments WHERE tenant_id=? AND idempotency_key=?",
            Long.class, VENDOR_A_TENANT, "P004-payment-A-key");
        assertThatThrownBy(() -> db.update(
            "UPDATE subscription_payments SET subscription_invoice_id=? WHERE tenant_id=? AND id=?",
            invoiceB, VENDOR_A_TENANT, paymentA))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> db.update(
            "UPDATE subscription_payments SET tenant_id=? WHERE tenant_id=? AND id=?",
            VENDOR_B_TENANT, VENDOR_A_TENANT, paymentA))
            .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM subscription_events WHERE tenant_id IN (?,?)",
            Integer.class, VENDOR_A_TENANT, VENDOR_B_TENANT)).isEqualTo(2);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM subscription_invoices WHERE invoice_number IN (?,?)",
            Integer.class, "P004-A-SUB-INVOICE", "P004-B-SUB-INVOICE")).isEqualTo(2);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM subscription_payments WHERE idempotency_key IN (?,?)",
            Integer.class, "P004-payment-A-key", "P004-payment-B-key")).isEqualTo(2);
    }

    private static final List<String> VENDOR_A_GRANTS = List.of(
        "ROLE_VIEW", "ROLE_UPDATE", "USER_VIEW", "ROLE_ASSIGN", "USER_UPDATE",
        "USER_DISABLE", "INVENTORY_VIEW");
    private static final List<String> VENDOR_B_GRANTS = VENDOR_A_GRANTS;

    private <T> T asVendorA(Supplier<T> operation) {
        return as(VENDOR_A, AuthenticationService.ActorType.VENDOR,
            VENDOR_A_TENANT, VENDOR_A_BRANCH, VENDOR_A_GRANTS, operation);
    }

    private <T> T asVendorB(Supplier<T> operation) {
        return as(VENDOR_B, AuthenticationService.ActorType.VENDOR,
            VENDOR_B_TENANT, VENDOR_B_BRANCH, VENDOR_B_GRANTS, operation);
    }

    private <T> T asCustomerA(Supplier<T> operation) {
        return as(CUSTOMER_A, AuthenticationService.ActorType.CUSTOMER,
            null, null, List.of("CUSTOMER"), operation);
    }

    private <T> T asCustomerB(Supplier<T> operation) {
        return as(CUSTOMER_B, AuthenticationService.ActorType.CUSTOMER,
            null, null, List.of("CUSTOMER"), operation);
    }

    private <T> T as(String username, AuthenticationService.ActorType actorType,
            Long tenantId, Long branchId, List<String> permissions, Supplier<T> operation) {
        var previous = SecurityContextHolder.getContext();
        var current = SecurityContextHolder.createEmptyContext();
        String marker = switch (actorType) {
            case PLATFORM -> AuthorizationContext.ACTOR_CONTEXT_PLATFORM;
            case VENDOR -> AuthorizationContext.ACTOR_CONTEXT_VENDOR;
            case CUSTOMER -> AuthorizationContext.ACTOR_CONTEXT_CUSTOMER;
        };
        var authorities = java.util.stream.Stream.concat(
            permissions.stream(), java.util.stream.Stream.of(marker))
            .map(SimpleGrantedAuthority::new).toList();
        var authentication = UsernamePasswordAuthenticationToken.authenticated(
            username, "P004", authorities);
        String membershipId = tenantId == null ? null : tenantId + ":" + username;
        authentication.setDetails(new ActorSessionDetails(
            actorType.name(), tenantId, membershipId, "p004-test-family"));
        current.setAuthentication(authentication);
        SecurityContextHolder.setContext(current);
        try {
            return operation.get();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    private static void forbidden(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action)
            .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    private static void notFound(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action)
            .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                assertThat(error.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }
}
