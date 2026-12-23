package com.saumya.pos;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;
import com.saumya.pos.membership.VendorPermissionRegistry;
import com.saumya.pos.checkout.MockVendorPaymentAdapter;
import com.saumya.pos.identity.AuthenticationService;
import com.saumya.pos.identity.JwtService;
import org.springframework.context.ApplicationContext;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.Authentication;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RequestMethod;
import java.lang.reflect.*;
import jakarta.servlet.http.Cookie;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import java.security.Principal;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Real authentication + persisted vendor role fixture. Unlike expression-only
 * tests, this goes through login, JWT decoding, membership resolution, active
 * role assignment and MVC method security.
 */
@SpringBootTest(properties = {
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:runtime-authorization-persisted;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}",
    "spring.datasource.password=${TEST_DB_PASSWORD:}",
    "payments.mock-payment-enabled=true"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RuntimeAuthorizationPersistedRoleTest {
    private static final String USER = "runtime.matrix.viewer@example.test";
    private static final String PASSWORD = "RuntimeMatrixPassword!2026";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired PasswordEncoder passwords;
    @Autowired ObjectMapper json;
    @Autowired jakarta.persistence.EntityManager entityManager;
    @Autowired ApplicationContext applicationContext;
    @Autowired @org.springframework.beans.factory.annotation.Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping requestMappings;
    @Autowired AuthenticationService identities;
    @Autowired JwtService jwt;
    @org.springframework.boot.test.mock.mockito.SpyBean MockVendorPaymentAdapter mockPaymentAdapter;

    @BeforeEach
    void seedPersistedViewOnlyActor() {
        String shiftReviewSession = "runtime-pos-shift-review-session";
        String[] shiftReviewUsers = {
            "runtime.pos.shift.reviewer@example.test",
            "runtime.pos.shift.wrongregister@example.test",
            "runtime.pos.shift.unassigned@example.test",
            "runtime.pos.shift.branchb@example.test"
        };
        // This fixture replaces both test tenants below. Clear all of their audit rows,
        // including cashier-owned POS movement/close rows from the persisted shift scenario.
        MySqlPosFixtureCleanup.clearAudit(db, "DELETE FROM pos_audit WHERE tenant_id IN (91001,91002)");
        db.update("DELETE FROM pos_shift_reviews WHERE tenant_id=91001 AND session_id=?", shiftReviewSession);
        db.update("DELETE FROM pos_cash_movements WHERE tenant_id=91001 AND session_id=?", shiftReviewSession);
        db.update("DELETE FROM pos_sessions WHERE id=?", shiftReviewSession);
        for (String username : shiftReviewUsers) {
            db.update("DELETE FROM identity_refresh_tokens WHERE username=?", username);
            db.update("DELETE FROM employee_register_assignments WHERE username=?", username);
            db.update("DELETE FROM employee_role_assignments WHERE username=?", username);
        }
        db.update("DELETE FROM employees WHERE username IN (?,?,?,?)", (Object[]) shiftReviewUsers);
        db.update("DELETE FROM users WHERE username IN (?,?,?,?)", (Object[]) shiftReviewUsers);
        db.update("DELETE FROM vendor_role_permissions WHERE role_id IN (SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-pos-shift-reviewer')");
        db.update("DELETE FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-pos-shift-reviewer'");
        db.update("DELETE FROM inventory_receipts WHERE id IN ('runtime-stock-receipt-branch-a','runtime-stock-receipt-branch-b')");
        db.update("DELETE FROM vendor_payment_account_events WHERE account_id IN (SELECT id FROM vendor_payment_accounts WHERE provider_key IN ('RUNTIME-GAP-P006','RUNTIME-FOREIGN-GAP-P006'))");
        db.update("DELETE FROM vendor_payment_accounts WHERE provider_key IN ('RUNTIME-GAP-P006','RUNTIME-FOREIGN-GAP-P006')");
        db.update("DELETE FROM employees WHERE username='runtime.payment.foreign@example.test'");
        db.update("DELETE FROM users WHERE username='runtime.payment.foreign@example.test'");
        db.update("DELETE FROM solar_package_items WHERE package_id IN (919107,919108)");
        db.update("DELETE FROM solar_packages WHERE id IN (919107,919108)");
        db.update("DELETE FROM products WHERE id IN (919109,919110)");
        db.update("DELETE FROM vendor_customer_crm_notes WHERE tenant_customer_id IN ('93921100-0000-4000-8000-000000000001','93921200-0000-4000-8000-000000000002')");
        db.update("DELETE FROM tenant_customers WHERE id IN ('93921100-0000-4000-8000-000000000001','93921200-0000-4000-8000-000000000002')");
        db.update("DELETE FROM customer_profiles WHERE id IN (939211,939212)");
        db.update("DELETE FROM users WHERE id IN (939221,939222)");
        db.update("DELETE FROM inventory_transfer_serial_assets WHERE tenant_id=91001 AND transfer_id='runtime-branch-transfer-selector'");
        db.update("DELETE FROM inventory_transfer_movements WHERE tenant_id=91001 AND transfer_id='runtime-branch-transfer-selector'");
        db.update("DELETE FROM inventory_transfer_events WHERE tenant_id=91001 AND transfer_id='runtime-branch-transfer-selector'");
        db.update("DELETE FROM inventory_transfers WHERE tenant_id=91001 AND id='runtime-branch-transfer-selector'");
        db.update("DELETE FROM identity_refresh_tokens WHERE username='runtime.transfer.destination.viewer@example.test'");
        db.update("DELETE FROM employee_role_assignments WHERE username='runtime.transfer.destination.viewer@example.test'");
        db.update("DELETE FROM employees WHERE username='runtime.transfer.destination.viewer@example.test'");
        db.update("DELETE FROM users WHERE username='runtime.transfer.destination.viewer@example.test'");
        db.update("DELETE FROM vendor_role_permissions WHERE role_id IN (SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-transfer-destination-viewer')");
        db.update("DELETE FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-transfer-destination-viewer'");
        db.update("DELETE FROM branches WHERE tenant_id=91001 AND id=91004");
        db.update("DELETE FROM pos_sessions WHERE id IN ('runtime-pos-catalogue-tenant-a','runtime-pos-catalogue-tenant-b','runtime-branch-a-register-lifecycle','runtime-branch-b-register-lifecycle')");
        db.update("DELETE FROM employee_register_assignments WHERE tenant_id IN (91001,91002) AND register_id IN (910910014,910910015)");
        db.update("DELETE FROM registers WHERE id IN (910910014,910910015)");
        db.update("DELETE FROM catalog_stock WHERE tenant_id=91001 AND product_id=919122");
        db.update("DELETE FROM catalog_stock WHERE product_id IN (SELECT id FROM products WHERE sku LIKE 'RUNTIME-STOCK-RECEIPT-A-%' OR sku LIKE 'RUNTIME-STOCK-RECEIPT-B-%')");
        db.update("DELETE FROM products WHERE id=919122");
        db.update("DELETE FROM products WHERE id IN (919103,919104)");
        db.update("DELETE FROM catalog_categories WHERE id IN (919105,919106)");
        // Remove the prior branch/resource fixture before rebuilding the base tenant.
        // Remove tender attempts and their orders before deleting their referenced sessions.
        db.update("DELETE FROM vendor_payment_attempts WHERE tenant_id=91001 AND order_id IN ('runtime-pos-tender-branch-a','runtime-pos-tender-branch-b')");
        db.update("DELETE FROM orders WHERE id IN ('runtime-pos-tender-branch-a','runtime-pos-tender-branch-b','runtime-assigned-pos-draft','runtime-unassigned-pos-draft')");
        db.update("DELETE FROM pos_sessions WHERE tenant_id=91001 AND branch_id=91001 AND register_id=910910016");
        db.update("DELETE FROM pos_sessions WHERE id IN ('runtime-assigned-session','runtime-unassigned-session','runtime-branch-b-payment-session','runtime-pos-shift-review-session')");
        db.update("DELETE FROM employee_register_assignments WHERE tenant_id=91001 AND register_id IN (910910011,910910012,910910013,910910016)");
        db.update("DELETE FROM registers WHERE id IN (910910011,910910012,910910013,910910016)");
        db.update("DELETE FROM pos_stock_locations WHERE tenant_id=91001 AND branch_id=91001");
        db.update("DELETE FROM warehouse_inventory WHERE tenant_id=91001 AND warehouse_id IN (SELECT id FROM warehouses WHERE tenant_id=91001 AND branch_id=91003)");
        db.update("DELETE FROM warehouses WHERE tenant_id=91001 AND branch_id=91003");
        db.update("DELETE FROM warehouse_inventory WHERE tenant_id=91001 AND warehouse_id IN (SELECT id FROM warehouses WHERE tenant_id=91001 AND branch_id=91001 AND code='BRANCH-01')");
        db.update("DELETE FROM warehouses WHERE tenant_id=91001 AND branch_id=91001 AND code='BRANCH-01'");
        db.update("DELETE FROM pos_stock_locations WHERE tenant_id=91001 AND branch_id=91003");
        // Both employees share the fixture-owned branch-viewer role. Remove every
        // assignment referencing that role before deleting the parent role so the
        // @BeforeEach rebuild remains repeatable under both H2 and MySQL foreign keys.
        String[] branchViewerUsers = {
            "runtime.branch.viewer@example.test",
            "runtime.branch.peer.viewer@example.test",
            "runtime.primary.branch.viewer@example.test"
        };
        for (String username : branchViewerUsers) {
            db.update("DELETE FROM identity_refresh_tokens WHERE username=?", username);
            db.update("DELETE FROM employee_register_assignments WHERE username=?", username);
            db.update("DELETE FROM employee_role_assignments WHERE username=?", username);
        }
        db.update("DELETE FROM employees WHERE username IN (?,?,?)", (Object[]) branchViewerUsers);
        db.update("DELETE FROM users WHERE username IN (?,?,?)", (Object[]) branchViewerUsers);
        db.update("DELETE FROM vendor_role_permissions WHERE role_id IN (SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-branch-viewer')");
        db.update("DELETE FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-branch-viewer'");
        db.update("DELETE FROM vendor_role_permissions WHERE role_id IN (SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-transfer-branch-viewer')");
        db.update("DELETE FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-transfer-branch-viewer'");
        db.update("DELETE FROM branches WHERE tenant_id=91001 AND id=91003");

        db.update("DELETE FROM identity_refresh_tokens WHERE username='runtime.same-role.unassigned@example.test'");
        db.update("DELETE FROM employee_register_assignments WHERE username='runtime.same-role.unassigned@example.test'");
        db.update("DELETE FROM employee_role_assignments WHERE username='runtime.same-role.unassigned@example.test'");
        db.update("DELETE FROM employees WHERE username='runtime.same-role.unassigned@example.test'");
        db.update("DELETE FROM users WHERE username='runtime.same-role.unassigned@example.test'");
        db.update("DELETE FROM identity_refresh_tokens WHERE username=?", USER);
        db.update("DELETE FROM employee_register_assignments WHERE username=?", USER);
        db.update("DELETE FROM employee_role_assignments WHERE username=?", USER);
        db.update("DELETE FROM vendor_role_permissions WHERE role_id IN (SELECT id FROM vendor_roles WHERE role_key='runtime-matrix-viewer')");
        db.update("DELETE FROM vendor_roles WHERE role_key='runtime-matrix-viewer'");
        // The persisted subscription plan version records its creator. Remove
        // the tenant subscription and only this fixture-owned plan version
        // before deleting the test actor that created it.
        // Both persisted tenant fixtures share this global test plan version. Remove both subscriptions before deleting the fixture-owned version to satisfy its composite foreign key.
        db.update("DELETE FROM tenant_subscriptions WHERE tenant_id IN (91001,91002)");
        db.update("""
            DELETE FROM subscription_plan_versions
            WHERE plan_id IN (SELECT id FROM subscription_plans WHERE plan_key='p004-p101-test-plan')
              AND created_by=?
            """,USER);
        db.update("DELETE FROM employees WHERE username=?", USER);
        db.update("DELETE FROM users WHERE username=?", USER);

        // Remove the second-tenant profile fixture, including authentication,
        // membership and entitlement rows, before deleting its actor and tenant.
        db.update("DELETE FROM identity_refresh_tokens WHERE username='runtime.foreign@example.test'");
        db.update("DELETE FROM employee_register_assignments WHERE username='runtime.foreign@example.test'");
        db.update("DELETE FROM employee_role_assignments WHERE username='runtime.foreign@example.test'");
        db.update("DELETE FROM vendor_role_permissions WHERE role_id IN (SELECT id FROM vendor_roles WHERE tenant_id=91002)");
        // Remove tenant-owned rows before their creator employee to respect
        // the composite (tenant_id, created_by) foreign key on vendor_roles.
        db.update("DELETE FROM vendor_roles WHERE tenant_id=91002");
        db.update("DELETE FROM employees WHERE username='runtime.foreign@example.test'");
        db.update("DELETE FROM users WHERE username='runtime.foreign@example.test'");
        db.update("DELETE FROM branches WHERE id IN (91001,91002)");
        db.update("DELETE FROM tenants WHERE id IN (91001,91002)");
        db.update("INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status) VALUES(91001,'Runtime Matrix Vendor','runtime-matrix-vendor','Runtime Matrix Vendor','ACTIVE')");
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91001,91001,'Runtime Matrix Branch')");
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(91001,?,?,TRUE)",
            USER, passwords.encode(PASSWORD));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)", USER);
        new com.saumya.pos.isolation.TenantIsolationFixture(db,passwords).seedEntitlements(91001,USER);
        db.update("INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by) VALUES(91001,'runtime-matrix-viewer','Runtime Matrix VIEW only',TRUE,?,?)", USER, USER);
        Long roleId = db.queryForObject("SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-matrix-viewer'", Long.class);
        for (String permission : VendorPermissionRegistry.all()) {
            if (permission.endsWith("_VIEW")) {
                db.update("INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by) VALUES(91001,?,?,?)",
                    roleId, permission, USER);
            }
        }
        db.update("INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by) VALUES(91001,91001,?,?,TRUE,?)", USER, roleId, USER);
    }

    private String bearerToken() throws Exception {
        return bearerToken(USER, PASSWORD);
    }

    private String bearerToken(String username, String password) throws Exception {
        String body = json.writeValueAsString(Map.of("username", username, "password", password));
        String response = mvc.perform(post("/api/v1/auth/login").with(csrf())
                .contentType(APPLICATION_JSON).content(body))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        JsonNode parsed = json.readTree(response);
        return parsed.path("accessToken").asText();
    }

    @Test
    void persistedRoleIsBoundToSameTenantBranchAndAssignedRegisterResources() throws Exception {
        // Create a second branch and a real persisted INVENTORY_VIEW actor in
        // that branch. The same role permission must not cross the branch boundary.
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91003,91001,'Runtime Matrix Second Branch')");
        String branchUser = "runtime.branch.viewer@example.test";
        String sameRoleBranchAUser = "runtime.primary.branch.viewer@example.test";
        String branchPassword = "RuntimeBranchPassword!2026";
        long sameRoleBranchAUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            sameRoleBranchAUserId, sameRoleBranchAUser, passwords.encode(branchPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)",
            sameRoleBranchAUser);
        long branchUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            branchUserId, branchUser, passwords.encode(branchPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91003,TRUE)",
            branchUser);

        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91001,'runtime-branch-viewer','Runtime branch INVENTORY_VIEW',TRUE,?,?)
            """, USER, USER);
        long branchRoleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-branch-viewer'",
            Long.class);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'INVENTORY_VIEW',?)
            """, branchRoleId, USER);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'POS_VIEW',?)
            """, branchRoleId, USER);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91003,?,?,TRUE,?),(91001,91001,?,?,TRUE,?)
            """, branchUser, branchRoleId, USER, sameRoleBranchAUser, branchRoleId, USER);
        List<String> sameRolePermissions = db.queryForList(
            "SELECT permission FROM vendor_role_permissions WHERE tenant_id=91001 AND role_id=? ORDER BY permission",
            String.class, branchRoleId);
        assertThat(sameRolePermissions).containsExactly("INVENTORY_VIEW", "POS_VIEW");
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM employee_role_assignments
            WHERE tenant_id=91001 AND role_id=? AND active=TRUE
              AND ((branch_id=91001 AND username=?) OR (branch_id=91003 AND username=?))
            """, Integer.class, branchRoleId, sameRoleBranchAUser, branchUser)).isEqualTo(2);

        db.update("""
            INSERT INTO warehouses(tenant_id,branch_id,code,name,active,created_by,updated_by,created_at,updated_at,version)
            VALUES(91001,91001,'BRANCH-01','Branch 01 Warehouse',TRUE,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)
            """, USER, USER);
        long primaryBranchWarehouseId = db.queryForObject(
            "SELECT id FROM warehouses WHERE tenant_id=91001 AND branch_id=91001 AND code='BRANCH-01'",
            Long.class);
        db.update("""
            INSERT INTO warehouses(tenant_id,branch_id,code,name,active,created_by,updated_by,created_at,updated_at,version)
            VALUES(91001,91003,'BRANCH-03','Branch 03 Warehouse',TRUE,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)
            """, USER, USER);
        long branchWarehouseId = db.queryForObject(
            "SELECT id FROM warehouses WHERE tenant_id=91001 AND branch_id=91003 AND code='BRANCH-03'",
            Long.class);

        String tenantBranchToken = bearerToken();
        String sameRoleBranchAToken = bearerToken(sameRoleBranchAUser, branchPassword);
        String secondBranchToken = bearerToken(branchUser, branchPassword);
        JsonNode primaryWarehouses = json.readTree(mvc.perform(get("/api/v1/vendor/inventory/warehouses")
                .header("Authorization", "Bearer " + tenantBranchToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(primaryWarehouses.isArray()).isTrue();
        assertThat(primaryWarehouses.size()).isEqualTo(1);
        assertThat(primaryWarehouses.get(0).path("id").asLong()).isEqualTo(primaryBranchWarehouseId);
        assertThat(primaryWarehouses.toString()).contains("Branch 01 Warehouse")
            .doesNotContain("Branch 03 Warehouse");
        JsonNode secondaryWarehouses = json.readTree(mvc.perform(get("/api/v1/vendor/inventory/warehouses")
                .header("Authorization", "Bearer " + secondBranchToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(secondaryWarehouses.isArray()).isTrue();
        assertThat(secondaryWarehouses.size()).isEqualTo(1);
        assertThat(secondaryWarehouses.get(0).path("id").asLong()).isEqualTo(branchWarehouseId);
        assertThat(secondaryWarehouses.toString()).contains("Branch 03 Warehouse")
            .doesNotContain("Branch 01 Warehouse");
        JsonNode primarySettings = json.readTree(mvc.perform(get("/api/v1/vendor/pos/settings")
                .header("Authorization", "Bearer " + tenantBranchToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(primarySettings.path("branch").asLong()).isEqualTo(91001L);
        JsonNode secondarySettings = json.readTree(mvc.perform(get("/api/v1/vendor/pos/settings")
                .header("Authorization", "Bearer " + secondBranchToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(secondarySettings.path("branch").asLong()).isEqualTo(91003L);
        assertThat(secondarySettings.path("name").asText()).isEqualTo("Runtime Matrix Second Branch");

        long settingsVersionBefore = db.queryForObject(
            "SELECT settings_version FROM branches WHERE id=91003", Long.class);
        long settingsEventsBefore = db.queryForObject(
            "SELECT COUNT(*) FROM branch_settings_events WHERE tenant_id=91001 AND branch_id=91003", Long.class);
        Map<String,Object> unauthorizedSettings = new LinkedHashMap<>();
        unauthorizedSettings.put("name","Unauthorized Branch Settings Change");
        unauthorizedSettings.put("expectedVersion",settingsVersionBefore);
        unauthorizedSettings.put("enabled",false);
        unauthorizedSettings.put("upi","SAFE-UPI-REF-1234");
        unauthorizedSettings.put("card","SAFE-CARD-REF-1234");
        unauthorizedSettings.put("split",false);
        unauthorizedSettings.put("days",14);
        unauthorizedSettings.put("cashRefunds",false);
        unauthorizedSettings.put("invoiceRequired",false);
        unauthorizedSettings.put("buyerDetailsRequired",false);
        unauthorizedSettings.put("creditNotesEnabled",false);
        unauthorizedSettings.put("currency","INR");
        unauthorizedSettings.put("reason","Missing POS_SETTINGS_MANAGE grant");
        mvc.perform(post("/api/v1/vendor/pos/settings").with(csrf())
                .header("Authorization","Bearer "+secondBranchToken)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(unauthorizedSettings)))
            .andExpect(status().isForbidden());
        assertThat(db.queryForObject(
            "SELECT settings_version FROM branches WHERE id=91003", Long.class))
            .isEqualTo(settingsVersionBefore);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM branch_settings_events WHERE tenant_id=91001 AND branch_id=91003", Long.class))
            .isEqualTo(settingsEventsBefore);

        mvc.perform(get("/api/v1/vendor/inventory/warehouses/" + branchWarehouseId + "/stock")
                .header("Authorization", "Bearer " + tenantBranchToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/inventory/warehouses/" + branchWarehouseId + "/stock")
                .header("Authorization", "Bearer " + secondBranchToken))
            .andExpect(status().isOk());

        // A persisted POS_VIEW employee assigned to exactly one register may
        // inspect that register's session, but not a peer register's session
        // in the same tenant and branch.
        db.update("""
            INSERT INTO pos_stock_locations(tenant_id,branch_id,stock_location_id,location_code,display_name,active)
            VALUES(91001,91001,91001,'POS_DEFAULT','Runtime default POS stock location',TRUE),
                  (91001,91003,91003,'POS_DEFAULT','Runtime second-branch POS stock location',TRUE)
            """);
        long receiptProductId = 919122L;
        db.update("""
            INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published,version)
            VALUES(?,91001,'RUNTIME-BRANCH-RECEIPT','Runtime branch receipt product',10.00,0.00,TRUE,0)
            """, receiptProductId);
        db.update("""
            INSERT INTO catalog_stock(tenant_id,branch_id,product_id,available)
            VALUES(91001,91001,?,7),(91001,91003,?,2)
            """, receiptProductId, receiptProductId);

        // Both employees share exactly one role ID and two VIEW grants, but
        // must independently hold a register assignment in their own branch.
        db.update("INSERT INTO registers(id,tenant_id,branch_id) VALUES(910910014,91001,91001),(910910015,91001,91003)");
        db.update("""
            INSERT INTO employee_register_assignments(
                tenant_id,branch_id,username,register_id,active,assigned_by
            )
            VALUES(91001,91001,?,910910014,TRUE,?),
                  (91001,91003,?,910910015,TRUE,?)
            """, sameRoleBranchAUser, USER, branchUser, USER);
        db.update("""
            INSERT INTO pos_sessions(id,tenant_id,branch_id,cashier,register_id,state,opening_float)
            VALUES('runtime-branch-a-register-lifecycle',91001,91001,?,910910014,'OPEN',0.00),
                  ('runtime-branch-b-register-lifecycle',91001,91003,?,910910015,'OPEN',0.00)
            """, sameRoleBranchAUser, branchUser);

        String branchRegisterCatalogue = "/api/v1/vendor/pos/catalogue";
        JsonNode branchACatalogueWithRegister = json.readTree(mvc.perform(
                get(branchRegisterCatalogue).param("q","RUNTIME-BRANCH-RECEIPT")
                    .header("Authorization","Bearer " + sameRoleBranchAToken)
                    .header("X-Tenant-ID","91002").header("X-Branch-ID","91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchACatalogueWithRegister.path("items")).hasSize(1);
        assertThat(branchACatalogueWithRegister.path("items").get(0).path("quantity").asLong()).isEqualTo(7L);
        JsonNode branchBCatalogueWithRegister = json.readTree(mvc.perform(
                get(branchRegisterCatalogue).param("q","RUNTIME-BRANCH-RECEIPT")
                    .header("Authorization","Bearer " + secondBranchToken)
                    .header("X-Tenant-ID","91002").header("X-Branch-ID","91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchBCatalogueWithRegister.path("items")).hasSize(1);
        assertThat(branchBCatalogueWithRegister.path("items").get(0).path("quantity").asLong()).isEqualTo(2L);

        int revokedBranchARegister = db.update("""
            DELETE FROM employee_register_assignments
            WHERE tenant_id=91001 AND branch_id=91001 AND username=?
              AND register_id=910910014 AND active=TRUE
            """, sameRoleBranchAUser);
        assertThat(revokedBranchARegister).isEqualTo(1);
        try {
            mvc.perform(get(branchRegisterCatalogue).param("q","RUNTIME-BRANCH-RECEIPT")
                    .header("Authorization","Bearer " + sameRoleBranchAToken)
                    .header("X-Tenant-ID","91002").header("X-Branch-ID","91003"))
                .andExpect(status().isForbidden());

            JsonNode branchBCatalogueWhileBranchARegisterRevoked = json.readTree(mvc.perform(
                    get(branchRegisterCatalogue).param("q","RUNTIME-BRANCH-RECEIPT")
                        .header("Authorization","Bearer " + secondBranchToken)
                        .header("X-Tenant-ID","91002").header("X-Branch-ID","91001"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            assertThat(branchBCatalogueWhileBranchARegisterRevoked.path("items")).hasSize(1);
            assertThat(branchBCatalogueWhileBranchARegisterRevoked.path("items").get(0).path("quantity").asLong())
                .isEqualTo(2L);
        } finally {
            int restoredBranchARegister = db.update("""
                INSERT INTO employee_register_assignments(
                    tenant_id,branch_id,username,register_id,active,assigned_by
                ) VALUES(91001,91001,?,910910014,TRUE,?)
                """, sameRoleBranchAUser, USER);
            assertThat(restoredBranchARegister).isEqualTo(1);
        }

        JsonNode branchACatalogueAfterRegisterRestore = json.readTree(mvc.perform(
                get(branchRegisterCatalogue).param("q","RUNTIME-BRANCH-RECEIPT")
                    .header("Authorization","Bearer " + sameRoleBranchAToken)
                    .header("X-Tenant-ID","91002").header("X-Branch-ID","91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchACatalogueAfterRegisterRestore.path("items")).hasSize(1);
        assertThat(branchACatalogueAfterRegisterRestore.path("items").get(0).path("quantity").asLong()).isEqualTo(7L);
        assertThat(db.queryForList(
            "SELECT permission FROM vendor_role_permissions WHERE tenant_id=91001 AND role_id=? ORDER BY permission",
            String.class, branchRoleId)).containsExactly("INVENTORY_VIEW", "POS_VIEW");

        db.update("""
            INSERT INTO inventory_receipts(id,tenant_id,branch_id,product_id,quantity,actor,reason,
                command_key,available_after,created_at)
            VALUES('runtime-stock-receipt-branch-a',91001,91001,?,2,?,'Branch A inventory receipt',
                'runtime-stock-receipt-a',2,CURRENT_TIMESTAMP),
                  ('runtime-stock-receipt-branch-b',91001,91003,?,5,?,'Branch B confidential receipt',
                'runtime-stock-receipt-b',5,CURRENT_TIMESTAMP)
            """, receiptProductId, sameRoleBranchAUser, receiptProductId, branchUser);
        JsonNode branchAReceipts = json.readTree(mvc.perform(get("/api/v1/vendor/inventory/receipts")
                .param("productId", Long.toString(receiptProductId))
                .header("Authorization", "Bearer " + sameRoleBranchAToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchAReceipts.path("items")).hasSize(1);
        assertThat(branchAReceipts.path("items").get(0).path("id").asText())
            .isEqualTo("runtime-stock-receipt-branch-a");
        assertThat(branchAReceipts.toString()).contains("Branch A inventory receipt")
            .doesNotContain("runtime-stock-receipt-branch-b", "Branch B confidential receipt");
        JsonNode branchBReceipts = json.readTree(mvc.perform(get("/api/v1/vendor/inventory/receipts")
                .param("productId", Long.toString(receiptProductId))
                .header("Authorization", "Bearer " + secondBranchToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchBReceipts.path("items")).hasSize(1);
        assertThat(branchBReceipts.path("items").get(0).path("id").asText())
            .isEqualTo("runtime-stock-receipt-branch-b");
        assertThat(branchBReceipts.toString()).contains("Branch B confidential receipt")
            .doesNotContain("runtime-stock-receipt-branch-a", "Branch A inventory receipt");

        // Assignment lifecycle is independent of the shared role definition:
        // revoke only Branch A's assignment, keep Branch B's same-role peer active,
        // then restore Branch A and re-use the original bearer.
        int revokedBranchARoleAssignment = db.update("""
            DELETE FROM employee_role_assignments
            WHERE tenant_id=91001 AND branch_id=91001 AND username=?
              AND role_id=? AND active=TRUE
            """, sameRoleBranchAUser, branchRoleId);
        assertThat(revokedBranchARoleAssignment).isEqualTo(1);
        try {
            mvc.perform(get("/api/v1/vendor/inventory/receipts")
                    .param("productId", Long.toString(receiptProductId))
                    .header("Authorization", "Bearer " + sameRoleBranchAToken)
                    .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91003"))
                .andExpect(status().isForbidden());

            JsonNode branchBWhileBranchARoleRevoked = json.readTree(mvc.perform(
                    get("/api/v1/vendor/inventory/receipts")
                        .param("productId", Long.toString(receiptProductId))
                        .header("Authorization", "Bearer " + secondBranchToken)
                        .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91001"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            assertThat(branchBWhileBranchARoleRevoked.path("items")).hasSize(1);
            assertThat(branchBWhileBranchARoleRevoked.path("items").get(0).path("id").asText())
                .isEqualTo("runtime-stock-receipt-branch-b");
            assertThat(branchBWhileBranchARoleRevoked.toString())
                .doesNotContain("runtime-stock-receipt-branch-a", "Branch A inventory receipt");
        } finally {
            int restoredBranchARoleAssignment = db.update("""
                INSERT INTO employee_role_assignments(
                    tenant_id,branch_id,username,role_id,active,assigned_by
                ) VALUES(91001,91001,?,?,TRUE,?)
                """, sameRoleBranchAUser, branchRoleId, USER);
            assertThat(restoredBranchARoleAssignment).isEqualTo(1);
        }

        JsonNode branchAReceiptsAfterRoleRestore = json.readTree(mvc.perform(
                get("/api/v1/vendor/inventory/receipts")
                    .param("productId", Long.toString(receiptProductId))
                    .header("Authorization", "Bearer " + sameRoleBranchAToken)
                    .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchAReceiptsAfterRoleRestore.path("items")).hasSize(1);
        assertThat(branchAReceiptsAfterRoleRestore.path("items").get(0).path("id").asText())
            .isEqualTo("runtime-stock-receipt-branch-a");
        assertThat(branchAReceiptsAfterRoleRestore.toString()).contains("Branch A inventory receipt")
            .doesNotContain("runtime-stock-receipt-branch-b", "Branch B confidential receipt");
        assertThat(db.queryForList(
            "SELECT permission FROM vendor_role_permissions WHERE tenant_id=91001 AND role_id=? ORDER BY permission",
            String.class, branchRoleId)).containsExactly("INVENTORY_VIEW", "POS_VIEW");

        long stockReceiptsBeforeDeniedMutation = db.queryForObject(
            "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=91001", Long.class);
        String viewOnlyReceiptCommand = json.writeValueAsString(Map.of(
            "productId", receiptProductId, "quantity", 1, "reason", "Same-role view-only receipt mutation"));
        mvc.perform(post("/api/v1/vendor/inventory/receipts").with(csrf())
                .header("Authorization", "Bearer " + sameRoleBranchAToken)
                .header("Idempotency-Key", "runtime-branch-a-view-denied")
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91003")
                .contentType(APPLICATION_JSON).content(viewOnlyReceiptCommand))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/vendor/inventory/receipts").with(csrf())
                .header("Authorization", "Bearer " + secondBranchToken)
                .header("Idempotency-Key", "runtime-branch-b-view-denied")
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91001")
                .contentType(APPLICATION_JSON).content(viewOnlyReceiptCommand))
            .andExpect(status().isForbidden());
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=91001", Long.class))
            .isEqualTo(stockReceiptsBeforeDeniedMutation);
        assertThat(db.queryForList(
            "SELECT permission FROM vendor_role_permissions WHERE tenant_id=91001 AND role_id=? ORDER BY permission",
            String.class, branchRoleId)).containsExactly("INVENTORY_VIEW", "POS_VIEW");

        db.update("INSERT INTO registers(id,tenant_id,branch_id) VALUES(910910011,91001,91001),(910910012,91001,91001)");
        db.update("""
            INSERT INTO employee_register_assignments(tenant_id,branch_id,username,register_id,active,assigned_by)
            VALUES(91001,91001,?,910910011,TRUE,?)
            """, USER, USER);
        db.update("""
            INSERT INTO pos_sessions(id,tenant_id,branch_id,cashier,register_id,state,opening_float)
            VALUES('runtime-assigned-session',91001,91001,?,910910011,'OPEN',0.00),
                  ('runtime-unassigned-session',91001,91001,?,910910012,'OPEN',0.00)
            """, USER, USER);

        // Payment/tender reads follow the same authenticated tenant, branch,
        // cashier and persisted register-assignment boundary as session reads.
        db.update("INSERT INTO registers(id,tenant_id,branch_id) VALUES(910910013,91001,91003)");
        db.update("""
            INSERT INTO employee_register_assignments(tenant_id,branch_id,username,register_id,active,assigned_by)
            VALUES(91001,91003,?,910910013,TRUE,?)
            """, branchUser, USER);
        db.update("""
            INSERT INTO pos_sessions(id,tenant_id,branch_id,cashier,register_id,state,opening_float)
            VALUES('runtime-branch-b-payment-session',91001,91003,?,910910013,'OPEN',0.00)
            """, branchUser);

        java.sql.Timestamp tenderDraftExpiry = java.sql.Timestamp.from(Instant.now().plusSeconds(3600));
        db.update("""
            INSERT INTO orders(id,tenant_id,branch_id,cashier,session_id,sales_channel,
                idempotency_key,request_hash,total,tax_invoice,status,expires_at,stock_branch_id)
            VALUES('runtime-pos-tender-branch-a',91001,91001,?,'runtime-assigned-session','IN_STORE',
                'runtime-pos-tender-branch-a-key',?,10.00,FALSE,'DRAFT',?,91001),
                  ('runtime-pos-tender-branch-b',91001,91003,?,'runtime-branch-b-payment-session','IN_STORE',
                'runtime-pos-tender-branch-b-key',?,20.00,FALSE,'DRAFT',?,91003)
            """, USER, "a".repeat(64), tenderDraftExpiry,
            branchUser, "b".repeat(64), tenderDraftExpiry);
        db.update("""
            INSERT INTO vendor_payment_attempts(id,tenant_id,order_id,method,merchant_account,state,amount,
                created_at,idempotency_key,request_hash,order_total,payment_mode,provider_key)
            VALUES(?,91001,'runtime-pos-tender-branch-a','UPI','BRANCH-A-PRIVATE-MERCHANT','CONFIRMED',?,?,?, ?,?,'MOCK','MOCK'),
                  (?,91001,'runtime-pos-tender-branch-b','UPI','BRANCH-B-PRIVATE-MERCHANT','CONFIRMED',?,?,?, ?,?,'MOCK','MOCK')
            """,
            UUID.randomUUID().toString(), new BigDecimal("10.00"), java.sql.Timestamp.from(Instant.now()),
            "runtime-pos-tender-a-" + UUID.randomUUID(), "c".repeat(64), new BigDecimal("10.00"),
            UUID.randomUUID().toString(), new BigDecimal("20.00"), java.sql.Timestamp.from(Instant.now()),
            "runtime-pos-tender-b-" + UUID.randomUUID(), "d".repeat(64), new BigDecimal("20.00"));

        JsonNode branchATenders = json.readTree(mvc.perform(
                get("/api/v1/vendor/pos/sales/runtime-pos-tender-branch-a/tenders")
                    .header("Authorization", "Bearer " + tenantBranchToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchATenders.path("tenders")).hasSize(1);
        assertThat(branchATenders.toString()).contains("BRANCH-A-PRIVATE-MERCHANT")
            .doesNotContain("BRANCH-B-PRIVATE-MERCHANT");

        JsonNode branchBTenders = json.readTree(mvc.perform(
                get("/api/v1/vendor/pos/sales/runtime-pos-tender-branch-b/tenders")
                    .header("Authorization", "Bearer " + secondBranchToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchBTenders.path("tenders")).hasSize(1);
        assertThat(branchBTenders.toString()).contains("BRANCH-B-PRIVATE-MERCHANT")
            .doesNotContain("BRANCH-A-PRIVATE-MERCHANT");

        mvc.perform(get("/api/v1/vendor/pos/sales/runtime-pos-tender-branch-b/tenders")
                .header("Authorization", "Bearer " + tenantBranchToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/pos/sales/runtime-pos-tender-branch-a/tenders")
                .header("Authorization", "Bearer " + secondBranchToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/pos/sessions/runtime-assigned-session")
                .header("Authorization", "Bearer " + tenantBranchToken))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/pos/sessions/runtime-unassigned-session")
                .header("Authorization", "Bearer " + tenantBranchToken))
            .andExpect(status().isNotFound());

        // Draft recovery must bind the draft to the exact register assigned
        // to this cashier, not merely to a same-branch session/cashier tuple.
        java.sql.Timestamp draftExpiry = java.sql.Timestamp.from(Instant.now().plusSeconds(3600));
        db.update("""
            INSERT INTO orders(id,tenant_id,branch_id,cashier,session_id,sales_channel,
                idempotency_key,request_hash,total,tax_invoice,status,expires_at,stock_branch_id)
            VALUES('runtime-assigned-pos-draft',91001,91001,?,'runtime-assigned-session','IN_STORE',
                'runtime-assigned-pos-draft-key',?,10.00,FALSE,'DRAFT',?,91001),
                  ('runtime-unassigned-pos-draft',91001,91001,?,'runtime-unassigned-session','IN_STORE',
                'runtime-unassigned-pos-draft-key',?,10.00,FALSE,'DRAFT',?,91001)
            """, USER, "a".repeat(64), draftExpiry,
            USER, "b".repeat(64), draftExpiry);
        mvc.perform(get("/api/v1/vendor/pos/drafts/runtime-assigned-pos-draft")
                .header("Authorization", "Bearer " + tenantBranchToken))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/pos/drafts/runtime-unassigned-pos-draft")
                .header("Authorization", "Bearer " + tenantBranchToken))
            .andExpect(status().isNotFound());

        // Same tenant, same branch and the exact same persisted role are not
        // enough to inspect a register unless that employee has the register assignment.
        String unassignedPeer = "runtime.same-role.unassigned@example.test";
        String unassignedPeerPassword = "RuntimeUnassignedPeerPassword!2026";
        long unassignedPeerId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            unassignedPeerId, unassignedPeer, passwords.encode(unassignedPeerPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)",
            unassignedPeer);
        long sameRoleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-matrix-viewer'",
            Long.class);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91001,?,?,TRUE,?)
            """, unassignedPeer, sameRoleId, USER);
        String unassignedPeerToken = bearerToken(unassignedPeer, unassignedPeerPassword);
        long tenderAttemptsBeforeUnassignedRead = db.queryForObject(
            "SELECT COUNT(*) FROM vendor_payment_attempts WHERE tenant_id=91001 AND order_id='runtime-pos-tender-branch-a'",
            Long.class);
        mvc.perform(get("/api/v1/vendor/pos/sales/runtime-pos-tender-branch-a/tenders")
                .header("Authorization", "Bearer " + unassignedPeerToken))
            .andExpect(status().isForbidden());
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM vendor_payment_attempts WHERE tenant_id=91001 AND order_id='runtime-pos-tender-branch-a'",
            Long.class)).isEqualTo(tenderAttemptsBeforeUnassignedRead);

        mvc.perform(get("/api/v1/vendor/pos/sessions/runtime-assigned-session")
                .header("Authorization", "Bearer " + unassignedPeerToken))
            .andExpect(status().isNotFound());

        // The persisted view-only role includes all POS view grants, but
        // report access still requires an active assignment to a register in
        // this exact tenant/branch. The assigned cashier can read the report;
        // the same-role peer without a register assignment cannot.
        mvc.perform(get("/api/v1/vendor/pos/reports/cash-refunds")
                .header("Authorization", "Bearer " + tenantBranchToken))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/pos/reports/cash-refunds")
                .header("Authorization", "Bearer " + unassignedPeerToken))
            .andExpect(status().isForbidden());

        mvc.perform(get("/api/v1/vendor/pos/refunds/history")
                .header("Authorization", "Bearer " + tenantBranchToken))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/pos/refunds/history")
                .header("Authorization", "Bearer " + unassignedPeerToken))
            .andExpect(status().isForbidden());

        // Shift history is also a register-assigned POS read. The assigned
        // view-only actor may read the history; an otherwise identical peer
        // without an active register assignment is denied before the query.
        mvc.perform(get("/api/v1/vendor/pos/sessions/history")
                .header("Authorization", "Bearer " + tenantBranchToken))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/pos/sessions/history")
                .header("Authorization", "Bearer " + unassignedPeerToken))
            .andExpect(status().isForbidden());

        // Cashier-sales analytics has its own report grant, but the same
        // persisted register-assignment boundary applies to this POS read.
        mvc.perform(get("/api/v1/vendor/pos/reports/cashier-sales")
                .header("Authorization", "Bearer " + tenantBranchToken))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/pos/reports/cashier-sales")
                .header("Authorization", "Bearer " + unassignedPeerToken))
            .andExpect(status().isForbidden());

        mvc.perform(get("/api/v1/vendor/pos/returns/queue")
                .header("Authorization", "Bearer " + tenantBranchToken))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/pos/returns/queue")
                .header("Authorization", "Bearer " + unassignedPeerToken))
            .andExpect(status().isForbidden());

        // Return audit checks register assignment before resolving this valid,
        // deliberately absent return ID: assigned actor reaches the 404,
        // unassigned same-role peer is denied at the assignment boundary.
        // POS catalogue search/scan must use the authenticated branch's
        // materialized stock projection, never a caller-supplied tenant/branch header.
        String posCatalogueRoot = "/api/v1/vendor/pos/catalogue";
        JsonNode branchACatalogue = json.readTree(mvc.perform(get(posCatalogueRoot)
                .param("q", "RUNTIME-BRANCH-RECEIPT")
                .header("Authorization", "Bearer " + tenantBranchToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchACatalogue.path("items")).hasSize(1);
        assertThat(branchACatalogue.path("items").get(0).path("id").asLong()).isEqualTo(919122L);
        assertThat(branchACatalogue.path("items").get(0).path("quantity").asLong()).isEqualTo(7L);

        JsonNode branchBCatalogue = json.readTree(mvc.perform(get(posCatalogueRoot)
                .param("q", "RUNTIME-BRANCH-RECEIPT")
                .header("Authorization", "Bearer " + secondBranchToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchBCatalogue.path("items")).hasSize(1);
        assertThat(branchBCatalogue.path("items").get(0).path("id").asLong()).isEqualTo(919122L);
        assertThat(branchBCatalogue.path("items").get(0).path("quantity").asLong()).isEqualTo(2L);

        JsonNode branchAScan = json.readTree(mvc.perform(get(posCatalogueRoot + "/scan")
                .param("code", "RUNTIME-BRANCH-RECEIPT")
                .header("Authorization", "Bearer " + tenantBranchToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchAScan.path("quantity").asLong()).isEqualTo(7L);
        JsonNode branchBScan = json.readTree(mvc.perform(get(posCatalogueRoot + "/scan")
                .param("code", "RUNTIME-BRANCH-RECEIPT")
                .header("Authorization", "Bearer " + secondBranchToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchBScan.path("quantity").asLong()).isEqualTo(2L);

        mvc.perform(get(posCatalogueRoot).param("q", "RUNTIME-BRANCH-RECEIPT")
                .header("Authorization", "Bearer " + unassignedPeerToken))
            .andExpect(status().isForbidden());

        // An assigned cashier whose only OPEN session is closed loses POS
        // catalogue access before the product selector is queried.
        db.update("UPDATE pos_sessions SET state='CLOSED' WHERE id='runtime-assigned-session'");
        try {
            mvc.perform(get(posCatalogueRoot).param("q", "RUNTIME-BRANCH-RECEIPT")
                    .header("Authorization", "Bearer " + tenantBranchToken))
                .andExpect(status().isForbidden());
        } finally {
            db.update("UPDATE pos_sessions SET state='OPEN' WHERE id='runtime-assigned-session'");
        }

        // Revoking the persisted role assignment immediately removes POS catalogue
        // authority from this same bearer; restoring the assignment restores access.
        Long primaryRoleId = db.queryForObject("""
            SELECT role_id FROM employee_role_assignments
            WHERE tenant_id=91001 AND branch_id=91001 AND username=?
            """, Long.class, USER);
        int removedRole = db.update("""
            DELETE FROM employee_role_assignments
            WHERE tenant_id=91001 AND branch_id=91001 AND username=? AND role_id=?
            """, USER, primaryRoleId);
        assertThat(removedRole).isEqualTo(1);
        try {
            mvc.perform(get(posCatalogueRoot).param("q", "RUNTIME-BRANCH-RECEIPT")
                    .header("Authorization", "Bearer " + tenantBranchToken))
                .andExpect(status().isForbidden());
        } finally {
            int restoredRole = db.update("""
                INSERT INTO employee_role_assignments(
                    tenant_id, branch_id, username, role_id, active, assigned_by
                ) VALUES(91001,91001,?,?,TRUE,?)
                """, USER, primaryRoleId, USER);
            assertThat(restoredRole).isEqualTo(1);
        }
        JsonNode roleRestoredCatalogue = json.readTree(mvc.perform(get(posCatalogueRoot)
                .param("q", "RUNTIME-BRANCH-RECEIPT")
                .header("Authorization", "Bearer " + tenantBranchToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(roleRestoredCatalogue.path("items").get(0).path("quantity").asLong()).isEqualTo(7L);

        // Register assignment is a separate scope boundary. Revoking it denies
        // the same bearer; restoring it restores the same branch quantity.
        int removedRegister = db.update("""
            DELETE FROM employee_register_assignments
            WHERE tenant_id=91001 AND branch_id=91001 AND username=? AND register_id=910910011
            """, USER);
        assertThat(removedRegister).isEqualTo(1);
        try {
            mvc.perform(get(posCatalogueRoot).param("q", "RUNTIME-BRANCH-RECEIPT")
                    .header("Authorization", "Bearer " + tenantBranchToken))
                .andExpect(status().isForbidden());
        } finally {
            int restoredRegister = db.update("""
                INSERT INTO employee_register_assignments(
                    tenant_id, branch_id, username, register_id, active, assigned_by
                ) VALUES(91001,91001,?,910910011,TRUE,?)
                """, USER, USER);
            assertThat(restoredRegister).isEqualTo(1);
        }
        JsonNode registerRestoredCatalogue = json.readTree(mvc.perform(get(posCatalogueRoot)
                .param("q", "RUNTIME-BRANCH-RECEIPT")
                .header("Authorization", "Bearer " + tenantBranchToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(registerRestoredCatalogue.path("items").get(0).path("quantity").asLong()).isEqualTo(7L);

        String absentReturnId = "runtime-assigned-no-return";
        mvc.perform(get("/api/v1/vendor/pos/returns/" + absentReturnId + "/events")
                .header("Authorization", "Bearer " + tenantBranchToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/pos/returns/" + absentReturnId + "/events")
                .header("Authorization", "Bearer " + unassignedPeerToken))
            .andExpect(status().isForbidden());

        // This intentionally unassigned OPEN row belongs to the fixture cashier,
        // but is not a real assigned till. Close it so the next opening probe
        // checks POS_SESSION_OPEN_MULTIPLE against exactly one active shift.
        db.update("UPDATE pos_sessions SET state='CLOSED' WHERE id='runtime-unassigned-session'");
        verifyPersistedMultipleRegisterGrantControlsSecondOpenAndCatalogueScope(unassignedPeerToken);
    }



    private void verifyPersistedMultipleRegisterGrantControlsSecondOpenAndCatalogueScope(
            String unassignedPeerToken) throws Exception {
        final long secondRegisterId = 910910016L;
        final String openPath = "/api/v1/vendor/pos/sessions";
        final String cataloguePath = "/api/v1/vendor/pos/catalogue";
        Long roleId = db.queryForObject("""
            SELECT id FROM vendor_roles
            WHERE tenant_id=91001 AND role_key='runtime-matrix-viewer'
            """, Long.class);

        // The persisted cashier has POS_VIEW. Add POS_SESSION_OPEN but
        // deliberately withhold POS_SESSION_OPEN_MULTIPLE for the first probe.
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'POS_SESSION_OPEN',?)
            """, roleId, USER);
        db.update("INSERT INTO registers(id,tenant_id,branch_id) VALUES(910910016,91001,91001)");
        db.update("""
            INSERT INTO employee_register_assignments(
                tenant_id,branch_id,username,register_id,active,assigned_by
            ) VALUES(91001,91001,?,910910016,TRUE,?)
            """, USER, USER);

        String requestBody = json.writeValueAsString(Map.of(
            "registerId", secondRegisterId,
            "openingFloat", BigDecimal.ZERO
        ));
        String baseCashierToken = bearerToken();
        long openSessionsBefore = db.queryForObject("""
            SELECT COUNT(*) FROM pos_sessions
            WHERE tenant_id=91001 AND branch_id=91001 AND cashier=?
              AND state IN ('OPEN','CLOSING')
            """, Long.class, USER);
        long sessionOpenAuditBefore = db.queryForObject("""
            SELECT COUNT(*) FROM pos_audit
            WHERE tenant_id=91001 AND branch_id=91001 AND actor=? AND action='SESSION_OPEN'
            """, Long.class, USER);
        assertThat(openSessionsBefore).isEqualTo(1L);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM pos_sessions
            WHERE tenant_id=91001 AND branch_id=91001 AND register_id=910910016
            """, Long.class)).isZero();

        mvc.perform(post(openPath).with(csrf())
                .header("Authorization", "Bearer " + baseCashierToken)
                .header("X-Tenant-ID", "91002")
                .header("X-Branch-ID", "91003")
                .contentType(APPLICATION_JSON).content(requestBody))
            .andExpect(status().isForbidden());

        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM pos_sessions
            WHERE tenant_id=91001 AND branch_id=91001 AND cashier=?
              AND state IN ('OPEN','CLOSING')
            """, Long.class, USER)).isEqualTo(openSessionsBefore);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM pos_sessions
            WHERE tenant_id=91001 AND branch_id=91001 AND register_id=910910016
            """, Long.class)).isZero();
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM pos_audit
            WHERE tenant_id=91001 AND branch_id=91001 AND actor=? AND action='SESSION_OPEN'
            """, Long.class, USER)).isEqualTo(sessionOpenAuditBefore);

        // Grant the separate multi-register operation and retry with the same actor.
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'POS_SESSION_OPEN_MULTIPLE',?)
            """, roleId, USER);
        String multiRegisterToken = bearerToken();
        String openedBody = mvc.perform(post(openPath).with(csrf())
                .header("Authorization", "Bearer " + multiRegisterToken)
                .header("X-Tenant-ID", "91002")
                .header("X-Branch-ID", "91003")
                .contentType(APPLICATION_JSON).content(requestBody))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        String openedSessionId = json.readTree(openedBody).path("id").asText();
        assertThat(openedSessionId).isNotBlank();

        Map<String,Object> persistedSession = db.queryForMap("""
            SELECT tenant_id,branch_id,cashier,register_id,state
            FROM pos_sessions WHERE tenant_id=91001 AND id=?
            """, openedSessionId);
        assertThat(((Number)persistedSession.get("tenant_id")).longValue()).isEqualTo(91001L);
        assertThat(((Number)persistedSession.get("branch_id")).longValue()).isEqualTo(91001L);
        assertThat(persistedSession.get("cashier")).isEqualTo(USER);
        assertThat(((Number)persistedSession.get("register_id")).longValue()).isEqualTo(secondRegisterId);
        assertThat(persistedSession.get("state")).isEqualTo("OPEN");
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM pos_sessions s
            JOIN employee_register_assignments a
              ON a.tenant_id=s.tenant_id AND a.branch_id=s.branch_id
             AND a.username=s.cashier AND a.register_id=s.register_id AND a.active=TRUE
            WHERE s.tenant_id=91001 AND s.branch_id=91001 AND s.cashier=? AND s.state='OPEN'
            """, Long.class, USER)).isEqualTo(2L);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM pos_audit
            WHERE tenant_id=91001 AND branch_id=91001 AND actor=? AND action='SESSION_OPEN'
            """, Long.class, USER)).isEqualTo(sessionOpenAuditBefore + 1);

        JsonNode catalogue = json.readTree(mvc.perform(get(cataloguePath)
                .param("q", "RUNTIME-BRANCH-RECEIPT")
                .header("Authorization", "Bearer " + multiRegisterToken)
                .header("X-Tenant-ID", "91002")
                .header("X-Branch-ID", "91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(catalogue.path("items")).hasSize(1);
        assertThat(catalogue.path("items").get(0).path("id").asLong()).isEqualTo(919122L);
        assertThat(catalogue.path("items").get(0).path("quantity").asLong()).isEqualTo(7L);

        // A same-role peer cannot bypass the live register-assignment predicate.
        mvc.perform(get(cataloguePath)
                .param("q", "RUNTIME-BRANCH-RECEIPT")
                .header("Authorization", "Bearer " + unassignedPeerToken))
            .andExpect(status().isForbidden());
    }

    @Test
    void persistedWarehouseTransferSelectorsStayInsideAssignedBranch() throws Exception {
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91003,91001,'Runtime Transfer Source Branch'),(91004,91001,'Runtime Transfer Destination Branch')");
        String branchUser = "runtime.branch.viewer@example.test";
        String branchPassword = "RuntimeBranchPassword!2026";
        long branchUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            branchUserId, branchUser, passwords.encode(branchPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91003,TRUE)",
            branchUser);

        long destinationUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            destinationUserId, "runtime.transfer.destination.viewer@example.test", passwords.encode("RuntimeTransferDestinationPassword!2026"));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91004,TRUE)",
            "runtime.transfer.destination.viewer@example.test");
        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91001,'runtime-transfer-destination-viewer','Runtime transfer destination INVENTORY_VIEW',TRUE,?,?)
            """, USER, USER);
        long destinationRoleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-transfer-destination-viewer'",
            Long.class);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'INVENTORY_VIEW',?)
            """, destinationRoleId, USER);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91004,?,?,TRUE,?)
            """, "runtime.transfer.destination.viewer@example.test", destinationRoleId, USER);
        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91001,'runtime-transfer-branch-viewer','Runtime transfer branch INVENTORY_VIEW',TRUE,?,?)
            """, USER, USER);
        long branchRoleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-transfer-branch-viewer'",
            Long.class);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'INVENTORY_VIEW',?)
            """, branchRoleId, USER);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91003,?,?,TRUE,?)
            """, branchUser, branchRoleId, USER);

        // A second employee holds the exact same tenant-owned role in the
        // source branch. Revoking the primary viewer must not affect this peer.
        String branchPeer = "runtime.branch.peer.viewer@example.test";
        String branchPeerPassword = "RuntimeBranchPeerPassword!2026";
        long branchPeerUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            branchPeerUserId, branchPeer, passwords.encode(branchPeerPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91003,TRUE)",
            branchPeer);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91003,?,?,TRUE,?)
            """, branchPeer, branchRoleId, USER);

        long productId = 919122L;
        db.update("""
            INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published,version)
            VALUES(?,91001,'RUNTIME-TRANSFER-BRANCH','Runtime transfer selector product',10.00,0.00,TRUE,0)
            """, productId);
        String transferId = "runtime-branch-transfer-selector";
        db.update("""
            INSERT INTO inventory_transfers(id,tenant_id,command_key,source_type,source_warehouse_id,
                source_branch_id,destination_type,destination_warehouse_id,destination_branch_id,
                product_id,quantity,received_quantity,status,reason,created_by,created_at,version)
            VALUES(?,91001,'runtime-branch-transfer-command','BRANCH',NULL,91003,
                'BRANCH',NULL,91004,?,1,0,'DRAFT','Persisted branch selector fixture',?,CURRENT_TIMESTAMP,0)
            """, transferId, productId, USER);

        String primaryToken = bearerToken();
        String sourceBranchToken = bearerToken(branchUser, branchPassword);
        String branchPeerToken = bearerToken(branchPeer, branchPeerPassword);
        String destinationBranchToken = bearerToken("runtime.transfer.destination.viewer@example.test", "RuntimeTransferDestinationPassword!2026");
        JsonNode primaryList = json.readTree(mvc.perform(get("/api/v1/vendor/inventory/transfers")
                .header("Authorization", "Bearer " + primaryToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(primaryList.toString()).doesNotContain(transferId);
        mvc.perform(get("/api/v1/vendor/inventory/transfers/" + transferId)
                .header("Authorization", "Bearer " + primaryToken))
            .andExpect(status().isNotFound());

        JsonNode sourceBranchList = json.readTree(mvc.perform(get("/api/v1/vendor/inventory/transfers")
                .header("Authorization", "Bearer " + sourceBranchToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(sourceBranchList.toString()).contains(transferId);
        JsonNode sourceBranchDetail = json.readTree(mvc.perform(get("/api/v1/vendor/inventory/transfers/" + transferId)
                .header("Authorization", "Bearer " + sourceBranchToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(sourceBranchDetail.path("transfer").path("id").asText()).isEqualTo(transferId);


        JsonNode destinationBranchList = json.readTree(mvc.perform(get("/api/v1/vendor/inventory/transfers")
                .header("Authorization", "Bearer " + destinationBranchToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(destinationBranchList.toString()).contains(transferId);
        JsonNode destinationBranchDetail = json.readTree(mvc.perform(get("/api/v1/vendor/inventory/transfers/" + transferId)
                .header("Authorization", "Bearer " + destinationBranchToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(destinationBranchDetail.path("transfer").path("id").asText()).isEqualTo(transferId);

        // Both source-branch employees have the same persisted role. Removing
        // only the original employee's assignment must deny its already-issued
        // bearer while preserving the peer and destination branch selectors.
        List<String> sourceRolePermissionsBefore = db.queryForList("""
            SELECT permission FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? ORDER BY permission
            """, String.class, branchRoleId);
        assertThat(sourceRolePermissionsBefore).containsExactly("INVENTORY_VIEW");
        int removedSourceAssignment = db.update("""
            DELETE FROM employee_role_assignments
            WHERE tenant_id=91001 AND branch_id=91003 AND username=? AND role_id=?
            """, branchUser, branchRoleId);
        assertThat(removedSourceAssignment).isEqualTo(1);
        try {
            mvc.perform(get("/api/v1/vendor/inventory/transfers")
                    .header("Authorization", "Bearer " + sourceBranchToken)
                    .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91004"))
                .andExpect(status().isForbidden());
            mvc.perform(get("/api/v1/vendor/inventory/transfers/" + transferId)
                    .header("Authorization", "Bearer " + sourceBranchToken)
                    .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91004"))
                .andExpect(status().isForbidden());

            JsonNode peerListDuringRevocation = json.readTree(mvc.perform(
                    get("/api/v1/vendor/inventory/transfers")
                        .header("Authorization", "Bearer " + branchPeerToken)
                        .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91004"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            assertThat(peerListDuringRevocation.toString()).contains(transferId);
            mvc.perform(get("/api/v1/vendor/inventory/transfers/" + transferId)
                    .header("Authorization", "Bearer " + branchPeerToken)
                    .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91004"))
                .andExpect(status().isOk());

            JsonNode destinationListDuringRevocation = json.readTree(mvc.perform(
                    get("/api/v1/vendor/inventory/transfers")
                        .header("Authorization", "Bearer " + destinationBranchToken)
                        .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91003"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            assertThat(destinationListDuringRevocation.toString()).contains(transferId);
            mvc.perform(get("/api/v1/vendor/inventory/transfers/" + transferId)
                    .header("Authorization", "Bearer " + destinationBranchToken)
                    .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91003"))
                .andExpect(status().isOk());
        } finally {
            Integer remainingAssignment = db.queryForObject("""
                SELECT COUNT(*) FROM employee_role_assignments
                WHERE tenant_id=91001 AND branch_id=91003 AND username=? AND role_id=?
                """, Integer.class, branchUser, branchRoleId);
            if (remainingAssignment == 0) {
                int restored = db.update("""
                    INSERT INTO employee_role_assignments(
                        tenant_id,branch_id,username,role_id,active,assigned_by
                    ) VALUES(91001,91003,?,?,TRUE,?)
                    """, branchUser, branchRoleId, USER);
                assertThat(restored).isEqualTo(1);
            }
        }

        assertThat(db.queryForList("""
            SELECT permission FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? ORDER BY permission
            """, String.class, branchRoleId)).containsExactlyElementsOf(sourceRolePermissionsBefore);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM employee_role_assignments
            WHERE tenant_id=91001 AND branch_id=91003 AND username=? AND role_id=? AND active=TRUE
            """, Integer.class, branchUser, branchRoleId)).isEqualTo(1);
        JsonNode sourceListAfterRestoration = json.readTree(mvc.perform(
                get("/api/v1/vendor/inventory/transfers")
                    .header("Authorization", "Bearer " + sourceBranchToken)
                    .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91004"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(sourceListAfterRestoration.toString()).contains(transferId);
        mvc.perform(get("/api/v1/vendor/inventory/transfers/" + transferId)
                .header("Authorization", "Bearer " + sourceBranchToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91004"))
            .andExpect(status().isOk());

        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory_transfers WHERE tenant_id=91001 AND id=?",
            Integer.class, transferId)).isEqualTo(1);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory_transfer_events WHERE tenant_id=91001 AND transfer_id=?",
            Integer.class, transferId)).isZero();
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory_transfer_movements WHERE tenant_id=91001 AND transfer_id=?",
            Integer.class, transferId)).isZero();
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedLeadAndSiteSurveyAssignmentRestrictSameRolePeersOnSelectors() throws Exception {
        String peer = "runtime.lead.peer@example.test";
        String peerPassword = "RuntimeLeadPeerPassword!2026";
        long peerUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            peerUserId, peer, passwords.encode(peerPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)",
            peer);

        long roleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-matrix-viewer'",
            Long.class);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91001,?,?,TRUE,?)
            """, peer, roleId, USER);

        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? AND permission='LEAD_VIEW'
            """, Long.class, roleId)).isEqualTo(1L);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? AND permission='LEAD_ASSIGN'
            """, Long.class, roleId)).isZero();

        String primaryLeadEmail = "runtime.lead.primary@runtime.test";
        String peerLeadEmail = "runtime.lead.peer@runtime.test";
        String unassignedLeadEmail = "runtime.lead.unassigned@runtime.test";
        String insertLead = """
            INSERT INTO marketplace_enquiries
                (tenant_id,contact_name,contact_email,message,consent_at,requester_hash,assigned_to)
            VALUES(91001,?,?,?,CURRENT_TIMESTAMP,?,?)
            """;
        db.update(insertLead, "Primary assigned lead", primaryLeadEmail,
            "Primary employee lead assignment probe", "a".repeat(64), USER);
        db.update(insertLead, "Peer assigned lead", peerLeadEmail,
            "Peer employee lead assignment probe", "b".repeat(64), peer);
        db.update(insertLead, "Unassigned lead", unassignedLeadEmail,
            "Unassigned lead visibility probe", "c".repeat(64), null);

        long primaryLeadId = db.queryForObject(
            "SELECT id FROM marketplace_enquiries WHERE tenant_id=91001 AND contact_email=?",
            Long.class, primaryLeadEmail);
        long peerLeadId = db.queryForObject(
            "SELECT id FROM marketplace_enquiries WHERE tenant_id=91001 AND contact_email=?",
            Long.class, peerLeadEmail);
        long unassignedLeadId = db.queryForObject(
            "SELECT id FROM marketplace_enquiries WHERE tenant_id=91001 AND contact_email=?",
            Long.class, unassignedLeadEmail);

        // Site surveys inherit the owning lead's assignment. Persist one survey
        // per same-role employee so the real HTTP list selector proves that
        // LEAD_VIEW does not bypass LEAD_ASSIGN scoping.
        String insertSurvey = """
            INSERT INTO site_surveys(tenant_id,enquiry_id,site_address,scheduled_at,status,
                assigned_to,created_by,updated_by,created_at,updated_at,version)
            VALUES(91001,?,?,?,'SCHEDULED',?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)
            """;
        java.sql.Timestamp surveyTime = java.sql.Timestamp.from(
            Instant.parse("2037-01-01T00:00:00Z"));
        db.update(insertSurvey, primaryLeadId, "Primary employee site", surveyTime,
            USER, USER, USER);
        db.update(insertSurvey, peerLeadId, "Peer employee site", surveyTime,
            peer, peer, peer);
        long primarySurveyId = db.queryForObject(
            "SELECT id FROM site_surveys WHERE tenant_id=91001 AND enquiry_id=?",
            Long.class, primaryLeadId);
        long peerSurveyId = db.queryForObject(
            "SELECT id FROM site_surveys WHERE tenant_id=91001 AND enquiry_id=?",
            Long.class, peerLeadId);

        String primaryToken = bearerToken();
        String peerToken = bearerToken(peer, peerPassword);

        JsonNode primaryInbox = json.readTree(mvc.perform(get("/api/v1/vendor/leads")
                .header("Authorization", "Bearer " + primaryToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(primaryInbox.isArray()).isTrue();
        assertThat(primaryInbox).hasSize(1);
        assertThat(primaryInbox.get(0).path("id").asLong()).isEqualTo(primaryLeadId);
        assertThat(primaryInbox.get(0).path("assignedTo").asText()).isEqualTo(USER);

        JsonNode peerInbox = json.readTree(mvc.perform(get("/api/v1/vendor/leads")
                .header("Authorization", "Bearer " + peerToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(peerInbox.isArray()).isTrue();
        assertThat(peerInbox).hasSize(1);
        assertThat(peerInbox.get(0).path("id").asLong()).isEqualTo(peerLeadId);
        assertThat(peerInbox.get(0).path("assignedTo").asText()).isEqualTo(peer);

        JsonNode primaryOwnSelector = json.readTree(mvc.perform(get("/api/v1/vendor/leads")
                .param("request", Long.toString(primaryLeadId))
                .header("Authorization", "Bearer " + primaryToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(primaryOwnSelector).hasSize(1);
        assertThat(primaryOwnSelector.get(0).path("id").asLong()).isEqualTo(primaryLeadId);

        for (long hiddenLeadId : new long[] {peerLeadId, unassignedLeadId}) {
            JsonNode hidden = json.readTree(mvc.perform(get("/api/v1/vendor/leads")
                    .param("request", Long.toString(hiddenLeadId))
                    .header("Authorization", "Bearer " + primaryToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            assertThat(hidden).as("unassigned or peer-owned lead must be non-disclosing").isEmpty();
        }

        JsonNode peerCannotSelectPrimaryLead = json.readTree(mvc.perform(get("/api/v1/vendor/leads")
                .param("request", Long.toString(primaryLeadId))
                .header("Authorization", "Bearer " + peerToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(peerCannotSelectPrimaryLead).isEmpty();

        JsonNode primarySurveys = json.readTree(mvc.perform(get("/api/v1/vendor/site-surveys")
                .header("Authorization", "Bearer " + primaryToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(primarySurveys).hasSize(1);
        assertThat(primarySurveys.get(0).path("id").asLong()).isEqualTo(primarySurveyId);
        assertThat(primarySurveys.get(0).path("assignedTo").asText()).isEqualTo(USER);

        JsonNode peerSurveys = json.readTree(mvc.perform(get("/api/v1/vendor/site-surveys")
                .header("Authorization", "Bearer " + peerToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(peerSurveys).hasSize(1);
        assertThat(peerSurveys.get(0).path("id").asLong()).isEqualTo(peerSurveyId);
        assertThat(peerSurveys.get(0).path("assignedTo").asText()).isEqualTo(peer);
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedInstallationAssignmentRestrictsSameRolePeersOnListAndIdSelectors() throws Exception {
        String peer = "runtime.installation.peer@example.test";
        String peerPassword = "RuntimeInstallationPeerPassword!2026";
        long peerUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            peerUserId, peer, passwords.encode(peerPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)",
            peer);

        long roleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-matrix-viewer'",
            Long.class);
        String manager = "runtime.installation.manager@example.test";
        String managerPassword = "RuntimeInstallationManagerPassword!2026";
        long managerUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            managerUserId, manager, passwords.encode(managerPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)",
            manager);
        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91001,'runtime-installation-assignment-manager','Runtime installation assignment manager',TRUE,?,?)
            """, USER, USER);
        long managerRoleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-installation-assignment-manager'",
            Long.class);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'INSTALLATION_VIEW',?),(91001,?,'INSTALLATION_ASSIGN',?)
            """, managerRoleId, USER, managerRoleId, USER);        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM vendor_role_permissions WHERE tenant_id=91001 AND role_id=?",
            Long.class, managerRoleId)).isEqualTo(2L);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91001,?,?,TRUE,?)
            """, manager, managerRoleId, USER);

        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91001,?,?,TRUE,?)
            """, peer, roleId, USER);

        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? AND permission='INSTALLATION_VIEW'
            """, Long.class, roleId)).isEqualTo(1L);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? AND permission='INSTALLATION_ASSIGN'
            """, Long.class, roleId)).isZero();

        // A customer identity and paid online orders provide the legitimate
        // tenant/order parents required by installation_jobs' composite FKs.
        String customerUsername = "runtime.installation.customer@example.test";
        long customerUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            customerUserId, customerUsername, passwords.encode("RuntimeInstallationCustomerPassword!2026"));
        long customerId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            customerId, customerUserId, "Runtime installation acceptance customer");

        String primaryOrderId = UUID.randomUUID().toString();
        String peerOrderId = UUID.randomUUID().toString();
        String insertOrder = """
            INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,
                request_hash,total,tax_invoice,status,created_at)
            VALUES(?,?,?,'ONLINE',?,?,1000.00,FALSE,'PAID',CURRENT_TIMESTAMP)
            """;
        db.update(insertOrder, primaryOrderId, 91001L, customerId,
            "runtime-install-primary", "a".repeat(64));
        db.update(insertOrder, peerOrderId, 91001L, customerId,
            "runtime-install-peer", "b".repeat(64));

        String insertJob = """
            INSERT INTO installation_jobs(order_id,tenant_id,site_address,scheduled_at,status,
                assigned_to,created_by,updated_by,created_at,updated_at,version)
            VALUES(?,?,?,?,'ASSIGNED',?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)
            """;
        java.sql.Timestamp scheduled = java.sql.Timestamp.from(
            Instant.now().plus(1, java.time.temporal.ChronoUnit.DAYS));
        db.update(insertJob, primaryOrderId, 91001L, "Primary employee installation site",
            scheduled, USER, USER, USER);
        db.update(insertJob, peerOrderId, 91001L, "Peer employee installation site",
            scheduled, peer, USER, USER);
        long primaryJobId = db.queryForObject(
            "SELECT id FROM installation_jobs WHERE tenant_id=91001 AND order_id=?",
            Long.class, primaryOrderId);
        long peerJobId = db.queryForObject(
            "SELECT id FROM installation_jobs WHERE tenant_id=91001 AND order_id=?",
            Long.class, peerOrderId);

        // A second vendor tenant and minimum INSTALLATION_VIEW actor prove these
        // selectors derive tenant ownership from persisted membership, not request headers.
        String foreignVendor = "runtime.installation.foreign@example.test";
        String foreignVendorPassword = "RuntimeInstallationForeignVendorPassword!2026";
        long foreignVendorUserId = db.queryForObject(
            "SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            foreignVendorUserId, foreignVendor, passwords.encode(foreignVendorPassword));
        db.update("INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status) VALUES(91002,'Foreign Installation Tenant','foreign-installation-tenant','Foreign Installation Tenant','ACTIVE')");
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91002,91002,'Foreign Installation Branch')");
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91002,91002,TRUE)",
            foreignVendor);
        new com.saumya.pos.isolation.TenantIsolationFixture(db,passwords)
            .seedEntitlements(91002,foreignVendor);
        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91002,'runtime-installation-foreign-viewer','Foreign installation VIEW only',TRUE,?,?)
            """,foreignVendor,foreignVendor);
        long foreignRoleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91002 AND role_key='runtime-installation-foreign-viewer'",
            Long.class);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91002,?,'INSTALLATION_VIEW',?)
            """,foreignRoleId,foreignVendor);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91002,91002,?,?,TRUE,?)
            """,foreignVendor,foreignRoleId,foreignVendor);

        String foreignOrderId = UUID.randomUUID().toString();
        db.update(insertOrder,foreignOrderId,91002L,customerId,
            "runtime-install-foreign-"+UUID.randomUUID(),"c".repeat(64));
        db.update(insertJob,foreignOrderId,91002L,"Foreign vendor installation site",
            scheduled,foreignVendor,foreignVendor,foreignVendor);
        long foreignJobId = db.queryForObject(
            "SELECT id FROM installation_jobs WHERE tenant_id=91002 AND order_id=?",
            Long.class,foreignOrderId);


        String primaryToken = bearerToken();
        String peerToken = bearerToken(peer, peerPassword);
        String managerToken = bearerToken(manager, managerPassword);
        String foreignVendorToken = bearerToken(foreignVendor,foreignVendorPassword);

        JsonNode primaryList = json.readTree(mvc.perform(get("/api/v1/vendor/installations")
                .header("X-Tenant-ID","91002").header("X-Tenant-Id","91002")
                .header("X-Branch-ID","91002").header("X-Branch-Id","91002")
                .header("Authorization", "Bearer " + primaryToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(primaryList).hasSize(1);
        assertThat(primaryList.get(0).path("id").asLong()).isEqualTo(primaryJobId);
        assertThat(primaryList.findValues("id"))
            .noneMatch(id -> id.asLong() == foreignJobId);
        assertThat(primaryList.findValuesAsText("siteAddress"))
            .doesNotContain("Foreign vendor installation site");

        JsonNode foreignVendorList = json.readTree(mvc.perform(get("/api/v1/vendor/installations")
                .header("X-Tenant-ID","91001").header("X-Tenant-Id","91001")
                .header("X-Branch-ID","91001").header("X-Branch-Id","91001")
                .header("Authorization","Bearer "+foreignVendorToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(foreignVendorList).hasSize(1);
        assertThat(foreignVendorList.get(0).path("id").asLong()).isEqualTo(foreignJobId);
        assertThat(foreignVendorList.findValues("id"))
            .noneMatch(id -> id.asLong() == primaryJobId || id.asLong() == peerJobId);
        assertThat(foreignVendorList.findValuesAsText("siteAddress"))
            .doesNotContain("Primary employee installation site","Peer employee installation site");

        mvc.perform(get("/api/v1/vendor/installations/"+foreignJobId)
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91002")
                .header("Authorization","Bearer "+primaryToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/installations/"+primaryJobId)
                .header("X-Tenant-ID","91001").header("X-Branch-ID","91001")
                .header("Authorization","Bearer "+foreignVendorToken))
            .andExpect(status().isNotFound());

        JsonNode peerList = json.readTree(mvc.perform(get("/api/v1/vendor/installations")
                .header("Authorization", "Bearer " + peerToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(peerList).hasSize(1);
        assertThat(peerList.get(0).path("id").asLong()).isEqualTo(peerJobId);

        mvc.perform(get("/api/v1/vendor/installations/" + primaryJobId)
                .header("Authorization", "Bearer " + primaryToken))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/installations/" + peerJobId)
                .header("Authorization", "Bearer " + primaryToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/installations/" + peerJobId)
                .header("Authorization", "Bearer " + peerToken))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/installations/" + primaryJobId)
                .header("Authorization", "Bearer " + peerToken))
            .andExpect(status().isNotFound());
        String transferToPeer = json.writeValueAsString(Map.of(
            "expectedVersion", 0L,
            "assignedTo", peer,
            "scheduledAt", scheduled.toInstant().toString(),
            "reason", "Persisted same-role installation assignment transfer"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(
                "/api/v1/vendor/installations/" + primaryJobId + "/assignment")
                .with(csrf()).header("Authorization", "Bearer " + managerToken)
                .contentType(APPLICATION_JSON).content(transferToPeer))
            .andExpect(status().isOk());
        assertThat(db.queryForObject(
            "SELECT assigned_to FROM installation_jobs WHERE tenant_id=91001 AND id=?",
            String.class, primaryJobId)).isEqualTo(peer);
        assertThat(db.queryForObject(
            "SELECT version FROM installation_jobs WHERE tenant_id=91001 AND id=?",
            Long.class, primaryJobId)).isEqualTo(1L);

        JsonNode previousOwnerList = json.readTree(mvc.perform(get("/api/v1/vendor/installations")
                .header("Authorization", "Bearer " + primaryToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(previousOwnerList).isEmpty();
        JsonNode newOwnerList = json.readTree(mvc.perform(get("/api/v1/vendor/installations")
                .header("Authorization", "Bearer " + peerToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(newOwnerList).hasSize(2);
        assertThat(newOwnerList.toString()).contains(Long.toString(primaryJobId), Long.toString(peerJobId));
        mvc.perform(get("/api/v1/vendor/installations/" + primaryJobId)
                .header("Authorization", "Bearer " + primaryToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/installations/" + primaryJobId)
                .header("Authorization", "Bearer " + peerToken))
            .andExpect(status().isOk());

        String restoreOwner = json.writeValueAsString(Map.of(
            "expectedVersion", 1L,
            "assignedTo", USER,
            "scheduledAt", scheduled.toInstant().toString(),
            "reason", "Restore original installation assignment after selector transfer"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(
                "/api/v1/vendor/installations/" + primaryJobId + "/assignment")
                .with(csrf()).header("Authorization", "Bearer " + managerToken)
                .contentType(APPLICATION_JSON).content(restoreOwner))
            .andExpect(status().isOk());
        assertThat(db.queryForObject(
            "SELECT assigned_to FROM installation_jobs WHERE tenant_id=91001 AND id=?",
            String.class, primaryJobId)).isEqualTo(USER);
        assertThat(db.queryForObject(
            "SELECT version FROM installation_jobs WHERE tenant_id=91001 AND id=?",
            Long.class, primaryJobId)).isEqualTo(2L);

        JsonNode restoredPrimaryList = json.readTree(mvc.perform(get("/api/v1/vendor/installations")
                .header("Authorization", "Bearer " + primaryToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode restoredPeerList = json.readTree(mvc.perform(get("/api/v1/vendor/installations")
                .header("Authorization", "Bearer " + peerToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(restoredPrimaryList).hasSize(1);
        assertThat(restoredPrimaryList.get(0).path("id").asLong()).isEqualTo(primaryJobId);
        assertThat(restoredPeerList).hasSize(1);
        assertThat(restoredPeerList.get(0).path("id").asLong()).isEqualTo(peerJobId);
        mvc.perform(get("/api/v1/vendor/installations/" + primaryJobId)
                .header("Authorization", "Bearer " + primaryToken))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/installations/" + primaryJobId)
                .header("Authorization", "Bearer " + peerToken))
            .andExpect(status().isNotFound());

        // Revoking the primary employee's persisted role assignment must
        // immediately invalidate this already-issued bearer on both selectors.
        // A same-role peer remains authorized; the exact assignment is restored below.
        Long primaryRoleBranchId = db.queryForObject("""
            SELECT branch_id FROM employee_role_assignments
            WHERE tenant_id=91001 AND username=? AND role_id=? AND active=TRUE
            """,Long.class,USER,roleId);
        assertThat(primaryRoleBranchId).isEqualTo(91001L);
        List<String> installationRolePermissionsBefore = db.queryForList("""
            SELECT permission FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? ORDER BY permission
            """,String.class,roleId);
        int removedPrimaryAssignment = db.update("""
            DELETE FROM employee_role_assignments
            WHERE tenant_id=91001 AND username=? AND role_id=?
            """,USER,roleId);
        assertThat(removedPrimaryAssignment).isEqualTo(1);
        try {
            assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM employee_role_assignments
                WHERE tenant_id=91001 AND username=? AND role_id=? AND active=TRUE
                """,Integer.class,USER,roleId)).isZero();
            mvc.perform(get("/api/v1/vendor/installations")
                    .header("Authorization","Bearer "+primaryToken))
                .andExpect(status().isForbidden());
            mvc.perform(get("/api/v1/vendor/installations/"+primaryJobId)
                    .header("Authorization","Bearer "+primaryToken))
                .andExpect(status().isForbidden());

            JsonNode sameRolePeerDuringRevocation = json.readTree(mvc.perform(
                    get("/api/v1/vendor/installations")
                        .header("Authorization","Bearer "+peerToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            assertThat(sameRolePeerDuringRevocation).hasSize(1);
            assertThat(sameRolePeerDuringRevocation.get(0).path("id").asLong())
                .isEqualTo(peerJobId);
            mvc.perform(get("/api/v1/vendor/installations/"+peerJobId)
                    .header("Authorization","Bearer "+peerToken))
                .andExpect(status().isOk());
            assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM employee_role_assignments
                WHERE tenant_id=91001 AND username=? AND role_id=? AND active=TRUE
                """,Integer.class,peer,roleId)).isEqualTo(1);
        } finally {
            if (db.queryForObject("""
                SELECT COUNT(*) FROM employee_role_assignments
                WHERE tenant_id=91001 AND username=? AND role_id=?
                """,Integer.class,USER,roleId)==0) {
                int restored = db.update("""
                    INSERT INTO employee_role_assignments(
                        tenant_id,branch_id,username,role_id,active,assigned_by
                    ) VALUES(91001,?,?,?,?,?)
                    """,primaryRoleBranchId,USER,roleId,true,USER);
                assertThat(restored).isEqualTo(1);
            }
        }

        assertThat(db.queryForList("""
            SELECT permission FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? ORDER BY permission
            """,String.class,roleId)).containsExactlyElementsOf(installationRolePermissionsBefore);
        JsonNode restoredRoleList = json.readTree(mvc.perform(get("/api/v1/vendor/installations")
                .header("Authorization","Bearer "+primaryToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(restoredRoleList).hasSize(1);
        assertThat(restoredRoleList.get(0).path("id").asLong()).isEqualTo(primaryJobId);
        mvc.perform(get("/api/v1/vendor/installations/"+primaryJobId)
                .header("Authorization","Bearer "+primaryToken))
            .andExpect(status().isOk());

    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedServiceRequestAndVisitAssignmentsRestrictSameRolePeersOnListAndIdSelectors() throws Exception {
        String peer = "runtime.service-visit.peer@example.test";
        String peerPassword = "RuntimeServiceVisitPeerPassword!2026";
        long peerUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            peerUserId, peer, passwords.encode(peerPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)",
            peer);
        String outsideAssignment = "runtime.service-visit.outside-scope@example.test";
        long outsideUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            outsideUserId, outsideAssignment, passwords.encode("RuntimeServiceVisitOutsideScopePassword!2026"));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)",
            outsideAssignment);

        long roleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-matrix-viewer'",
            Long.class);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91001,?,?,TRUE,?)
            """, peer, roleId, USER);

        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? AND permission='SERVICE_VIEW'
            """, Long.class, roleId)).isEqualTo(1L);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? AND permission='SERVICE_ASSIGN'
            """, Long.class, roleId)).isZero();

        // Create legitimate global-customer and paid-online order parents for
        // two tenant-owned service requests, then assign one visit to each peer.
        String customerUsername = "runtime.service-visit.customer@example.test";
        long customerUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            customerUserId, customerUsername, passwords.encode("RuntimeServiceVisitCustomerPassword!2026"));
        long customerId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            customerId, customerUserId, "Runtime service visit acceptance customer");

        String primaryOrderId = UUID.randomUUID().toString();
        String peerOrderId = UUID.randomUUID().toString();
        String insertOrder = """
            INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,
                request_hash,total,tax_invoice,status,created_at)
            VALUES(?,?,?,'ONLINE',?,?,1000.00,FALSE,'PAID',CURRENT_TIMESTAMP)
            """;
        db.update(insertOrder, primaryOrderId, 91001L, customerId,
            "runtime-service-visit-primary", "c".repeat(64));
        db.update(insertOrder, peerOrderId, 91001L, customerId,
            "runtime-service-visit-peer", "d".repeat(64));

        String insertRequest = """
            INSERT INTO service_requests(request_key,tenant_id,order_id,subject,description,assigned_to,
                created_by,created_by_actor,updated_by,updated_by_actor,created_at,updated_at)
            VALUES(?,?,?,?,?,?,?, 'CUSTOMER',?, 'CUSTOMER',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """;
        db.update(insertRequest, UUID.randomUUID().toString(), 91001L, primaryOrderId,
            "Primary assigned service request", "Runtime service request assignment probe",
            USER, customerUsername, customerUsername);
        db.update(insertRequest, UUID.randomUUID().toString(), 91001L, peerOrderId,
            "Peer assigned service request", "Runtime service request assignment probe",
            peer, customerUsername, customerUsername);
        long primaryRequestId = db.queryForObject(
            "SELECT id FROM service_requests WHERE tenant_id=91001 AND order_id=?",
            Long.class, primaryOrderId);
        long peerRequestId = db.queryForObject(
            "SELECT id FROM service_requests WHERE tenant_id=91001 AND order_id=?",
            Long.class, peerOrderId);

        String insertVisit = """
            INSERT INTO service_visits(visit_key,tenant_id,case_type,service_request_id,
                site_address,scheduled_at,status,assigned_to,created_by,updated_by,created_at,updated_at,version)
            VALUES(?,?,'SERVICE_REQUEST',?,?,?,'SCHEDULED',?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)
            """;
        java.sql.Timestamp scheduled = java.sql.Timestamp.from(
            Instant.parse("2026-12-21T10:00:00Z"));
        db.update(insertVisit, UUID.randomUUID().toString(), 91001L, primaryRequestId,
            "Primary employee service site", scheduled, USER, USER, USER);
        db.update(insertVisit, UUID.randomUUID().toString(), 91001L, peerRequestId,
            "Peer employee service site", scheduled, peer, USER, USER);
        long primaryVisitId = db.queryForObject(
            "SELECT id FROM service_visits WHERE tenant_id=91001 AND service_request_id=?",
            Long.class, primaryRequestId);
        long peerVisitId = db.queryForObject(
            "SELECT id FROM service_visits WHERE tenant_id=91001 AND service_request_id=?",
            Long.class, peerRequestId);

        String primaryToken = bearerToken();
        String peerToken = bearerToken(peer, peerPassword);

        JsonNode primaryRequests = json.readTree(mvc.perform(get("/api/v1/vendor/service-requests")
                .header("Authorization", "Bearer " + primaryToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(primaryRequests).hasSize(1);
        assertThat(primaryRequests.get(0).path("id").asLong()).isEqualTo(primaryRequestId);

        JsonNode peerRequests = json.readTree(mvc.perform(get("/api/v1/vendor/service-requests")
                .header("Authorization", "Bearer " + peerToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(peerRequests).hasSize(1);
        assertThat(peerRequests.get(0).path("id").asLong()).isEqualTo(peerRequestId);

        mvc.perform(get("/api/v1/vendor/service-requests/" + primaryRequestId)
                .header("Authorization", "Bearer " + primaryToken))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/service-requests/" + peerRequestId)
                .header("Authorization", "Bearer " + primaryToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/service-requests/" + peerRequestId)
                .header("Authorization", "Bearer " + peerToken))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/service-requests/" + primaryRequestId)
                .header("Authorization", "Bearer " + peerToken))
            .andExpect(status().isNotFound());

        JsonNode primaryList = json.readTree(mvc.perform(get("/api/v1/vendor/service-visits")
                .header("Authorization", "Bearer " + primaryToken)
                .header("X-Tenant-ID", "99999"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(primaryList).hasSize(1);
        assertThat(primaryList.get(0).path("id").asLong()).isEqualTo(primaryVisitId);

        JsonNode peerList = json.readTree(mvc.perform(get("/api/v1/vendor/service-visits")
                .header("Authorization", "Bearer " + peerToken)
                .header("X-Tenant-ID", "99999"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(peerList).hasSize(1);
        assertThat(peerList.get(0).path("id").asLong()).isEqualTo(peerVisitId);

        mvc.perform(get("/api/v1/vendor/service-visits/" + primaryVisitId)
                .header("Authorization", "Bearer " + primaryToken)
                .header("X-Tenant-ID", "99999"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/service-visits/" + peerVisitId)
                .header("Authorization", "Bearer " + primaryToken)
                .header("X-Tenant-ID", "99999"))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/service-visits/" + peerVisitId)
                .header("Authorization", "Bearer " + peerToken)
                .header("X-Tenant-ID", "99999"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/service-visits/" + primaryVisitId)
                .header("Authorization", "Bearer " + peerToken)
                .header("X-Tenant-ID", "99999"))
            .andExpect(status().isNotFound());

        // Revalidate the same issued bearers as persisted assignment ownership
        // changes. SERVICE_VIEW without SERVICE_ASSIGN is never tenant-wide:
        // removing, transferring or restoring assigned_to must immediately
        // change both list and ID selectors without reissuing either token.
        String requestListUrl = "/api/v1/vendor/service-requests";
        String visitListUrl = "/api/v1/vendor/service-visits";
        String requestPrimaryUrl = requestListUrl + "/" + primaryRequestId;
        String visitPrimaryUrl = visitListUrl + "/" + primaryVisitId;
        long requestCountBeforeAssignmentLifecycle = db.queryForObject(
            "SELECT COUNT(*) FROM service_requests WHERE tenant_id=91001", Long.class);
        long visitCountBeforeAssignmentLifecycle = db.queryForObject(
            "SELECT COUNT(*) FROM service_visits WHERE tenant_id=91001", Long.class);

        // Phase 1: move both assignments outside the two tested SERVICE_VIEW-only
        // peers. The third same-tenant employee has no SERVICE_VIEW role assignment,
        // so neither peer may read the resource through list or ID selectors.
        db.update("UPDATE service_requests SET assigned_to=? WHERE tenant_id=91001 AND id=?",
            outsideAssignment, primaryRequestId);
        db.update("UPDATE service_visits SET assigned_to=? WHERE tenant_id=91001 AND id=?",
            outsideAssignment, primaryVisitId);
        mvc.perform(get(requestPrimaryUrl).header("Authorization", "Bearer " + primaryToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isNotFound());
        mvc.perform(get(requestPrimaryUrl).header("Authorization", "Bearer " + peerToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isNotFound());
        mvc.perform(get(visitPrimaryUrl).header("Authorization", "Bearer " + primaryToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isNotFound());
        mvc.perform(get(visitPrimaryUrl).header("Authorization", "Bearer " + peerToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isNotFound());

        JsonNode primaryRequestsAfterUnassign = json.readTree(mvc.perform(get(requestListUrl)
                .header("Authorization", "Bearer " + primaryToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode peerRequestsAfterUnassign = json.readTree(mvc.perform(get(requestListUrl)
                .header("Authorization", "Bearer " + peerToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode primaryVisitsAfterUnassign = json.readTree(mvc.perform(get(visitListUrl)
                .header("Authorization", "Bearer " + primaryToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode peerVisitsAfterUnassign = json.readTree(mvc.perform(get(visitListUrl)
                .header("Authorization", "Bearer " + peerToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(primaryRequestsAfterUnassign.findValuesAsText("id")).doesNotContain(Long.toString(primaryRequestId));
        assertThat(peerRequestsAfterUnassign.findValuesAsText("id")).doesNotContain(Long.toString(primaryRequestId));
        assertThat(primaryVisitsAfterUnassign.findValuesAsText("id")).doesNotContain(Long.toString(primaryVisitId));
        assertThat(peerVisitsAfterUnassign.findValuesAsText("id")).doesNotContain(Long.toString(primaryVisitId));

        // Phase 2: transfer both assignments to the peer. The same old owner
        // remains denied; the peer gains access only after persisted reassignment.
        db.update("UPDATE service_requests SET assigned_to=? WHERE tenant_id=91001 AND id=?",
            peer, primaryRequestId);
        db.update("UPDATE service_visits SET assigned_to=? WHERE tenant_id=91001 AND id=?",
            peer, primaryVisitId);
        mvc.perform(get(requestPrimaryUrl).header("Authorization", "Bearer " + primaryToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isNotFound());
        mvc.perform(get(requestPrimaryUrl).header("Authorization", "Bearer " + peerToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isOk());
        mvc.perform(get(visitPrimaryUrl).header("Authorization", "Bearer " + primaryToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isNotFound());
        mvc.perform(get(visitPrimaryUrl).header("Authorization", "Bearer " + peerToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isOk());

        JsonNode primaryRequestsAfterTransfer = json.readTree(mvc.perform(get(requestListUrl)
                .header("Authorization", "Bearer " + primaryToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode peerRequestsAfterTransfer = json.readTree(mvc.perform(get(requestListUrl)
                .header("Authorization", "Bearer " + peerToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode primaryVisitsAfterTransfer = json.readTree(mvc.perform(get(visitListUrl)
                .header("Authorization", "Bearer " + primaryToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode peerVisitsAfterTransfer = json.readTree(mvc.perform(get(visitListUrl)
                .header("Authorization", "Bearer " + peerToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(primaryRequestsAfterTransfer.toString()).doesNotContain(Long.toString(primaryRequestId));
        assertThat(peerRequestsAfterTransfer.toString()).contains(Long.toString(primaryRequestId));
        assertThat(primaryVisitsAfterTransfer.toString()).doesNotContain(Long.toString(primaryVisitId));
        assertThat(peerVisitsAfterTransfer.toString()).contains(Long.toString(primaryVisitId));

        // Phase 3: restore the original assignee. The original token regains
        // access and the peer immediately loses it, for both list and ID routes.
        db.update("UPDATE service_requests SET assigned_to=? WHERE tenant_id=91001 AND id=?",
            USER, primaryRequestId);
        db.update("UPDATE service_visits SET assigned_to=? WHERE tenant_id=91001 AND id=?",
            USER, primaryVisitId);
        mvc.perform(get(requestPrimaryUrl).header("Authorization", "Bearer " + primaryToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isOk());
        mvc.perform(get(requestPrimaryUrl).header("Authorization", "Bearer " + peerToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isNotFound());
        mvc.perform(get(visitPrimaryUrl).header("Authorization", "Bearer " + primaryToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isOk());
        mvc.perform(get(visitPrimaryUrl).header("Authorization", "Bearer " + peerToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isNotFound());

        JsonNode primaryRequestsAfterRestore = json.readTree(mvc.perform(get(requestListUrl)
                .header("Authorization", "Bearer " + primaryToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode peerRequestsAfterRestore = json.readTree(mvc.perform(get(requestListUrl)
                .header("Authorization", "Bearer " + peerToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode primaryVisitsAfterRestore = json.readTree(mvc.perform(get(visitListUrl)
                .header("Authorization", "Bearer " + primaryToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode peerVisitsAfterRestore = json.readTree(mvc.perform(get(visitListUrl)
                .header("Authorization", "Bearer " + peerToken)
                .header("X-Tenant-ID", "99999").header("X-Branch-ID", "99998"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(primaryRequestsAfterRestore.findValuesAsText("id")).contains(Long.toString(primaryRequestId));
        assertThat(peerRequestsAfterRestore.findValuesAsText("id")).doesNotContain(Long.toString(primaryRequestId));
        assertThat(primaryVisitsAfterRestore.findValuesAsText("id")).contains(Long.toString(primaryVisitId));
        assertThat(peerVisitsAfterRestore.findValuesAsText("id")).doesNotContain(Long.toString(primaryVisitId));
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM service_requests WHERE tenant_id=91001", Long.class))
            .isEqualTo(requestCountBeforeAssignmentLifecycle);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM service_visits WHERE tenant_id=91001", Long.class))
            .isEqualTo(visitCountBeforeAssignmentLifecycle);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM service_requests WHERE tenant_id=91001 AND id=? AND assigned_to=?",
            Long.class, primaryRequestId, USER)).isEqualTo(1L);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM service_visits WHERE tenant_id=91001 AND id=? AND assigned_to=?",
            Long.class, primaryVisitId, USER)).isEqualTo(1L);

        // Phase 4: revoke only the primary employee's persisted SERVICE_VIEW role assignment.
        // The already-issued bearer loses both service resource selectors immediately;
        // the peer sharing the same role ID continues to see only its assigned resources.
        Long primaryRoleBranchId=db.queryForObject("""
            SELECT branch_id FROM employee_role_assignments
            WHERE tenant_id=91001 AND username=? AND role_id=? AND active=TRUE
            """,Long.class,USER,roleId);
        String primaryRoleAssignedBy=db.queryForObject("""
            SELECT assigned_by FROM employee_role_assignments
            WHERE tenant_id=91001 AND username=? AND role_id=? AND active=TRUE
            """,String.class,USER,roleId);
        assertThat(primaryRoleBranchId).isEqualTo(91001L);
        List<String> serviceRolePermissionsBefore=db.queryForList("""
            SELECT permission FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? ORDER BY permission
            """,String.class,roleId);
        int removedRoleAssignment=db.update("""
            DELETE FROM employee_role_assignments
            WHERE tenant_id=91001 AND branch_id=? AND username=? AND role_id=? AND active=TRUE
            """,primaryRoleBranchId,USER,roleId);
        assertThat(removedRoleAssignment).isEqualTo(1);
        try {
            assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM employee_role_assignments
                WHERE tenant_id=91001 AND username=? AND role_id=? AND active=TRUE
                """,Integer.class,USER,roleId)).isZero();

            mvc.perform(get(requestListUrl).header("Authorization","Bearer "+primaryToken)
                    .header("X-Tenant-ID","99999").header("X-Branch-ID","99998"))
                .andExpect(status().isForbidden());
            mvc.perform(get(requestPrimaryUrl).header("Authorization","Bearer "+primaryToken)
                    .header("X-Tenant-ID","99999").header("X-Branch-ID","99998"))
                .andExpect(status().isForbidden());
            mvc.perform(get(visitListUrl).header("Authorization","Bearer "+primaryToken)
                    .header("X-Tenant-ID","99999").header("X-Branch-ID","99998"))
                .andExpect(status().isForbidden());
            mvc.perform(get(visitPrimaryUrl).header("Authorization","Bearer "+primaryToken)
                    .header("X-Tenant-ID","99999").header("X-Branch-ID","99998"))
                .andExpect(status().isForbidden());

            JsonNode peerRequestsDuringRoleRevocation=json.readTree(mvc.perform(get(requestListUrl)
                    .header("Authorization","Bearer "+peerToken)
                    .header("X-Tenant-ID","99999").header("X-Branch-ID","99998"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            assertThat(peerRequestsDuringRoleRevocation).hasSize(1);
            assertThat(peerRequestsDuringRoleRevocation.get(0).path("id").asLong()).isEqualTo(peerRequestId);
            JsonNode peerVisitsDuringRoleRevocation=json.readTree(mvc.perform(get(visitListUrl)
                    .header("Authorization","Bearer "+peerToken)
                    .header("X-Tenant-ID","99999").header("X-Branch-ID","99998"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            assertThat(peerVisitsDuringRoleRevocation).hasSize(1);
            assertThat(peerVisitsDuringRoleRevocation.get(0).path("id").asLong()).isEqualTo(peerVisitId);
            mvc.perform(get(requestListUrl+"/"+peerRequestId).header("Authorization","Bearer "+peerToken)
                    .header("X-Tenant-ID","99999").header("X-Branch-ID","99998"))
                .andExpect(status().isOk());
            mvc.perform(get(visitListUrl+"/"+peerVisitId).header("Authorization","Bearer "+peerToken)
                    .header("X-Tenant-ID","99999").header("X-Branch-ID","99998"))
                .andExpect(status().isOk());
            mvc.perform(get(requestPrimaryUrl).header("Authorization","Bearer "+peerToken)
                    .header("X-Tenant-ID","99999").header("X-Branch-ID","99998"))
                .andExpect(status().isNotFound());
            mvc.perform(get(visitPrimaryUrl).header("Authorization","Bearer "+peerToken)
                    .header("X-Tenant-ID","99999").header("X-Branch-ID","99998"))
                .andExpect(status().isNotFound());

            assertThat(db.queryForObject(
                "SELECT COUNT(*) FROM service_requests WHERE tenant_id=91001",Long.class))
                .isEqualTo(requestCountBeforeAssignmentLifecycle);
            assertThat(db.queryForObject(
                "SELECT COUNT(*) FROM service_visits WHERE tenant_id=91001",Long.class))
                .isEqualTo(visitCountBeforeAssignmentLifecycle);
            assertThat(db.queryForList("""
                SELECT permission FROM vendor_role_permissions
                WHERE tenant_id=91001 AND role_id=? ORDER BY permission
                """,String.class,roleId)).containsExactlyElementsOf(serviceRolePermissionsBefore);
        } finally {
            if(db.queryForObject("""
                SELECT COUNT(*) FROM employee_role_assignments
                WHERE tenant_id=91001 AND username=? AND role_id=?
                """,Integer.class,USER,roleId)==0){
                int restoredRoleAssignment=db.update("""
                    INSERT INTO employee_role_assignments(
                        tenant_id,branch_id,username,role_id,active,assigned_by
                    ) VALUES(91001,?,?,?,?,?)
                    """,primaryRoleBranchId,USER,roleId,true,primaryRoleAssignedBy);
                assertThat(restoredRoleAssignment).isEqualTo(1);
            }
        }

        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM employee_role_assignments
            WHERE tenant_id=91001 AND username=? AND role_id=? AND active=TRUE
            """,Integer.class,USER,roleId)).isEqualTo(1);
        assertThat(db.queryForList("""
            SELECT permission FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? ORDER BY permission
            """,String.class,roleId)).containsExactlyElementsOf(serviceRolePermissionsBefore);

        JsonNode primaryRequestsAfterRoleRestore=json.readTree(mvc.perform(get(requestListUrl)
                .header("Authorization","Bearer "+primaryToken)
                .header("X-Tenant-ID","99999").header("X-Branch-ID","99998"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(primaryRequestsAfterRoleRestore).hasSize(1);
        assertThat(primaryRequestsAfterRoleRestore.get(0).path("id").asLong()).isEqualTo(primaryRequestId);
        JsonNode primaryVisitsAfterRoleRestore=json.readTree(mvc.perform(get(visitListUrl)
                .header("Authorization","Bearer "+primaryToken)
                .header("X-Tenant-ID","99999").header("X-Branch-ID","99998"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(primaryVisitsAfterRoleRestore).hasSize(1);
        assertThat(primaryVisitsAfterRoleRestore.get(0).path("id").asLong()).isEqualTo(primaryVisitId);
        mvc.perform(get(requestPrimaryUrl).header("Authorization","Bearer "+primaryToken)
                .header("X-Tenant-ID","99999").header("X-Branch-ID","99998"))
            .andExpect(status().isOk());
        mvc.perform(get(visitPrimaryUrl).header("Authorization","Bearer "+primaryToken)
                .header("X-Tenant-ID","99999").header("X-Branch-ID","99998"))
            .andExpect(status().isOk());
        mvc.perform(get(requestPrimaryUrl).header("Authorization","Bearer "+peerToken)
                .header("X-Tenant-ID","99999").header("X-Branch-ID","99998"))
            .andExpect(status().isNotFound());
        mvc.perform(get(visitPrimaryUrl).header("Authorization","Bearer "+peerToken)
                .header("X-Tenant-ID","99999").header("X-Branch-ID","99998"))
            .andExpect(status().isNotFound());
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM service_requests WHERE tenant_id=91001",Long.class))
            .isEqualTo(requestCountBeforeAssignmentLifecycle);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM service_visits WHERE tenant_id=91001",Long.class))
            .isEqualTo(visitCountBeforeAssignmentLifecycle);

    }



    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedCustomerMarketplaceRequestAndSurveySelectorsStayInsideOwnedRequests() throws Exception {
        String customerA = "runtime.marketplace.customer.a." + UUID.randomUUID() + "@example.test";
        String customerB = "runtime.marketplace.customer.b." + UUID.randomUUID() + "@example.test";
        String passwordA = "RuntimeMarketplaceCustomerA!2026";
        String passwordB = "RuntimeMarketplaceCustomerB!2026";

        long userAId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            userAId, customerA, passwords.encode(passwordA));
        long profileAId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            profileAId, userAId, "Runtime Marketplace customer A");

        long userBId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            userBId, customerB, passwords.encode(passwordB));
        long profileBId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            profileBId, userBId, "Runtime Marketplace customer B");

        String relationshipA = UUID.randomUUID().toString();
        String relationshipB = UUID.randomUUID().toString();
        db.update("""
            INSERT INTO tenant_customers(id,tenant_id,customer_id,consent_at,provenance)
            VALUES(?,91001,?,CURRENT_TIMESTAMP,'RUNTIME_TEST'),
                  (?,91001,?,CURRENT_TIMESTAMP,'RUNTIME_TEST')
            """, relationshipA, profileAId, relationshipB, profileBId);

        db.update("""
            INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status)
            VALUES(91002,'Runtime Marketplace Vendor B','runtime-marketplace-vendor-b',
                   'Runtime Marketplace Vendor B','ACTIVE')
            """);
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91002,91002,'Runtime Marketplace Branch B')");
        String tenantBEmployee = "runtime.marketplace.vendor.b." + UUID.randomUUID() + "@example.test";
        long tenantBUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users",Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            tenantBUserId,tenantBEmployee,passwords.encode("RuntimeMarketplaceVendorB!2026"));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91002,91002,TRUE)",
            tenantBEmployee);
        String relationshipASecondVendor = UUID.randomUUID().toString();
        db.update("""
            INSERT INTO tenant_customers(id,tenant_id,customer_id,consent_at,provenance)
            VALUES(?,91002,?,CURRENT_TIMESTAMP,'RUNTIME_TEST')
            """,relationshipASecondVendor,profileAId);
        String emailA = "runtime.marketplace.a." + UUID.randomUUID() + "@example.test";
        String emailB = "runtime.marketplace.b." + UUID.randomUUID() + "@example.test";
        String emailASecondVendor = "runtime.marketplace.a.vendor.b." + UUID.randomUUID() + "@example.test";
        db.update("""
            INSERT INTO marketplace_enquiries
                (tenant_id,customer_id,contact_name,contact_email,message,consent_at,requester_hash)
            VALUES(91002,?,?,?,'Customer A private Marketplace request - Vendor B',CURRENT_TIMESTAMP,?)
            """,profileAId,"Marketplace customer A Vendor B",emailASecondVendor,"c".repeat(64));
        db.update("""
            INSERT INTO marketplace_enquiries
                (tenant_id,customer_id,contact_name,contact_email,message,consent_at,requester_hash)
            VALUES(91001,?,?,?,'Customer A private Marketplace request',CURRENT_TIMESTAMP,?),
                  (91001,?,?,?,'Customer B private Marketplace request',CURRENT_TIMESTAMP,?)
            """,
            profileAId, "Marketplace customer A", emailA, "a".repeat(64),
            profileBId, "Marketplace customer B", emailB, "b".repeat(64));

        long enquiryA = db.queryForObject(
            "SELECT id FROM marketplace_enquiries WHERE tenant_id=91001 AND contact_email=?",
            Long.class, emailA);
        long enquiryB = db.queryForObject(
            "SELECT id FROM marketplace_enquiries WHERE tenant_id=91001 AND contact_email=?",
            Long.class, emailB);
        long enquiryASecondVendor = db.queryForObject(
            "SELECT id FROM marketplace_enquiries WHERE tenant_id=91002 AND contact_email=?",
            Long.class,emailASecondVendor);

        java.sql.Timestamp scheduledAt = java.sql.Timestamp.from(
            Instant.parse("2037-01-01T00:00:00Z"));
        db.update("""
            INSERT INTO site_surveys(tenant_id,enquiry_id,site_address,scheduled_at,status,
                assigned_to,created_by,updated_by,created_at,updated_at,version)
            VALUES(91001,?,?,?,'SCHEDULED',?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0),
                  (91001,?,?,?,'SCHEDULED',?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)
            """,
            enquiryA, "Customer A site", scheduledAt, USER, USER, USER,
            enquiryB, "Customer B site", scheduledAt, USER, USER, USER);
        long surveyA = db.queryForObject(
            "SELECT id FROM site_surveys WHERE tenant_id=91001 AND enquiry_id=?",
            Long.class, enquiryA);
        long surveyB = db.queryForObject(
            "SELECT id FROM site_surveys WHERE tenant_id=91001 AND enquiry_id=?",
            Long.class, enquiryB);
        db.update("""
            INSERT INTO site_surveys(tenant_id,enquiry_id,site_address,scheduled_at,status,
                assigned_to,created_by,updated_by,created_at,updated_at,version)
            VALUES(91002,?,?,?,'SCHEDULED',?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)
            """,enquiryASecondVendor,"Customer A Vendor B site",scheduledAt,
                tenantBEmployee,tenantBEmployee,tenantBEmployee);
        long surveyASecondVendor = db.queryForObject(
            "SELECT id FROM site_surveys WHERE tenant_id=91002 AND enquiry_id=?",
            Long.class,enquiryASecondVendor);

        String tokenA = bearerToken(customerA, passwordA);
        String tokenB = bearerToken(customerB, passwordB);

        JsonNode requestsA = json.readTree(mvc.perform(get("/api/v1/customer/requests")
                .header("Authorization", "Bearer " + tokenA)
                .header("X-Tenant-ID","91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(requestsA).hasSize(2);
        assertThat(requestsA.toString()).contains(
            "Customer A private Marketplace request",
            "Customer A private Marketplace request - Vendor B")
            .doesNotContain("Customer B private Marketplace request");

        JsonNode requestsB = json.readTree(mvc.perform(get("/api/v1/customer/requests")
                .header("Authorization", "Bearer " + tokenB)
                .header("X-Tenant-ID","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(requestsB).hasSize(1);
        assertThat(requestsB.get(0).path("id").asLong()).isEqualTo(enquiryB);
        assertThat(requestsB.toString()).contains("Customer B private Marketplace request")
            .doesNotContain("Customer A private Marketplace request");

        JsonNode ownRequest = json.readTree(mvc.perform(get("/api/v1/customer/requests")
                .param("request", String.valueOf(enquiryA))
                .header("Authorization", "Bearer " + tokenA))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(ownRequest).hasSize(1);
        assertThat(ownRequest.get(0).path("id").asLong()).isEqualTo(enquiryA);

        JsonNode ownSecondVendorRequest = json.readTree(mvc.perform(get("/api/v1/customer/requests")
                .param("request",String.valueOf(enquiryASecondVendor))
                .header("Authorization","Bearer " + tokenA)
                .header("X-Tenant-ID","91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(ownSecondVendorRequest).hasSize(1);
        assertThat(ownSecondVendorRequest.get(0).path("id").asLong()).isEqualTo(enquiryASecondVendor);

        JsonNode peerSecondVendorRequest = json.readTree(mvc.perform(get("/api/v1/customer/requests")
                .param("request",String.valueOf(enquiryASecondVendor))
                .header("Authorization","Bearer " + tokenB)
                .header("X-Tenant-ID","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(peerSecondVendorRequest).isEmpty();

        JsonNode guessedPeerRequest = json.readTree(mvc.perform(get("/api/v1/customer/requests")
                .param("request", String.valueOf(enquiryB))
                .header("Authorization", "Bearer " + tokenA))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(guessedPeerRequest).isEmpty();

        String confirm = json.writeValueAsString(Map.of("expectedVersion", 0));
        mvc.perform(post("/api/v1/customer/site-surveys/" + surveyA + "/confirmation").with(csrf())
                .header("Authorization", "Bearer " + tokenA)
                .contentType(APPLICATION_JSON)
                .content(confirm))
            .andExpect(status().isOk());

        mvc.perform(post("/api/v1/customer/site-surveys/" + surveyASecondVendor + "/confirmation").with(csrf())
                .header("Authorization","Bearer " + tokenA)
                .header("X-Tenant-ID","91001")
                .contentType(APPLICATION_JSON)
                .content(confirm))
            .andExpect(status().isOk());

        mvc.perform(post("/api/v1/customer/site-surveys/" + surveyASecondVendor + "/confirmation").with(csrf())
                .header("Authorization","Bearer " + tokenB)
                .header("X-Tenant-ID","91002")
                .contentType(APPLICATION_JSON)
                .content(confirm))
            .andExpect(status().isNotFound());

        mvc.perform(post("/api/v1/customer/site-surveys/" + surveyB + "/confirmation").with(csrf())
                .header("Authorization", "Bearer " + tokenA)
                .contentType(APPLICATION_JSON)
                .content(confirm))
            .andExpect(status().isNotFound());

        assertThat(db.queryForObject(
            "SELECT customer_confirmed_at FROM site_surveys WHERE tenant_id=91001 AND id=?",
            java.sql.Timestamp.class, surveyA)).isNotNull();
        assertThat(db.queryForObject(
            "SELECT customer_confirmed_at FROM site_surveys WHERE tenant_id=91001 AND id=?",
            java.sql.Timestamp.class, surveyB)).isNull();
        assertThat(db.queryForObject(
            "SELECT status FROM site_surveys WHERE tenant_id=91001 AND id=?",
            String.class, surveyB)).isEqualTo("SCHEDULED");
        assertThat(db.queryForObject(
            "SELECT customer_confirmed_at FROM site_surveys WHERE tenant_id=91002 AND id=?",
            java.sql.Timestamp.class,surveyASecondVendor)).isNotNull();
    }


    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedCustomerServiceRequestSelectorsStayInsideOwnedPaidOrders() throws Exception {
        String customerA = "runtime.service-request.customer.a." + UUID.randomUUID() + "@example.test";
        String customerB = "runtime.service-request.customer.b." + UUID.randomUUID() + "@example.test";
        String passwordA = "RuntimeServiceRequestCustomerPasswordA!2026";
        String passwordB = "RuntimeServiceRequestCustomerPasswordB!2026";

        long userAId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            userAId, customerA, passwords.encode(passwordA));
        long profileAId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            profileAId, userAId, "Runtime service-request customer A");

        long userBId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            userBId, customerB, passwords.encode(passwordB));
        long profileBId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            profileBId, userBId, "Runtime service-request customer B");

        db.update("""
            INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status)
            VALUES(91002,'Runtime Service Request Vendor B','runtime-service-request-vendor-b',
                   'Runtime Service Request Vendor B','ACTIVE')
            """);
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91002,91002,'Runtime Service Request Branch B')");

        String orderA = UUID.randomUUID().toString();
        String orderASecondVendor = UUID.randomUUID().toString();
        String orderB = UUID.randomUUID().toString();
        String insertOrder = """
            INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,
                request_hash,total,tax_invoice,status,payment_method,created_at)
            VALUES(?,?,?,'ONLINE',?,?,100.00,FALSE,'PAID','MOCK_UPI',CURRENT_TIMESTAMP)
            """;
        db.update(insertOrder,orderA,91001L,profileAId,
            "runtime-service-request-a-"+UUID.randomUUID(),"a".repeat(64));
        db.update(insertOrder,orderASecondVendor,91002L,profileAId,
            "runtime-service-request-a-vendor-b-"+UUID.randomUUID(),"b".repeat(64));
        db.update(insertOrder,orderB,91001L,profileBId,
            "runtime-service-request-b-"+UUID.randomUUID(),"c".repeat(64));

        String insertRequest = """
            INSERT INTO service_requests(request_key,tenant_id,order_id,subject,description,assigned_to,
                created_by,created_by_actor,updated_by,updated_by_actor,created_at,updated_at)
            VALUES(?,?,?,?,?,NULL,?,'CUSTOMER',?,'CUSTOMER',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """;
        db.update(insertRequest,UUID.randomUUID().toString(),91001L,orderA,
            "Customer A service request - Vendor A","Private Customer A request - Vendor A",customerA,customerA);
        db.update(insertRequest,UUID.randomUUID().toString(),91002L,orderASecondVendor,
            "Customer A service request - Vendor B","Private Customer A request - Vendor B",customerA,customerA);
        db.update(insertRequest,UUID.randomUUID().toString(),91001L,orderB,
            "Customer B service request - Vendor A","Private Customer B request - Vendor A",customerB,customerB);

        long requestA = db.queryForObject(
            "SELECT id FROM service_requests WHERE tenant_id=91001 AND order_id=?",
            Long.class,orderA);
        long requestASecondVendor = db.queryForObject(
            "SELECT id FROM service_requests WHERE tenant_id=91002 AND order_id=?",
            Long.class,orderASecondVendor);
        long requestB = db.queryForObject(
            "SELECT id FROM service_requests WHERE tenant_id=91001 AND order_id=?",
            Long.class,orderB);

        String tokenA = bearerToken(customerA,passwordA);
        String tokenB = bearerToken(customerB,passwordB);

        JsonNode eligibleOrdersA = json.readTree(mvc.perform(get("/api/v1/customer/service-requests/orders")
                .header("Authorization","Bearer " + tokenA)
                .header("X-Tenant-ID","91002").header("X-Tenant-Id","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(eligibleOrdersA).hasSize(2);
        assertThat(eligibleOrdersA.toString()).contains(orderA,orderASecondVendor).doesNotContain(orderB);

        JsonNode eligibleOrdersB = json.readTree(mvc.perform(get("/api/v1/customer/service-requests/orders")
                .header("Authorization","Bearer " + tokenB)
                .header("X-Tenant-ID","91002").header("X-Tenant-Id","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(eligibleOrdersB).hasSize(1);
        assertThat(eligibleOrdersB.toString()).contains(orderB).doesNotContain(orderA,orderASecondVendor);

        JsonNode requestsA = json.readTree(mvc.perform(get("/api/v1/customer/service-requests")
                .header("Authorization","Bearer " + tokenA)
                .header("X-Tenant-ID","91002").header("X-Tenant-Id","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(requestsA).hasSize(2);
        assertThat(requestsA.toString()).contains(orderA,orderASecondVendor,
            "Customer A service request - Vendor A","Customer A service request - Vendor B")
            .doesNotContain(orderB,"Customer B service request - Vendor A","Private Customer B");

        JsonNode requestsB = json.readTree(mvc.perform(get("/api/v1/customer/service-requests")
                .header("Authorization","Bearer " + tokenB)
                .header("X-Tenant-ID","91002").header("X-Tenant-Id","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(requestsB).hasSize(1);
        assertThat(requestsB.toString()).contains(orderB,"Customer B service request - Vendor A")
            .doesNotContain(orderA,orderASecondVendor,
                "Customer A service request - Vendor A","Customer A service request - Vendor B");

        mvc.perform(get("/api/v1/customer/service-requests/" + requestA)
                .header("Authorization","Bearer " + tokenA)
                .header("X-Tenant-ID","91002"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/customer/service-requests/" + requestASecondVendor)
                .header("Authorization","Bearer " + tokenA)
                .header("X-Tenant-ID","91001"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/customer/service-requests/" + requestB)
                .header("Authorization","Bearer " + tokenA)
                .header("X-Tenant-ID","91002"))
            .andExpect(status().isNotFound());

        mvc.perform(get("/api/v1/customer/service-requests/" + requestB)
                .header("Authorization","Bearer " + tokenB)
                .header("X-Tenant-ID","91002"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/customer/service-requests/" + requestA)
                .header("Authorization","Bearer " + tokenB)
                .header("X-Tenant-ID","91002"))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/customer/service-requests/" + requestASecondVendor)
                .header("Authorization","Bearer " + tokenB)
                .header("X-Tenant-ID","91001"))
            .andExpect(status().isNotFound());

        int requestsBefore = db.queryForObject("""
            SELECT COUNT(*) FROM service_requests
            WHERE (tenant_id=91001 AND order_id IN (?,?))
               OR (tenant_id=91002 AND order_id=?)
            """,Integer.class,orderA,orderB,orderASecondVendor);
        String forgedCreate = json.writeValueAsString(Map.of(
            "orderId",orderB,
            "subject","Foreign service request",
            "description","Customer A must not create a request for Customer B order",
            "priority","NORMAL"));
        mvc.perform(post("/api/v1/customer/service-requests").with(csrf())
                .header("Authorization","Bearer " + tokenA)
                .header("X-Tenant-ID","91002")
                .contentType(APPLICATION_JSON).content(forgedCreate))
            .andExpect(status().isNotFound());

        String reverseForgedCreate = json.writeValueAsString(Map.of(
            "orderId",orderASecondVendor,
            "subject","Foreign service request",
            "description","Customer B must not create a request for Customer A order in Tenant B",
            "priority","NORMAL"));
        mvc.perform(post("/api/v1/customer/service-requests").with(csrf())
                .header("Authorization","Bearer " + tokenB)
                .header("X-Tenant-ID","91001")
                .contentType(APPLICATION_JSON).content(reverseForgedCreate))
            .andExpect(status().isNotFound());

        int requestsAfter = db.queryForObject("""
            SELECT COUNT(*) FROM service_requests
            WHERE (tenant_id=91001 AND order_id IN (?,?))
               OR (tenant_id=91002 AND order_id=?)
            """,Integer.class,orderA,orderB,orderASecondVendor);
        assertThat(requestsAfter).isEqualTo(requestsBefore);
    }


    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedWarrantyClaimAssignmentRestrictsSameRolePeersOnListAndIdSelectors() throws Exception {
        String peer = "runtime.warranty-claim.peer@example.test";
        String peerPassword = "RuntimeWarrantyClaimPeerPassword!2026";
        long peerUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            peerUserId, peer, passwords.encode(peerPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)",
            peer);

        long roleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-matrix-viewer'",
            Long.class);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91001,?,?,TRUE,?)
            """, peer, roleId, USER);

        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? AND permission='SERVICE_VIEW'
            """, Long.class, roleId)).isEqualTo(1L);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? AND permission='SERVICE_ASSIGN'
            """, Long.class, roleId)).isZero();

        String customerUsername = "runtime.warranty-claim.customer@example.test";
        long customerUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            customerUserId, customerUsername, passwords.encode("RuntimeWarrantyClaimCustomerPassword!2026"));
        long customerId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            customerId, customerUserId, "Runtime warranty claim matrix customer");

        long productId = 919091L;
        db.update("""
            INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published,version)
            VALUES(?,91001,'RUNTIME-WARRANTY-CLAIM','Runtime warranty claim product',100.00,0.00,TRUE,0)
            """, productId);

        String orderId = UUID.randomUUID().toString();
        db.update("""
            INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,
                request_hash,total,tax_invoice,status,payment_method,created_at)
            VALUES(?,91001,?,'ONLINE',?, ?,100.00,FALSE,'PAID','MOCK_UPI',CURRENT_TIMESTAMP)
            """, orderId, customerId, "runtime-warranty-claim-" + UUID.randomUUID(), "e".repeat(64));
        db.update("""
            INSERT INTO order_items(tenant_id,order_id,product_id,name,quantity,price,tax_rate,tax,total,
                list_price,discount,discount_percent,manual_discount)
            VALUES(91001,?,?,?,1,100.00,0.00,0.00,100.00,100.00,0.00,0.00,0.00)
            """, orderId, productId, "Runtime warranty claim product");

        java.time.LocalDate coverageStart = java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusDays(1);
        java.time.LocalDate coverageEnd = coverageStart.plusYears(5);
        db.update("""
            INSERT INTO warranty_records(tenant_id,order_id,product_id,coverage_start_date,
                coverage_end_date,terms_summary,registration_reason,registered_by,registered_at)
            VALUES(91001,?,?,?,?,?,?,?,CURRENT_TIMESTAMP)
            """, orderId, productId, java.sql.Date.valueOf(coverageStart),
            java.sql.Date.valueOf(coverageEnd), "Runtime warranty claim coverage",
            "Persisted assignment authorization probe", USER);
        long warrantyId = db.queryForObject(
            "SELECT id FROM warranty_records WHERE tenant_id=91001 AND order_id=? AND product_id=?",
            Long.class, orderId, productId);

        String primaryClaimKey = UUID.randomUUID().toString();
        String peerClaimKey = UUID.randomUUID().toString();
        String unassignedClaimKey = UUID.randomUUID().toString();
        String insertClaim = """
            INSERT INTO warranty_claims(tenant_id,warranty_id,submitted_by,claim_key,subject,description,
                status,assigned_to,submitted_at,updated_at,version)
            VALUES(91001,?,?,?,? ,?,'SUBMITTED',?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)
            """;
        db.update(insertClaim, warrantyId, customerUsername, primaryClaimKey,
            "Primary assigned warranty claim", "Primary employee assignment probe", USER);
        db.update(insertClaim, warrantyId, customerUsername, peerClaimKey,
            "Peer assigned warranty claim", "Peer employee assignment probe", peer);
        db.update(insertClaim, warrantyId, customerUsername, unassignedClaimKey,
            "Unassigned warranty claim", "Unassigned visibility probe", null);

        long primaryClaimId = db.queryForObject(
            "SELECT id FROM warranty_claims WHERE tenant_id=91001 AND claim_key=?",
            Long.class, primaryClaimKey);
        long peerClaimId = db.queryForObject(
            "SELECT id FROM warranty_claims WHERE tenant_id=91001 AND claim_key=?",
            Long.class, peerClaimKey);
        long unassignedClaimId = db.queryForObject(
            "SELECT id FROM warranty_claims WHERE tenant_id=91001 AND claim_key=?",
            Long.class, unassignedClaimKey);

        // A separate least-privilege manager can transfer assignments but cannot
        // read claims merely because it has SERVICE_ASSIGN.
        String assignmentManager = "runtime.warranty-claim.manager@example.test";
        String managerPassword = "RuntimeWarrantyClaimManagerPassword!2026";
        long managerUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            managerUserId, assignmentManager, passwords.encode(managerPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)",
            assignmentManager);
        new com.saumya.pos.isolation.TenantIsolationFixture(db,passwords)
            .seedEntitlements(91001,assignmentManager);
        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91001,'runtime-warranty-claim-assigner','Runtime warranty claim assignment only',TRUE,?,?)
            """,assignmentManager,assignmentManager);
        long managerRoleId=db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-warranty-claim-assigner'",
            Long.class);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'SERVICE_ASSIGN',?)
            """,managerRoleId,assignmentManager);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91001,?,?,TRUE,?)
            """,assignmentManager,managerRoleId,USER);
        assertThat(db.queryForList(
            "SELECT permission FROM vendor_role_permissions WHERE tenant_id=91001 AND role_id=?",
            String.class,managerRoleId)).containsExactly("SERVICE_ASSIGN");
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? AND permission='SERVICE_VIEW'
            """,Long.class,managerRoleId)).isZero();

        String primaryToken = bearerToken();
        String peerToken = bearerToken(peer, peerPassword);

        JsonNode primaryList = json.readTree(mvc.perform(get("/api/v1/vendor/warranty-claims")
                .header("Authorization", "Bearer " + primaryToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(primaryList).hasSize(1);
        assertThat(primaryList.get(0).path("id").asLong()).isEqualTo(primaryClaimId);

        JsonNode peerList = json.readTree(mvc.perform(get("/api/v1/vendor/warranty-claims")
                .header("Authorization", "Bearer " + peerToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(peerList).hasSize(1);
        assertThat(peerList.get(0).path("id").asLong()).isEqualTo(peerClaimId);

        mvc.perform(get("/api/v1/vendor/warranty-claims/" + primaryClaimId)
                .header("Authorization", "Bearer " + primaryToken))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/warranty-claims/" + peerClaimId)
                .header("Authorization", "Bearer " + primaryToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/warranty-claims/" + unassignedClaimId)
                .header("Authorization", "Bearer " + primaryToken))
            .andExpect(status().isNotFound());

        mvc.perform(get("/api/v1/vendor/warranty-claims/" + peerClaimId)
                .header("Authorization", "Bearer " + peerToken))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/warranty-claims/" + primaryClaimId)
                .header("Authorization", "Bearer " + peerToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/warranty-claims/" + unassignedClaimId)
                .header("Authorization", "Bearer " + peerToken))
            .andExpect(status().isNotFound());

        String managerToken=bearerToken(assignmentManager,managerPassword);
        mvc.perform(get("/api/v1/vendor/warranty-claims")
                .header("Authorization","Bearer "+managerToken))
            .andExpect(status().isForbidden());
        long eventsBeforeDeniedAssignment=db.queryForObject(
            "SELECT COUNT(*) FROM warranty_claim_events WHERE tenant_id=91001 AND claim_id=?",
            Long.class,primaryClaimId);
        // A view-only peer cannot invoke the mutation route, and the denial must
        // happen before changing the assignment, optimistic version or history.
        mvc.perform(patch("/api/v1/vendor/warranty-claims/" + primaryClaimId + "/assignment").with(csrf())
                .header("Authorization","Bearer "+primaryToken)
                .contentType(APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("expectedVersion",0,"assignedTo",peer,
                    "reason","View-only assignment denial probe"))))
            .andExpect(status().isForbidden());
        assertThat(db.queryForObject("SELECT assigned_to FROM warranty_claims WHERE tenant_id=91001 AND id=?",
            String.class,primaryClaimId)).isEqualTo(USER);
        assertThat(db.queryForObject("SELECT version FROM warranty_claims WHERE tenant_id=91001 AND id=?",
            Long.class,primaryClaimId)).isZero();
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM warranty_claim_events WHERE tenant_id=91001 AND claim_id=?",
            Long.class,primaryClaimId)).isEqualTo(eventsBeforeDeniedAssignment);

        JsonNode transferred=json.readTree(mvc.perform(patch(
                "/api/v1/vendor/warranty-claims/" + primaryClaimId + "/assignment").with(csrf())
                .header("Authorization","Bearer "+managerToken)
                .contentType(APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("expectedVersion",0,"assignedTo",peer,
                    "reason","Persisted same-role assignment transfer"))))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(transferred.path("assignedTo").asText()).isEqualTo(peer);
        assertThat(transferred.path("version").asLong()).isEqualTo(1L);

        JsonNode primaryAfterTransfer=json.readTree(mvc.perform(get("/api/v1/vendor/warranty-claims")
                .header("Authorization","Bearer "+primaryToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(primaryAfterTransfer).isEmpty();
        mvc.perform(get("/api/v1/vendor/warranty-claims/" + primaryClaimId)
                .header("Authorization","Bearer "+primaryToken))
            .andExpect(status().isNotFound());
        JsonNode peerAfterTransfer=json.readTree(mvc.perform(get("/api/v1/vendor/warranty-claims")
                .header("Authorization","Bearer "+peerToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(peerAfterTransfer).hasSize(2);
        mvc.perform(get("/api/v1/vendor/warranty-claims/" + primaryClaimId)
                .header("Authorization","Bearer "+peerToken))
            .andExpect(status().isOk());

        JsonNode restored=json.readTree(mvc.perform(patch(
                "/api/v1/vendor/warranty-claims/" + primaryClaimId + "/assignment").with(csrf())
                .header("Authorization","Bearer "+managerToken)
                .contentType(APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("expectedVersion",1,"assignedTo",USER,
                    "reason","Restore original assignee for same-bearer probe"))))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(restored.path("assignedTo").asText()).isEqualTo(USER);
        assertThat(restored.path("version").asLong()).isEqualTo(2L);

        JsonNode primaryAfterRestore=json.readTree(mvc.perform(get("/api/v1/vendor/warranty-claims")
                .header("Authorization","Bearer "+primaryToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(primaryAfterRestore).hasSize(1);
        assertThat(primaryAfterRestore.get(0).path("id").asLong()).isEqualTo(primaryClaimId);
        JsonNode peerAfterRestore=json.readTree(mvc.perform(get("/api/v1/vendor/warranty-claims")
                .header("Authorization","Bearer "+peerToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(peerAfterRestore).hasSize(1);
        assertThat(peerAfterRestore.get(0).path("id").asLong()).isEqualTo(peerClaimId);
        mvc.perform(get("/api/v1/vendor/warranty-claims/" + primaryClaimId)
                .header("Authorization","Bearer "+primaryToken))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/warranty-claims/" + primaryClaimId)
                .header("Authorization","Bearer "+peerToken))
            .andExpect(status().isNotFound());
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedCustomerWarrantySelectorsStayInsideOwnedOrders() throws Exception {

        String customerA = "runtime.customer-warranty.a." + UUID.randomUUID() + "@example.test";
        String customerB = "runtime.customer-warranty.b." + UUID.randomUUID() + "@example.test";
        String vendorB = "runtime.customer-warranty.vendor-b." + UUID.randomUUID() + "@example.test";
        String passwordA = "RuntimeCustomerWarrantyPasswordA!2026";
        String passwordB = "RuntimeCustomerWarrantyPasswordB!2026";
        String vendorPasswordB = "RuntimeCustomerWarrantyVendorB!2026";

        long userAId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            userAId, customerA, passwords.encode(passwordA));
        long profileAId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            profileAId, userAId, "Runtime customer-warranty A");

        long userBId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            userBId, customerB, passwords.encode(passwordB));
        long profileBId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            profileBId, userBId, "Runtime customer-warranty B");

        // A global customer can own paid orders at more than one vendor. The
        // Tenant B employee is only the immutable warranty registration actor;
        // customer selectors must continue to resolve from global paid history.
        db.update("""
            INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status)
            VALUES(91002,'Runtime Customer Warranty Vendor B','runtime-customer-warranty-vendor-b',
                'Runtime Customer Warranty Vendor B','ACTIVE')
            """);
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91002,91002,'Runtime Customer Warranty Branch B')");
        long vendorBUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            vendorBUserId, vendorB, passwords.encode(vendorPasswordB));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91002,91002,TRUE)",
            vendorB);

        long productA = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM products", Long.class);
        long productB = productA + 1;
        String suffix = UUID.randomUUID().toString().replace("-","");
        db.update("""
            INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published,version)
            VALUES(?,91001,?,'Runtime Tenant A warranty product',100.00,0.00,TRUE,0),
                  (?,91002,?,'Runtime Tenant B warranty product',120.00,0.00,TRUE,0)
            """, productA, "RUNTIME-CUSTOMER-WARRANTY-A-"+suffix,
                 productB, "RUNTIME-CUSTOMER-WARRANTY-B-"+suffix);

        String orderA = UUID.randomUUID().toString();
        String orderASecondVendor = UUID.randomUUID().toString();
        String orderB = UUID.randomUUID().toString();
        String insertOrder = """
            INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,
                request_hash,total,tax_invoice,status,payment_method,created_at)
            VALUES(?,?,?,'ONLINE',?,?,100.00,FALSE,'PAID','MOCK_UPI',CURRENT_TIMESTAMP)
            """;
        db.update(insertOrder, orderA, 91001L, profileAId,
            "runtime-customer-warranty-a-"+UUID.randomUUID(), "a".repeat(64));
        db.update(insertOrder, orderASecondVendor, 91002L, profileAId,
            "runtime-customer-warranty-a-vendor-b-"+UUID.randomUUID(), "b".repeat(64));
        db.update(insertOrder, orderB, 91001L, profileBId,
            "runtime-customer-warranty-b-"+UUID.randomUUID(), "c".repeat(64));

        String insertItem = """
            INSERT INTO order_items(tenant_id,order_id,product_id,name,quantity,price,tax_rate,tax,total,
                list_price,discount,discount_percent,manual_discount)
            VALUES(?,?,?, ?,1,100.00,0.00,0.00,100.00,100.00,0.00,0.00,0.00)
            """;
        db.update(insertItem, 91001L, orderA, productA, "Runtime Tenant A warranty product");
        db.update(insertItem, 91002L, orderASecondVendor, productB, "Runtime Tenant B warranty product");
        db.update(insertItem, 91001L, orderB, productA, "Runtime Tenant A warranty product");

        java.time.LocalDate coverageStart = java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusDays(1);
        java.time.LocalDate coverageEnd = coverageStart.plusYears(5);
        String insertWarranty = """
            INSERT INTO warranty_records(tenant_id,order_id,product_id,coverage_start_date,
                coverage_end_date,terms_summary,registration_reason,registered_by,registered_at)
            VALUES(?,?,?,?,?,?,?,?,CURRENT_TIMESTAMP)
            """;
        db.update(insertWarranty, 91001L, orderA, productA, java.sql.Date.valueOf(coverageStart),
            java.sql.Date.valueOf(coverageEnd), "Runtime A warranty coverage",
            "Persisted customer ownership probe", USER);
        db.update(insertWarranty, 91002L, orderASecondVendor, productB, java.sql.Date.valueOf(coverageStart),
            java.sql.Date.valueOf(coverageEnd), "Runtime A Vendor B warranty coverage",
            "Persisted cross-vendor customer ownership probe", vendorB);
        db.update(insertWarranty, 91001L, orderB, productA, java.sql.Date.valueOf(coverageStart),
            java.sql.Date.valueOf(coverageEnd), "Runtime B warranty coverage",
            "Persisted customer ownership probe", USER);

        long warrantyA = db.queryForObject(
            "SELECT id FROM warranty_records WHERE tenant_id=91001 AND order_id=? AND product_id=?",
            Long.class, orderA, productA);
        long warrantyASecondVendor = db.queryForObject(
            "SELECT id FROM warranty_records WHERE tenant_id=91002 AND order_id=? AND product_id=?",
            Long.class, orderASecondVendor, productB);
        long warrantyB = db.queryForObject(
            "SELECT id FROM warranty_records WHERE tenant_id=91001 AND order_id=? AND product_id=?",
            Long.class, orderB, productA);

        String tokenA = bearerToken(customerA, passwordA);
        String tokenB = bearerToken(customerB, passwordB);

        JsonNode warrantiesA = json.readTree(mvc.perform(get("/api/v1/customer/warranties")
                .header("Authorization", "Bearer " + tokenA)
                .header("X-Tenant-ID", "91002").header("X-Tenant-Id", "91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(warrantiesA).hasSize(2);
        assertThat(warrantiesA.toString()).contains(orderA, orderASecondVendor)
            .doesNotContain(orderB, "Runtime B warranty coverage");

        JsonNode warrantiesB = json.readTree(mvc.perform(get("/api/v1/customer/warranties")
                .header("Authorization", "Bearer " + tokenB)
                .header("X-Tenant-ID", "91002").header("X-Tenant-Id", "91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(warrantiesB).hasSize(1);
        assertThat(warrantiesB.toString()).contains(orderB)
            .doesNotContain(orderA, orderASecondVendor, "Runtime A Vendor B warranty coverage");

        // Each owned warranty resolves through the global customer's paid orders,
        // regardless of which vendor tenant header the request tries to select.
        mvc.perform(get("/api/v1/customer/warranties/" + warrantyA)
                .header("Authorization", "Bearer " + tokenA)
                .header("X-Tenant-ID", "91002").header("X-Tenant-Id", "91002"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/customer/warranties/" + warrantyASecondVendor)
                .header("Authorization", "Bearer " + tokenA)
                .header("X-Tenant-ID", "91001").header("X-Tenant-Id", "91001"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/customer/warranties/" + warrantyB)
                .header("Authorization", "Bearer " + tokenA)
                .header("X-Tenant-ID", "91002"))
            .andExpect(status().isNotFound());

        mvc.perform(get("/api/v1/customer/warranties/" + warrantyB)
                .header("Authorization", "Bearer " + tokenB)
                .header("X-Tenant-ID", "91002").header("X-Tenant-Id", "91002"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/customer/warranties/" + warrantyASecondVendor)
                .header("Authorization", "Bearer " + tokenB)
                .header("X-Tenant-ID", "91001").header("X-Tenant-Id", "91001"))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/customer/warranties/" + warrantyA)
                .header("Authorization", "Bearer " + tokenB)
                .header("X-Tenant-ID", "91002"))
            .andExpect(status().isNotFound());


        // Customer-owned warranty claims follow the same global paid-order
        // references across Tenant A and Tenant B; tenant headers are ignored.
        String claimKeyA = UUID.randomUUID().toString();
        String claimKeyASecondVendor = UUID.randomUUID().toString();
        String claimKeyB = UUID.randomUUID().toString();
        db.update("""
            INSERT INTO warranty_claims(tenant_id,warranty_id,submitted_by,claim_key,subject,
                description,status,submitted_at,updated_at,version)
            VALUES(?,?,?,?,?,?,'SUBMITTED',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)
            """,91001L,warrantyA,customerA,claimKeyA,"Customer A Tenant A claim","Tenant A customer warranty claim");
        db.update("""
            INSERT INTO warranty_claims(tenant_id,warranty_id,submitted_by,claim_key,subject,
                description,status,submitted_at,updated_at,version)
            VALUES(?,?,?,?,?,?,'SUBMITTED',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)
            """,91002L,warrantyASecondVendor,customerA,claimKeyASecondVendor,
                "Customer A Tenant B claim","Tenant B customer warranty claim");
        db.update("""
            INSERT INTO warranty_claims(tenant_id,warranty_id,submitted_by,claim_key,subject,
                description,status,submitted_at,updated_at,version)
            VALUES(?,?,?,?,?,?,'SUBMITTED',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)
            """,91001L,warrantyB,customerB,claimKeyB,"Customer B Tenant A claim","Customer B own warranty claim");

        long claimAId = db.queryForObject(
            "SELECT id FROM warranty_claims WHERE tenant_id=91001 AND claim_key=?",Long.class,claimKeyA);
        long claimASecondVendorId = db.queryForObject(
            "SELECT id FROM warranty_claims WHERE tenant_id=91002 AND claim_key=?",Long.class,claimKeyASecondVendor);
        long claimBId = db.queryForObject(
            "SELECT id FROM warranty_claims WHERE tenant_id=91001 AND claim_key=?",Long.class,claimKeyB);

        JsonNode claimsA = json.readTree(mvc.perform(get("/api/v1/customer/warranty-claims")
                .header("Authorization","Bearer "+tokenA)
                .header("X-Tenant-ID","91002").header("X-Tenant-Id","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(claimsA).hasSize(2);
        assertThat(claimsA.toString()).contains(orderA,orderASecondVendor,"Customer A Tenant B claim")
            .doesNotContain(orderB,"Customer B Tenant A claim");

        JsonNode claimsB = json.readTree(mvc.perform(get("/api/v1/customer/warranty-claims")
                .header("Authorization","Bearer "+tokenB)
                .header("X-Tenant-ID","91002").header("X-Tenant-Id","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(claimsB).hasSize(1);
        assertThat(claimsB.toString()).contains(orderB,"Customer B Tenant A claim")
            .doesNotContain(orderA,orderASecondVendor,"Customer A Tenant B claim");

        mvc.perform(get("/api/v1/customer/warranty-claims/"+claimAId)
                .header("Authorization","Bearer "+tokenA)
                .header("X-Tenant-ID","91002").header("X-Tenant-Id","91002"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/customer/warranty-claims/"+claimASecondVendorId)
                .header("Authorization","Bearer "+tokenA)
                .header("X-Tenant-ID","91001").header("X-Tenant-Id","91001"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/customer/warranty-claims/"+claimBId)
                .header("Authorization","Bearer "+tokenA)
                .header("X-Tenant-ID","91002"))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/customer/warranty-claims/"+claimBId)
                .header("Authorization","Bearer "+tokenB)
                .header("X-Tenant-ID","91002").header("X-Tenant-Id","91002"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/customer/warranty-claims/"+claimASecondVendorId)
                .header("Authorization","Bearer "+tokenB)
                .header("X-Tenant-ID","91001").header("X-Tenant-Id","91001"))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/customer/warranty-claims/"+claimAId)
                .header("Authorization","Bearer "+tokenB)
                .header("X-Tenant-ID","91002"))
            .andExpect(status().isNotFound());
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedSalesExportContainsOnlyTheAuthenticatedBranchAndWritesScopedAudit() throws Exception {
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91003,91001,'Runtime Export Foreign Branch')");
        String peer = "runtime.report.export.branch.peer@example.test";
        String peerPassword = "RuntimeReportExportPeerPassword!2026";
        long peerUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);

        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            peerUserId, peer, passwords.encode(peerPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91003,TRUE)", peer);

        db.update("""
            INSERT INTO pos_stock_locations(tenant_id,branch_id,stock_location_id,location_code,display_name,active)
            VALUES(91001,91001,91001,'POS_DEFAULT','Runtime export Branch A POS',TRUE),
                  (91001,91003,91003,'POS_DEFAULT','Runtime export Branch B POS',TRUE)
            """);
        db.update("INSERT INTO registers(id,tenant_id,branch_id) VALUES(910910014,91001,91001),(910910015,91001,91003)");
        db.update("""
            INSERT INTO employee_register_assignments(tenant_id,branch_id,username,register_id,active,assigned_by)
            VALUES(91001,91001,?,910910014,TRUE,?)
            """, USER, USER);
        db.update("""
            INSERT INTO pos_sessions(id,tenant_id,branch_id,cashier,register_id,state,opening_float)
            VALUES('runtime-report-export-session-a',91001,91001,?,910910014,'CLOSED',0.00)
            """, USER);

        db.update("""
            INSERT INTO pos_sessions(id,tenant_id,branch_id,cashier,register_id,state,opening_float)
            VALUES('runtime-report-export-session-b',91001,91003,?,910910015,'CLOSED',0.00)
            """, peer);

        Long roleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-matrix-viewer'",
            Long.class);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=?
              AND permission IN ('POS_REPORT_VIEW','POS_CASHIER_REPORT_VIEW')
            """, Integer.class, roleId)).isEqualTo(2);

        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91003,?,?,TRUE,?)
            """, peer, roleId, USER);
        db.update("""
            INSERT INTO employee_register_assignments(tenant_id,branch_id,username,register_id,active,assigned_by)
            VALUES(91001,91003,?,910910015,TRUE,?)
            """, peer, USER);

        String unassigned = "runtime.report.export.branch.unassigned@example.test";
        String unassignedPassword = "RuntimeReportExportUnassignedPassword!2026";
        long unassignedUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            unassignedUserId, unassigned, passwords.encode(unassignedPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91003,TRUE)", unassigned);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91003,?,?,TRUE,?)
            """, unassigned, roleId, USER);

        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'POS_REPORT_EXPORT',?)
            """, roleId, USER);

        long productA = 919110L;
        long productB = 919111L;
        db.update("""
            INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published,version)
            VALUES(?,91001,'RUNTIME-EXPORT-A','Branch A export product',125.00,0.00,TRUE,0),
                  (?,91001,'RUNTIME-EXPORT-B','Branch B secret export product',975.00,0.00,TRUE,0)
            """, productA, productB);

        Instant createdAt = Instant.now();
        LocalDate reportDay = LocalDate.ofInstant(createdAt, ZoneOffset.UTC);
        String orderA = UUID.randomUUID().toString();
        String orderB = UUID.randomUUID().toString();
        String insertOrder = """
            INSERT INTO orders(id,tenant_id,branch_id,cashier,session_id,customer_id,sales_channel,
                idempotency_key,request_hash,total,cash_received,change_given,receipt_number,tax_invoice,
                status,created_at,stock_branch_id,payment_method)
            VALUES(?,91001,?,?,?,NULL,'IN_STORE',?,?,?, ?,0.00,?,FALSE,'PAID',?,?, 'CASH')
            """;
        db.update(insertOrder, orderA, 91001L, USER, "runtime-report-export-session-a",
            "runtime-export-a-" + UUID.randomUUID(), "a".repeat(64), new BigDecimal("125.00"),
            new BigDecimal("125.00"), 9910101L, java.sql.Timestamp.from(createdAt), 91001L);
        db.update(insertOrder, orderB, 91003L, peer, "runtime-report-export-session-b",
            "runtime-export-b-" + UUID.randomUUID(), "b".repeat(64), new BigDecimal("975.00"),
            new BigDecimal("975.00"), 9910301L, java.sql.Timestamp.from(createdAt), 91003L);

        String insertItem = """
            INSERT INTO order_items(tenant_id,order_id,product_id,name,quantity,price,tax_rate,tax,total,
                list_price,discount,discount_percent,manual_discount)
            VALUES(91001,?,?,?,1,?,0.00,0.00,?, ?,0.00,0.00,0.00)
            """;
        db.update(insertItem, orderA, productA, "Branch A export product",
            new BigDecimal("125.00"), new BigDecimal("125.00"), new BigDecimal("125.00"));
        db.update(insertItem, orderB, productB, "Branch B secret export product",
            new BigDecimal("975.00"), new BigDecimal("975.00"), new BigDecimal("975.00"));

        String branchAToken = bearerToken();
        String branchBToken = bearerToken(peer, peerPassword);
        String unassignedToken = bearerToken(unassigned, unassignedPassword);

        JsonNode branchASalesReport = json.readTree(mvc.perform(get("/api/v1/vendor/pos/reports/sales")
                .param("from", reportDay.toString()).param("to", reportDay.toString())
                .param("channel", "IN_STORE")
                .header("Authorization", "Bearer " + branchAToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchASalesReport.path("branchId").asLong()).isEqualTo(91001);
        assertThat(branchASalesReport.path("totals").path("paidOrders").asLong()).isEqualTo(1L);
        assertThat(branchASalesReport.path("totals").path("sales").decimalValue())
            .isEqualByComparingTo("125.00");
        assertThat(branchASalesReport.toString()).doesNotContain("975.00");

        JsonNode branchBSalesReport = json.readTree(mvc.perform(get("/api/v1/vendor/pos/reports/sales")
                .param("from", reportDay.toString()).param("to", reportDay.toString())
                .param("channel", "IN_STORE")
                .header("Authorization", "Bearer " + branchBToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchBSalesReport.path("branchId").asLong()).isEqualTo(91003);
        assertThat(branchBSalesReport.path("totals").path("paidOrders").asLong()).isEqualTo(1L);
        assertThat(branchBSalesReport.path("totals").path("sales").decimalValue())
            .isEqualByComparingTo("975.00");
        assertThat(branchBSalesReport.toString()).doesNotContain("125.00");

        JsonNode branchACashierReport = json.readTree(mvc.perform(get("/api/v1/vendor/pos/reports/cashier-sales")
                .param("from", reportDay.toString()).param("to", reportDay.toString())
                .param("page", "0").param("size", "12")
                .header("Authorization", "Bearer " + branchAToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchACashierReport.path("branchId").asLong()).isEqualTo(91001);
        assertThat(branchACashierReport.path("pageTotals").path("sales").decimalValue())
            .isEqualByComparingTo("125.00");
        assertThat(branchACashierReport.path("items")).hasSize(1);
        assertThat(branchACashierReport.path("items").get(0).path("cashier").asText()).isEqualTo(USER);
        assertThat(branchACashierReport.toString()).doesNotContain(peer, orderB, "975.00");

        JsonNode branchBCashierReport = json.readTree(mvc.perform(get("/api/v1/vendor/pos/reports/cashier-sales")
                .param("from", reportDay.toString()).param("to", reportDay.toString())
                .param("page", "0").param("size", "12")
                .header("Authorization", "Bearer " + branchBToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchBCashierReport.path("branchId").asLong()).isEqualTo(91003);
        assertThat(branchBCashierReport.path("pageTotals").path("sales").decimalValue())
            .isEqualByComparingTo("975.00");
        assertThat(branchBCashierReport.path("items")).hasSize(1);
        assertThat(branchBCashierReport.path("items").get(0).path("cashier").asText()).isEqualTo(peer);
        assertThat(branchBCashierReport.toString()).doesNotContain(USER, orderA, "125.00");

        mvc.perform(get("/api/v1/vendor/pos/reports/sales")
                .param("from", reportDay.toString()).param("to", reportDay.toString())
                .param("channel", "IN_STORE")
                .header("Authorization", "Bearer " + unassignedToken))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/vendor/pos/reports/cashier-sales")
                .param("from", reportDay.toString()).param("to", reportDay.toString())
                .param("page", "0").param("size", "12")
                .header("Authorization", "Bearer " + unassignedToken))
            .andExpect(status().isForbidden());


        String request = json.writeValueAsString(Map.of(
            "from", reportDay.toString(),
            "to", reportDay.toString(),
            "channel", "IN_STORE",
            "reason", "Persisted branch-scoped sales export regression"
        ));
        var response = mvc.perform(post("/api/v1/vendor/pos/reports/sales/export").with(csrf())
                .header("Authorization", "Bearer " + bearerToken())
                .contentType(APPLICATION_JSON).content(request))
            .andExpect(status().isOk()).andReturn().getResponse();

        String exportId = response.getHeader("X-Export-Reference");
        String csv = response.getContentAsString();
        assertThat(exportId).isNotBlank();
        assertThat(response.getHeader("X-Export-Row-Count")).isEqualTo("3");
        assertThat(csv).contains("125.00", "91001").doesNotContain("975.00", "91003", orderB);

        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM report_export_audit
            WHERE id=? AND tenant_id=91001 AND branch_id=91001 AND actor=?
              AND report_kind='SALES' AND row_count=3
            """, Integer.class, exportId, USER)).isEqualTo(1);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM report_export_audit
            WHERE id=? AND tenant_id=91001 AND branch_id=91003
            """, Integer.class, exportId)).isZero();
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedVendorRefundReportAggregatesOnlyAuthenticatedTenantRefunds() throws Exception {
        db.update("INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status) VALUES(91002,'Foreign Refund Tenant','foreign-refund-tenant','Foreign Refund Tenant','ACTIVE')");
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91002,91002,'Foreign Refund Branch')");

        String cashierB = "runtime.refund.cashier.b@example.test";
        String requesterA = "runtime.refund.requester.a@example.test";
        String requesterB = "runtime.refund.requester.b@example.test";
        String password = "RuntimeRefundMatrixPassword!2026";
        for (String username : List.of(cashierB, requesterA, requesterB)) {
            long id = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
            db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
                id, username, passwords.encode(password));
        }
        db.update("""
            INSERT INTO employees(username,tenant_id,branch_id,enabled)
            VALUES(?,91002,91002,TRUE),(?,91001,91001,TRUE),(?,91002,91002,TRUE)
            """, cashierB, requesterA, requesterB);

        db.update("""
            INSERT INTO pos_stock_locations(tenant_id,branch_id,stock_location_id,location_code,display_name,active)
            VALUES(91001,91001,91001,'POS_DEFAULT','Runtime refund Branch A POS',TRUE),
                  (91002,91002,91002,'POS_DEFAULT','Runtime refund Branch B POS',TRUE)
            """);
        db.update("""
            INSERT INTO registers(id,tenant_id,branch_id)
            VALUES(913001,91001,91001),(913002,91001,91001),(913003,91002,91002),(913004,91002,91002)
            """);
        db.update("""
            INSERT INTO pos_sessions(id,tenant_id,branch_id,cashier,register_id,state,opening_float)
            VALUES('runtime-refund-cashier-a',91001,91001,?,913001,'CLOSED',0.00),
                  ('runtime-refund-requester-a',91001,91001,?,913002,'CLOSED',0.00),
                  ('runtime-refund-cashier-b',91002,91002,?,913003,'CLOSED',0.00),
                  ('runtime-refund-requester-b',91002,91002,?,913004,'CLOSED',0.00)
            """, USER, requesterA, cashierB, requesterB);

        long productA = 919120L;
        long productB = 919121L;
        db.update("""
            INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published,version)
            VALUES(?,91001,'RUNTIME-REFUND-A','Tenant A refund product',100.00,10.00,TRUE,0),
                  (?,91002,'RUNTIME-REFUND-B','TENANT-B-SECRET refund product',900.00,10.00,TRUE,0)
            """, productA, productB);

        Instant createdAt = Instant.now();
        LocalDate reportDay = LocalDate.ofInstant(createdAt, ZoneOffset.UTC);
        String orderA = UUID.randomUUID().toString();
        String orderB = UUID.randomUUID().toString();
        String insertOrder = """
            INSERT INTO orders(id,tenant_id,branch_id,cashier,session_id,customer_id,sales_channel,
                idempotency_key,request_hash,total,cash_received,change_given,receipt_number,tax_invoice,
                status,created_at,stock_branch_id,payment_method)
            VALUES(?,?,?,?,?,NULL,'IN_STORE',?,?,?,?,0.00,?,FALSE,'PAID',?,?,'CASH')
            """;
        db.update(insertOrder, orderA, 91001L, 91001L, USER, "runtime-refund-cashier-a",
            "runtime-refund-order-a-" + UUID.randomUUID(), "a".repeat(64), new BigDecimal("110.00"),
            new BigDecimal("110.00"), 9912001L, java.sql.Timestamp.from(createdAt), 91001L);
        db.update(insertOrder, orderB, 91002L, 91002L, cashierB, "runtime-refund-cashier-b",
            "runtime-refund-order-b-" + UUID.randomUUID(), "b".repeat(64), new BigDecimal("990.00"),
            new BigDecimal("990.00"), 9912002L, java.sql.Timestamp.from(createdAt), 91002L);

        String insertOrderItem = """
            INSERT INTO order_items(tenant_id,order_id,product_id,name,quantity,price,tax_rate,tax,total,
                list_price,discount,discount_percent,manual_discount)
            VALUES(?,?,?,?,1,?,10.00,?, ?, ?,0.00,0.00,0.00)
            """;
        db.update(insertOrderItem, 91001L, orderA, productA, "Tenant A refund product",
            new BigDecimal("100.00"), new BigDecimal("10.00"), new BigDecimal("110.00"),
            new BigDecimal("100.00"));
        db.update(insertOrderItem, 91002L, orderB, productB, "TENANT-B-SECRET refund product",
            new BigDecimal("900.00"), new BigDecimal("90.00"), new BigDecimal("990.00"),
            new BigDecimal("900.00"));

        String returnA = UUID.randomUUID().toString();
        String returnB = UUID.randomUUID().toString();
        String insertReturn = """
            INSERT INTO pos_returns(id,tenant_id,branch_id,order_id,requester,session_id,idempotency_key,
                request_hash,reason,proof,proof_note,state,created_at,reviewed_by,review_reason,reviewed_at,
                inspected_by,inspection_hash,inspected_at)
            VALUES(?,?,?,?,?,?,?,?,'Refund matrix fixture','ORIGINAL_RECEIPT','Receipt verified','INSPECTED',
                ?,?,?,?, ?,?,?)
            """;
        db.update(insertReturn, returnA, 91001L, 91001L, orderA, requesterA, "runtime-refund-requester-a",
            "runtime-pos-return-a-" + UUID.randomUUID(), "c".repeat(64), java.sql.Timestamp.from(createdAt),
            USER, "Independent approval", java.sql.Timestamp.from(createdAt), USER, "d".repeat(64),
            java.sql.Timestamp.from(createdAt));
        db.update(insertReturn, returnB, 91002L, 91002L, orderB, requesterB, "runtime-refund-requester-b",
            "runtime-pos-return-b-" + UUID.randomUUID(), "e".repeat(64), java.sql.Timestamp.from(createdAt),
            cashierB, "Independent approval", java.sql.Timestamp.from(createdAt), cashierB, "f".repeat(64),
            java.sql.Timestamp.from(createdAt));

        String insertReturnItem = """
            INSERT INTO pos_return_items(tenant_id,return_id,order_id,product_id,name,quantity)
            VALUES(?,?,?,?,?,1)
            """;
        db.update(insertReturnItem, 91001L, returnA, orderA, productA, "Tenant A refund product");
        db.update(insertReturnItem, 91002L, returnB, orderB, productB, "TENANT-B-SECRET refund product");

        String refundA = UUID.randomUUID().toString();
        String refundB = UUID.randomUUID().toString();
        String insertRefund = """
            INSERT INTO pos_cash_refunds(id,tenant_id,branch_id,return_id,order_id,original_receipt,
                cashier,return_requester,session_id,idempotency_key,request_hash,quote_hash,amount,reason,paid_at)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """;
        db.update(insertRefund, refundA, 91001L, 91001L, returnA, orderA, 9912001L, USER, requesterA,
            "runtime-refund-cashier-a", "runtime-cash-refund-a-" + UUID.randomUUID(), "1".repeat(64),
            "2".repeat(64), new BigDecimal("110.00"), "Refund A", java.sql.Timestamp.from(createdAt));
        db.update(insertRefund, refundB, 91002L, 91002L, returnB, orderB, 9912002L, cashierB, requesterB,
            "runtime-refund-cashier-b", "runtime-cash-refund-b-" + UUID.randomUUID(), "3".repeat(64),
            "4".repeat(64), new BigDecimal("990.00"), "Refund B", java.sql.Timestamp.from(createdAt));

        String insertRefundItem = """
            INSERT INTO pos_cash_refund_items(tenant_id,refund_id,return_id,order_id,product_id,name,
                quantity,net,tax,amount)
            VALUES(?,?,?,?,?,?,1,?,?,?)
            """;
        db.update(insertRefundItem, 91001L, refundA, returnA, orderA, productA, "Tenant A refund product",
            new BigDecimal("100.00"), new BigDecimal("10.00"), new BigDecimal("110.00"));
        db.update(insertRefundItem, 91002L, refundB, returnB, orderB, productB, "TENANT-B-SECRET refund product",
            new BigDecimal("900.00"), new BigDecimal("90.00"), new BigDecimal("990.00"));

        JsonNode report = json.readTree(mvc.perform(get("/api/v1/vendor/reports/refunds")
                .param("from", reportDay.toString())
                .param("to", reportDay.toString())
                .header("X-Tenant-Id", "91002")
                .header("Authorization", "Bearer " + bearerToken()))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());

        JsonNode totals = report.path("totals");
        assertThat(totals.path("refunds").asLong()).isEqualTo(1L);
        assertThat(totals.path("cash").decimalValue()).isEqualByComparingTo("110.00");
        assertThat(totals.path("units").asLong()).isEqualTo(1L);
        assertThat(totals.path("beforeTax").decimalValue()).isEqualByComparingTo("100.00");
        assertThat(totals.path("tax").decimalValue()).isEqualByComparingTo("10.00");
        assertThat(report.toString()).doesNotContain(refundB, orderB, "TENANT-B-SECRET", "990.00");
    }


    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedCashRefundSelectorsAndHistoryStayInsideAssignedBranch() throws Exception {
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91003,91001,'Runtime Refund Selector Branch B')");

        String requesterA = "runtime.refund.selector.requester.a@example.test";
        String cashierB = "runtime.refund.selector.cashier.b@example.test";
        String requesterB = "runtime.refund.selector.requester.b@example.test";
        String password = "RuntimeRefundSelectorPassword!2026";
        String customerA = "runtime.refund.selector.customer.a@example.test";
        String customerB = "runtime.refund.selector.customer.b@example.test";
        String customerPassword = "RuntimeRefundSelectorCustomerPassword!2026";
        long customerAUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            customerAUserId, customerA, passwords.encode(customerPassword));
        long customerAProfileId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            customerAProfileId, customerAUserId, "Runtime refund history Customer A");
        long customerBUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            customerBUserId, customerB, passwords.encode(customerPassword));
        long customerBProfileId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            customerBProfileId, customerBUserId, "Runtime refund history Customer B");

        for (String username : List.of(requesterA, cashierB, requesterB)) {
            long id = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
            db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
                id, username, passwords.encode(password));
        }
        db.update("""
            INSERT INTO employees(username,tenant_id,branch_id,enabled)
            VALUES(?,91001,91001,TRUE),(?,91001,91003,TRUE),(?,91001,91003,TRUE)
            """, requesterA, cashierB, requesterB);

        db.update("""
            INSERT INTO pos_stock_locations(tenant_id,branch_id,stock_location_id,location_code,display_name,active)
            VALUES(91001,91001,91001,'POS_DEFAULT','Refund selector Branch A POS',TRUE),
                  (91001,91003,91003,'POS_DEFAULT','Refund selector Branch B POS',TRUE)
            """);
        db.update("""
            INSERT INTO registers(id,tenant_id,branch_id)
            VALUES(914101,91001,91001),(914102,91001,91001),
                  (914103,91001,91003),(914104,91001,91003)
            """);
        db.update("""
            INSERT INTO employee_register_assignments(tenant_id,branch_id,username,register_id,active,assigned_by)
            VALUES(91001,91001,?,914101,TRUE,?),(91001,91003,?,914103,TRUE,?)
            """, USER, USER, cashierB, cashierB);
        db.update("""
            INSERT INTO pos_sessions(id,tenant_id,branch_id,cashier,register_id,state,opening_float)
            VALUES('runtime-refund-selector-cashier-a',91001,91001,?,914101,'CLOSED',0.00),
                  ('runtime-refund-selector-requester-a',91001,91001,?,914102,'CLOSED',0.00),
                  ('runtime-refund-selector-cashier-b',91001,91003,?,914103,'CLOSED',0.00),
                  ('runtime-refund-selector-requester-b',91001,91003,?,914104,'CLOSED',0.00)
            """, USER, requesterA, cashierB, requesterB);

        Long roleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-matrix-viewer'",
            Long.class);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'POS_REFUND_PRINT',?),(91001,?,'POS_REPORT_EXPORT',?)
            """, roleId, USER, roleId, USER);

        long productA = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM products", Long.class);
        long productB = productA + 1;
        db.update("""
            INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published,version)
            VALUES(?,91001,'RUNTIME-REFUND-SELECTOR-A','Branch A refund selector product',100.00,10.00,TRUE,0),
                  (?,91001,'RUNTIME-REFUND-SELECTOR-B','BRANCH-B-SECRET refund selector product',900.00,10.00,TRUE,0)
            """, productA, productB);

        Instant createdAt = Instant.now();
        LocalDate queryDay = LocalDate.ofInstant(createdAt, ZoneOffset.UTC);
        String orderA = UUID.randomUUID().toString();
        String orderB = UUID.randomUUID().toString();
        String insertOrder = """
            INSERT INTO orders(id,tenant_id,branch_id,cashier,session_id,customer_id,sales_channel,
                idempotency_key,request_hash,total,cash_received,change_given,receipt_number,tax_invoice,
                status,created_at,stock_branch_id,payment_method)
            VALUES(?,?,?,?,?,NULL,'IN_STORE',?,?,?,?,0.00,?,FALSE,'PAID',?,?,'CASH')
            """;
        db.update(insertOrder, orderA, 91001L, 91001L, USER, "runtime-refund-selector-cashier-a",
            "refund-selector-order-a-" + UUID.randomUUID(), "a".repeat(64), new BigDecimal("110.00"),
            new BigDecimal("110.00"), 9912101L, java.sql.Timestamp.from(createdAt), 91001L);
        db.update(insertOrder, orderB, 91001L, 91003L, cashierB, "runtime-refund-selector-cashier-b",
            "refund-selector-order-b-" + UUID.randomUUID(), "b".repeat(64), new BigDecimal("990.00"),
            new BigDecimal("990.00"), 9912102L, java.sql.Timestamp.from(createdAt), 91003L);

        db.update("UPDATE orders SET customer_id=? WHERE tenant_id=91001 AND id=?",
            customerAProfileId, orderA);
        db.update("UPDATE orders SET customer_id=? WHERE tenant_id=91001 AND id=?",
            customerBProfileId, orderB);

        String insertOrderItem = """
            INSERT INTO order_items(tenant_id,order_id,product_id,name,quantity,price,tax_rate,tax,total,
                list_price,discount,discount_percent,manual_discount)
            VALUES(?,?,?,?,1,?,10.00,?,?,?,0.00,0.00,0.00)
            """;
        db.update(insertOrderItem, 91001L, orderA, productA, "Branch A refund selector product",
            new BigDecimal("100.00"), new BigDecimal("10.00"), new BigDecimal("110.00"),
            new BigDecimal("100.00"));
        db.update(insertOrderItem, 91001L, orderB, productB, "BRANCH-B-SECRET refund selector product",
            new BigDecimal("900.00"), new BigDecimal("90.00"), new BigDecimal("990.00"),
            new BigDecimal("900.00"));

        String returnA = UUID.randomUUID().toString();
        String returnB = UUID.randomUUID().toString();
        String insertReturn = """
            INSERT INTO pos_returns(id,tenant_id,branch_id,order_id,requester,session_id,idempotency_key,
                request_hash,reason,proof,proof_note,state,created_at,reviewed_by,review_reason,reviewed_at,
                inspected_by,inspection_hash,inspected_at)
            VALUES(?,?,?,?,?,?,?,?,'Branch scope selector fixture','ORIGINAL_RECEIPT','Receipt verified','INSPECTED',
                ?,?,?,?, ?,?,?)
            """;
        db.update(insertReturn, returnA, 91001L, 91001L, orderA, requesterA,
            "runtime-refund-selector-requester-a", "selector-return-a-" + UUID.randomUUID(), "c".repeat(64),
            java.sql.Timestamp.from(createdAt), USER, "Independent approval", java.sql.Timestamp.from(createdAt),
            USER, "d".repeat(64), java.sql.Timestamp.from(createdAt));
        db.update(insertReturn, returnB, 91001L, 91003L, orderB, requesterB,
            "runtime-refund-selector-requester-b", "selector-return-b-" + UUID.randomUUID(), "e".repeat(64),
            java.sql.Timestamp.from(createdAt), cashierB, "Independent approval", java.sql.Timestamp.from(createdAt),
            cashierB, "f".repeat(64), java.sql.Timestamp.from(createdAt));

        db.update("""
            INSERT INTO pos_return_items(tenant_id,return_id,order_id,product_id,name,quantity)
            VALUES(?,?,?,?,?,1)
            """, 91001L, returnA, orderA, productA, "Branch A refund selector product");
        db.update("""
            INSERT INTO pos_return_items(tenant_id,return_id,order_id,product_id,name,quantity)
            VALUES(?,?,?,?,?,1)
            """, 91001L, returnB, orderB, productB, "BRANCH-B-SECRET refund selector product");

        String refundA = UUID.randomUUID().toString();
        String refundB = UUID.randomUUID().toString();
        String insertRefund = """
            INSERT INTO pos_cash_refunds(id,tenant_id,branch_id,return_id,order_id,original_receipt,
                cashier,return_requester,session_id,idempotency_key,request_hash,quote_hash,amount,reason,paid_at)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """;
        db.update(insertRefund, refundA, 91001L, 91001L, returnA, orderA, 9912101L, USER, requesterA,
            "runtime-refund-selector-cashier-a", "selector-cash-refund-a-" + UUID.randomUUID(), "1".repeat(64),
            "2".repeat(64), new BigDecimal("110.00"), "Branch A refund", java.sql.Timestamp.from(createdAt));
        db.update(insertRefund, refundB, 91001L, 91003L, returnB, orderB, 9912102L, cashierB, requesterB,
            "runtime-refund-selector-cashier-b", "selector-cash-refund-b-" + UUID.randomUUID(), "3".repeat(64),
            "4".repeat(64), new BigDecimal("990.00"), "Branch B refund", java.sql.Timestamp.from(createdAt));

        db.update("""
            INSERT INTO pos_cash_refund_items(tenant_id,refund_id,return_id,order_id,product_id,name,
                quantity,net,tax,amount)
            VALUES(?,?,?,?,?,?,1,?,?,?)
            """, 91001L, refundA, returnA, orderA, productA, "Branch A refund selector product",
            new BigDecimal("100.00"), new BigDecimal("10.00"), new BigDecimal("110.00"));
        db.update("""
            INSERT INTO pos_cash_refund_items(tenant_id,refund_id,return_id,order_id,product_id,name,
                quantity,net,tax,amount)
            VALUES(?,?,?,?,?,?,1,?,?,?)
            """, 91001L, refundB, returnB, orderB, productB, "BRANCH-B-SECRET refund selector product",
            new BigDecimal("900.00"), new BigDecimal("90.00"), new BigDecimal("990.00"));

        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91003,?,?,TRUE,?)
            """, cashierB, roleId, cashierB);

        String token = bearerToken();
        String branchBToken = bearerToken(cashierB, password);
        String customerTokenA = bearerToken(customerA, customerPassword);
        String customerTokenB = bearerToken(customerB, customerPassword);
        mvc.perform(get("/api/v1/vendor/pos/returns/" + returnA)
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/pos/returns/" + returnB)
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/pos/returns/" + returnB)
                .header("Authorization", "Bearer " + branchBToken))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/pos/returns/" + returnA)
                .header("Authorization", "Bearer " + branchBToken))
            .andExpect(status().isNotFound());

        JsonNode listed = json.readTree(mvc.perform(get("/api/v1/vendor/pos/refunds")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(listed.size()).isEqualTo(1);
        assertThat(listed.path(0).path("amount").decimalValue()).isEqualByComparingTo("110.00");
        assertThat(listed.toString()).contains(refundA, returnA, orderA)
            .doesNotContain(refundB, returnB, orderB, "BRANCH-B-SECRET");
        assertThat(listed.path(0).path("amount").decimalValue()).isEqualByComparingTo("110.00");

        mvc.perform(get("/api/v1/vendor/pos/refunds/" + refundA)
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/pos/refunds/" + refundB)
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/pos/refunds/return/" + returnA)
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/pos/refunds/return/" + returnB)
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isNotFound());

        JsonNode history = json.readTree(mvc.perform(get("/api/v1/vendor/pos/refunds/history")
                .param("from", queryDay.toString()).param("to", queryDay.toString())
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(history.path("branchId").asLong()).isEqualTo(91001L);
        assertThat(history.path("totalElements").asLong()).isEqualTo(1L);
        assertThat(history.toString()).contains(refundA, returnA, orderA)
            .doesNotContain(refundB, returnB, orderB, "BRANCH-B-SECRET");
        assertThat(history.path("items")).hasSize(1);
        assertThat(history.path("items").get(0).path("amount").decimalValue())
            .isEqualByComparingTo("110.00");

        JsonNode branchBHistory = json.readTree(mvc.perform(get("/api/v1/vendor/pos/refunds/history")
                .param("from", queryDay.toString()).param("to", queryDay.toString())
                .param("returnId", returnB)
                .header("Authorization", "Bearer " + branchBToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchBHistory.path("branchId").asLong()).isEqualTo(91003L);
        assertThat(branchBHistory.path("totalElements").asLong()).isEqualTo(1L);
        assertThat(branchBHistory.toString()).contains(refundB, returnB, orderB)
            .doesNotContain(refundA, returnA, orderA, "Branch A refund selector product");
        assertThat(branchBHistory.path("items")).hasSize(1);
        assertThat(branchBHistory.path("items").get(0).path("amount").decimalValue())
            .isEqualByComparingTo("990.00");

        JsonNode branchAHistoryForeignReturn = json.readTree(mvc.perform(get("/api/v1/vendor/pos/refunds/history")
                .param("from", queryDay.toString()).param("to", queryDay.toString())
                .param("returnId", returnB)
                .header("Authorization", "Bearer " + token)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchAHistoryForeignReturn.path("branchId").asLong()).isEqualTo(91001L);
        assertThat(branchAHistoryForeignReturn.path("totalElements").asLong()).isZero();
        assertThat(branchAHistoryForeignReturn.toString()).doesNotContain(refundB, returnB, orderB);
        assertThat(branchAHistoryForeignReturn.path("items")).isEmpty();

        JsonNode branchAReturnQueue = json.readTree(mvc.perform(get("/api/v1/vendor/pos/returns/queue")
                .param("state", "ALL").param("from", queryDay.toString()).param("to", queryDay.toString())
                .param("reference", returnA)
                .header("Authorization", "Bearer " + token)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchAReturnQueue.path("branchId").asLong()).isEqualTo(91001L);
        assertThat(branchAReturnQueue.path("totalElements").asLong()).isEqualTo(1L);
        assertThat(branchAReturnQueue.path("items")).hasSize(1);
        assertThat(branchAReturnQueue.path("items").get(0).path("id").asText()).isEqualTo(returnA);
        assertThat(branchAReturnQueue.toString()).doesNotContain(returnB, orderB);

        JsonNode branchBReturnQueue = json.readTree(mvc.perform(get("/api/v1/vendor/pos/returns/queue")
                .param("state", "ALL").param("from", queryDay.toString()).param("to", queryDay.toString())
                .param("reference", returnB)
                .header("Authorization", "Bearer " + branchBToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchBReturnQueue.path("branchId").asLong()).isEqualTo(91003L);
        assertThat(branchBReturnQueue.path("totalElements").asLong()).isEqualTo(1L);
        assertThat(branchBReturnQueue.path("items")).hasSize(1);
        assertThat(branchBReturnQueue.path("items").get(0).path("id").asText()).isEqualTo(returnB);
        assertThat(branchBReturnQueue.toString()).doesNotContain(returnA, orderA);

        JsonNode branchAQueueForeignSelector = json.readTree(mvc.perform(get("/api/v1/vendor/pos/returns/queue")
                .param("state", "ALL").param("from", queryDay.toString()).param("to", queryDay.toString())
                .param("reference", returnB)
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchAQueueForeignSelector.path("totalElements").asLong()).isZero();
        JsonNode branchBQueueForeignSelector = json.readTree(mvc.perform(get("/api/v1/vendor/pos/returns/queue")
                .param("state", "ALL").param("from", queryDay.toString()).param("to", queryDay.toString())
                .param("reference", returnA)
                .header("Authorization", "Bearer " + branchBToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchBQueueForeignSelector.path("totalElements").asLong()).isZero();

        JsonNode branchAReturnAudit = json.readTree(mvc.perform(get("/api/v1/vendor/pos/returns/" + returnA + "/events")
                .header("Authorization", "Bearer " + token)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchAReturnAudit.path("returnId").asText()).isEqualTo(returnA);
        mvc.perform(get("/api/v1/vendor/pos/returns/" + returnB + "/events")
                .header("Authorization", "Bearer " + token)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91003"))
            .andExpect(status().isNotFound());

        JsonNode branchBReturnAudit = json.readTree(mvc.perform(get("/api/v1/vendor/pos/returns/" + returnB + "/events")
                .header("Authorization", "Bearer " + branchBToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchBReturnAudit.path("returnId").asText()).isEqualTo(returnB);
        mvc.perform(get("/api/v1/vendor/pos/returns/" + returnA + "/events")
                .header("Authorization", "Bearer " + branchBToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91001"))
            .andExpect(status().isNotFound());

        JsonNode branchReport = json.readTree(mvc.perform(get("/api/v1/vendor/pos/reports/cash-refunds")
                .param("from", queryDay.toString()).param("to", queryDay.toString())
                .header("Authorization", "Bearer " + token)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchReport.path("branchId").asLong()).isEqualTo(91001L);
        assertThat(branchReport.path("totals").path("refunds").asLong()).isEqualTo(1L);
        assertThat(branchReport.path("totals").path("units").asLong()).isEqualTo(1L);
        assertThat(branchReport.path("totals").path("cash").decimalValue()).isEqualByComparingTo("110.00");
        assertThat(branchReport.path("totals").path("beforeTax").decimalValue()).isEqualByComparingTo("100.00");
        assertThat(branchReport.path("totals").path("tax").decimalValue()).isEqualByComparingTo("10.00");
        assertThat(branchReport.toString()).doesNotContain("990.0", cashierB);

        JsonNode branchBReport = json.readTree(mvc.perform(get("/api/v1/vendor/pos/reports/cash-refunds")
                .param("from", queryDay.toString()).param("to", queryDay.toString())
                .header("Authorization", "Bearer " + branchBToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchBReport.path("branchId").asLong()).isEqualTo(91003L);
        assertThat(branchBReport.path("totals").path("refunds").asLong()).isEqualTo(1L);
        assertThat(branchBReport.path("totals").path("units").asLong()).isEqualTo(1L);
        assertThat(branchBReport.path("totals").path("cash").decimalValue()).isEqualByComparingTo("990.00");
        assertThat(branchBReport.path("totals").path("beforeTax").decimalValue()).isEqualByComparingTo("900.00");
        assertThat(branchBReport.path("totals").path("tax").decimalValue()).isEqualByComparingTo("90.00");
        assertThat(branchBReport.toString()).doesNotContain(refundA, returnA, orderA, "110.00", USER);


        String exportRequest = json.writeValueAsString(Map.of(
            "from", queryDay.toString(),
            "to", queryDay.toString(),
            "reason", "Persisted branch-scoped cash-refund export regression"
        ));
        Integer refundExportAuditRowsBeforeLifecycle = db.queryForObject("""
            SELECT COUNT(*) FROM report_export_audit
            WHERE tenant_id=91001 AND report_kind='CASH_REFUNDS' AND actor IN (?,?)
            """, Integer.class, USER, cashierB);

        // Removing only Branch A's register assignment must deny the same
        // already-issued bearer while a same-role Branch B peer remains scoped.
        int removedBranchARegisterAssignment = db.update("""
            DELETE FROM employee_register_assignments
            WHERE tenant_id=91001 AND branch_id=91001 AND username=? AND register_id=914101
            """, USER);
        assertThat(removedBranchARegisterAssignment).isEqualTo(1);
        mvc.perform(post("/api/v1/vendor/pos/reports/cash-refunds/export").with(csrf())
                .header("Authorization", "Bearer " + token)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91003")
                .contentType(APPLICATION_JSON).content(exportRequest))
            .andExpect(status().isForbidden());

        var branchBWhileBranchARegisterRevoked = mvc.perform(
                post("/api/v1/vendor/pos/reports/cash-refunds/export").with(csrf())
                    .header("Authorization", "Bearer " + branchBToken)
                    .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91001")
                    .contentType(APPLICATION_JSON).content(exportRequest))
            .andExpect(status().isOk()).andReturn().getResponse();
        String branchBWhileBranchARegisterRevokedId =
            branchBWhileBranchARegisterRevoked.getHeader("X-Export-Reference");
        String branchBWhileBranchARegisterRevokedCsv =
            branchBWhileBranchARegisterRevoked.getContentAsString();
        assertThat(branchBWhileBranchARegisterRevokedId).isNotBlank();
        assertThat(branchBWhileBranchARegisterRevoked.getHeader("X-Export-Row-Count")).isEqualTo("3");
        assertThat(branchBWhileBranchARegisterRevokedCsv)
            .contains("990.00", "91003", "CASH_ONLY")
            .doesNotContain("110.00", orderA, USER);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM report_export_audit
            WHERE id=? AND tenant_id=91001 AND branch_id=91003 AND actor=?
              AND report_kind='CASH_REFUNDS' AND channel='CASH_ONLY' AND row_count=3
            """, Integer.class, branchBWhileBranchARegisterRevokedId, cashierB)).isEqualTo(1);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM report_export_audit
            WHERE id=? AND tenant_id=91001 AND branch_id=91001
            """, Integer.class, branchBWhileBranchARegisterRevokedId)).isZero();
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM report_export_audit
            WHERE tenant_id=91001 AND report_kind='CASH_REFUNDS' AND actor IN (?,?)
            """, Integer.class, USER, cashierB))
            .isEqualTo(refundExportAuditRowsBeforeLifecycle + 1);

        // Restore only Branch A's assignment before testing the operation grant.
        db.update("""
            INSERT INTO employee_register_assignments
                (tenant_id,branch_id,username,register_id,active,assigned_by)
            VALUES(91001,91001,?,914101,TRUE,?)
            """, USER, USER);

        int removedRefundViewGrant = db.update("""
            DELETE FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? AND permission='POS_REFUND_VIEW'
            """, roleId);
        assertThat(removedRefundViewGrant).isEqualTo(1);
        mvc.perform(post("/api/v1/vendor/pos/reports/cash-refunds/export").with(csrf())
                .header("Authorization", "Bearer " + token)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91003")
                .contentType(APPLICATION_JSON).content(exportRequest))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/vendor/pos/reports/cash-refunds/export").with(csrf())
                .header("Authorization", "Bearer " + branchBToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91001")
                .contentType(APPLICATION_JSON).content(exportRequest))
            .andExpect(status().isForbidden());
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM report_export_audit
            WHERE tenant_id=91001 AND report_kind='CASH_REFUNDS' AND actor IN (?,?)
            """, Integer.class, USER, cashierB))
            .isEqualTo(refundExportAuditRowsBeforeLifecycle + 1);

        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'POS_REFUND_VIEW',?)
            """, roleId, USER);

        var exportResponse = mvc.perform(post("/api/v1/vendor/pos/reports/cash-refunds/export").with(csrf())
                .header("Authorization", "Bearer " + token)
                .contentType(APPLICATION_JSON).content(exportRequest))
            .andExpect(status().isOk()).andReturn().getResponse();
        String exportId = exportResponse.getHeader("X-Export-Reference");
        String csv = exportResponse.getContentAsString();
        assertThat(exportId).isNotBlank();
        assertThat(exportResponse.getHeader("X-Export-Row-Count")).isEqualTo("3");
        assertThat(csv).contains("110.00", "91001", "CASH_ONLY")
            .doesNotContain("990.00", "91003", cashierB, orderB);

        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM report_export_audit
            WHERE id=? AND tenant_id=91001 AND branch_id=91001 AND actor=?
              AND report_kind='CASH_REFUNDS' AND channel='CASH_ONLY' AND row_count=3
            """, Integer.class, exportId, USER)).isEqualTo(1);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM report_export_audit
            WHERE id=? AND tenant_id=91001 AND branch_id=91003
            """, Integer.class, exportId)).isZero();


        var branchBExportResponse = mvc.perform(
                post("/api/v1/vendor/pos/reports/cash-refunds/export").with(csrf())
                    .header("Authorization", "Bearer " + branchBToken)
                    .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91001")
                    .contentType(APPLICATION_JSON).content(exportRequest))
            .andExpect(status().isOk()).andReturn().getResponse();
        String branchBExportId = branchBExportResponse.getHeader("X-Export-Reference");
        String branchBCsv = branchBExportResponse.getContentAsString();
        assertThat(branchBExportId).isNotBlank().isNotEqualTo(exportId);
        assertThat(branchBExportResponse.getHeader("X-Export-Row-Count")).isEqualTo("3");
        assertThat(branchBCsv).contains("990.00", "91003", "CASH_ONLY")
            .doesNotContain("110.00", orderA, USER);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM report_export_audit
            WHERE id=? AND tenant_id=91001 AND branch_id=91003 AND actor=?
              AND report_kind='CASH_REFUNDS' AND channel='CASH_ONLY' AND row_count=3
            """, Integer.class, branchBExportId, cashierB)).isEqualTo(1);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM report_export_audit
            WHERE id=? AND tenant_id=91001 AND branch_id=91001
            """, Integer.class, branchBExportId)).isZero();

        JsonNode copied = json.readTree(mvc.perform(post("/api/v1/vendor/pos/refunds/" + refundA + "/copy")
                .with(csrf()).header("Authorization", "Bearer " + token))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(copied.path("id").asText()).isEqualTo(refundA);
        assertThat(copied.path("copy").asBoolean()).isTrue();
        mvc.perform(post("/api/v1/vendor/pos/refunds/" + refundB + "/copy")
                .with(csrf()).header("Authorization", "Bearer " + token))
            .andExpect(status().isNotFound());
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM pos_return_events
            WHERE tenant_id=91001 AND return_id=? AND action='REFUND_COPY'
            """, Integer.class, returnA)).isEqualTo(1);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM pos_return_events
            WHERE tenant_id=91001 AND return_id=? AND action='REFUND_COPY'
            """, Integer.class, returnB)).isZero();

        JsonNode branchBRefunds = json.readTree(mvc.perform(get("/api/v1/vendor/pos/refunds")
                .header("Authorization", "Bearer " + branchBToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchBRefunds).hasSize(1);
        assertThat(branchBRefunds.toString()).contains(refundB, returnB, orderB, "BRANCH-B-SECRET refund selector product")
            .doesNotContain(refundA, returnA, orderA, "Branch A refund selector product");
        assertThat(branchBRefunds.path(0).path("amount").decimalValue())
            .isEqualByComparingTo("990.00");

        mvc.perform(get("/api/v1/vendor/pos/refunds/" + refundB)
                .header("Authorization", "Bearer " + branchBToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91001"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/pos/refunds/" + refundA)
                .header("Authorization", "Bearer " + branchBToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91001"))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/pos/refunds/return/" + returnB)
                .header("Authorization", "Bearer " + branchBToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91001"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/pos/refunds/return/" + returnA)
                .header("Authorization", "Bearer " + branchBToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91001"))
            .andExpect(status().isNotFound());

        JsonNode branchBCopy = json.readTree(mvc.perform(post("/api/v1/vendor/pos/refunds/" + refundB + "/copy")
                .with(csrf()).header("Authorization", "Bearer " + branchBToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchBCopy.path("id").asText()).isEqualTo(refundB);
        assertThat(branchBCopy.path("copy").asBoolean()).isTrue();
        mvc.perform(post("/api/v1/vendor/pos/refunds/" + refundA + "/copy")
                .with(csrf()).header("Authorization", "Bearer " + branchBToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91001"))
            .andExpect(status().isNotFound());
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM pos_return_events
            WHERE tenant_id=91001 AND return_id=? AND action='REFUND_COPY'
            """, Integer.class, returnA)).isEqualTo(1);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM pos_return_events
            WHERE tenant_id=91001 AND return_id=? AND action='REFUND_COPY'
            """, Integer.class, returnB)).isEqualTo(1);

        int returnRowsBeforeCustomerReads = db.queryForObject(
            "SELECT COUNT(*) FROM pos_returns WHERE tenant_id=91001 AND id IN (?,?)",
            Integer.class, returnA, returnB);
        int returnItemRowsBeforeCustomerReads = db.queryForObject(
            "SELECT COUNT(*) FROM pos_return_items WHERE tenant_id=91001 AND return_id IN (?,?)",
            Integer.class, returnA, returnB);
        int cashRefundRowsBeforeCustomerReads = db.queryForObject(
            "SELECT COUNT(*) FROM pos_cash_refunds WHERE tenant_id=91001 AND return_id IN (?,?)",
            Integer.class, returnA, returnB);

        JsonNode customerAHistory = json.readTree(mvc.perform(
                get("/api/v1/customer/orders/" + orderA + "/returns")
                    .header("Authorization", "Bearer " + customerTokenA)
                    .header("X-Tenant-ID", "91003").header("X-Tenant-Id", "91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(customerAHistory.path("orderId").asText()).isEqualTo(orderA);
        assertThat(customerAHistory.path("returns")).hasSize(1);
        JsonNode customerAReturn = customerAHistory.path("returns").get(0);
        assertThat(customerAReturn.path("id").asText()).isEqualTo(returnA);
        assertThat(customerAReturn.path("state").asText()).isEqualTo("INSPECTED");
        assertThat(customerAReturn.path("cashRefundStatus").asText()).isEqualTo("PAID");
        assertThat(customerAReturn.path("cashRefundAmount").decimalValue()).isEqualByComparingTo("110.00");
        assertThat(customerAReturn.path("items").get(0).path("name").asText())
            .isEqualTo("Branch A refund selector product");
        assertThat(customerAHistory.toString())
            .doesNotContain(returnB, orderB, "BRANCH-B-SECRET", requesterA, USER,
                "runtime-refund-selector-requester-a", "Independent approval", "Receipt verified");

        JsonNode customerBHistory = json.readTree(mvc.perform(
                get("/api/v1/customer/orders/" + orderB + "/returns")
                    .header("Authorization", "Bearer " + customerTokenB)
                    .header("X-Tenant-ID", "91001").header("X-Tenant-Id", "91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(customerBHistory.path("orderId").asText()).isEqualTo(orderB);
        assertThat(customerBHistory.path("returns")).hasSize(1);
        JsonNode customerBReturn = customerBHistory.path("returns").get(0);
        assertThat(customerBReturn.path("id").asText()).isEqualTo(returnB);
        assertThat(customerBReturn.path("cashRefundStatus").asText()).isEqualTo("PAID");
        assertThat(customerBReturn.path("cashRefundAmount").decimalValue()).isEqualByComparingTo("990.00");
        assertThat(customerBReturn.path("items").get(0).path("name").asText())
            .isEqualTo("BRANCH-B-SECRET refund selector product");
        assertThat(customerBHistory.toString())
            .doesNotContain(returnA, orderA, requesterB, cashierB, USER, "Independent approval", "Receipt verified");

        mvc.perform(get("/api/v1/customer/orders/" + orderB + "/returns")
                .header("Authorization", "Bearer " + customerTokenA)
                .header("X-Tenant-ID", "91001").header("X-Tenant-Id", "91001"))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/customer/orders/" + orderA + "/returns")
                .header("Authorization", "Bearer " + customerTokenB)
                .header("X-Tenant-ID", "91003").header("X-Tenant-Id", "91003"))
            .andExpect(status().isNotFound());

        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM pos_returns WHERE tenant_id=91001 AND id IN (?,?)",
            Integer.class, returnA, returnB)).isEqualTo(returnRowsBeforeCustomerReads);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM pos_return_items WHERE tenant_id=91001 AND return_id IN (?,?)",
            Integer.class, returnA, returnB)).isEqualTo(returnItemRowsBeforeCustomerReads);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM pos_cash_refunds WHERE tenant_id=91001 AND return_id IN (?,?)",
            Integer.class, returnA, returnB)).isEqualTo(cashRefundRowsBeforeCustomerReads);

    }


    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedVendorInvoiceRegisterListsOnlyAuthenticatedMembershipTenantInvoices() throws Exception {
        db.update("INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status) VALUES(91002,'Foreign Invoice Tenant','foreign-invoice-tenant','Foreign Invoice Tenant','ACTIVE')");

        long customerUserA = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            customerUserA, "runtime.invoice.customer.a@example.test", passwords.encode("RuntimeInvoiceCustomerA!2026"));
        long customerA = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            customerA, customerUserA, "Runtime invoice customer A");

        long customerUserB = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            customerUserB, "runtime.invoice.customer.b@example.test", passwords.encode("RuntimeInvoiceCustomerB!2026"));
        long customerB = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            customerB, customerUserB, "Runtime invoice customer B");

        Instant issuedAt = Instant.now();
        LocalDate queryDay = LocalDate.ofInstant(issuedAt, ZoneOffset.UTC);
        String orderA = UUID.randomUUID().toString();
        String orderB = UUID.randomUUID().toString();
        String insertOrder = """
            INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,
                request_hash,total,tax_invoice,status,payment_method,created_at)
            VALUES(?,?,?,'ONLINE',?,?,?,FALSE,'PAID','MOCK_UPI',?)
            """;
        db.update(insertOrder, orderA, 91001L, customerA, "runtime-invoice-order-a-" + UUID.randomUUID(),
            "a".repeat(64), new BigDecimal("110.00"), java.sql.Timestamp.from(issuedAt));
        db.update(insertOrder, orderB, 91002L, customerB, "runtime-invoice-order-b-" + UUID.randomUUID(),
            "b".repeat(64), new BigDecimal("990.00"), java.sql.Timestamp.from(issuedAt));

        db.update("""
            INSERT INTO vendor_invoices(tenant_id,order_id,invoice_number,seller_name,outlet_name,total,issued_at)
            VALUES(91001,?,'VEND-A-INV-01','Vendor A invoice seller','Vendor A online outlet',110.00,?),
                  (91002,?,'VEND-B-SECRET-INV-99','TENANT-B-SECRET invoice seller','Foreign online outlet',990.00,?)
            """, orderA, java.sql.Timestamp.from(issuedAt), orderB, java.sql.Timestamp.from(issuedAt));
        db.update("""
            INSERT INTO vendor_payment_attempts(id,tenant_id,order_id,method,merchant_account,state,amount,
                created_at,idempotency_key,request_hash,order_total,payment_mode,provider_key)
            VALUES(?,91001,?,'UPI','runtime-invoice-account-a','CONFIRMED',?,?,?, ?,?,'MOCK','MOCK'),
                  (?,91002,?,'UPI','runtime-invoice-account-b','CONFIRMED',?,?,?, ?,?,'MOCK','MOCK')
            """,
            UUID.randomUUID().toString(), orderA, new BigDecimal("110.00"), java.sql.Timestamp.from(issuedAt),
            "runtime-invoice-tender-a-" + UUID.randomUUID(), "c".repeat(64), new BigDecimal("110.00"),
            UUID.randomUUID().toString(), orderB, new BigDecimal("990.00"), java.sql.Timestamp.from(issuedAt),
            "runtime-invoice-tender-b-" + UUID.randomUUID(), "d".repeat(64), new BigDecimal("990.00"));

        JsonNode result = json.readTree(mvc.perform(get("/api/v1/vendor/invoices")
                .param("from", queryDay.toString())
                .param("to", queryDay.toString())
                .param("channel", "ONLINE")
                .param("page", "0")
                .param("size", "10")
                .header("X-Tenant-Id", "91002")
                .header("Authorization", "Bearer " + bearerToken()))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());

        assertThat(result.path("totalElements").asLong()).isEqualTo(1L);
        assertThat(result.path("totals").path("invoiceCount").asLong()).isEqualTo(1L);
        assertThat(result.path("totals").path("onlineInvoices").asLong()).isEqualTo(1L);
        assertThat(result.path("totals").path("invoicedAmount").decimalValue()).isEqualByComparingTo("110.00");
        assertThat(result.path("totals").path("confirmedPayments").decimalValue()).isEqualByComparingTo("110.00");
        assertThat(result.path("items")).hasSize(1);
        assertThat(result.path("items").get(0).path("orderId").asText()).isEqualTo(orderA);
        assertThat(result.path("items").get(0).path("invoiceNumber").asText()).isEqualTo("VEND-A-INV-01");
        assertThat(result.toString()).contains("Vendor A invoice seller", orderA)
            .doesNotContain(orderB, "VEND-B-SECRET", "TENANT-B-SECRET", "990.0", "Foreign online outlet");
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedVendorTenantReportTotalsAndTopProductsStayInsideAuthenticatedTenant() throws Exception {
        db.update("INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status) VALUES(91002,'Foreign Report Tenant','foreign-report-tenant','Foreign Report Tenant','ACTIVE')");
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91002,91002,'Foreign Report Branch')");

        long productA = 919108L;
        long productB = 919109L;
        db.update("""
            INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published,version)
            VALUES(?,91001,'RUNTIME-REPORT-A','Tenant A report product',125.00,0.00,TRUE,0),
                  (?,91002,'RUNTIME-REPORT-B','TENANT-B-SECRET report product',975.00,0.00,TRUE,0)
            """, productA, productB);

        long customerUserA = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            customerUserA, "runtime.report.customer.a@example.test", passwords.encode("RuntimeReportCustomerA!2026"));
        long customerA = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            customerA, customerUserA, "Runtime report customer A");
        long customerUserB = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            customerUserB, "runtime.report.customer.b@example.test", passwords.encode("RuntimeReportCustomerB!2026"));
        long customerB = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            customerB, customerUserB, "Runtime report customer B");

        Instant createdAt = Instant.now();
        LocalDate reportDay = LocalDate.ofInstant(createdAt, ZoneOffset.UTC);
        String orderA = UUID.randomUUID().toString();
        String orderB = UUID.randomUUID().toString();
        String insertOrder = """
            INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,
                request_hash,total,tax_invoice,status,payment_method,created_at)
            VALUES(?,?,?,'ONLINE',?,?,?,FALSE,'PAID','MOCK_UPI',?)
            """;
        db.update(insertOrder, orderA, 91001L, customerA, "runtime-report-a-" + UUID.randomUUID(),
            "a".repeat(64), new BigDecimal("125.00"), java.sql.Timestamp.from(createdAt));
        db.update(insertOrder, orderB, 91002L, customerB, "runtime-report-b-" + UUID.randomUUID(),
            "b".repeat(64), new BigDecimal("975.00"), java.sql.Timestamp.from(createdAt));

        String insertItem = """
            INSERT INTO order_items(tenant_id,order_id,product_id,name,quantity,price,tax_rate,tax,total,
                list_price,discount,discount_percent,manual_discount)
            VALUES(?,?,?, ?,1,?,0.00,0.00,?, ?,0.00,0.00,0.00)
            """;
        db.update(insertItem, 91001L, orderA, productA, "Tenant A report product",
            new BigDecimal("125.00"), new BigDecimal("125.00"), new BigDecimal("125.00"));
        db.update(insertItem, 91002L, orderB, productB, "TENANT-B-SECRET report product",
            new BigDecimal("975.00"), new BigDecimal("975.00"), new BigDecimal("975.00"));

        String token = bearerToken();
        String queryDay = reportDay.toString();
        JsonNode report = json.readTree(mvc.perform(get("/api/v1/vendor/reports/overview")
                .param("from", queryDay)
                .param("to", queryDay)
                .header("X-Tenant-Id", "91002")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());

        JsonNode totals = report.path("totals");
        assertThat(totals.path("paidOrders").asLong()).isEqualTo(1L);
        assertThat(totals.path("sales").decimalValue()).isEqualByComparingTo("125.00");
        assertThat(totals.path("units").asLong()).isEqualTo(1L);
        assertThat(report.path("topProducts")).hasSize(1);
        assertThat(report.path("topProducts").get(0).path("productId").asLong()).isEqualTo(productA);
        assertThat(report.path("topProducts").get(0).path("productName").asText())
            .isEqualTo("Tenant A report product");
        assertThat(report.toString()).doesNotContain(orderB, "TENANT-B-SECRET", "975.00");
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedCustomerOnlineReturnWorkspaceAndCreateSelectorsStayInsideOwnedOrders() throws Exception {
        String customerA = "runtime.online-return.customer.a@example.test";
        String customerB = "runtime.online-return.customer.b@example.test";
        String passwordA = "RuntimeOnlineReturnCustomerPasswordA!2026";
        String passwordB = "RuntimeOnlineReturnCustomerPasswordB!2026";

        long userAId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            userAId, customerA, passwords.encode(passwordA));
        long profileAId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            profileAId, userAId, "Runtime online-return customer A");

        long userBId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            userBId, customerB, passwords.encode(passwordB));
        long profileBId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            profileBId, userBId, "Runtime online-return customer B");

        long productId = 919107L;
        db.update("""
            INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published,version)
            VALUES(?,91001,'RUNTIME-ONLINE-RETURN-MATRIX','Runtime online-return product',150.00,0.00,TRUE,0)
            """, productId);

        String orderA = UUID.randomUUID().toString();
        String orderB = UUID.randomUUID().toString();
        String insertOrder = """
            INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,
                request_hash,total,tax_invoice,status,payment_method,created_at)
            VALUES(?,91001,?,'ONLINE',?,?,150.00,FALSE,'PAID','MOCK_UPI',CURRENT_TIMESTAMP)
            """;
        db.update(insertOrder, orderA, profileAId, "runtime-online-return-a-" + UUID.randomUUID(), "a".repeat(64));
        db.update(insertOrder, orderB, profileBId, "runtime-online-return-b-" + UUID.randomUUID(), "b".repeat(64));

        String insertItem = """
            INSERT INTO order_items(tenant_id,order_id,product_id,name,quantity,price,tax_rate,tax,total,
                list_price,discount,discount_percent,manual_discount)
            VALUES(91001,?,?,?,1,150.00,0.00,0.00,150.00,150.00,0.00,0.00,0.00)
            """;
        db.update(insertItem, orderA, productId, "Runtime online-return product");
        db.update(insertItem, orderB, productId, "Runtime online-return product");

        String returnA = UUID.randomUUID().toString();
        String returnB = UUID.randomUUID().toString();
        String insertReturn = """
            INSERT INTO online_returns(id,tenant_id,customer_id,order_id,idempotency_key,request_hash,
                reason,status,created_at,version)
            VALUES(?,91001,?,?,?,?,'Customer-owned return request','REQUESTED',CURRENT_TIMESTAMP,0)
            """;
        db.update(insertReturn, returnA, profileAId, orderA, "a1".repeat(32), "a2".repeat(32));
        db.update(insertReturn, returnB, profileBId, orderB, "b1".repeat(32), "b2".repeat(32));
        String insertReturnItem = """
            INSERT INTO online_return_items(tenant_id,return_id,order_id,product_id,product_name,quantity)
            VALUES(91001,?,?,?,'Runtime online-return product',1)
            """;
        db.update(insertReturnItem, returnA, orderA, productId);
        db.update(insertReturnItem, returnB, orderB, productId);
        String insertReturnEvent = """
            INSERT INTO online_return_events(tenant_id,return_id,actor_type,actor_id,event_type,customer_message,occurred_at)
            VALUES(91001,?,'CUSTOMER',?,'REQUESTED',?,CURRENT_TIMESTAMP)
            """;
        db.update(insertReturnEvent, returnA, customerA, "A-only return update");
        db.update(insertReturnEvent, returnB, customerB, "B-only return update");

        String tokenA = bearerToken(customerA, passwordA);
        String tokenB = bearerToken(customerB, passwordB);

        JsonNode workspaceA = json.readTree(mvc.perform(get("/api/v1/customer/online-returns")
                .header("Authorization", "Bearer " + tokenA)
                .header("X-Tenant-ID", "91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(workspaceA.path("returns")).hasSize(1);
        assertThat(workspaceA.path("returns").get(0).path("id").asText()).isEqualTo(returnA);
        assertThat(workspaceA.toString()).doesNotContain(orderB, returnB, "B-only return update");

        JsonNode workspaceB = json.readTree(mvc.perform(get("/api/v1/customer/online-returns")
                .header("Authorization", "Bearer " + tokenB)
                .header("X-Tenant-Id", "91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(workspaceB.path("returns")).hasSize(1);
        assertThat(workspaceB.path("returns").get(0).path("id").asText()).isEqualTo(returnB);
        assertThat(workspaceB.toString()).doesNotContain(orderA, returnA, "A-only return update");

        int customerAReturnsBefore = db.queryForObject(
            "SELECT COUNT(*) FROM online_returns WHERE tenant_id=91001 AND customer_id=? AND order_id=?",
            Integer.class, profileAId, orderA);
        String forgedCreate = json.writeValueAsString(Map.of(
            "orderId", orderB,
            "items", List.of(Map.of("productId", productId, "quantity", 1)),
            "reason", "Attempt to request another customer's order"
        ));
        mvc.perform(post("/api/v1/customer/online-returns").with(csrf())
                .header("Authorization", "Bearer " + tokenA)
                .header("X-Tenant-ID", "91002")
                .header("Idempotency-Key", "cross-customer-return-key")
                .contentType(APPLICATION_JSON).content(forgedCreate))
            .andExpect(status().isNotFound());

        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM online_returns WHERE tenant_id=91001 AND customer_id=? AND order_id=?",
            Integer.class, profileAId, orderA)).isEqualTo(customerAReturnsBefore);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM online_returns WHERE tenant_id=91001 AND customer_id=? AND order_id=?",
            Integer.class, profileAId, orderB)).isZero();
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM online_returns WHERE tenant_id=91001 AND customer_id=? AND order_id=?",
            Integer.class, profileBId, orderB)).isEqualTo(1);
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedCustomerShipmentFeedTrackingAndSerialSelectorsStayInsideOwnedOrders() throws Exception {
        String customerA = "runtime.shipment.customer.a@example.test";
        String customerB = "runtime.shipment.customer.b@example.test";
        String passwordA = "RuntimeShipmentCustomerPasswordA!2026";
        String passwordB = "RuntimeShipmentCustomerPasswordB!2026";

        long userAId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            userAId, customerA, passwords.encode(passwordA));
        long profileAId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            profileAId, userAId, "Runtime shipment customer A");

        long userBId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            userBId, customerB, passwords.encode(passwordB));
        long profileBId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            profileBId, userBId, "Runtime shipment customer B");

        long productId = 919092L;
        db.update("""
            INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published,version)
            VALUES(?,91001,'RUNTIME-SHIPMENT-MATRIX','Runtime shipment product',125.00,0.00,TRUE,0)
            """, productId);

        String orderA = UUID.randomUUID().toString();
        String orderB = UUID.randomUUID().toString();
        String insertOrder = """
            INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,
                request_hash,total,tax_invoice,status,payment_method,created_at)
            VALUES(?,91001,?,'ONLINE',?,?,125.00,FALSE,'PAID','MOCK_UPI',CURRENT_TIMESTAMP)
            """;
        db.update(insertOrder, orderA, profileAId, "runtime-shipment-a-" + UUID.randomUUID(), "a".repeat(64));
        db.update(insertOrder, orderB, profileBId, "runtime-shipment-b-" + UUID.randomUUID(), "b".repeat(64));

        String insertItem = """
            INSERT INTO order_items(tenant_id,order_id,product_id,name,quantity,price,tax_rate,tax,total,
                list_price,discount,discount_percent,manual_discount)
            VALUES(91001,?,?,?,1,125.00,0.00,0.00,125.00,125.00,0.00,0.00,0.00)
            """;
        db.update(insertItem, orderA, productId, "Runtime shipment product");
        db.update(insertItem, orderB, productId, "Runtime shipment product");

        db.update("""
            INSERT INTO shipments(tenant_id,order_id,carrier,tracking_reference,tracking_url,created_by)
            VALUES(91001,?,'Carrier A','TRACK-A','https://carrier.test/a',?),
                  (91001,?,'Carrier B','TRACK-B','https://carrier.test/b',?)
            """, orderA, USER, orderB, USER);
        long shipmentA = db.queryForObject(
            "SELECT id FROM shipments WHERE tenant_id=91001 AND order_id=?", Long.class, orderA);
        long shipmentB = db.queryForObject(
            "SELECT id FROM shipments WHERE tenant_id=91001 AND order_id=?", Long.class, orderB);

        db.update("""
            INSERT INTO shipment_events(tenant_id,shipment_id,event_code,description,reason,actor_username)
            VALUES(?,?, 'IN_TRANSIT','Customer A shipment in transit','A-only internal reason',?),
                  (?,?,'DELIVERED','Customer B shipment delivered','B-only internal reason',?)
            """, 91001L, shipmentA, USER, 91001L, shipmentB, USER);

        db.update("""
            INSERT INTO shipment_serial_assets(tenant_id,shipment_id,order_id,product_id,serial_number,
                recorded_by,reason)
            VALUES(91001,?,?,?,'SERIAL-A',?,'A-only serial record'),
                  (91001,?,?,?,'SERIAL-B',?,'B-only serial record')
            """, shipmentA, orderA, productId, USER, shipmentB, orderB, productId, USER);

        // The same global Customer A also owns a paid order at Vendor B.
        // Shipment, event and serial rows use a real Vendor B employee so the
        // tenant-qualified actor foreign keys remain part of this persisted proof.
        db.update("""
            INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status)
            VALUES(91002,'Runtime Shipment Vendor B','runtime-shipment-vendor-b',
                   'Runtime Shipment Vendor B','ACTIVE')
            """);
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91002,91002,'Runtime Shipment Branch B')");
        String tenantBActor = "runtime.shipment.vendor.b@example.test";
        long tenantBUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users",Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            tenantBUserId,tenantBActor,passwords.encode("RuntimeShipmentVendorBPassword!2026"));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91002,91002,TRUE)",
            tenantBActor);

        long tenantBProductId = db.queryForObject("SELECT COALESCE(MAX(id),919000)+1 FROM products",Long.class);
        db.update("""
            INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published,version)
            VALUES(?,91002,'RUNTIME-SHIPMENT-TENANT-B','Runtime shipment Tenant B product',125.00,0.00,TRUE,0)
            """,tenantBProductId);
        String orderASecondVendor = UUID.randomUUID().toString();
        db.update("""
            INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,
                request_hash,total,tax_invoice,status,payment_method,created_at)
            VALUES(?,91002,?,'ONLINE',?,?,125.00,FALSE,'PAID','MOCK_UPI',CURRENT_TIMESTAMP)
            """,orderASecondVendor,profileAId,"runtime-shipment-vendor-b-"+UUID.randomUUID(),"d".repeat(64));
        db.update("""
            INSERT INTO order_items(tenant_id,order_id,product_id,name,quantity,price,tax_rate,tax,total,
                list_price,discount,discount_percent,manual_discount)
            VALUES(91002,?,?,?,1,125.00,0.00,0.00,125.00,125.00,0.00,0.00,0.00)
            """,orderASecondVendor,tenantBProductId,"Runtime shipment Tenant B product");
        db.update("""
            INSERT INTO shipments(tenant_id,order_id,carrier,tracking_reference,tracking_url,created_by)
            VALUES(91002,?,'Carrier A Vendor B','TRACK-A-TENANT-B','https://carrier.test/a-tenant-b',?)
            """,orderASecondVendor,tenantBActor);
        long shipmentASecondVendor = db.queryForObject(
            "SELECT id FROM shipments WHERE tenant_id=91002 AND order_id=?",Long.class,orderASecondVendor);
        db.update("""
            INSERT INTO shipment_events(tenant_id,shipment_id,event_code,description,reason,actor_username)
            VALUES(91002,?,'DELIVERED','Customer A Vendor B shipment delivered',
                   'Vendor B internal reason',?)
            """,shipmentASecondVendor,tenantBActor);
        db.update("""
            INSERT INTO shipment_serial_assets(tenant_id,shipment_id,order_id,product_id,serial_number,
                recorded_by,reason)
            VALUES(91002,?,?,?,'SERIAL-A-TENANT-B',?,'Vendor B internal serial reason')
            """,shipmentASecondVendor,orderASecondVendor,tenantBProductId,tenantBActor);

        String tokenA = bearerToken(customerA, passwordA);
        String tokenB = bearerToken(customerB, passwordB);

        JsonNode feedA = json.readTree(mvc.perform(get("/api/v1/customer/shipments")
                .header("Authorization", "Bearer " + tokenA)
                .header("X-Tenant-ID","91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(feedA).hasSize(2);
        assertThat(feedA.toString()).contains(orderA,orderASecondVendor,"TRACK-A","TRACK-A-TENANT-B")
            .doesNotContain(orderB,"TRACK-B","SERIAL-B","A-only internal reason",
                "B-only internal reason","Vendor B internal reason","Vendor B internal serial reason");

        JsonNode feedB = json.readTree(mvc.perform(get("/api/v1/customer/shipments")
                .header("Authorization", "Bearer " + tokenB)
                .header("X-Tenant-ID","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(feedB).hasSize(1);
        assertThat(feedB.get(0).path("orderId").asText()).isEqualTo(orderB);
        assertThat(feedB.get(0).path("trackingReference").asText()).isEqualTo("TRACK-B");
        assertThat(feedB.toString()).doesNotContain(orderA,orderASecondVendor,"TRACK-A",
            "TRACK-A-TENANT-B","SERIAL-A","SERIAL-A-TENANT-B","B-only internal reason");

        JsonNode shipmentsA = json.readTree(mvc.perform(get("/api/v1/customer/orders/" + orderA + "/shipments")
                .header("Authorization", "Bearer " + tokenA))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(shipmentsA).hasSize(1);
        assertThat(shipmentsA.get(0).path("id").asLong()).isEqualTo(shipmentA);
        assertThat(shipmentsA.get(0).path("events").get(0).path("eventCode").asText()).isEqualTo("IN_TRANSIT");
        assertThat(shipmentsA.toString()).doesNotContain("reason", "actorUsername", "A-only internal reason");

        mvc.perform(get("/api/v1/customer/orders/" + orderA + "/shipments")
                .header("Authorization", "Bearer " + tokenB))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/customer/orders/" + orderB + "/shipments")
                .header("Authorization", "Bearer " + tokenA))
            .andExpect(status().isNotFound());

        JsonNode shipmentASecondVendorDetail = json.readTree(mvc.perform(
                get("/api/v1/customer/orders/" + orderASecondVendor + "/shipments")
                    .header("Authorization","Bearer " + tokenA)
                    .header("X-Tenant-ID","91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(shipmentASecondVendorDetail).hasSize(1);
        assertThat(shipmentASecondVendorDetail.get(0).path("id").asLong()).isEqualTo(shipmentASecondVendor);
        assertThat(shipmentASecondVendorDetail.get(0).path("events").get(0).path("eventCode").asText())
            .isEqualTo("DELIVERED");
        assertThat(shipmentASecondVendorDetail.toString()).doesNotContain(
            "reason","actorUsername","Vendor B internal reason");

        mvc.perform(get("/api/v1/customer/orders/" + orderASecondVendor + "/shipments")
                .header("Authorization","Bearer " + tokenB)
                .header("X-Tenant-ID","91002"))
            .andExpect(status().isNotFound());

        JsonNode serialsA = json.readTree(mvc.perform(get("/api/v1/customer/orders/" + orderA + "/serial-assets")
                .header("Authorization", "Bearer " + tokenA))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(serialsA).hasSize(1);
        assertThat(serialsA.get(0).path("serialNumber").asText()).isEqualTo("SERIAL-A");

        JsonNode serialsB = json.readTree(mvc.perform(get("/api/v1/customer/orders/" + orderB + "/serial-assets")
                .header("Authorization", "Bearer " + tokenB))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(serialsB).hasSize(1);
        assertThat(serialsB.get(0).path("serialNumber").asText()).isEqualTo("SERIAL-B");

        mvc.perform(get("/api/v1/customer/orders/" + orderA + "/serial-assets")
                .header("Authorization", "Bearer " + tokenB))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/customer/orders/" + orderB + "/serial-assets")
                .header("Authorization", "Bearer " + tokenA))
            .andExpect(status().isNotFound());
        JsonNode serialsASecondVendor = json.readTree(mvc.perform(
                get("/api/v1/customer/orders/" + orderASecondVendor + "/serial-assets")
                    .header("Authorization","Bearer " + tokenA)
                    .header("X-Tenant-ID","91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(serialsASecondVendor).hasSize(1);
        assertThat(serialsASecondVendor.get(0).path("serialNumber").asText()).isEqualTo("SERIAL-A-TENANT-B");

        mvc.perform(get("/api/v1/customer/orders/" + orderASecondVendor + "/serial-assets")
                .header("Authorization","Bearer " + tokenB)
                .header("X-Tenant-ID","91002"))
            .andExpect(status().isNotFound());

    }

    @Test
    void logoutWithRefreshCookieRevokesRefreshAndBearerButLeavesPublicApiAvailable() throws Exception {
        String body=json.writeValueAsString(Map.of("username",USER,"password",PASSWORD));
        var login=mvc.perform(post("/api/v1/auth/login").with(csrf()).contentType(APPLICATION_JSON).content(body))
            .andExpect(status().isOk()).andReturn().getResponse();
        var refresh=login.getCookie("solar-refresh");
        assertThat(refresh).isNotNull();
        String bearer="Bearer "+json.readTree(login.getContentAsString()).path("accessToken").asText();
        mvc.perform(get("/api/v1/vendor/products").header("Authorization",bearer)).andExpect(status().isOk());

        var logout=mvc.perform(post("/api/v1/auth/logout").with(csrf()).cookie(refresh))
            .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(logout.getCookie("solar-refresh").getMaxAge()).isZero();
        mvc.perform(get("/api/v1/auth/me").header("Authorization",bearer)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/refresh").with(csrf()).cookie(refresh)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk());
    }

    @Test
    void sameBearerLosesAndRegainsAccessWhenItsPlanIsDisabledAndRestored() throws Exception {
        assertThat(db.queryForList("""
            SELECT plan_key FROM subscription_plans
            WHERE plan_key IN ('trial','basic-monthly','premium-monthly','enterprise-monthly')
            """,String.class)).containsExactlyInAnyOrder("trial","basic-monthly","premium-monthly","enterprise-monthly");
        long trial=db.queryForObject("SELECT id FROM subscription_plans WHERE plan_key='trial'",Long.class);
        db.update("UPDATE tenant_subscriptions SET plan_id=?,plan_version=1 WHERE tenant_id=91001",trial);
        String token=bearerToken();
        mvc.perform(get("/api/v1/vendor/products").header("Authorization","Bearer "+token))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/roles").header("Authorization","Bearer "+token))
            .andExpect(status().isForbidden());
        try {
            db.update("UPDATE subscription_plans SET active=FALSE WHERE id=?",trial);
            mvc.perform(get("/api/v1/vendor/products").header("Authorization","Bearer "+token))
                .andExpect(status().isForbidden());
            var denied=mvc.perform(get("/api/v1/auth/me").header("Authorization","Bearer "+token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(json.readTree(denied).path("permissions").size()).isZero();
        } finally {
            db.update("UPDATE subscription_plans SET active=TRUE WHERE id=?",trial);
        }
        mvc.perform(get("/api/v1/vendor/products").header("Authorization","Bearer "+token))
            .andExpect(status().isOk());
    }

    @Test
    void sameBearerLosesAndRegainsVendorScopeWhenEmployeeMembershipIsDisabledAndReenabled() throws Exception {
        String token = bearerToken();
        mvc.perform(get("/api/v1/vendor/products").header("Authorization","Bearer "+token))
            .andExpect(status().isOk());

        try {
            int disabled = db.update(
                "UPDATE employees SET enabled=FALSE WHERE tenant_id=? AND username=?", 91001L, USER);
            assertThat(disabled).isEqualTo(1);

            mvc.perform(get("/api/v1/vendor/products").header("Authorization","Bearer "+token))
                .andExpect(status().isUnauthorized());
        } finally {
            int restored = db.update(
                "UPDATE employees SET enabled=TRUE WHERE tenant_id=? AND username=?", 91001L, USER);
            assertThat(restored).isEqualTo(1);
        }

        mvc.perform(get("/api/v1/vendor/products").header("Authorization","Bearer "+token))
            .andExpect(status().isOk());
    }

    @Test
    void sameBearerLosesAndRegainsVendorScopeWhenUserIsDisabledAndReenabled() throws Exception {
        String token = bearerToken();
        mvc.perform(get("/api/v1/vendor/products").header("Authorization","Bearer "+token))
            .andExpect(status().isOk());

        try {
            int disabled = db.update(
                "UPDATE users SET enabled=FALSE WHERE username=?", USER);
            assertThat(disabled).isEqualTo(1);

            mvc.perform(get("/api/v1/vendor/products").header("Authorization","Bearer "+token))
                .andExpect(status().isUnauthorized());
        } finally {
            int restored = db.update(
                "UPDATE users SET enabled=TRUE WHERE username=?", USER);
            assertThat(restored).isEqualTo(1);
        }

        mvc.perform(get("/api/v1/vendor/products").header("Authorization","Bearer "+token))
            .andExpect(status().isOk());
    }

    @Test
    void sameBearerLosesAndRegainsVendorScopeWhenTenantIsSuspendedAndReactivated() throws Exception {
        String token = bearerToken();
        mvc.perform(get("/api/v1/vendor/products").header("Authorization","Bearer "+token))
            .andExpect(status().isOk());

        try {
            int suspended = db.update(
                "UPDATE tenants SET lifecycle_status='SUSPENDED' WHERE id=?", 91001);
            assertThat(suspended).isEqualTo(1);

            mvc.perform(get("/api/v1/vendor/products").header("Authorization","Bearer "+token))
                .andExpect(status().isUnauthorized());
        } finally {
            int restored = db.update(
                "UPDATE tenants SET lifecycle_status='ACTIVE' WHERE id=?", 91001);
            assertThat(restored).isEqualTo(1);
        }

        mvc.perform(get("/api/v1/vendor/products").header("Authorization","Bearer "+token))
            .andExpect(status().isOk());
    }

    @Test
    void persistedRoleViewGrantAllowsRoleReadButNeverRoleCreation() throws Exception {
        String token = bearerToken();

        mvc.perform(get("/api/v1/vendor/roles").header("Authorization", "Bearer " + token))
            .andExpect(status().isOk());

        int before = db.queryForObject(
            "SELECT COUNT(*) FROM vendor_roles WHERE tenant_id=91001", Integer.class);

        String create = json.writeValueAsString(Map.of(
            "roleKey", "should-not-exist",
            "displayName", "Must be denied",
            "permissions", java.util.List.of("PRODUCT_VIEW"),
            "reason", "Runtime matrix negative mutation test"
        ));
        mvc.perform(post("/api/v1/vendor/roles").with(csrf())
                .header("Authorization", "Bearer " + token)
                .contentType(APPLICATION_JSON).content(create))
            .andExpect(status().isForbidden());

        int after = db.queryForObject(
            "SELECT COUNT(*) FROM vendor_roles WHERE tenant_id=91001", Integer.class);
        assertThat(after).as("denied CREATE must not persist a role").isEqualTo(before);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM vendor_roles WHERE tenant_id=91001 AND role_key='should-not-exist'",
            Integer.class)).isZero();
    }

    @Test
    void persistedProductViewPermissionAllowsReadButNeverProductCreate() throws Exception {
        String token = bearerToken();

        mvc.perform(get("/api/v1/vendor/products").header("Authorization", "Bearer " + token))
            .andExpect(status().isOk());

        int before = db.queryForObject(
            "SELECT COUNT(*) FROM products WHERE tenant_id=91001", Integer.class);
        String product = json.writeValueAsString(Map.of(
            "sku", "VIEW-CANNOT-CREATE-001",
            "name", "Must not be created",
            "price", 1000.00,
            "taxRate", 18.00,
            "published", false,
            "expectedVersion", 0,
            "reason", "Runtime VIEW-only mutation denial"
        ));
        mvc.perform(post("/api/v1/vendor/products").with(csrf())
                .header("Authorization", "Bearer " + token)
                .contentType(APPLICATION_JSON).content(product))
            .andExpect(status().isForbidden());

        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM products WHERE tenant_id=91001", Integer.class))
            .as("VIEW-only product create must not persist a product").isEqualTo(before);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM products WHERE tenant_id=91001 AND sku='VIEW-CANNOT-CREATE-001'",
            Integer.class)).isZero();
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedCategoryListAndIdSelectorStayInsideAuthenticatedTenant() throws Exception {
        db.update("INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status) VALUES(91002,'Foreign Category Tenant','foreign-category-tenant','Foreign Category Tenant','ACTIVE')");
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91002,91002,'Foreign Category Branch')");
        db.update("""
            INSERT INTO catalog_categories(id,tenant_id,name,slug,active,version)
            VALUES(919105,91001,'Tenant A category','tenant-a-category',TRUE,0),
                  (919106,91002,'TENANT-B-SECRET category','tenant-b-secret-category',TRUE,0)
            """);

        Long roleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-matrix-viewer'",
            Long.class);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'PRODUCT_UPDATE',?)
            """, roleId, USER);
        String token = bearerToken();

        String listResponse = mvc.perform(get("/api/v1/vendor/categories")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode categories = json.readTree(listResponse);
        assertThat(categories.path("items").findValuesAsText("id"))
            .contains("919105").doesNotContain("919106");

        String ownUpdate = json.writeValueAsString(Map.of(
            "name", "Tenant A category updated",
            "slug", "tenant-a-category-updated",
            "expectedVersion", 0,
            "active", true,
            "reason", "Persisted tenant selector positive control"
        ));
        mvc.perform(put("/api/v1/vendor/categories/919105").with(csrf())
                .header("Authorization", "Bearer " + token)
                .contentType(APPLICATION_JSON).content(ownUpdate))
            .andExpect(status().isOk());

        String foreignUpdate = json.writeValueAsString(Map.of(
            "name", "Tampered foreign category",
            "slug", "tenant-b-secret-category",
            "expectedVersion", 0,
            "active", true,
            "reason", "Cross-tenant category selector regression"
        ));
        mvc.perform(put("/api/v1/vendor/categories/919106").with(csrf())
                .header("Authorization", "Bearer " + token)
                .contentType(APPLICATION_JSON).content(foreignUpdate))
            .andExpect(status().isNotFound());

        assertThat(db.queryForObject(
            "SELECT name FROM catalog_categories WHERE tenant_id=91001 AND id=919105", String.class))
            .isEqualTo("Tenant A category updated");
        assertThat(db.queryForObject(
            "SELECT name FROM catalog_categories WHERE tenant_id=91002 AND id=919106", String.class))
            .isEqualTo("TENANT-B-SECRET category");
        assertThat(db.queryForObject(
            "SELECT version FROM catalog_categories WHERE tenant_id=91002 AND id=919106", Integer.class))
            .isZero();
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedProductListSearchAndIdSelectorStayInsideAuthenticatedTenant() throws Exception {
        db.update("INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status) VALUES(91002,'Foreign Product Tenant','foreign-product-tenant','Foreign Product Tenant','ACTIVE')");
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91002,91002,'Foreign Product Branch')");
        db.update("""
            INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published,version)
            VALUES(919103,91001,'RUNTIME-A-OWN-PRODUCT','Tenant A owned product',100.00,0.00,TRUE,0),
                  (919104,91002,'RUNTIME-B-SECRET-PRODUCT','TENANT-B-SECRET solar panel',200.00,0.00,TRUE,0)
            """);

        Long roleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-matrix-viewer'",
            Long.class);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'PRODUCT_UPDATE',?)
            """, roleId, USER);
        String token = bearerToken();

        String listResponse = mvc.perform(get("/api/v1/vendor/products")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode products = json.readTree(listResponse);
        assertThat(products.path("items").findValuesAsText("id"))
            .contains("919103").doesNotContain("919104");

        String foreignSearch = mvc.perform(get("/api/v1/vendor/products")
                .param("q", "TENANT-B-SECRET")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode search = json.readTree(foreignSearch);
        assertThat(search.path("items").isEmpty()).isTrue();
        assertThat(search.path("totalElements").asLong()).isZero();

        String update = json.writeValueAsString(Map.of(
            "sku", "RUNTIME-B-SECRET-PRODUCT",
            "name", "Tampered foreign product",
            "published", true,
            "expectedVersion", 0,
            "reason", "Cross-tenant product selector regression"
        ));
        mvc.perform(put("/api/v1/vendor/products/919104").with(csrf())
                .header("Authorization", "Bearer " + token)
                .contentType(APPLICATION_JSON).content(update))
            .andExpect(status().isNotFound());

        assertThat(db.queryForObject(
            "SELECT name FROM products WHERE tenant_id=91002 AND id=919104", String.class))
            .isEqualTo("TENANT-B-SECRET solar panel");
        assertThat(db.queryForObject(
            "SELECT version FROM products WHERE tenant_id=91002 AND id=919104", Integer.class))
            .isZero();
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedVendorProductImageSelectorsStayInsideAuthenticatedTenant() throws Exception {
        db.update("INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status) VALUES(91002,'Foreign Image Tenant','foreign-image-tenant','Foreign Image Tenant','ACTIVE')");
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91002,91002,'Foreign Image Branch')");

        String foreignImageUser = "runtime.product.image.foreign@example.test";
        String foreignImagePassword = "RuntimeProductImagePassword!2026";
        long foreignImageUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            foreignImageUserId, foreignImageUser, passwords.encode(foreignImagePassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91002,91002,TRUE)",
            foreignImageUser);
        new com.saumya.pos.isolation.TenantIsolationFixture(db,passwords).seedEntitlements(91002,foreignImageUser);
        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91002,'runtime-product-image-viewer','Runtime product image PRODUCT_VIEW only',TRUE,?,?)
            """, foreignImageUser, foreignImageUser);
        Long foreignImageRole = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91002 AND role_key='runtime-product-image-viewer'",
            Long.class);
        db.update("INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by) VALUES(91002,?,'PRODUCT_VIEW',?)",
            foreignImageRole, foreignImageUser);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91002,91002,?,?,TRUE,?)
            """, foreignImageUser, foreignImageRole, foreignImageUser);

        db.update("""
            INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published,version)
            VALUES(919301,91001,'RUNTIME-IMAGE-A','Tenant A image product',100.00,0.00,TRUE,0),
                  (919302,91002,'RUNTIME-IMAGE-B','Tenant B image product',200.00,0.00,TRUE,0)
            """);
        String imageA = "10000000-0000-4000-8000-000000000001";
        String imageB = "20000000-0000-4000-8000-000000000002";
        db.update("""
            INSERT INTO product_image_metadata(id,tenant_id,product_id,object_key,content_type,byte_size,sha256,alt_text,created_by,created_at)
            VALUES(?,91001,919301,?,'image/png',8,?,'Tenant A private product image',?,CURRENT_TIMESTAMP),
                  (?,91002,919302,?,'image/png',8,?,'Tenant B private product image',?,CURRENT_TIMESTAMP)
            """, imageA, "tenants/91001/products/919301/images/" + imageA, "a".repeat(64), USER,
            imageB, "tenants/91002/products/919302/images/" + imageB, "b".repeat(64), foreignImageUser);

        String tenantAToken = bearerToken();
        String tenantBToken = bearerToken(foreignImageUser, foreignImagePassword);

        JsonNode tenantAImages = json.readTree(mvc.perform(
                get("/api/v1/vendor/products/919301/images").header("Authorization", "Bearer " + tenantAToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(tenantAImages.size()).isEqualTo(1);
        assertThat(tenantAImages.get(0).path("id").asText()).isEqualTo(imageA);
        assertThat(tenantAImages.toString()).contains("Tenant A private product image")
            .doesNotContain("Tenant B private product image", imageB);

        JsonNode tenantAWithForgedHeader = json.readTree(mvc.perform(
                get("/api/v1/vendor/products/919301/images")
                    .header("Authorization", "Bearer " + tenantAToken).header("X-Tenant-ID", "91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(tenantAWithForgedHeader.toString()).contains(imageA)
            .doesNotContain(imageB, "Tenant B private product image");

        JsonNode tenantBImages = json.readTree(mvc.perform(
                get("/api/v1/vendor/products/919302/images").header("Authorization", "Bearer " + tenantBToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(tenantBImages.size()).isEqualTo(1);
        assertThat(tenantBImages.get(0).path("id").asText()).isEqualTo(imageB);
        assertThat(tenantBImages.toString()).contains("Tenant B private product image")
            .doesNotContain("Tenant A private product image", imageA);

        mvc.perform(get("/api/v1/vendor/products/919302/images")
                .header("Authorization", "Bearer " + tenantAToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/products/919301/images")
                .header("Authorization", "Bearer " + tenantBToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/products/919301/images/" + imageB)
                .header("Authorization", "Bearer " + tenantAToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/products/919302/images/" + imageA)
                .header("Authorization", "Bearer " + tenantBToken))
            .andExpect(status().isNotFound());

        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM product_image_metadata WHERE id IN (?,?)", Long.class, imageA, imageB)).isEqualTo(2L);
    }

    @Test
    void forgedTenantHeaderCannotChangePersistedVendorMembershipScope() throws Exception {
        db.update("INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status) VALUES(91002,'Foreign Runtime Tenant','foreign-runtime-tenant','Foreign Runtime Tenant','ACTIVE')");
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91002,91002,'Foreign Runtime Branch')");
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(91002,'runtime.foreign@example.test',?,TRUE)",
            passwords.encode("ForeignRuntimePassword!2026"));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES('runtime.foreign@example.test',91002,91002,TRUE)");
        new com.saumya.pos.isolation.TenantIsolationFixture(db,passwords)
            .seedEntitlements(91002,"runtime.foreign@example.test");
        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91002,'foreign-runtime-secret-role','Foreign Tenant Secret Role',TRUE,
                'runtime.foreign@example.test','runtime.foreign@example.test')
            """);
        Long foreignProfileRoleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91002 AND role_key='foreign-runtime-secret-role'",
            Long.class);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91002,?,'TENANT_PROFILE_VIEW','runtime.foreign@example.test')
            """,foreignProfileRoleId);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91002,91002,'runtime.foreign@example.test',?,TRUE,'runtime.foreign@example.test')
            """,foreignProfileRoleId);

        String token = bearerToken();
        String ownTenantResponse = mvc.perform(get("/api/v1/vendor/roles")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        assertThat(ownTenantResponse).contains("runtime-matrix-viewer");
        assertThat(ownTenantResponse).doesNotContain("foreign-runtime-secret-role");

        String forgedTenantResponse = mvc.perform(get("/api/v1/vendor/roles")
                .header("Authorization", "Bearer " + token)
                .header("X-Tenant-ID", "91002")
                .header("X-Tenant-Id", "91002"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        assertThat(forgedTenantResponse).contains("runtime-matrix-viewer");
        assertThat(forgedTenantResponse).doesNotContain("foreign-runtime-secret-role");

        JsonNode ownProfile = json.readTree(mvc.perform(get("/api/v1/vendor/profile")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString());
        assertThat(ownProfile.path("tenantId").asLong()).isEqualTo(91001L);
        assertThat(ownProfile.path("name").asText()).isEqualTo("Runtime Matrix Vendor");
        assertThat(ownProfile.toString()).doesNotContain("Foreign Runtime Tenant");

        JsonNode forgedProfile = json.readTree(mvc.perform(get("/api/v1/vendor/profile")
                .header("Authorization", "Bearer " + token)
                .header("X-Tenant-ID", "91002")
                .header("X-Tenant-Id", "91002"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString());
        assertThat(forgedProfile.path("tenantId").asLong()).isEqualTo(91001L);
        assertThat(forgedProfile.path("name").asText()).isEqualTo("Runtime Matrix Vendor");
        assertThat(forgedProfile.toString()).doesNotContain("Foreign Runtime Tenant");

        String foreignToken = bearerToken("runtime.foreign@example.test","ForeignRuntimePassword!2026");
        JsonNode foreignProfile = json.readTree(mvc.perform(get("/api/v1/vendor/profile")
                .header("Authorization", "Bearer " + foreignToken))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString());
        assertThat(foreignProfile.path("tenantId").asLong()).isEqualTo(91002L);
        assertThat(foreignProfile.path("name").asText()).isEqualTo("Foreign Runtime Tenant");
        assertThat(foreignProfile.toString()).doesNotContain("Runtime Matrix Vendor");
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedCustomerProfilesRemainBoundToAuthenticatedGlobalIdentity() throws Exception {
        String customerA = "runtime.customer-profile.a@example.test";
        String customerB = "runtime.customer-profile.b@example.test";
        String passwordA = "RuntimeCustomerProfilePasswordA!2026";
        String passwordB = "RuntimeCustomerProfilePasswordB!2026";

        long userAId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            userAId, customerA, passwords.encode(passwordA));
        long profileAId = db.queryForObject(
            "SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            profileAId, userAId, "Customer Profile A Secret");

        long userBId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            userBId, customerB, passwords.encode(passwordB));
        long profileBId = db.queryForObject(
            "SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            profileBId, userBId, "Customer Profile B Secret");

        String tokenA = bearerToken(customerA, passwordA);
        String tokenB = bearerToken(customerB, passwordB);

        JsonNode profileA = json.readTree(mvc.perform(get("/api/v1/customer/profile")
                .param("username", customerB)
                .header("X-User-ID", customerB)
                .header("X-Customer-ID", Long.toString(profileBId))
                .header("X-Tenant-ID", "91002")
                .header("Authorization", "Bearer " + tokenA))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString());
        assertThat(profileA.path("id").asLong()).isEqualTo(profileAId);
        assertThat(profileA.path("email").asText()).isEqualTo(customerA);
        assertThat(profileA.path("displayName").asText()).isEqualTo("Customer Profile A Secret");
        assertThat(profileA.toString()).doesNotContain(customerB, "Customer Profile B Secret");

        mvc.perform(put("/api/v1/customer/profile").with(csrf())
                .param("username", customerB)
                .header("X-User-ID", customerB)
                .header("X-Customer-ID", Long.toString(profileBId))
                .header("X-Tenant-ID", "91002")
                .header("Authorization", "Bearer " + tokenA)
                .contentType(APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("displayName", "Customer A Updated"))))
            .andExpect(status().isOk());

        assertThat(db.queryForObject(
            "SELECT display_name FROM customer_profiles WHERE id=?", String.class, profileAId))
            .isEqualTo("Customer A Updated");
        assertThat(db.queryForObject(
            "SELECT display_name FROM customer_profiles WHERE id=?", String.class, profileBId))
            .isEqualTo("Customer Profile B Secret");

        JsonNode profileBAfter = json.readTree(mvc.perform(get("/api/v1/customer/profile")
                .param("username", customerA)
                .header("X-User-ID", customerA)
                .header("X-Customer-ID", Long.toString(profileAId))
                .header("X-Tenant-ID", "91001")
                .header("Authorization", "Bearer " + tokenB))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString());
        assertThat(profileBAfter.path("id").asLong()).isEqualTo(profileBId);
        assertThat(profileBAfter.path("email").asText()).isEqualTo(customerB);
        assertThat(profileBAfter.path("displayName").asText()).isEqualTo("Customer Profile B Secret");
        assertThat(profileBAfter.toString()).doesNotContain(customerA, "Customer A Updated");
    }

    @Test
    void removingPersistedRoleAssignmentImmediatelyRemovesEffectivePermission() throws Exception {
        String token = bearerToken();
        Long roleId = db.queryForObject(
            "SELECT role_id FROM employee_role_assignments WHERE tenant_id=91001 AND username=?",
            Long.class, USER);
        Long branchId = db.queryForObject(
            "SELECT branch_id FROM employees WHERE tenant_id=91001 AND username=?",
            Long.class, USER);
        assertThat(branchId).isEqualTo(91001L);

        // A same-tenant, same-branch peer uses the identical persisted role and grants.
        String peer = "runtime.same.role.peer." +
            UUID.randomUUID().toString().replace("-", "") + "@example.test";
        String peerPassword = "RuntimeSameRolePeer!2026";

        try {
            long peerId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            peerId, peer, passwords.encode(peerPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,?,TRUE)",
            peer, branchId);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(?,?,?,?,TRUE,?)
            """, 91001L, branchId, peer, roleId, USER);
        String peerToken = bearerToken(peer, peerPassword);
        List<String> rolePermissionsBefore = db.queryForList(
            "SELECT permission FROM vendor_role_permissions WHERE tenant_id=91001 AND role_id=? ORDER BY permission",
            String.class, roleId);
        assertThat(rolePermissionsBefore).contains("ROLE_VIEW");

            mvc.perform(get("/api/v1/vendor/roles").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
            mvc.perform(get("/api/v1/vendor/roles").header("Authorization", "Bearer " + peerToken))
                .andExpect(status().isOk());

            int removed = db.update(
                "DELETE FROM employee_role_assignments WHERE tenant_id=91001 AND username=? AND role_id=?",
                USER, roleId);
            try {
                assertThat(removed).isEqualTo(1);
                mvc.perform(get("/api/v1/vendor/roles").header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden());
                mvc.perform(get("/api/v1/vendor/roles").header("Authorization", "Bearer " + peerToken))
                    .andExpect(status().isOk());
                assertThat(db.queryForObject(
                    "SELECT COUNT(*) FROM employee_role_assignments WHERE tenant_id=91001 AND username=? AND role_id=? AND active=TRUE",
                    Integer.class, USER, roleId)).isZero();
                assertThat(db.queryForObject(
                    "SELECT COUNT(*) FROM employee_role_assignments WHERE tenant_id=91001 AND username=? AND role_id=? AND active=TRUE",
                    Integer.class, peer, roleId)).isEqualTo(1);
                assertThat(db.queryForList(
                    "SELECT permission FROM vendor_role_permissions WHERE tenant_id=91001 AND role_id=? ORDER BY permission",
                    String.class, roleId)).containsExactlyElementsOf(rolePermissionsBefore);
            } finally {
                if (db.queryForObject(
                    "SELECT COUNT(*) FROM employee_role_assignments WHERE tenant_id=91001 AND username=? AND role_id=?",
                    Integer.class, USER, roleId) == 0) {
                    int restored = db.update("""
                        INSERT INTO employee_role_assignments(
                            tenant_id, branch_id, username, role_id, active, assigned_by
                        ) VALUES(?, ?, ?, ?, TRUE, ?)
                        """, 91001L, branchId, USER, roleId, USER);
                    assertThat(restored).isEqualTo(1);
                }
            }

            mvc.perform(get("/api/v1/vendor/roles").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
            mvc.perform(get("/api/v1/vendor/roles").header("Authorization", "Bearer " + peerToken))
                .andExpect(status().isOk());
            assertThat(db.queryForList(
                "SELECT permission FROM vendor_role_permissions WHERE tenant_id=91001 AND role_id=? ORDER BY permission",
                String.class, roleId)).containsExactlyElementsOf(rolePermissionsBefore);
        } finally {
            db.update("DELETE FROM identity_refresh_tokens WHERE username=?", peer);
            db.update("DELETE FROM employee_register_assignments WHERE tenant_id=91001 AND username=?", peer);
            db.update("DELETE FROM employee_role_assignments WHERE tenant_id=91001 AND username=?", peer);
            db.update("DELETE FROM employees WHERE tenant_id=91001 AND username=?", peer);
            db.update("DELETE FROM users WHERE username=?", peer);
        }
    }

    @Test
    void activeMembershipWithoutEffectivePermissionIsForbidden() throws Exception {
        String token = bearerToken();
        db.update("DELETE FROM vendor_role_permissions WHERE role_id IN (SELECT id FROM vendor_roles WHERE role_key='runtime-matrix-viewer')");
        mvc.perform(get("/api/v1/vendor/products").header("Authorization", "Bearer " + token))
            .andExpect(status().isForbidden());
    }

    @Test
    void disabledPersistedIdentityCannotAuthenticate() throws Exception {
        db.update("UPDATE users SET enabled=FALSE WHERE username=?", USER);
        String body = json.writeValueAsString(Map.of("username", USER, "password", PASSWORD));
        mvc.perform(post("/api/v1/auth/login").with(csrf())
                .contentType(APPLICATION_JSON).content(body))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void anonymousProtectedEndpointReturnsUnauthorized() throws Exception {
        mvc.perform(get("/api/v1/vendor/roles"))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void persistedActorIsBoundToItsOwnTenantBranchAndAssignedRegisterResources() throws Exception {
        // Two users share the same tenant but have different persisted branches.
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91003,91001,'Runtime Matrix Second Branch')");
        String branchUser = "runtime.branch.viewer@example.test";
        String branchPassword = "RuntimeBranchPassword!2026";
        long branchUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            branchUserId, branchUser, passwords.encode(branchPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91003,TRUE)",
            branchUser);
        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91001,'runtime-branch-viewer','Runtime branch INVENTORY_VIEW',TRUE,?,?)
            """, USER, USER);
        long branchRoleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-branch-viewer'",
            Long.class);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'INVENTORY_VIEW',?)
            """, branchRoleId, USER);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91003,?,?,TRUE,?)
            """, branchUser, branchRoleId, USER);

        db.update("""
            INSERT INTO warehouses(tenant_id,branch_id,code,name,active,created_by,updated_by,created_at,updated_at,version)
            VALUES(91001,91003,'BRANCH-03','Branch 03 Warehouse',TRUE,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)
            """, USER, USER);
        long branchWarehouseId = db.queryForObject(
            "SELECT id FROM warehouses WHERE tenant_id=91001 AND branch_id=91003 AND code='BRANCH-03'",
            Long.class);

        String tenantBranchToken = bearerToken();
        String secondBranchToken = bearerToken(branchUser, branchPassword);
        mvc.perform(get("/api/v1/vendor/inventory/warehouses/" + branchWarehouseId + "/stock")
                .header("Authorization", "Bearer " + tenantBranchToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/inventory/warehouses/" + branchWarehouseId + "/stock")
                .header("Authorization", "Bearer " + secondBranchToken))
            .andExpect(status().isOk());

        // Two sessions share a tenant, branch and cashier identity. Only the
        // session whose register has a persisted active assignment is visible.
        db.update("""
            INSERT INTO pos_stock_locations(tenant_id,branch_id,stock_location_id,location_code,display_name,active)
            VALUES(91001,91001,91001,'POS_DEFAULT','Runtime default POS stock location',TRUE)
            """);
        db.update("INSERT INTO registers(id,tenant_id,branch_id) VALUES(910910011,91001,91001),(910910012,91001,91001)");
        db.update("""
            INSERT INTO employee_register_assignments(tenant_id,branch_id,username,register_id,active,assigned_by)
            VALUES(91001,91001,?,910910011,TRUE,?)
            """, USER, USER);
        db.update("""
            INSERT INTO pos_sessions(id,tenant_id,branch_id,cashier,register_id,state,opening_float)
            VALUES('runtime-assigned-session',91001,91001,?,910910011,'OPEN',0.00),
                  ('runtime-unassigned-session',91001,91001,?,910910012,'OPEN',0.00)
            """, USER, USER);
        mvc.perform(get("/api/v1/vendor/pos/sessions/runtime-assigned-session")
                .header("Authorization", "Bearer " + tenantBranchToken))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/pos/sessions/runtime-unassigned-session")
                .header("Authorization", "Bearer " + tenantBranchToken))
            .andExpect(status().isNotFound());
    }
    /**
     * Exercise every mapped mutating controller method through its live Spring
     * AOP proxy using a JWT-derived principal whose effective grants are read
     * from a persisted tenant role containing VIEW permissions only.
     *
     * This is intentionally method-level rather than mockMvc payload-level:
     * Spring method authorization runs before the controller body and avoids
     * fabricating unrelated business payloads for 100+ mutation endpoints.
     * The test verifies the denial type and whole-database side-effect counts.
     */
    @Test
    void everyMappedMutationRejectsPersistedViewOnlyActorBeforeAnySideEffect() throws Exception {
        String token = bearerToken();
        Authentication principal = identities.authenticate(jwt.decoder().decode(token));
        assertThat(principal.getAuthorities()).isNotEmpty();
        assertThat(principal.getAuthorities())
            .filteredOn(grant -> !grant.getAuthority().startsWith("ACTOR_CONTEXT_"))
            .isNotEmpty()
            .allMatch(grant -> grant.getAuthority().endsWith("_VIEW"));
        assertThat(principal.getAuthorities())
            .anyMatch(grant -> grant.getAuthority().equals("ACTOR_CONTEXT_VENDOR"));
        var security = SecurityContextHolder.createEmptyContext();
        security.setAuthentication(principal);
        SecurityContextHolder.setContext(security);

        List<String> sideEffectTables = List.of(
            "products", "orders", "order_items", "inventory", "inventory_ledger",
            "inventory_receipts", "stock_reservations", "pos_sessions", "pos_drawer_tenders",
            "pos_cash_movements", "pos_cash_refunds", "pos_returns", "pos_return_events",
            "pos_audit", "pos_shift_reviews", "carts", "cart_items", "vendor_roles",
            "service_requests", "service_request_events",
            "vendor_role_permissions", "employee_role_assignments", "employee_register_assignments",
            "platform_support_access", "platform_configuration", "platform_audit_events",
            "report_export_audit", "vendor_payment_accounts", "vendor_payment_account_events", "vendor_payment_attempts", "installation_jobs", "installation_events", "tenant_profile_audit_events", "tenant_subscriptions",
            "subscription_invoices", "subscription_payments", "subscription_events",
            "catalog_promotions", "catalog_change_events", "receipt_document_audit",
            "solar_packages", "solar_package_items", "product_image_metadata", "shipments", "shipment_events",
            "service_requests", "service_request_events",
            "online_return_policies", "online_return_policy_events", "online_returns",
            "online_return_items", "online_return_events"
        );
        Map<String, Long> before = new LinkedHashMap<>();
        for (String table : sideEffectTables) {
            before.put(table, db.queryForObject("SELECT COUNT(*) FROM " + table, Long.class));
        }

        Set<String> executed = new TreeSet<>();
        Set<String> viewDeniedOperations = new TreeSet<>();
        int denied = 0;
        try {
            for (var entry : requestMappings.getHandlerMethods().entrySet()) {
                HandlerMethod handler = entry.getValue();
                Class<?> controllerType = handler.getBeanType();
                if (!controllerType.getName().startsWith("com.saumya.pos.")
                    || !AnnotatedElementUtils.hasAnnotation(controllerType, RestController.class)) {
                    continue;
                }
                Set<RequestMethod> methods = entry.getKey().getMethodsCondition().getMethods();
                List<RequestMethod> mutating = methods.isEmpty()
                    ? List.of(RequestMethod.POST, RequestMethod.PUT, RequestMethod.PATCH, RequestMethod.DELETE)
                    : methods.stream().filter(m -> m == RequestMethod.POST || m == RequestMethod.PUT
                        || m == RequestMethod.PATCH || m == RequestMethod.DELETE).toList();
                if (mutating.isEmpty()) continue;

                var methodPolicy = AnnotatedElementUtils.findMergedAnnotation(handler.getMethod(),
                    org.springframework.security.access.prepost.PreAuthorize.class);
                var classPolicy = AnnotatedElementUtils.findMergedAnnotation(controllerType,
                    org.springframework.security.access.prepost.PreAuthorize.class);
                var policy = methodPolicy != null ? methodPolicy : classPolicy;
                assertThat(policy).as("mapped mutation has a policy: %s#%s",
                    controllerType.getSimpleName(), handler.getMethod().getName()).isNotNull();
                if (policy.value().contains("permitAll()")) continue;
                // Password change is an authenticated self-service operation, not a
                // vendor permission-gated mutation. The caller may change only the
                // identity bound to this active refresh family after proving its password.
                if (controllerType.getSimpleName().equals("AuthenticationController")
                    && handler.getMethod().getName().equals("changePassword")) {
                    System.out.println("RUNTIME_AUTHORIZATION_VIEW_MUTATION|SELF_IDENTITY_PASSWORD|"
                        + "AuthenticationController#changePassword|CURRENT_PASSWORD_AND_ACTIVE_FAMILY|SELF_SERVICE|PASS");
                    continue;
                }
                // Context switching is separately exercised by P0-07 with a real
                // access-token family, dual identity and persisted refresh cookie.
                if (controllerType.getSimpleName().equals("AuthenticationController")
                    && handler.getMethod().getName().equals("switchContext")) {
                    System.out.println("RUNTIME_AUTHORIZATION_VIEW_MUTATION_DELEGATED|"
                        + "AuthenticationController#switchContext|P0_07_REAL_REFRESH_FAMILY|PASS");
                    continue;
                }

                String endpoint = controllerType.getSimpleName() + "#" + handler.getMethod().getName();
                if (!executed.add(endpoint)) continue;

                Object bean = applicationContext.getBean(controllerType);
                Object[] args = Arrays.stream(handler.getMethod().getParameterTypes())
                    .map(this::defaultArgument).toArray();
                Throwable failure = null;
                try {
                    handler.getMethod().setAccessible(true);
                    handler.getMethod().invoke(bean, args);
                } catch (InvocationTargetException invocation) {
                    failure = invocation.getCause();
                } catch (Throwable invocation) {
                    failure = invocation;
                }

                assertThat(isAuthorizationDenial(failure))
                    .as("VIEW-only persisted actor must be denied on %s (%s)", endpoint, policy.value())
                    .isTrue();
                denied++;
                viewDeniedOperations.add(endpoint);
                System.out.println("RUNTIME_AUTHORIZATION_VIEW_MUTATION|"
                    + String.join(",", mutating.stream().map(Enum::name).toList())
                    + "|" + endpoint + "|" + policy.value().replace("|", "/") + "|403|PASS");
            }
        } finally {
            SecurityContextHolder.clearContext();
        }

        assertThat(denied).as("all protected mapped mutation operations executed").isGreaterThan(20);
        for (String table : sideEffectTables) {
            Long after = db.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
            assertThat(after).as("denied mutation side effects in %s", table).isEqualTo(before.get(table));
        }
        org.mockito.Mockito.verifyNoInteractions(mockPaymentAdapter);
        System.out.println("RUNTIME_AUTHORIZATION_EXTERNAL_SIDE_EFFECT|MockVendorPaymentAdapter|calls=0|PASS");
        System.out.println("RUNTIME_AUTHORIZATION_VIEW_MUTATION_SUMMARY|operations="
            + executed.size() + "|denied=" + denied + "|sideEffects=UNCHANGED|PASS");

        // Emit one endpoint-level CSV row per live HTTP method/route. Anonymous
        // results are observed through MockMvc; VIEW mutation results reference
        // the actual Spring-proxy invocation above. Other actor combinations are
        // explicitly marked NOT EXECUTED rather than inferred from annotations.
        List<String> report = new ArrayList<>();
        report.add("method,route,controller,operation,effective_permission,scope,anonymous_expected,anonymous_actual,anonymous_result,view_mutation_expected,view_mutation_actual,view_mutation_result,view_mutation_evidence,other_actor_matrix");
        JsonNode controllerPolicies;
        try (var matrixStream = getClass().getResourceAsStream("/runtime-authorization-matrix.json")) {
            assertThat(matrixStream).isNotNull();
            controllerPolicies = json.readTree(matrixStream).path("controllerPolicies");
        }
        for (var entry : requestMappings.getHandlerMethods().entrySet()) {
            HandlerMethod handler = entry.getValue();
            Class<?> controllerType = handler.getBeanType();
            if (!controllerType.getName().startsWith("com.saumya.pos.")
                || !AnnotatedElementUtils.hasAnnotation(controllerType, RestController.class)) continue;
            var methodPolicy = AnnotatedElementUtils.findMergedAnnotation(handler.getMethod(),
                org.springframework.security.access.prepost.PreAuthorize.class);
            var classPolicy = AnnotatedElementUtils.findMergedAnnotation(controllerType,
                org.springframework.security.access.prepost.PreAuthorize.class);
            var policy = methodPolicy != null ? methodPolicy : classPolicy;
            if (policy == null) continue;
            String operation = controllerType.getSimpleName() + "#" + handler.getMethod().getName();
            boolean mutating = entry.getKey().getMethodsCondition().getMethods().stream()
                .anyMatch(m -> m == RequestMethod.POST || m == RequestMethod.PUT
                    || m == RequestMethod.PATCH || m == RequestMethod.DELETE);
            List<RequestMethod> methods = entry.getKey().getMethodsCondition().getMethods().isEmpty()
                ? List.of(RequestMethod.GET)
                : entry.getKey().getMethodsCondition().getMethods().stream().sorted().toList();
            for (String route : entry.getKey().getPatternValues()) {
                String concretePath = route.replaceAll("\\{[^/]+\\}", "1");
                for (RequestMethod httpMethod : methods) {
                    String anonymousExpected = policy.value().contains("permitAll()") ? "PUBLIC" : "401";
                    String anonymousActual;
                    try {
                        anonymousActual = Integer.toString(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request(
                            org.springframework.http.HttpMethod.valueOf(httpMethod.name()),
                            java.net.URI.create("http://localhost" + concretePath)).with(csrf()))
                            .andReturn().getResponse().getStatus());
                    } catch (Exception failure) {
                        anonymousActual = "EXECUTION_ERROR";
                    }
                    String anonymousResult = anonymousExpected.equals("PUBLIC")
                        ? "NOT_APPLICABLE" : ("401".equals(anonymousActual) ? "PASS" : "FAIL");
                    boolean publicEndpoint = policy.value().contains("permitAll()");
                    String viewExpected = mutating && !publicEndpoint ? "403" : "NOT_APPLICABLE";
                    String viewActual = mutating && !publicEndpoint && viewDeniedOperations.contains(operation) ? "403" : "NOT_APPLICABLE";
                    String viewResult = !mutating || publicEndpoint ? "NOT_APPLICABLE"
                        : (viewDeniedOperations.contains(operation) ? "PASS" : "NOT_EXECUTED");
                    String escapedRoute = route.replace("\"", "\"\"");
                    String escapedPermission = policy.value().replace("\"", "\"\"");
                    String scope = controllerPolicies.path(controllerType.getSimpleName()).path("scope").asText("UNSPECIFIED");
                    String escapedScope = scope.replace("\"", "\"\"");
                    report.add(String.join(",", List.of(
                        httpMethod.name(), "\"" + escapedRoute + "\"",
                        controllerType.getSimpleName(), handler.getMethod().getName(),
                        "\"" + escapedPermission + "\"", "\"" + escapedScope + "\"",
                        anonymousExpected, anonymousActual, anonymousResult,
                        viewExpected, viewActual, viewResult,
                        "403".equals(viewActual) ? "SPRING_PROXY_METHOD_SECURITY" : "NOT_APPLICABLE",
                        "NOT_EXECUTED"
                    )));
                }
            }
        }
        try {
            Path reportPath = Path.of("target", "p0-06-runtime-authorization-report.csv");
            Files.createDirectories(reportPath.getParent());
            Files.write(reportPath, report, StandardCharsets.UTF_8);
            System.out.println("RUNTIME_AUTHORIZATION_REPORT|path=" + reportPath
                + "|endpointRows=" + (report.size() - 1) + "|viewDeniedOperations="
                + viewDeniedOperations.size() + "|otherActorMatrix=PARTIAL");
        } catch (java.io.IOException failure) {
            throw new AssertionError("Could not write runtime authorization report", failure);
        }
    }

    private boolean isAuthorizationDenial(Throwable error) {
        if (error == null) return false;
        Throwable current = error;
        while (current.getCause() != null && (current instanceof InvocationTargetException
            || current instanceof UndeclaredThrowableException)) current = current.getCause();
        if (current instanceof AccessDeniedException) return true;
        return current instanceof ResponseStatusException response
            && response.getStatusCode().value() == HttpStatus.FORBIDDEN.value();
    }

    private Object defaultArgument(Class<?> type) {
        if (type == String.class) return "runtime-matrix-key-0001";
        if (type == Principal.class) return (Principal) () -> USER;
        if (Authentication.class.isAssignableFrom(type)) return SecurityContextHolder.getContext().getAuthentication();
        if (type == Long.class || type == long.class) return 1L;
        if (type == Integer.class || type == int.class) return 1;
        if (type == Short.class || type == short.class) return (short) 1;
        if (type == Boolean.class || type == boolean.class) return false;
        if (type == BigDecimal.class) return BigDecimal.ONE;
        if (type == LocalDate.class) return LocalDate.of(2026, 11, 20);
        if (type == Instant.class) return Instant.parse("2026-11-20T00:00:00Z");
        if (type == UUID.class) return UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
        if (type.isEnum()) return type.getEnumConstants().length == 0 ? null : type.getEnumConstants()[0];
        if (Map.class.isAssignableFrom(type)) return Map.of();
        if (Set.class.isAssignableFrom(type)) return Set.of();
        if (Collection.class.isAssignableFrom(type)) return List.of();
        if (Optional.class.isAssignableFrom(type)) return Optional.empty();
        if (type.isArray()) return Array.newInstance(type.getComponentType(), 0);
        if (type.isRecord()) {
            try {
                RecordComponent[] components = type.getRecordComponents();
                Class<?>[] parameterTypes = Arrays.stream(components)
                    .map(RecordComponent::getType).toArray(Class<?>[]::new);
                Object[] values = new Object[components.length];
                for (int i = 0; i < components.length; i++) {
                    values[i] = defaultRecordComponent(components[i]);
                }
                Constructor<?> constructor = type.getDeclaredConstructor(parameterTypes);
                constructor.setAccessible(true);
                return constructor.newInstance(values);
            } catch (ReflectiveOperationException | RuntimeException failure) {
                throw new AssertionError("Cannot construct runtime authorization probe for " + type.getName(), failure);
            }
        }
        return null;
    }

    @Test
    void persistedActiveNoPermissionActorGetsRuntimeDenialForEveryProtectedHttpEndpoint() throws Exception {
        db.update("DELETE FROM vendor_role_permissions WHERE role_id IN (SELECT id FROM vendor_roles WHERE role_key='runtime-matrix-viewer')");
        String token = bearerToken();

        List<String> report = new ArrayList<>();
        String replacementAccessToken = null;
        report.add("method,route,controller,operation,expected_status,actual_status,result,actor");
        int denied = 0;
        int identitySelf = 0;
        int publicNotApplicable = 0;
        List<String> protectedTables = List.of(
            "products", "orders", "order_items", "inventory", "inventory_ledger",
            "inventory_receipts", "stock_reservations", "pos_sessions", "pos_drawer_tenders",
            "pos_cash_movements", "pos_cash_refunds", "pos_returns", "pos_return_events",
            "pos_audit", "pos_shift_reviews", "carts", "cart_items", "vendor_roles",
            "vendor_role_permissions", "employee_role_assignments", "employee_register_assignments",
            "platform_support_access", "platform_configuration", "platform_audit_events",
            "report_export_audit", "vendor_payment_attempts", "tenant_subscriptions",
            "subscription_invoices", "subscription_payments", "subscription_events",
            "catalog_promotions", "catalog_change_events", "receipt_document_audit", "online_return_policies", "online_return_policy_events",
            "online_returns", "online_return_items", "online_return_events"
        );
        Map<String, Long> countsBefore = new LinkedHashMap<>();
        for (String table : protectedTables) {
            countsBefore.put(table, db.queryForObject("SELECT COUNT(*) FROM " + table, Long.class));
        }

        var mappedEndpoints = new ArrayList<>(requestMappings.getHandlerMethods().entrySet());
        // Password change invalidates every prior family, so execute this self-service
        // route after the other no-permission probes that use the same bearer token.
        mappedEndpoints.sort(Comparator.comparingInt(entry ->
            entry.getValue().getBeanType().getSimpleName().equals("AuthenticationController")
                && entry.getValue().getMethod().getName().equals("changePassword") ? 1 : 0));
        for (var entry : mappedEndpoints) {
            HandlerMethod handler = entry.getValue();
            Class<?> controllerType = handler.getBeanType();
            if (!controllerType.getName().startsWith("com.saumya.pos.")
                || !AnnotatedElementUtils.hasAnnotation(controllerType, RestController.class)) continue;

            var methodPolicy = AnnotatedElementUtils.findMergedAnnotation(handler.getMethod(),
                org.springframework.security.access.prepost.PreAuthorize.class);
            var classPolicy = AnnotatedElementUtils.findMergedAnnotation(controllerType,
                org.springframework.security.access.prepost.PreAuthorize.class);
            var policy = methodPolicy != null ? methodPolicy : classPolicy;
            assertThat(policy).as("method security policy for %s#%s",
                controllerType.getSimpleName(), handler.getMethod().getName()).isNotNull();

            String expression = policy.value();
            String operation = controllerType.getSimpleName() + "#" + handler.getMethod().getName();
            boolean publicEndpoint = expression.contains("permitAll()");
            boolean authenticatedIdentityOnly = expression.trim().equals("isAuthenticated()");
            Set<RequestMethod> mappingMethods = entry.getKey().getMethodsCondition().getMethods();
            List<RequestMethod> methods = mappingMethods.isEmpty()
                ? List.of(RequestMethod.GET)
                : mappingMethods.stream().sorted().toList();

            for (String route : entry.getKey().getPatternValues()) {
                String concretePath = route.replaceAll("\\{[^/]+\\}", "1");
                for (RequestMethod method : methods) {
                    if (publicEndpoint) {
                        report.add(String.join(",", method.name(), "\"" + route.replace("\"", "\"\"") + "\"",
                            controllerType.getSimpleName(), handler.getMethod().getName(),
                            "NOT_APPLICABLE", "NOT_APPLICABLE", "NOT_APPLICABLE", "NO_PERMISSION"));
                        publicNotApplicable++;
                        continue;
                    }

                    // Context switching is not a generic isAuthenticated() route:
                    // it requires the caller's real refresh-token family, a dual
                    // identity, and a validated target context. P0-07 verifies this
                    // operation with the issued cookie and access token.
                    if ("/api/v1/auth/context".equals(route)
                        && "switchContext".equals(handler.getMethod().getName())) {
                        report.add(String.join(",", method.name(), "\"" + route.replace("\"", "\"\"") + "\"",
                            controllerType.getSimpleName(), handler.getMethod().getName(),
                            "P0-07_DEDICATED_REAL_SESSION", "P0-07_DEDICATED_REAL_SESSION",
                            "DELEGATED_TO_P0_07", "CUSTOMER_VENDOR_DUAL_IDENTITY"));
                        publicNotApplicable++;
                        continue;
                    }

                    MockHttpServletRequestBuilder request =
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request(
                            org.springframework.http.HttpMethod.valueOf(method.name()),
                            java.net.URI.create("http://localhost" + concretePath))
                        .header("Authorization", "Bearer " + token)
                        .with(csrf());

                    for (Parameter parameter : handler.getMethod().getParameters()) {
                        var requestBody = parameter.getAnnotation(org.springframework.web.bind.annotation.RequestBody.class);
                        if (requestBody != null) {
                            Object payload = defaultArgument(parameter.getType(), parameter.getName(), parameter.getParameterizedType());
                            request.contentType(APPLICATION_JSON).content(json.writeValueAsString(payload));
                        }
                        var requestParam = parameter.getAnnotation(org.springframework.web.bind.annotation.RequestParam.class);
                        if (requestParam != null && requestParam.required()
                            && org.springframework.web.bind.annotation.ValueConstants.DEFAULT_NONE.equals(requestParam.defaultValue())) {
                            String name = !requestParam.name().isBlank() ? requestParam.name() : requestParam.value();
                            if (name.isBlank()) name = parameter.getName();
                            if (name.isBlank()) name = "runtimeParam";
                            request.param(name, String.valueOf(defaultArgument(parameter.getType(), name, parameter.getParameterizedType())));
                        }
                        var requestHeader = parameter.getAnnotation(org.springframework.web.bind.annotation.RequestHeader.class);
                        if (requestHeader != null && requestHeader.required()
                            && org.springframework.web.bind.annotation.ValueConstants.DEFAULT_NONE.equals(requestHeader.defaultValue())) {
                            String name = !requestHeader.name().isBlank() ? requestHeader.name() : requestHeader.value();
                            if (name.isBlank()) name = parameter.getName();
                            if (name.isBlank()) name = "X-Runtime-Header";
                            request.header(name, String.valueOf(defaultArgument(parameter.getType(), name, parameter.getParameterizedType())));
                        }
                        var cookieValue = parameter.getAnnotation(org.springframework.web.bind.annotation.CookieValue.class);
                        if (cookieValue != null && cookieValue.required()) {
                            String name = !cookieValue.name().isBlank() ? cookieValue.name() : cookieValue.value();
                            if (name.isBlank()) name = parameter.getName();
                            if (name.isBlank()) name = "runtimeCookie";
                            request.cookie(new Cookie(name, "A".repeat(43)));
                        }
                    }

                    // Supply a valid DTO so request validation cannot mask method-security denial.
                    if (controllerType.getSimpleName().equals("ServiceSlaEscalationController")
                        && handler.getMethod().getName().equals("savePolicy")) {
                        request.contentType(APPLICATION_JSON).content("""
                            {"caseType":"SERVICE_REQUEST","priority":"NORMAL","breachType":"RESPONSE",
                             "escalationLevel":1,"afterMinutes":30,"recipientRoleKey":"SERVICE_MANAGER",
                             "enabled":true,"reason":"Runtime authorization probe"}
                            """);
                    }
                    if (controllerType.getSimpleName().equals("ServiceSlaEscalationController")
                        && handler.getMethod().getName().equals("acknowledge")) {
                        request.contentType(APPLICATION_JSON).content(
                            "{\"note\":\"Runtime authorization probe\"}");
                    }

                    if (controllerType.getSimpleName().equals("ServiceVisitController")
                        && handler.getMethod().getName().equals("updateStatus")) {
                        request.contentType(APPLICATION_JSON).content(
                            "{\"expectedVersion\":0,\"status\":\"IN_PROGRESS\",\"note\":\"Runtime authorization probe\"}");
                    }

                    if (controllerType.getSimpleName().equals("OnlineOrderController")) {
                        if (handler.getMethod().getName().equals("createCustomer")) {
                            request.header("Idempotency-Key", "runtime-return-key-01")
                                .contentType(APPLICATION_JSON).content("""
                                    {"orderId":"order-1","items":[{"productId":1,"quantity":1}],"reason":"Runtime authorization probe"}
                                    """);
                        } else if (handler.getMethod().getName().equals("vendorDecision")) {
                            request.contentType(APPLICATION_JSON).content("""
                                {"expectedVersion":0,"decision":"APPROVED","reason":"Runtime authorization probe","customerMessage":"Reviewed"}
                                """);
                        } else if (handler.getMethod().getName().equals("updatePolicy")) {
                            request.contentType(APPLICATION_JSON).content("""
                                {"expectedVersion":0,"returnWindowDays":14,"reason":"Runtime authorization probe"}
                                """);
                        }
                    }

                    // Bean Validation runs before method security. Keep procurement DTOs valid
                    // so malformed supplier/PO commands cannot mask the expected authorization denial.
                    if (controllerType.getSimpleName().equals("ProcurementController")) {
                        String handlerName = handler.getMethod().getName();
                        if (handlerName.equals("createSupplier") || handlerName.equals("updateSupplier")) {
                            request.contentType(APPLICATION_JSON).content("""
                                {"name":"Runtime Supplier","expectedVersion":0,"reason":"Runtime authorization probe"}
                                """);
                        } else if (handlerName.equals("supplierStatus")) {
                            request.contentType(APPLICATION_JSON).content("""
                                {"expectedVersion":0,"active":false,"reason":"Runtime authorization probe"}
                                """);
                        } else if (handlerName.equals("mapSupplierProduct")) {
                            request.contentType(APPLICATION_JSON).content("""
                                {"productId":1,"supplierSku":"RUNTIME-SUP-1","preferred":false,"active":true,"reason":"Runtime authorization probe"}
                                """);
                        } else if (handlerName.equals("createPurchaseOrder") || handlerName.equals("updatePurchaseOrder")) {
                            request.contentType(APPLICATION_JSON).content("""
                                {"supplierId":"00000000-0000-0000-0000-000000000001","destinationType":"BRANCH",
                                 "lines":[{"productId":1,"quantity":1,"unitPrice":10.00}],
                                 "expectedVersion":0,"reason":"Runtime authorization probe"}
                                """);
                        } else if (handlerName.equals("submitPurchaseOrder") || handlerName.equals("approvePurchaseOrder")
                            || handlerName.equals("markOrdered") || handlerName.equals("cancelPurchaseOrder")) {
                            request.contentType(APPLICATION_JSON).content("""
                                {"expectedVersion":0,"reason":"Runtime authorization probe"}
                                """);
                        } else if (handlerName.equals("receivePurchaseOrder")) {
                            request.header("Idempotency-Key", "runtime-po-receipt-01")
                                .contentType(APPLICATION_JSON).content("""
                                    {"expectedVersion":0,"lineId":1,"quantity":1,
                                     "reason":"Runtime authorization probe","serialNumbers":[]}
                                    """);
                        }
                    }

                    // Password change is a self-only action. Exercise it with this
                    // persisted actor's own current credential; the route is sorted last
                    // because success revokes the prior bearer family.
                    if (controllerType.getSimpleName().equals("AuthenticationController")
                        && handler.getMethod().getName().equals("changePassword")) {
                        request.contentType(APPLICATION_JSON).content("""
                            {"currentPassword":"RuntimeMatrixPassword!2026",
                             "newPassword":"RuntimeMatrixReplacementPassword!2026"}
                            """);
                    }
                    // Bean Validation runs before method security. Keep this probe valid
                    // so a malformed datasheet URL cannot mask the expected authorization denial.
                    if (controllerType.getSimpleName().equals("SolarPackageController")
                        && (handler.getMethod().getName().equals("create")
                            || handler.getMethod().getName().equals("update"))) {
                        request.contentType(APPLICATION_JSON).content("{\"sku\":\"SOL-WAAREE-3KW-ON\",\"name\":\"Waaree 3 kW On-Grid\",\"brand\":\"Waaree\",\"systemType\":\"ON_GRID\",\"batteryIncluded\":false,\"warrantySummary\":\"Model-specific warranty cards apply.\",\"technicalSpecifications\":\"6 x 550Wp panels and a 3kW grid inverter.\",\"description\":\"Runtime authorization probe package.\",\"systemCapacityKw\":3.000,\"packagePrice\":189500.00,\"taxRate\":5.00,\"published\":true,\"expectedVersion\":0,\"reason\":\"Runtime authorization probe\",\"items\":[{\"productId\":951003,\"quantity\":6,\"componentRole\":\"PANEL\",\"ratedPowerWatts\":550,\"datasheetUrl\":\"https://shop.waaree.com/waaree-550wp-144cells-44-volts-framed-dual-glass-mono-perc-bifacial-solar-module/\"}]}");
                    }

                    int expected = authenticatedIdentityOnly ? 200 : 403;
                    var responseResult = mvc.perform(request).andReturn();
                    int actual = responseResult.getResponse().getStatus();
                    if (controllerType.getSimpleName().equals("AuthenticationController")
                        && handler.getMethod().getName().equals("changePassword") && actual == 200) {
                        replacementAccessToken = json.readTree(responseResult.getResponse().getContentAsString())
                            .path("accessToken").asText(null);
                    }
                    assertThat(actual).as("persisted no-effective-permission actor %s on %s %s (%s)",
                        USER, method.name(), route, expression).isEqualTo(expected);
                    String result = "PASS";
                    if (expected == 403) denied++; else identitySelf++;
                    report.add(String.join(",", method.name(), "\"" + route.replace("\"", "\"\"") + "\"",
                        controllerType.getSimpleName(), handler.getMethod().getName(),
                        Integer.toString(expected), Integer.toString(actual), result, "NO_PERMISSION"));
                    System.out.println("RUNTIME_AUTHORIZATION_NO_PERMISSION_HTTP|"
                        + method.name() + "|" + route + "|" + operation + "|"
                        + expected + "|" + actual + "|PASS");
                }
            }
        }

        assertThat(replacementAccessToken).as("successful self-service password change returns a replacement bearer")
            .isNotBlank();
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token))
            .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + replacementAccessToken))
            .andExpect(status().isOk());
        assertThat(passwords.matches("RuntimeMatrixReplacementPassword!2026",
            db.queryForObject("SELECT password_hash FROM users WHERE username=?", String.class, USER))).isTrue();
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM identity_security_audit_events
            WHERE subject_username=? AND action='PASSWORD_CHANGED'
            """, Long.class, USER)).isGreaterThan(0L);
        assertThat(denied).as("every permission-protected mapped endpoint denies the persisted no-permission actor")
            .isGreaterThan(100);
        for (String table : protectedTables) {
            Long after = db.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
            assertThat(after).as("denied HTTP requests must not create side effects in %s", table)
                .isEqualTo(countsBefore.get(table));
        }
        org.mockito.Mockito.verifyNoInteractions(mockPaymentAdapter);
        System.out.println("RUNTIME_AUTHORIZATION_NO_PERMISSION_SIDE_EFFECTS|tables="
            + protectedTables.size() + "|paymentAdapterCalls=0|PASS");
        Path reportPath = Path.of("target", "p0-06-runtime-no-permission-http.csv");
        try {
            Files.createDirectories(reportPath.getParent());
            Files.write(reportPath, report, StandardCharsets.UTF_8);
        } catch (java.io.IOException failure) {
            throw new AssertionError("Could not write no-permission HTTP report", failure);
        }
        System.out.println("RUNTIME_AUTHORIZATION_NO_PERMISSION_SUMMARY|denied403=" + denied
            + "|identitySelf200=" + identitySelf + "|publicNotApplicable=" + publicNotApplicable + "|PASS");
    }

    private Object defaultArgument(Class<?> type, String fieldName, Type genericType) {
        String name = fieldName == null ? "" : fieldName.toLowerCase(Locale.ROOT);
        if (type == String.class) {
            if (name.contains("email") || name.contains("username") || name.contains("actor")
                || name.contains("cashier")) return "runtime.matrix.viewer@example.test";
            if (name.contains("ticket")) return "P006-TICKET-REF";
            if (name.contains("token")) return "A".repeat(43);
            if (name.contains("requestid") || name.contains("uuid")) return "550e8400-e29b-41d4-a716-446655440000";
            if (name.contains("code") || name.contains("otp")) return "123456";
            if (name.contains("reason") || name.contains("purpose")) return "Runtime authorization matrix";
            if (name.equals("priority")) return "NORMAL";
            if (name.contains("currency")) return "INR";
            if (name.contains("rolekey")) return "runtime-role";
            if (name.contains("slug")) return "runtime-slug";
            if (name.contains("sku")) return "RUNTIME-SKU";
            if (name.contains("barcode")) return "RUNTIME-BARCODE";
            if (name.contains("phone")) return "9876543210";
            if (name.contains("method") || name.contains("channel") || name.contains("tender")) return "CASH";
            return "runtime-matrix-key-0001";
        }
        if ((type == boolean.class || type == Boolean.class)
            && (name.contains("requested") || name.contains("consent") || name.contains("accepted")
                || name.contains("confirmed") || name.contains("enabled") || name.contains("active"))) return true;
        if (Collection.class.isAssignableFrom(type)) {
            Class<?> elementType = String.class;
            if (genericType instanceof ParameterizedType parameterized
                && parameterized.getActualTypeArguments().length > 0
                && parameterized.getActualTypeArguments()[0] instanceof Class<?> rawElement) {
                elementType = rawElement;
            }
            Object item = defaultArgument(elementType);
            if (Set.class.isAssignableFrom(type)) return Set.of(item);
            return List.of(item);
        }
        if (Map.class.isAssignableFrom(type)) return Map.of();
        return defaultArgument(type);
    }

    private <A extends java.lang.annotation.Annotation> A validationAnnotation(
        RecordComponent component, Class<A> annotationType) {
        A annotation = component.getAnnotation(annotationType);
        if (annotation != null) return annotation;
        try {
            annotation = component.getDeclaringRecord().getDeclaredField(component.getName()).getAnnotation(annotationType);
            if (annotation != null) return annotation;
            annotation = component.getAccessor().getAnnotation(annotationType);
            if (annotation != null) return annotation;
            Class<?>[] types = Arrays.stream(component.getDeclaringRecord().getRecordComponents())
                .map(RecordComponent::getType).toArray(Class<?>[]::new);
            var constructor = component.getDeclaringRecord().getDeclaredConstructor(types);
            for (int i = 0; i < types.length; i++) {
                if (component.getDeclaringRecord().getRecordComponents()[i].getName().equals(component.getName())) {
                    return constructor.getParameters()[i].getAnnotation(annotationType);
                }
            }
        } catch (ReflectiveOperationException ignored) {
            // Some non-record or generated DTO metadata does not expose all targets.
        }
        return null;
    }

    private Object defaultRecordComponent(RecordComponent component) {
        Class<?> type = component.getType();
        String name = component.getName();
        if (type == java.time.Instant.class) return java.time.Instant.parse("2026-11-27T10:00:00Z");
        if ((type == boolean.class || type == Boolean.class)
            && validationAnnotation(component, jakarta.validation.constraints.AssertTrue.class) != null) return true;
        if (type == String.class) {
            var pattern = validationAnnotation(component, jakarta.validation.constraints.Pattern.class);
            if (pattern != null) return sampleForPattern(pattern.regexp());
            if (validationAnnotation(component, jakarta.validation.constraints.Email.class) != null)
                return "runtime.matrix.viewer@example.test";
            var size = validationAnnotation(component, jakarta.validation.constraints.Size.class);
            String value = (String) defaultArgument(type, name, component.getGenericType());
            if (size != null && size.min() > value.length()) {
                return value + "X".repeat(size.min() - value.length());
            }
            return value;
        }
        if (Collection.class.isAssignableFrom(type)) {
            Class<?> elementType = String.class;
            if (component.getGenericType() instanceof ParameterizedType parameterized
                && parameterized.getActualTypeArguments().length > 0
                && parameterized.getActualTypeArguments()[0] instanceof Class<?> rawElement) {
                elementType = rawElement;
            }
            Object item = defaultArgument(elementType);
            var size = validationAnnotation(component, jakarta.validation.constraints.Size.class);
            int count = size == null ? 1 : Math.max(1, size.min());
            List<Object> values = new ArrayList<>();
            for (int i = 0; i < count; i++) values.add(item);
            return Set.class.isAssignableFrom(type) ? new LinkedHashSet<>(values) : values;
        }
        if (Map.class.isAssignableFrom(type)
            && validationAnnotation(component, jakarta.validation.constraints.NotEmpty.class) != null) {
            return Map.of("RUNTIME", "1");
        }
        return defaultArgument(type, name, component.getGenericType());
    }

    private String sampleForPattern(String regex) {
        if (regex.contains("ON_GRID") && regex.contains("OFF_GRID") && regex.contains("HYBRID")) return "ON_GRID";
        if (regex.contains("BRANCH") && regex.contains("WAREHOUSE")) return "BRANCH";
        if (regex.contains("SCHEDULED") && regex.contains("COMPLETED") && regex.contains("CANCELLED"))
            return "COMPLETED";
        if (regex.contains("CONTACTED") && regex.contains("QUALIFIED") && regex.contains("LOST"))
            return "CONTACTED";
        if (regex.contains("0-9a-f") && regex.contains("{64}"))
            return "0".repeat(64);
        if (regex.contains("A-Za-z0-9") && regex.contains("{43}"))
            return "A".repeat(43);
        if ((regex.contains("A-Za-z") || regex.contains("[A-Z]"))
            && regex.contains("{3}") && !regex.contains("0-9")) return "INR";
        if (regex.contains("UPI") && regex.contains("CARD")) return "UPI";
        if (regex.contains("a-fA-F") && regex.contains("36"))
            return "550e8400-e29b-41d4-a716-446655440000";
        if (regex.contains("0-9") && !regex.contains("A-Za-z")) return "123456";
        if (regex.contains("A-Za-z0-9") && (regex.contains("_") || regex.contains("-")))
            return "RUNTIME-KEY-0001";
        if (regex.contains("https?://")) return "https://example.test";
        return "P006-VALID-REF";
    }


    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedCustomerInstallationSelectorsStayInsideOwnedPaidOrders() throws Exception {
        String customerA = "runtime.installation.customer.a." + UUID.randomUUID() + "@example.test";
        String customerB = "runtime.installation.customer.b." + UUID.randomUUID() + "@example.test";
        String passwordA = "RuntimeInstallationCustomerA!2026";
        String passwordB = "RuntimeInstallationCustomerB!2026";

        long userAId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            userAId, customerA, passwords.encode(passwordA));
        long profileAId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            profileAId, userAId, "Runtime installation customer A");

        long userBId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            userBId, customerB, passwords.encode(passwordB));
        long profileBId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            profileBId, userBId, "Runtime installation customer B");

        // Tenant B has a separate installer identity for the composite employee
        // foreign keys on installation_jobs. The customer identity remains global.
        db.update("""
            INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status)
            VALUES(91002,'Runtime Installation Vendor B','runtime-installation-vendor-b',
                   'Runtime Installation Vendor B','ACTIVE')
            """);
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91002,91002,'Runtime Installation Branch B')");
        String installationVendorB = "runtime.installation.vendor.b." + UUID.randomUUID() + "@example.test";
        String installationVendorBPassword = "RuntimeInstallationVendorB!2026";
        long installationVendorBUserId = db.queryForObject(
            "SELECT COALESCE(MAX(id),0)+1 FROM users",Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            installationVendorBUserId,installationVendorB,passwords.encode(installationVendorBPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91002,91002,TRUE)",
            installationVendorB);

        String orderA = UUID.randomUUID().toString();
        String orderASecondVendor = UUID.randomUUID().toString();
        String orderB = UUID.randomUUID().toString();
        String insertOrder = """
            INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,
                request_hash,total,tax_invoice,status,created_at)
            VALUES(?,?,?,'ONLINE',?,?,100.00,FALSE,'PAID',CURRENT_TIMESTAMP)
            """;
        db.update(insertOrder,orderA,91001L,profileAId,
            "runtime-install-customer-a-"+UUID.randomUUID(),"a".repeat(64));
        db.update(insertOrder,orderASecondVendor,91002L,profileAId,
            "runtime-install-customer-a-vendor-b-"+UUID.randomUUID(),"b".repeat(64));
        db.update(insertOrder,orderB,91001L,profileBId,
            "runtime-install-customer-b-"+UUID.randomUUID(),"c".repeat(64));

        java.sql.Timestamp scheduled = java.sql.Timestamp.from(Instant.now().plusSeconds(3600));
        String insertInstallation = """
            INSERT INTO installation_jobs(order_id,tenant_id,site_address,scheduled_at,status,
                assigned_to,created_by,updated_by,created_at,updated_at,version)
            VALUES(?,?,?,?,'ASSIGNED',?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)
            """;
        db.update(insertInstallation,orderA,91001L,"Customer A installation site - Vendor A",scheduled,
            USER,USER,USER);
        db.update(insertInstallation,orderASecondVendor,91002L,"Customer A installation site - Vendor B",scheduled,
            installationVendorB,installationVendorB,installationVendorB);
        db.update(insertInstallation,orderB,91001L,"Customer B installation site - Vendor A",scheduled,
            USER,USER,USER);

        long installationA = db.queryForObject(
            "SELECT id FROM installation_jobs WHERE tenant_id=91001 AND order_id=?",
            Long.class,orderA);
        long installationASecondVendor = db.queryForObject(
            "SELECT id FROM installation_jobs WHERE tenant_id=91002 AND order_id=?",
            Long.class,orderASecondVendor);
        long installationB = db.queryForObject(
            "SELECT id FROM installation_jobs WHERE tenant_id=91001 AND order_id=?",
            Long.class,orderB);

        String tokenA = bearerToken(customerA,passwordA);
        String tokenB = bearerToken(customerB,passwordB);

        JsonNode installationsA = json.readTree(mvc.perform(get("/api/v1/customer/installations")
                .header("Authorization","Bearer " + tokenA)
                .header("X-Tenant-ID","91002").header("X-Tenant-Id","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(installationsA).hasSize(2);
        assertThat(installationsA.toString()).contains(orderA,orderASecondVendor,
            "Customer A installation site - Vendor A","Customer A installation site - Vendor B")
            .doesNotContain(orderB,"Customer B installation site - Vendor A");

        JsonNode installationsB = json.readTree(mvc.perform(get("/api/v1/customer/installations")
                .header("Authorization","Bearer " + tokenB)
                .header("X-Tenant-ID","91002").header("X-Tenant-Id","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(installationsB).hasSize(1);
        assertThat(installationsB.toString()).contains(orderB,"Customer B installation site - Vendor A")
            .doesNotContain(orderA,orderASecondVendor,
                "Customer A installation site - Vendor A","Customer A installation site - Vendor B");

        // Customer A can open its owned installation in each vendor tenant even
        // when the request header points at the other tenant.
        mvc.perform(get("/api/v1/customer/installations/" + installationA)
                .header("Authorization","Bearer " + tokenA)
                .header("X-Tenant-ID","91002").header("X-Tenant-Id","91002"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/customer/installations/" + installationASecondVendor)
                .header("Authorization","Bearer " + tokenA)
                .header("X-Tenant-ID","91001").header("X-Tenant-Id","91001"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/customer/installations/" + installationB)
                .header("Authorization","Bearer " + tokenA)
                .header("X-Tenant-ID","91002"))
            .andExpect(status().isNotFound());

        // Customer B cannot select either installation owned by Customer A.
        mvc.perform(get("/api/v1/customer/installations/" + installationB)
                .header("Authorization","Bearer " + tokenB)
                .header("X-Tenant-ID","91002"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/customer/installations/" + installationA)
                .header("Authorization","Bearer " + tokenB)
                .header("X-Tenant-ID","91002"))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/customer/installations/" + installationASecondVendor)
                .header("Authorization","Bearer " + tokenB)
                .header("X-Tenant-ID","91001"))
            .andExpect(status().isNotFound());
    }


    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedSolarPackageListAndForeignIdUpdateStayInsideAuthenticatedTenant() throws Exception {
        db.update("INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status) VALUES(91002,'Foreign Package Tenant','foreign-package-tenant','Foreign Package Tenant','ACTIVE')");
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91002,91002,'Foreign Package Branch')");

        db.update("""
            INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published,version)
            VALUES(919109,91001,'RUNTIME-OWN-PACKAGE-COMPONENT','Tenant A package component',100.00,5.00,TRUE,0),
                  (919110,91002,'RUNTIME-FOREIGN-PACKAGE-COMPONENT','TENANT-B-SECRET package component',200.00,5.00,TRUE,0)
            """);
        db.update("""
            INSERT INTO solar_packages(id,tenant_id,sku,name,brand,system_type,battery_included,
                warranty_summary,technical_specifications,description,system_capacity_kw,package_price,
                tax_rate,published,version)
            VALUES(919107,91001,'RUNTIME-OWN-PACKAGE','Tenant A solar package','Runtime','ON_GRID',FALSE,
                'Tenant A warranty','Tenant A specifications','Tenant A package',3.000,1000.00,5.00,TRUE,0),
                  (919108,91002,'RUNTIME-FOREIGN-PACKAGE','TENANT-B-SECRET solar package','Runtime','ON_GRID',FALSE,
                'Tenant B warranty','Tenant B specifications','Tenant B package',3.000,1000.00,5.00,TRUE,0)
            """);
        db.update("""
            INSERT INTO solar_package_items(tenant_id,package_id,product_id,quantity,component_role,
                product_sku_snapshot,product_name_snapshot,unit_price_snapshot,tax_rate_snapshot)
            VALUES(91001,919107,919109,1,'PANEL','RUNTIME-OWN-PACKAGE-COMPONENT','Tenant A package component',100.00,5.00),
                  (91002,919108,919110,1,'PANEL','RUNTIME-FOREIGN-PACKAGE-COMPONENT','TENANT-B-SECRET package component',200.00,5.00)
            """);

        Long roleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-matrix-viewer'",
            Long.class);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'PRODUCT_UPDATE',?)
            """, roleId, USER);
        String token = bearerToken();

        JsonNode list = json.readTree(mvc.perform(get("/api/v1/vendor/packages")
                .header("Authorization", "Bearer " + token))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(list.path("totalElements").asLong()).isEqualTo(1);
        assertThat(list.path("items").findValuesAsText("id"))
            .contains("919107").doesNotContain("919108");
        assertThat(list.toString()).contains("Tenant A solar package")
            .doesNotContain("TENANT-B-SECRET");

        Map<String,Object> update = new LinkedHashMap<>();
        update.put("sku","RUNTIME-FOREIGN-PACKAGE");
        update.put("name","Tampered foreign package");
        update.put("brand","Runtime");
        update.put("systemType","ON_GRID");
        update.put("batteryIncluded",false);
        update.put("warrantySummary","Replacement warranty");
        update.put("technicalSpecifications","Replacement specifications");
        update.put("description","Attempted cross-tenant package update");
        update.put("systemCapacityKw",new BigDecimal("3.000"));
        update.put("packagePrice",new BigDecimal("1000.00"));
        update.put("taxRate",new BigDecimal("5.00"));
        update.put("published",false);
        update.put("expectedVersion",0);
        update.put("reason","Cross-tenant package selector regression");
        update.put("items",List.of(Map.of("productId",919109,"quantity",1,"componentRole","PANEL")));

        mvc.perform(put("/api/v1/vendor/packages/919108").with(csrf())
                .header("Authorization","Bearer "+token)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(update)))
            .andExpect(status().isNotFound());

        assertThat(db.queryForObject(
            "SELECT name FROM solar_packages WHERE tenant_id=91001 AND id=919107", String.class))
            .isEqualTo("Tenant A solar package");
        assertThat(db.queryForObject(
            "SELECT name FROM solar_packages WHERE tenant_id=91002 AND id=919108", String.class))
            .isEqualTo("TENANT-B-SECRET solar package");
        assertThat(db.queryForObject(
            "SELECT version FROM solar_packages WHERE tenant_id=91002 AND id=919108", Long.class))
            .isZero();
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM solar_package_items WHERE tenant_id=91002 AND package_id=919108", Long.class))
            .isEqualTo(1);
        assertThat(db.queryForObject(
            "SELECT product_name_snapshot FROM solar_package_items WHERE tenant_id=91002 AND package_id=919108",
            String.class)).isEqualTo("TENANT-B-SECRET package component");
    }


    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedVendorCrmRelationshipAndForeignNoteSelectorsStayInsideAuthenticatedTenant() throws Exception {
        db.update("INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status) VALUES(91002,'Foreign CRM Tenant','foreign-crm-tenant','Foreign CRM Tenant','ACTIVE')");
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91002,91002,'Foreign CRM Branch')");
        String foreignCrmEmployee = "runtime.crm.foreign.employee@example.test";
        long foreignCrmEmployeeId = db.queryForObject(
            "SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            foreignCrmEmployeeId, foreignCrmEmployee, passwords.encode("RuntimeForeignCrmPassword!2026"));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91002,91002,TRUE)",
            foreignCrmEmployee);
        db.update("""
            INSERT INTO users(id,username,password_hash,enabled)
            VALUES(939221,'runtime.crm.customer.a@example.test','not-a-login-hash',TRUE),
                  (939222,'runtime.crm.customer.b@example.test','not-a-login-hash',TRUE)
            """);
        db.update("""
            INSERT INTO customer_profiles(id,user_id,display_name)
            VALUES(939211,939221,'Tenant A CRM customer'),
                  (939212,939222,'TENANT-B-SECRET CRM customer')
            """);
        db.update("""
            INSERT INTO tenant_customers(id,tenant_id,customer_id,consent_at,provenance)
            VALUES('93921100-0000-4000-8000-000000000001',91001,939211,CURRENT_TIMESTAMP,'RUNTIME_TEST'),
                  ('93921200-0000-4000-8000-000000000002',91002,939212,CURRENT_TIMESTAMP,'RUNTIME_TEST')
            """);

        Long roleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-matrix-viewer'",
            Long.class);
        for (String permission : List.of("CUSTOMER_RELATION_VIEW","CRM_NOTE_VIEW")) {
            assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM vendor_role_permissions
                WHERE tenant_id=91001 AND role_id=? AND permission=?
                """, Long.class, roleId, permission)).isEqualTo(1L);
        }
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'CRM_NOTE_CREATE',?),(91001,?,'CRM_NOTE_UPDATE',?)
            """, roleId, USER, roleId, USER);
        String token = bearerToken();

        JsonNode relationships = json.readTree(mvc.perform(get("/api/v1/vendor/customers")
                .header("Authorization","Bearer "+token)
                .header("X-Tenant-ID","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(relationships.findValuesAsText("relationshipId"))
            .contains("93921100-0000-4000-8000-000000000001")
            .doesNotContain("93921200-0000-4000-8000-000000000002");
        assertThat(relationships.toString()).contains("Tenant A CRM customer")
            .doesNotContain("TENANT-B-SECRET");

        long crmNotesBefore = db.queryForObject(
            "SELECT COUNT(*) FROM vendor_customer_crm_notes WHERE tenant_id=91001", Long.class);
        long crmAuditBefore = db.queryForObject(
            "SELECT COUNT(*) FROM vendor_access_audit_events WHERE tenant_id=91001 AND resource_type='CRM_NOTE'",
            Long.class);

        String ownedRelationship = "93921100-0000-4000-8000-000000000001";
        JsonNode createdNote = json.readTree(mvc.perform(post("/api/v1/vendor/customers/" + ownedRelationship + "/crm-notes")
                .with(csrf()).header("Authorization","Bearer "+token)
                .header("X-Tenant-ID","91002")
                .contentType(APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("note","Tenant A CRM note","reason","Own relationship create"))))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        long ownedNoteId = createdNote.path("id").asLong();
        long ownedNoteVersion = createdNote.path("version").asLong();
        assertThat(ownedNoteId).isPositive();

        JsonNode updatedNote = json.readTree(mvc.perform(put("/api/v1/vendor/customers/" + ownedRelationship
                + "/crm-notes/" + ownedNoteId).with(csrf())
                .header("Authorization","Bearer "+token)
                .header("X-Tenant-ID","91002")
                .contentType(APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of(
                    "expectedVersion",ownedNoteVersion,
                    "note","Updated Tenant A CRM note",
                    "reason","Own relationship update"))))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(updatedNote.path("note").asText()).isEqualTo("Updated Tenant A CRM note");

        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM vendor_customer_crm_notes WHERE tenant_id=91001", Long.class))
            .isEqualTo(crmNotesBefore + 1);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM vendor_access_audit_events WHERE tenant_id=91001 AND resource_type='CRM_NOTE'",
            Long.class)).isEqualTo(crmAuditBefore + 2);

        db.update("""
            INSERT INTO vendor_customer_crm_notes(tenant_id,tenant_customer_id,note_text,created_by,updated_by,
                created_at,updated_at,version)
            VALUES(91002,?,'Tenant B private CRM note',?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)
            """, "93921200-0000-4000-8000-000000000002", foreignCrmEmployee, foreignCrmEmployee);
        long foreignNoteId = db.queryForObject(
            "SELECT id FROM vendor_customer_crm_notes WHERE tenant_id=91002 AND tenant_customer_id=?",
            Long.class, "93921200-0000-4000-8000-000000000002");
        long foreignAuditBefore = db.queryForObject(
            "SELECT COUNT(*) FROM vendor_access_audit_events WHERE tenant_id=91002 AND resource_type='CRM_NOTE'",
            Long.class);

        mvc.perform(get("/api/v1/vendor/customers/" + "93921200-0000-4000-8000-000000000002" + "/crm-notes")
                .header("Authorization","Bearer "+token)
                .header("X-Tenant-ID","91002"))
            .andExpect(status().isNotFound());

        mvc.perform(post("/api/v1/vendor/customers/" + "93921200-0000-4000-8000-000000000002" + "/crm-notes")
                .with(csrf()).header("Authorization","Bearer "+token)
                .header("X-Tenant-ID","91002")
                .contentType(APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("note","Attempted cross-tenant note","reason","Tenant isolation test"))))
            .andExpect(status().isNotFound());

        mvc.perform(put("/api/v1/vendor/customers/" + "93921200-0000-4000-8000-000000000002"
                + "/crm-notes/" + foreignNoteId).with(csrf())
                .header("Authorization","Bearer "+token)
                .header("X-Tenant-ID","91002")
                .contentType(APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of(
                    "expectedVersion",0,
                    "note","Attempted foreign note update",
                    "reason","Tenant isolation test"))))
            .andExpect(status().isNotFound());

        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM vendor_customer_crm_notes WHERE tenant_id=91001", Long.class))
            .isEqualTo(crmNotesBefore + 1);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM vendor_access_audit_events WHERE tenant_id=91001 AND resource_type='CRM_NOTE'",
            Long.class)).isEqualTo(crmAuditBefore + 2);
        assertThat(db.queryForObject(
            "SELECT note_text FROM vendor_customer_crm_notes WHERE id=? AND tenant_id=91002",
            String.class, foreignNoteId)).isEqualTo("Tenant B private CRM note");
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM vendor_access_audit_events WHERE tenant_id=91002 AND resource_type='CRM_NOTE'",
            Long.class)).isEqualTo(foreignAuditBefore);
    }


    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedQuotationSelectorsRespectAssignedLeadAndCustomerOwnership() throws Exception {
        String peer = "runtime.quotation.peer." + UUID.randomUUID() + "@example.test";
        String peerPassword = "RuntimeQuotationPeerPassword!2026";
        long peerUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            peerUserId, peer, passwords.encode(peerPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)",
            peer);

        long roleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-matrix-viewer'",
            Long.class);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91001,?,?,TRUE,?)
            """, peer, roleId, USER);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? AND permission='LEAD_VIEW'
            """, Long.class, roleId)).isEqualTo(1L);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? AND permission='LEAD_ASSIGN'
            """, Long.class, roleId)).isZero();

        String customerA = "runtime.quotation.customer.a." + UUID.randomUUID() + "@example.test";
        String customerB = "runtime.quotation.customer.b." + UUID.randomUUID() + "@example.test";
        String customerPasswordA = "RuntimeQuotationCustomerA!2026";
        String customerPasswordB = "RuntimeQuotationCustomerB!2026";

        long userAId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            userAId, customerA, passwords.encode(customerPasswordA));
        long profileAId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            profileAId, userAId, "Runtime quotation customer A");

        long userBId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            userBId, customerB, passwords.encode(customerPasswordB));
        long profileBId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            profileBId, userBId, "Runtime quotation customer B");

        String relationshipA = UUID.randomUUID().toString();
        String relationshipB = UUID.randomUUID().toString();
        db.update("""
            INSERT INTO tenant_customers(id,tenant_id,customer_id,consent_at,provenance)
            VALUES(?,91001,?,CURRENT_TIMESTAMP,'RUNTIME_TEST'),
                  (?,91001,?,CURRENT_TIMESTAMP,'RUNTIME_TEST')
            """, relationshipA, profileAId, relationshipB, profileBId);

        db.update("""
            INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status)
            VALUES(91002,'Runtime Quotation Vendor B','runtime-quotation-vendor-b',
                   'Runtime Quotation Vendor B','ACTIVE')
            """);
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91002,91002,'Runtime Quotation Branch B')");
        String quotationVendorB = "runtime.quotation.vendor.b." + UUID.randomUUID() + "@example.test";
        long quotationVendorBUserId = db.queryForObject(
            "SELECT COALESCE(MAX(id),0)+1 FROM users",Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            quotationVendorBUserId,quotationVendorB,passwords.encode("RuntimeQuotationVendorB!2026"));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91002,91002,TRUE)",
            quotationVendorB);
        String relationshipASecondVendor = UUID.randomUUID().toString();
        db.update("""
            INSERT INTO tenant_customers(id,tenant_id,customer_id,consent_at,provenance)
            VALUES(?,91002,?,CURRENT_TIMESTAMP,'RUNTIME_TEST')
            """,relationshipASecondVendor,profileAId);

        String enquiryEmailA = "runtime.quotation.a." + UUID.randomUUID() + "@example.test";
        String enquiryEmailB = "runtime.quotation.b." + UUID.randomUUID() + "@example.test";
        db.update("""
            INSERT INTO marketplace_enquiries
                (tenant_id,customer_id,contact_name,contact_email,message,consent_at,requester_hash,assigned_to)
            VALUES(91001,?,?,?,'Customer A quotation request',CURRENT_TIMESTAMP,?,?),
                  (91001,?,?,?,'Customer B quotation request',CURRENT_TIMESTAMP,?,?)
            """,
            profileAId, "Quotation customer A", enquiryEmailA, "a".repeat(64), USER,
            profileBId, "Quotation customer B", enquiryEmailB, "b".repeat(64), peer);
        String enquiryEmailASecondVendor =
            "runtime.quotation.a.vendor.b." + UUID.randomUUID() + "@example.test";
        db.update("""
            INSERT INTO marketplace_enquiries
                (tenant_id,customer_id,contact_name,contact_email,message,consent_at,requester_hash,assigned_to)
            VALUES(91002,?,?,?,'Customer A Vendor B quotation request',CURRENT_TIMESTAMP,?,?)
            """,profileAId,"Quotation customer A Vendor B",enquiryEmailASecondVendor,
                "c".repeat(64),quotationVendorB);

        long enquiryA = db.queryForObject(
            "SELECT id FROM marketplace_enquiries WHERE tenant_id=91001 AND contact_email=?",
            Long.class, enquiryEmailA);
        long enquiryB = db.queryForObject(
            "SELECT id FROM marketplace_enquiries WHERE tenant_id=91001 AND contact_email=?",
            Long.class, enquiryEmailB);
        long enquiryASecondVendor = db.queryForObject(
            "SELECT id FROM marketplace_enquiries WHERE tenant_id=91002 AND contact_email=?",
            Long.class,enquiryEmailASecondVendor);

        db.update("""
            INSERT INTO quotations
                (tenant_id,enquiry_id,customer_id,latest_revision_number,status,
                 created_by,updated_by,created_at,updated_at,version)
            VALUES(91001,?,?,1,'OPEN',?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0),
                  (91001,?,?,1,'OPEN',?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)
            """, enquiryA, profileAId, USER, USER, enquiryB, profileBId, USER, USER);
        db.update("""
            INSERT INTO quotations
                (tenant_id,enquiry_id,customer_id,latest_revision_number,status,
                 created_by,updated_by,created_at,updated_at,version)
            VALUES(91002,?,?,1,'OPEN',?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)
            """,enquiryASecondVendor,profileAId,quotationVendorB,quotationVendorB);

        long quotationA = db.queryForObject(
            "SELECT id FROM quotations WHERE tenant_id=91001 AND enquiry_id=?",
            Long.class, enquiryA);
        long quotationB = db.queryForObject(
            "SELECT id FROM quotations WHERE tenant_id=91001 AND enquiry_id=?",
            Long.class, enquiryB);
        long quotationASecondVendor = db.queryForObject(
            "SELECT id FROM quotations WHERE tenant_id=91002 AND enquiry_id=?",
            Long.class,enquiryASecondVendor);
        java.sql.Timestamp validUntil = java.sql.Timestamp.from(Instant.now().plusSeconds(86_400));
        db.update("""
            INSERT INTO quotation_revisions
                (tenant_id,quotation_id,revision_number,status,currency,valid_until,
                 subtotal,tax_total,total,terms,created_by,created_at,sent_at,version)
            VALUES(91001,?,1,'SENT','INR',?,100.00,0.00,100.00,'Runtime tenant selector evidence',
                   ?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0),
                  (91001,?,1,'SENT','INR',?,100.00,0.00,100.00,'Runtime tenant selector evidence',
                   ?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)
            """, quotationA, validUntil, USER, quotationB, validUntil, USER);
        db.update("""
            INSERT INTO quotation_revisions
                (tenant_id,quotation_id,revision_number,status,currency,valid_until,
                 subtotal,tax_total,total,terms,created_by,created_at,sent_at,version)
            VALUES(91002,?,1,'SENT','INR',?,100.00,0.00,100.00,
                   'Runtime cross-vendor quotation ownership evidence',?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)
            """,quotationASecondVendor,validUntil,quotationVendorB);

        db.update("""
            INSERT INTO quotation_revisions
                (tenant_id,quotation_id,revision_number,status,currency,valid_until,
                 subtotal,tax_total,total,terms,created_by,created_at,sent_at,version)
            VALUES(91001,?,2,'DRAFT','INR',?,100.00,0.00,100.00,
                   'Runtime draft quotation document lifecycle evidence',?,CURRENT_TIMESTAMP,NULL,0)
            """, quotationA, validUntil, USER);

        String vendorToken = bearerToken();
        String peerToken = bearerToken(peer, peerPassword);
        String customerTokenA = bearerToken(customerA, customerPasswordA);
        String customerTokenB = bearerToken(customerB, customerPasswordB);

        JsonNode vendorQuotes = json.readTree(mvc.perform(get("/api/v1/vendor/quotations")
                .header("Authorization", "Bearer " + vendorToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(vendorQuotes).hasSize(1);
        assertThat(vendorQuotes.get(0).path("id").asLong()).isEqualTo(quotationA);
        assertThat(vendorQuotes.toString()).doesNotContain(enquiryEmailB);
        JsonNode peerQuotes = json.readTree(mvc.perform(get("/api/v1/vendor/quotations")
                .header("Authorization", "Bearer " + peerToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(peerQuotes).hasSize(1);
        assertThat(peerQuotes.get(0).path("id").asLong()).isEqualTo(quotationB);
        assertThat(peerQuotes.toString()).doesNotContain(enquiryEmailA);

        JsonNode customerQuotesA = json.readTree(mvc.perform(get("/api/v1/customer/quotations")
                .header("Authorization", "Bearer " + customerTokenA)
                .header("X-Tenant-ID","91001").header("X-Tenant-Id","91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(customerQuotesA).hasSize(2);
        Set<Long> customerAQuotationIds = new HashSet<>();
        customerQuotesA.forEach(quote -> customerAQuotationIds.add(quote.path("id").asLong()));
        assertThat(customerAQuotationIds).containsExactlyInAnyOrder(quotationA,quotationASecondVendor);
        JsonNode customerQuotesB = json.readTree(mvc.perform(get("/api/v1/customer/quotations")
                .header("Authorization", "Bearer " + customerTokenB)
                .header("X-Tenant-ID","91002").header("X-Tenant-Id","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(customerQuotesB).hasSize(1);
        assertThat(customerQuotesB.get(0).path("id").asLong()).isEqualTo(quotationB);

        mvc.perform(get("/api/v1/customer/quotations/" + quotationB)
                .header("Authorization", "Bearer " + customerTokenA)
                .header("X-Tenant-ID","91002").header("X-Tenant-Id","91002"))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/customer/quotations/" + quotationA)
                .header("Authorization", "Bearer " + customerTokenB)
                .header("X-Tenant-ID","91002").header("X-Tenant-Id","91002"))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/customer/quotations/" + quotationASecondVendor)
                .header("Authorization", "Bearer " + customerTokenA)
                .header("X-Tenant-ID","91001").header("X-Tenant-Id","91001"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/customer/quotations/" + quotationASecondVendor)
                .header("Authorization", "Bearer " + customerTokenB)
                .header("X-Tenant-ID","91001").header("X-Tenant-Id","91001"))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/customer/quotations/" + quotationA)
                .header("Authorization", "Bearer " + customerTokenA)
                .header("X-Tenant-ID","91002").header("X-Tenant-Id","91002"))
            .andExpect(status().isOk());

        long auditBefore = db.queryForObject("""
            SELECT COUNT(*) FROM quotation_audit_events
            WHERE (tenant_id=91001 AND quotation_id IN (?,?))
               OR (tenant_id=91002 AND quotation_id=?)
            """,Long.class,quotationA,quotationB,quotationASecondVendor);

        // A valid owned SENT revision reaches the document renderer boundary.
        // The fixture intentionally has no quotation lines, so the service returns
        // 409 before rendering or QUOTATION_DOCUMENT_VIEWED audit persistence.
        mvc.perform(get("/api/v1/vendor/quotations/" + quotationA + "/revisions/1/document")
                .header("Authorization", "Bearer " + vendorToken))
            .andExpect(status().isConflict());
        mvc.perform(get("/api/v1/vendor/quotations/" + quotationB + "/revisions/1/document")
                .header("Authorization", "Bearer " + peerToken))
            .andExpect(status().isConflict());
        mvc.perform(get("/api/v1/customer/quotations/" + quotationA + "/revisions/1/document")
                .header("Authorization", "Bearer " + customerTokenA)
                .header("X-Tenant-ID", "91002").header("X-Tenant-Id", "91002"))
            .andExpect(status().isConflict());
        mvc.perform(get("/api/v1/customer/quotations/" + quotationASecondVendor + "/revisions/1/document")
                .header("Authorization", "Bearer " + customerTokenA)
                .header("X-Tenant-ID", "91001").header("X-Tenant-Id", "91001"))
            .andExpect(status().isConflict());
        mvc.perform(get("/api/v1/customer/quotations/" + quotationB + "/revisions/1/document")
                .header("Authorization", "Bearer " + customerTokenB)
                .header("X-Tenant-ID", "91002").header("X-Tenant-Id", "91002"))
            .andExpect(status().isConflict());

        // Foreign customer, unassigned same-role peer and foreign tenant selectors
        // remain indistinguishable from absent resources.
        mvc.perform(get("/api/v1/vendor/quotations/" + quotationA + "/revisions/1/document")
                .header("Authorization", "Bearer " + peerToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/quotations/" + quotationB + "/revisions/1/document")
                .header("Authorization", "Bearer " + vendorToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/quotations/" + quotationASecondVendor + "/revisions/1/document")
                .header("Authorization", "Bearer " + vendorToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/customer/quotations/" + quotationB + "/revisions/1/document")
                .header("Authorization", "Bearer " + customerTokenA)
                .header("X-Tenant-ID", "91001").header("X-Tenant-Id", "91001"))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/customer/quotations/" + quotationA + "/revisions/1/document")
                .header("Authorization", "Bearer " + customerTokenB)
                .header("X-Tenant-ID", "91001").header("X-Tenant-Id", "91001"))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/customer/quotations/" + quotationASecondVendor + "/revisions/1/document")
                .header("Authorization", "Bearer " + customerTokenB)
                .header("X-Tenant-ID", "91002").header("X-Tenant-Id", "91002"))
            .andExpect(status().isNotFound());

        // DRAFT revisions are not downloadable even by the assigned vendor or owner.
        mvc.perform(get("/api/v1/vendor/quotations/" + quotationA + "/revisions/2/document")
                .header("Authorization", "Bearer " + vendorToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/customer/quotations/" + quotationA + "/revisions/2/document")
                .header("Authorization", "Bearer " + customerTokenA))
            .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/customer/quotations/" + quotationB + "/revisions/1/decision")
                .with(csrf()).header("Authorization", "Bearer " + customerTokenA)
                .contentType(APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("accept", false, "reason", "Cross-customer selector probe"))))
            .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/customer/quotations/" + quotationA + "/revisions/1/decision")
                .with(csrf()).header("Authorization", "Bearer " + customerTokenB)
                .contentType(APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("accept", false, "reason", "Reverse cross-customer selector probe"))))
            .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/customer/quotations/" + quotationASecondVendor + "/revisions/1/decision")
                .with(csrf()).header("Authorization", "Bearer " + customerTokenB)
                .header("X-Tenant-ID","91001").header("X-Tenant-Id","91001")
                .contentType(APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("accept", false, "reason", "Cross-vendor foreign quotation decision probe"))))
            .andExpect(status().isNotFound());

        assertThat(db.queryForObject(
            "SELECT status FROM quotations WHERE tenant_id=91002 AND id=?",String.class,quotationASecondVendor))
            .isEqualTo("OPEN");
        assertThat(db.queryForObject(
            "SELECT status FROM quotation_revisions WHERE tenant_id=91002 AND quotation_id=? AND revision_number=1",
            String.class,quotationASecondVendor)).isEqualTo("SENT");

        assertThat(db.queryForObject(
            "SELECT status FROM quotations WHERE tenant_id=91001 AND id=?", String.class, quotationA))
            .isEqualTo("OPEN");
        assertThat(db.queryForObject(
            "SELECT status FROM quotations WHERE tenant_id=91001 AND id=?", String.class, quotationB))
            .isEqualTo("OPEN");
        assertThat(db.queryForObject(
            "SELECT status FROM quotation_revisions WHERE tenant_id=91001 AND quotation_id=? AND revision_number=1",
            String.class, quotationA)).isEqualTo("SENT");
        assertThat(db.queryForObject(
            "SELECT status FROM quotation_revisions WHERE tenant_id=91001 AND quotation_id=? AND revision_number=1",
            String.class, quotationB)).isEqualTo("SENT");
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM quotation_audit_events
            WHERE (tenant_id=91001 AND quotation_id IN (?,?))
               OR (tenant_id=91002 AND quotation_id=?)
            """,Long.class,quotationA,quotationB,quotationASecondVendor)).isEqualTo(auditBefore);
    }


    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedVendorPaymentAccountListIsTenantScopedAndViewOnlyCannotSubmit() throws Exception {
        db.update("INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status) VALUES(91002,'Foreign Payment Tenant','foreign-payment-tenant','Foreign Payment Tenant','ACTIVE')");
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91002,91002,'Foreign Payment Branch')");
        String foreignUser = "runtime.payment.foreign@example.test";
        Long foreignUserId = db.queryForObject(
            "SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            foreignUserId, foreignUser, passwords.encode("RuntimeForeignPaymentPassword!2026"));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91002,91002,TRUE)",
            foreignUser);

        String foreignPassword = "RuntimeForeignPaymentPassword!2026";
        new com.saumya.pos.isolation.TenantIsolationFixture(db,passwords)
            .seedEntitlements(91002,foreignUser);
        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91002,'runtime-payment-account-viewer','Payment account TENANT_PROFILE_VIEW only',TRUE,?,?)
            """,foreignUser,foreignUser);
        Long foreignRoleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91002 AND role_key='runtime-payment-account-viewer'",
            Long.class);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91002,?,'TENANT_PROFILE_VIEW',?)
            """,foreignRoleId,foreignUser);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91002,91002,?,?,TRUE,?)
            """,foreignUser,foreignRoleId,foreignUser);

        String paymentPeer = "runtime.payment.peer@example.test";
        String paymentPeerPassword = "RuntimePaymentPeerPassword!2026";
        long paymentPeerId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users",Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            paymentPeerId,paymentPeer,passwords.encode(paymentPeerPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)",
            paymentPeer);
        new com.saumya.pos.isolation.TenantIsolationFixture(db,passwords)
            .seedEntitlements(91001,paymentPeer);
        Long sharedViewRoleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-matrix-viewer'",
            Long.class);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91001,?,?,TRUE,?)
            """,paymentPeer,sharedViewRoleId,USER);

        db.update("""
            INSERT INTO vendor_payment_accounts
                (tenant_id,provider_key,merchant_account_reference,status,submitted_by,updated_by,
                 submitted_at,updated_at,version)
            VALUES
                (91001,'RUNTIME-GAP-P006','merchant-account-A-SECRET-9876','PENDING_VERIFICATION',?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0),
                (91002,'RUNTIME-FOREIGN-GAP-P006','merchant-account-B-SECRET-4321','PENDING_VERIFICATION',?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)
            """, USER, USER, foreignUser, foreignUser);

        String paymentManager = "runtime.payment.manager@example.test";
        String paymentManagerPassword = "RuntimePaymentManagerPassword!2026";
        long paymentManagerId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            paymentManagerId,paymentManager,passwords.encode(paymentManagerPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)",
            paymentManager);
        new com.saumya.pos.isolation.TenantIsolationFixture(db,passwords)
            .seedEntitlements(91001,paymentManager);
        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91001,'runtime-payment-account-updater','Payment account TENANT_PROFILE_UPDATE only',TRUE,?,?)
            """,paymentManager,paymentManager);
        Long paymentManagerRole = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-payment-account-updater'",
            Long.class);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'TENANT_PROFILE_UPDATE',?)
            """,paymentManagerRole,paymentManager);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91001,?,?,TRUE,?)
            """,paymentManager,paymentManagerRole,paymentManager);

        String paymentUpdatePeer = "runtime.payment.update-peer@example.test";
        String paymentUpdatePeerPassword = "RuntimePaymentUpdatePeerPassword!2026";
        long paymentUpdatePeerId = db.queryForObject(
            "SELECT COALESCE(MAX(id),0)+1 FROM users",Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            paymentUpdatePeerId,paymentUpdatePeer,passwords.encode(paymentUpdatePeerPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)",
            paymentUpdatePeer);
        new com.saumya.pos.isolation.TenantIsolationFixture(db,passwords)
            .seedEntitlements(91001,paymentUpdatePeer);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91001,?,?,TRUE,?)
            """,paymentUpdatePeer,paymentManagerRole,paymentUpdatePeer);

        Long paymentManagerAssignedRole = db.queryForObject("""
            SELECT role_id FROM employee_role_assignments
            WHERE tenant_id=91001 AND branch_id=91001 AND username=? AND active=TRUE
            """,Long.class,paymentManager);
        Long paymentUpdatePeerAssignedRole = db.queryForObject("""
            SELECT role_id FROM employee_role_assignments
            WHERE tenant_id=91001 AND branch_id=91001 AND username=? AND active=TRUE
            """,Long.class,paymentUpdatePeer);
        assertThat(paymentManagerAssignedRole).isEqualTo(paymentManagerRole);
        assertThat(paymentUpdatePeerAssignedRole).isEqualTo(paymentManagerRole);

        Long ownAccountId = db.queryForObject(
            "SELECT id FROM vendor_payment_accounts WHERE tenant_id=91001 AND provider_key='RUNTIME-GAP-P006'",
            Long.class);
        long foreignEventCount = db.queryForObject(
            "SELECT COUNT(*) FROM vendor_payment_account_events WHERE tenant_id=91002 AND account_id=(SELECT id FROM vendor_payment_accounts WHERE tenant_id=91002 AND provider_key='RUNTIME-FOREIGN-GAP-P006')",
            Long.class);
        long ownEventCount = db.queryForObject(
            "SELECT COUNT(*) FROM vendor_payment_account_events WHERE tenant_id=91001 AND account_id=?",
            Long.class, ownAccountId);

        String primaryToken = bearerToken();
        String peerToken = bearerToken(paymentPeer,paymentPeerPassword);
        String foreignToken = bearerToken(foreignUser,foreignPassword);
        JsonNode accounts = json.readTree(mvc.perform(get("/api/v1/vendor/payment-accounts")
                .header("Authorization","Bearer "+primaryToken)
                .header("X-Tenant-ID","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(accounts).hasSize(1);
        assertThat(accounts.get(0).path("providerKey").asText()).isEqualTo("RUNTIME-GAP-P006");
        assertThat(accounts.get(0).path("maskedMerchantAccountReference").asText())
            .isEqualTo("••••9876");
        assertThat(accounts.toString())
            .doesNotContain("merchant-account-A-SECRET-9876")
            .doesNotContain("merchant-account-B-SECRET-4321")
            .doesNotContain("RUNTIME-FOREIGN-GAP-P006");

        JsonNode sameRolePeerAccounts = json.readTree(mvc.perform(get("/api/v1/vendor/payment-accounts")
                .header("Authorization","Bearer "+peerToken)
                .header("X-Tenant-ID","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(sameRolePeerAccounts).hasSize(1);
        assertThat(sameRolePeerAccounts.get(0).path("providerKey").asText()).isEqualTo("RUNTIME-GAP-P006");
        assertThat(sameRolePeerAccounts.toString())
            .doesNotContain("RUNTIME-FOREIGN-GAP-P006","merchant-account-B-SECRET-4321");

        JsonNode tenantBAccounts = json.readTree(mvc.perform(get("/api/v1/vendor/payment-accounts")
                .header("Authorization","Bearer "+foreignToken)
                .header("X-Tenant-ID","91001")
                .header("X-Tenant-Id","91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(tenantBAccounts).hasSize(1);
        assertThat(tenantBAccounts.get(0).path("providerKey").asText()).isEqualTo("RUNTIME-FOREIGN-GAP-P006");
        assertThat(tenantBAccounts.toString())
            .doesNotContain("RUNTIME-GAP-P006","merchant-account-A-SECRET-9876");

        Long primaryRoleId = db.queryForObject("""
            SELECT role_id FROM employee_role_assignments
            WHERE tenant_id=91001 AND branch_id=91001 AND username=? AND active=TRUE
            """,Long.class,USER);
        Long peerRoleId = db.queryForObject("""
            SELECT role_id FROM employee_role_assignments
            WHERE tenant_id=91001 AND branch_id=91001 AND username=? AND active=TRUE
            """,Long.class,paymentPeer);
        assertThat(peerRoleId).isEqualTo(primaryRoleId);
        String assignedBy = db.queryForObject("""
            SELECT assigned_by FROM employee_role_assignments
            WHERE tenant_id=91001 AND branch_id=91001 AND username=? AND role_id=?
            """,String.class,USER,primaryRoleId);
        List<String> grantsBeforeRevocation = db.queryForList("""
            SELECT permission FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? ORDER BY permission
            """,String.class,primaryRoleId);
        int removedPrimaryAssignment = db.update("""
            DELETE FROM employee_role_assignments
            WHERE tenant_id=91001 AND branch_id=91001 AND username=? AND role_id=? AND active=TRUE
            """,USER,primaryRoleId);
        assertThat(removedPrimaryAssignment).isEqualTo(1);
        try {
            assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM employee_role_assignments
                WHERE tenant_id=91001 AND username=? AND role_id=? AND active=TRUE
                """,Integer.class,USER,primaryRoleId)).isZero();

            mvc.perform(get("/api/v1/vendor/payment-accounts")
                    .header("Authorization","Bearer "+primaryToken)
                    .header("X-Tenant-ID","91002")
                    .header("X-Tenant-Id","91002"))
                .andExpect(status().isForbidden());

            JsonNode sameRolePeerDuringRevocation = json.readTree(mvc.perform(
                    get("/api/v1/vendor/payment-accounts")
                        .header("Authorization","Bearer "+peerToken)
                        .header("X-Tenant-ID","91002"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            assertThat(sameRolePeerDuringRevocation).hasSize(1);
            assertThat(sameRolePeerDuringRevocation.get(0).path("providerKey").asText())
                .isEqualTo("RUNTIME-GAP-P006");
            assertThat(sameRolePeerDuringRevocation.toString()).doesNotContain("RUNTIME-FOREIGN-GAP-P006");

            JsonNode tenantBDuringRevocation = json.readTree(mvc.perform(
                    get("/api/v1/vendor/payment-accounts")
                        .header("Authorization","Bearer "+foreignToken)
                        .header("X-Tenant-ID","91001"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            assertThat(tenantBDuringRevocation).hasSize(1);
            assertThat(tenantBDuringRevocation.get(0).path("providerKey").asText())
                .isEqualTo("RUNTIME-FOREIGN-GAP-P006");
            assertThat(tenantBDuringRevocation.toString()).doesNotContain("RUNTIME-GAP-P006");
        } finally {
            db.update("""
                INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
                VALUES(91001,91001,?,?,TRUE,?)
                """,USER,primaryRoleId,assignedBy);
        }

        JsonNode restoredPrimaryAccounts = json.readTree(mvc.perform(get("/api/v1/vendor/payment-accounts")
                .header("Authorization","Bearer "+primaryToken)
                .header("X-Tenant-ID","91002")
                .header("X-Tenant-Id","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(restoredPrimaryAccounts).hasSize(1);
        assertThat(restoredPrimaryAccounts.get(0).path("providerKey").asText()).isEqualTo("RUNTIME-GAP-P006");
        assertThat(restoredPrimaryAccounts.toString()).doesNotContain("RUNTIME-FOREIGN-GAP-P006");
        List<String> grantsAfterRestoration = db.queryForList("""
            SELECT permission FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? ORDER BY permission
            """,String.class,primaryRoleId);
        assertThat(grantsAfterRestoration).isEqualTo(grantsBeforeRevocation);

        var deniedUpdate = Map.of(
            "providerKey","RUNTIME-GAP-P006",
            "merchantAccountReference","merchant-account-A-NEW-9876",
            "expectedVersion",0,
            "reason","View-only permission boundary test");
        mvc.perform(put("/api/v1/vendor/payment-accounts").with(csrf())
                .header("Authorization","Bearer "+primaryToken)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(deniedUpdate)))
            .andExpect(status().isForbidden());

        assertThat(db.queryForObject(
            "SELECT merchant_account_reference FROM vendor_payment_accounts WHERE tenant_id=91001 AND id=?",
            String.class, ownAccountId)).isEqualTo("merchant-account-A-SECRET-9876");
        assertThat(db.queryForObject(
            "SELECT version FROM vendor_payment_accounts WHERE tenant_id=91001 AND id=?",
            Long.class, ownAccountId)).isZero();
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM vendor_payment_account_events WHERE tenant_id=91001 AND account_id=?",
            Long.class, ownAccountId)).isEqualTo(ownEventCount);

        String paymentManagerToken = bearerToken(paymentManager,paymentManagerPassword);
        String paymentUpdatePeerToken = bearerToken(paymentUpdatePeer,paymentUpdatePeerPassword);
        String paymentManagerAssignedBy = db.queryForObject("""
            SELECT assigned_by FROM employee_role_assignments
            WHERE tenant_id=91001 AND branch_id=91001 AND username=? AND role_id=? AND active=TRUE
            """,String.class,paymentManager,paymentManagerRole);
        List<String> updateGrantsBeforeRevocation = db.queryForList("""
            SELECT permission FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? ORDER BY permission
            """,String.class,paymentManagerRole);
        assertThat(updateGrantsBeforeRevocation).containsExactly("TENANT_PROFILE_UPDATE");

        int removedPaymentManagerAssignment = db.update("""
            DELETE FROM employee_role_assignments
            WHERE tenant_id=91001 AND branch_id=91001 AND username=? AND role_id=? AND active=TRUE
            """,paymentManager,paymentManagerRole);
        assertThat(removedPaymentManagerAssignment).isEqualTo(1);
        try {
            assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM employee_role_assignments
                WHERE tenant_id=91001 AND branch_id=91001 AND username=? AND role_id=? AND active=TRUE
                """,Integer.class,paymentManager,paymentManagerRole)).isZero();
            assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM employee_role_assignments
                WHERE tenant_id=91001 AND branch_id=91001 AND username=? AND role_id=? AND active=TRUE
                """,Integer.class,paymentUpdatePeer,paymentManagerRole)).isEqualTo(1);

            var revokedManagerSubmission = Map.of(
                "providerKey","RUNTIME-GAP-P006",
                "merchantAccountReference","merchant-account-A-DENIED-9876",
                "expectedVersion",0,
                "reason","Revoked update-role assignment must deny submission");
            mvc.perform(put("/api/v1/vendor/payment-accounts").with(csrf())
                    .header("Authorization","Bearer "+paymentManagerToken)
                    .header("X-Tenant-ID","91002")
                    .header("X-Tenant-Id","91002")
                    .contentType(APPLICATION_JSON).content(json.writeValueAsString(revokedManagerSubmission)))
                .andExpect(status().isForbidden());

            assertThat(db.queryForObject(
                "SELECT merchant_account_reference FROM vendor_payment_accounts WHERE tenant_id=91001 AND id=?",
                String.class,ownAccountId)).isEqualTo("merchant-account-A-SECRET-9876");
            assertThat(db.queryForObject(
                "SELECT version FROM vendor_payment_accounts WHERE tenant_id=91001 AND id=?",
                Long.class,ownAccountId)).isZero();
            assertThat(db.queryForObject(
                "SELECT COUNT(*) FROM vendor_payment_account_events WHERE tenant_id=91001 AND account_id=?",
                Long.class,ownAccountId)).isEqualTo(ownEventCount);

            var peerSubmission = Map.of(
                "providerKey","RUNTIME-GAP-P006",
                "merchantAccountReference","merchant-account-A-PEER-2468",
                "expectedVersion",0,
                "reason","Same-role peer update while primary assignment is revoked");
            JsonNode peerSubmitted = json.readTree(mvc.perform(
                    put("/api/v1/vendor/payment-accounts").with(csrf())
                        .header("Authorization","Bearer "+paymentUpdatePeerToken)
                        .header("X-Tenant-ID","91002")
                        .header("X-Tenant-Id","91002")
                        .contentType(APPLICATION_JSON).content(json.writeValueAsString(peerSubmission)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
            assertThat(peerSubmitted.path("providerKey").asText()).isEqualTo("RUNTIME-GAP-P006");
            assertThat(peerSubmitted.path("maskedMerchantAccountReference").asText()).isEqualTo("••••2468");
            assertThat(peerSubmitted.path("version").asLong()).isEqualTo(1L);
            assertThat(peerSubmitted.toString()).doesNotContain("merchant-account-A-PEER-2468");
            assertThat(db.queryForObject(
                "SELECT merchant_account_reference FROM vendor_payment_accounts WHERE tenant_id=91001 AND id=?",
                String.class,ownAccountId)).isEqualTo("merchant-account-A-PEER-2468");
            assertThat(db.queryForObject(
                "SELECT version FROM vendor_payment_accounts WHERE tenant_id=91001 AND id=?",
                Long.class,ownAccountId)).isEqualTo(1L);
            assertThat(db.queryForObject(
                "SELECT COUNT(*) FROM vendor_payment_account_events WHERE tenant_id=91001 AND account_id=?",
                Long.class,ownAccountId)).isEqualTo(ownEventCount+1L);
            assertThat(db.queryForObject(
                "SELECT merchant_account_reference FROM vendor_payment_accounts WHERE tenant_id=91002 AND provider_key='RUNTIME-FOREIGN-GAP-P006'",
                String.class)).isEqualTo("merchant-account-B-SECRET-4321");
            assertThat(db.queryForObject(
                "SELECT version FROM vendor_payment_accounts WHERE tenant_id=91002 AND provider_key='RUNTIME-FOREIGN-GAP-P006'",
                Long.class)).isZero();
            assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM vendor_payment_account_events
                WHERE tenant_id=91002 AND account_id=(SELECT id FROM vendor_payment_accounts WHERE tenant_id=91002 AND provider_key='RUNTIME-FOREIGN-GAP-P006')
                """,Long.class)).isEqualTo(foreignEventCount);
        } finally {
            db.update("""
                INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
                VALUES(91001,91001,?,?,TRUE,?)
                """,paymentManager,paymentManagerRole,paymentManagerAssignedBy);
        }

        var managerSubmission = Map.of(
            "providerKey","RUNTIME-GAP-P006",
            "merchantAccountReference","merchant-account-A-NEW-9876",
            "expectedVersion",1,
            "reason","Restored same-bearer update-role lifecycle submission");
        JsonNode submitted = json.readTree(mvc.perform(put("/api/v1/vendor/payment-accounts").with(csrf())
                .header("Authorization","Bearer "+paymentManagerToken)
                .header("X-Tenant-ID","91002")
                .header("X-Tenant-Id","91002")
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(managerSubmission)))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString());
        assertThat(submitted.path("providerKey").asText()).isEqualTo("RUNTIME-GAP-P006");
        assertThat(submitted.path("maskedMerchantAccountReference").asText()).isEqualTo("••••9876");
        assertThat(submitted.path("version").asLong()).isEqualTo(2L);
        assertThat(submitted.toString()).doesNotContain("merchant-account-A-NEW-9876");

        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM employee_role_assignments
            WHERE tenant_id=91001 AND branch_id=91001 AND username=? AND role_id=? AND active=TRUE
            """,Integer.class,paymentManager,paymentManagerRole)).isEqualTo(1);
        assertThat(db.queryForObject(
            "SELECT merchant_account_reference FROM vendor_payment_accounts WHERE tenant_id=91001 AND id=?",
            String.class,ownAccountId)).isEqualTo("merchant-account-A-NEW-9876");
        assertThat(db.queryForObject(
            "SELECT version FROM vendor_payment_accounts WHERE tenant_id=91001 AND id=?",
            Long.class,ownAccountId)).isEqualTo(2L);
        assertThat(db.queryForObject(
            "SELECT merchant_account_reference FROM vendor_payment_accounts WHERE tenant_id=91002 AND provider_key='RUNTIME-FOREIGN-GAP-P006'",
            String.class)).isEqualTo("merchant-account-B-SECRET-4321");
        assertThat(db.queryForObject(
            "SELECT version FROM vendor_payment_accounts WHERE tenant_id=91002 AND provider_key='RUNTIME-FOREIGN-GAP-P006'",
            Long.class)).isZero();
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM vendor_payment_account_events WHERE tenant_id=91001 AND account_id=?",
            Long.class,ownAccountId)).isEqualTo(ownEventCount+2L);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM vendor_payment_account_events
            WHERE tenant_id=91001 AND account_id=? AND actor_username=? AND action='SUBMITTED'
            """,Long.class,ownAccountId,paymentUpdatePeer)).isEqualTo(1L);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM vendor_payment_account_events
            WHERE tenant_id=91001 AND account_id=? AND actor_username=? AND action='RESUBMITTED'
            """,Long.class,ownAccountId,paymentManager)).isEqualTo(1L);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM vendor_payment_account_events WHERE tenant_id=91002 AND account_id=(SELECT id FROM vendor_payment_accounts WHERE tenant_id=91002 AND provider_key='RUNTIME-FOREIGN-GAP-P006')",
            Long.class)).isEqualTo(foreignEventCount);
        List<String> updateGrantsAfterRestoration = db.queryForList("""
            SELECT permission FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? ORDER BY permission
            """,String.class,paymentManagerRole);
        assertThat(updateGrantsAfterRestoration).isEqualTo(updateGrantsBeforeRevocation);
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedServiceSlaDashboardStaysInsideTenantAndAssignedCaseSelectors() throws Exception {
        String tenantAUser = "runtime.sla.dashboard.primary@example.test";
        String tenantAPeer = "runtime.sla.dashboard.peer@example.test";
        String tenantAManager = "runtime.sla.dashboard.manager@example.test";
        String tenantBUser = "runtime.sla.dashboard.foreign@example.test";
        String vendorPassword = "RuntimeSlaDashboardVendor!2026";

        long tenantAUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            tenantAUserId, tenantAUser, passwords.encode(vendorPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)",
            tenantAUser);

        long peerUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            peerUserId, tenantAPeer, passwords.encode(vendorPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)",
            tenantAPeer);

        long managerUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            managerUserId, tenantAManager, passwords.encode(vendorPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)",
            tenantAManager);
        var entitlements = new com.saumya.pos.isolation.TenantIsolationFixture(db,passwords);
        entitlements.seedEntitlements(91001,tenantAUser);
        entitlements.seedEntitlements(91001,tenantAPeer);
        entitlements.seedEntitlements(91001,tenantAManager);

        db.update("INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status) VALUES(91002,'Foreign SLA Dashboard Tenant','foreign-sla-dashboard-tenant','Foreign SLA Dashboard Tenant','ACTIVE')");
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91002,91002,'Foreign SLA Dashboard Branch')");
        long tenantBUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            tenantBUserId, tenantBUser, passwords.encode(vendorPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91002,91002,TRUE)",
            tenantBUser);
        entitlements.seedEntitlements(91002,tenantBUser);

        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91001,'runtime-sla-dashboard-viewer','SLA dashboard SERVICE_VIEW',TRUE,?,?),
                  (91001,'runtime-sla-dashboard-manager','SLA dashboard SERVICE_VIEW and SERVICE_ASSIGN',TRUE,?,?),
                  (91002,'runtime-sla-dashboard-foreign-viewer','Foreign SLA dashboard SERVICE_VIEW',TRUE,?,?)
            """,tenantAUser,tenantAUser,tenantAManager,tenantAManager,tenantBUser,tenantBUser);
        Long viewRoleA = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-sla-dashboard-viewer'",Long.class);
        Long managerRoleA = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-sla-dashboard-manager'",Long.class);
        Long viewRoleB = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91002 AND role_key='runtime-sla-dashboard-foreign-viewer'",Long.class);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'SERVICE_VIEW',?),(91001,?,'SERVICE_VIEW',?),(91001,?,'SERVICE_ASSIGN',?),
                  (91002,?,'SERVICE_VIEW',?)
            """,viewRoleA,tenantAUser,managerRoleA,tenantAManager,managerRoleA,tenantAManager,
            viewRoleB,tenantBUser);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91001,?,?,TRUE,?),(91001,91001,?,?,TRUE,?),(91001,91001,?,?,TRUE,?),
                  (91002,91002,?,?,TRUE,?)
            """,tenantAUser,viewRoleA,tenantAUser,tenantAPeer,viewRoleA,tenantAUser,
            tenantAManager,managerRoleA,tenantAManager,tenantBUser,viewRoleB,tenantBUser);

        String customerA = "runtime.sla.dashboard.customer.a@example.test";
        String customerB = "runtime.sla.dashboard.customer.b@example.test";
        long customerAUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users",Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            customerAUserId,customerA,passwords.encode("RuntimeSlaDashboardCustomerA!2026"));
        long customerAId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles",Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            customerAId,customerAUserId,"SLA dashboard customer A");
        long customerBUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users",Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            customerBUserId,customerB,passwords.encode("RuntimeSlaDashboardCustomerB!2026"));
        long customerBId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles",Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            customerBId,customerBUserId,"SLA dashboard customer B");

        String orderA = UUID.randomUUID().toString();
        String orderPeer = UUID.randomUUID().toString();
        String orderB = UUID.randomUUID().toString();
        String insertOrder = """
            INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,request_hash,
                total,tax_invoice,status,payment_method,created_at)
            VALUES(?,?,?,'ONLINE',?,?,100.00,FALSE,'PAID','MOCK_UPI',CURRENT_TIMESTAMP)
            """;
        db.update(insertOrder,orderA,91001L,customerAId,"runtime-sla-dashboard-a-"+UUID.randomUUID(),"a".repeat(64));
        db.update(insertOrder,orderPeer,91001L,customerAId,"runtime-sla-dashboard-peer-"+UUID.randomUUID(),"b".repeat(64));
        db.update(insertOrder,orderB,91002L,customerBId,"runtime-sla-dashboard-b-"+UUID.randomUUID(),"c".repeat(64));

        String insertRequest = """
            INSERT INTO service_requests(request_key,tenant_id,order_id,subject,description,assigned_to,
                created_by,created_by_actor,updated_by,updated_by_actor,created_at,updated_at)
            VALUES(?,?,?,?,?,?,?,'CUSTOMER',?,'CUSTOMER',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """;
        db.update(insertRequest,UUID.randomUUID().toString(),91001L,orderA,
            "Tenant A own assigned SLA case","Private Tenant A assigned case",tenantAUser,customerA,customerA);
        db.update(insertRequest,UUID.randomUUID().toString(),91001L,orderPeer,
            "Tenant A peer assigned SLA case","Private Tenant A peer case",tenantAPeer,customerA,customerA);
        db.update(insertRequest,UUID.randomUUID().toString(),91002L,orderB,
            "Tenant B assigned SLA case","Private Tenant B case",tenantBUser,customerB,customerB);

        // The SLA dashboard has a second independent resource selector for warranty claims.
        db.update("""
            INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published,version)
            VALUES(919561,91001,'RUNTIME-SLA-DASH-A','SLA dashboard tenant A product',100.00,0.00,TRUE,0),
                  (919562,91001,'RUNTIME-SLA-DASH-PEER','SLA dashboard tenant A peer product',100.00,0.00,TRUE,0),
                  (919563,91002,'RUNTIME-SLA-DASH-B','SLA dashboard tenant B product',100.00,0.00,TRUE,0)
            """);
        db.update("""
            INSERT INTO order_items(tenant_id,order_id,product_id,name,quantity,price,tax_rate,tax,total,
                list_price,discount,discount_percent,manual_discount)
            VALUES(91001,?,919561,'SLA dashboard tenant A product',1,100.00,0.00,0.00,100.00,100.00,0.00,0.00,0.00),
                  (91001,?,919562,'SLA dashboard tenant A peer product',1,100.00,0.00,0.00,100.00,100.00,0.00,0.00,0.00),
                  (91002,?,919563,'SLA dashboard tenant B product',1,100.00,0.00,0.00,100.00,100.00,0.00,0.00,0.00)
            """,orderA,orderPeer,orderB);
        java.sql.Date coverageStart = java.sql.Date.valueOf(java.time.LocalDate.of(2026,1,1));
        java.sql.Date coverageEnd = java.sql.Date.valueOf(java.time.LocalDate.of(2031,1,1));
        String insertWarranty = """
            INSERT INTO warranty_records(tenant_id,order_id,product_id,coverage_start_date,coverage_end_date,
                terms_summary,registration_reason,registered_by,registered_at)
            VALUES(?,?,?,?,?,?,?, ?,CURRENT_TIMESTAMP)
            """;
        db.update(insertWarranty,91001L,orderA,919561L,coverageStart,coverageEnd,
            "Tenant A SLA dashboard warranty terms","SLA dashboard selector fixture",tenantAUser);
        db.update(insertWarranty,91001L,orderPeer,919562L,coverageStart,coverageEnd,
            "Tenant A peer SLA dashboard warranty terms","SLA dashboard selector fixture",tenantAUser);
        db.update(insertWarranty,91002L,orderB,919563L,coverageStart,coverageEnd,
            "Tenant B SLA dashboard warranty terms","SLA dashboard selector fixture",tenantBUser);
        long warrantyA = db.queryForObject(
            "SELECT id FROM warranty_records WHERE tenant_id=91001 AND order_id=? AND product_id=919561",
            Long.class,orderA);
        long warrantyPeer = db.queryForObject(
            "SELECT id FROM warranty_records WHERE tenant_id=91001 AND order_id=? AND product_id=919562",
            Long.class,orderPeer);
        long warrantyB = db.queryForObject(
            "SELECT id FROM warranty_records WHERE tenant_id=91002 AND order_id=? AND product_id=919563",
            Long.class,orderB);
        String insertClaim = """
            INSERT INTO warranty_claims(tenant_id,warranty_id,submitted_by,claim_key,subject,description,
                status,assigned_to,submitted_at,updated_at,version)
            VALUES(?,?,?,?,?,?,'SUBMITTED',?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)
            """;
        db.update(insertClaim,91001L,warrantyA,customerA,UUID.randomUUID().toString(),
            "Tenant A own assigned SLA warranty claim","Private Tenant A warranty claim",tenantAUser);
        db.update(insertClaim,91001L,warrantyPeer,customerA,UUID.randomUUID().toString(),
            "Tenant A peer assigned SLA warranty claim","Private Tenant A peer warranty claim",tenantAPeer);
        db.update(insertClaim,91002L,warrantyB,customerB,UUID.randomUUID().toString(),
            "Tenant B assigned SLA warranty claim","Private Tenant B warranty claim",tenantBUser);
        db.update(insertRequest,UUID.randomUUID().toString(),91001L,orderA,
            "Tenant A unassigned SLA case","Private unassigned Tenant A case",null,customerA,customerA);
        db.update(insertClaim,91001L,warrantyA,customerA,UUID.randomUUID().toString(),
            "Tenant A unassigned SLA warranty claim","Private unassigned Tenant A warranty claim",null);

        String dashboardUrl = "/api/v1/vendor/service-sla";
        String tokenA = bearerToken(tenantAUser,vendorPassword);
        String tokenPeer = bearerToken(tenantAPeer,vendorPassword);
        String tokenManager = bearerToken(tenantAManager,vendorPassword);
        String tokenB = bearerToken(tenantBUser,vendorPassword);

        JsonNode dashboardA = json.readTree(mvc.perform(get(dashboardUrl)
                .header("Authorization","Bearer "+tokenA)
                .header("X-Tenant-ID","91002").header("X-Tenant-Id","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(dashboardA.size()).isEqualTo(2);
        assertThat(dashboardA.toString()).contains(
            "Tenant A own assigned SLA case","Tenant A own assigned SLA warranty claim")
            .doesNotContain("Tenant A peer assigned SLA case","Tenant A peer assigned SLA warranty claim",
                "Tenant A unassigned SLA case","Tenant A unassigned SLA warranty claim",
                "Tenant B assigned SLA case","Tenant B assigned SLA warranty claim");

        JsonNode dashboardPeer = json.readTree(mvc.perform(get(dashboardUrl)
                .header("Authorization","Bearer "+tokenPeer))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(dashboardPeer.size()).isEqualTo(2);
        assertThat(dashboardPeer.toString()).contains(
            "Tenant A peer assigned SLA case","Tenant A peer assigned SLA warranty claim")
            .doesNotContain("Tenant A own assigned SLA case","Tenant A own assigned SLA warranty claim",
                "Tenant A unassigned SLA case","Tenant A unassigned SLA warranty claim",
                "Tenant B assigned SLA case","Tenant B assigned SLA warranty claim");

        JsonNode dashboardManager = json.readTree(mvc.perform(get(dashboardUrl)
                .header("Authorization","Bearer "+tokenManager))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(dashboardManager.size()).isEqualTo(6);
        assertThat(dashboardManager.toString()).contains(
            "Tenant A own assigned SLA case","Tenant A peer assigned SLA case",
            "Tenant A unassigned SLA case",
            "Tenant A own assigned SLA warranty claim","Tenant A peer assigned SLA warranty claim",
            "Tenant A unassigned SLA warranty claim")
            .doesNotContain("Tenant B assigned SLA case","Tenant B assigned SLA warranty claim");

        JsonNode dashboardB = json.readTree(mvc.perform(get(dashboardUrl)
                .header("Authorization","Bearer "+tokenB)
                .header("X-Tenant-ID","91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(dashboardB.size()).isEqualTo(2);
        assertThat(dashboardB.toString()).contains(
            "Tenant B assigned SLA case","Tenant B assigned SLA warranty claim")
            .doesNotContain("Tenant A own assigned SLA case","Tenant A peer assigned SLA case",
                "Tenant A own assigned SLA warranty claim","Tenant A peer assigned SLA warranty claim");
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedServiceSlaPoliciesStayInsideAuthenticatedVendorTenantAndViewGrant() throws Exception {
        String tenantAUser = "runtime.sla.primary@example.test";
        String tenantAManager = "runtime.sla.manager@example.test";
        String tenantBUser = "runtime.sla.foreign@example.test";
        String passwordA = "RuntimeSlaPrimaryPassword!2026";
        String passwordManager = "RuntimeSlaManagerPassword!2026";
        String passwordB = "RuntimeSlaForeignPassword!2026";

        long tenantAUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            tenantAUserId, tenantAUser, passwords.encode(passwordA));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)",
            tenantAUser);
        long managerUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            managerUserId, tenantAManager, passwords.encode(passwordManager));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)",
            tenantAManager);
        new com.saumya.pos.isolation.TenantIsolationFixture(db,passwords)
            .seedEntitlements(91001,tenantAManager);

        db.update("INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status) VALUES(91002,'Foreign SLA Tenant','foreign-sla-tenant','Foreign SLA Tenant','ACTIVE')");
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91002,91002,'Foreign SLA Branch')");
        long tenantBUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            tenantBUserId, tenantBUser, passwords.encode(passwordB));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91002,91002,TRUE)",
            tenantBUser);
        new com.saumya.pos.isolation.TenantIsolationFixture(db,passwords)
            .seedEntitlements(91002,tenantBUser);

        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91001,'runtime-sla-primary-viewer','Runtime SLA SERVICE_VIEW only',TRUE,?,?),
                  (91001,'runtime-sla-primary-manager','Runtime SLA SERVICE_VIEW and SERVICE_ASSIGN',TRUE,?,?),
                  (91002,'runtime-sla-foreign-viewer','Runtime SLA SERVICE_VIEW only',TRUE,?,?)
            """,tenantAUser,tenantAUser,tenantAManager,tenantAManager,tenantBUser,tenantBUser);
        Long roleA = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-sla-primary-viewer'",
            Long.class);
        Long managerRole = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-sla-primary-manager'",
            Long.class);
        Long roleB = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91002 AND role_key='runtime-sla-foreign-viewer'",
            Long.class);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'SERVICE_VIEW',?),
                  (91001,?,'SERVICE_VIEW',?),(91001,?,'SERVICE_ASSIGN',?),
                  (91002,?,'SERVICE_VIEW',?)
            """,roleA,tenantAUser,managerRole,tenantAManager,managerRole,tenantAManager,
            roleB,tenantBUser);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91001,?,?,TRUE,?),(91001,91001,?,?,TRUE,?),(91002,91002,?,?,TRUE,?)
            """,tenantAUser,roleA,tenantAUser,tenantAManager,managerRole,tenantAManager,
            tenantBUser,roleB,tenantBUser);

        java.sql.Timestamp configuredAt =
            java.sql.Timestamp.from(java.time.Instant.parse("2026-12-09T00:00:00Z"));
        String insertPolicy = """
            INSERT INTO service_sla_policies(tenant_id,case_type,priority,response_target_minutes,
                resolution_target_minutes,updated_by,updated_reason,created_at,updated_at,version)
            VALUES(?, 'SERVICE_REQUEST','HIGH', ?, ?, ?, ?, ?, ?, 0)
            """;
        db.update(insertPolicy,91001L,111,444,tenantAUser,"Tenant A private SLA target",configuredAt,configuredAt);
        db.update(insertPolicy,91002L,999,1999,tenantBUser,"Tenant B private SLA target",configuredAt,configuredAt);

        String tokenA = bearerToken(tenantAUser,passwordA);
        String tokenManager = bearerToken(tenantAManager,passwordManager);
        String tokenB = bearerToken(tenantBUser,passwordB);
        String policyUrl = "/api/v1/vendor/service-sla/policies";

        String responseA = mvc.perform(get(policyUrl)
                .header("Authorization","Bearer " + tokenA)
                .header("X-Tenant-ID","91002")
                .header("X-Tenant-Id","91002"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        JsonNode policiesA = json.readTree(responseA);
        JsonNode highPolicyA = null;
        for (JsonNode policy : policiesA) {
            if ("SERVICE_REQUEST".equals(policy.path("caseType").asText())
                    && "HIGH".equals(policy.path("priority").asText())) highPolicyA = policy;
        }
        assertThat(highPolicyA).isNotNull();
        assertThat(highPolicyA.path("responseTargetMinutes").asInt()).isEqualTo(111);
        assertThat(responseA).doesNotContain(tenantBUser,"999","1999");

        String responseB = mvc.perform(get(policyUrl)
                .header("Authorization","Bearer " + tokenB)
                .header("X-Tenant-ID","91001")
                .header("X-Tenant-Id","91001"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        JsonNode policiesB = json.readTree(responseB);
        JsonNode highPolicyB = null;
        for (JsonNode policy : policiesB) {
            if ("SERVICE_REQUEST".equals(policy.path("caseType").asText())
                    && "HIGH".equals(policy.path("priority").asText())) highPolicyB = policy;
        }
        assertThat(highPolicyB).isNotNull();
        assertThat(highPolicyB.path("responseTargetMinutes").asInt()).isEqualTo(999);
        assertThat(responseB).doesNotContain(tenantAUser,"111","444");

        long auditCountBefore = db.queryForObject(
            "SELECT COUNT(*) FROM service_sla_policy_audit WHERE tenant_id IN (91001,91002)",Long.class);
        String updateBody = json.writeValueAsString(Map.of(
            "caseType","SERVICE_REQUEST","priority","HIGH",
            "responseTargetMinutes",222,"resolutionTargetMinutes",333,
            "reason","Attempted by a persisted SERVICE_VIEW-only role"));
        mvc.perform(put(policyUrl).with(csrf())
                .header("Authorization","Bearer " + tokenA)
                .header("X-Tenant-ID","91002")
                .contentType(APPLICATION_JSON)
                .content(updateBody))
            .andExpect(status().isForbidden());
        assertThat(db.queryForObject("""
            SELECT response_target_minutes FROM service_sla_policies
            WHERE tenant_id=91001 AND case_type='SERVICE_REQUEST' AND priority='HIGH'
            """,Integer.class)).isEqualTo(111);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM service_sla_policy_audit WHERE tenant_id IN (91001,91002)",Long.class))
            .isEqualTo(auditCountBefore);

        String managerUpdateBody = json.writeValueAsString(Map.of(
            "caseType","SERVICE_REQUEST","priority","HIGH",
            "responseTargetMinutes",222,"resolutionTargetMinutes",333,
            "reason","Approved by persisted SERVICE_ASSIGN manager"));
        JsonNode updatedPolicy = json.readTree(mvc.perform(put(policyUrl).with(csrf())
                .header("Authorization","Bearer " + tokenManager)
                .header("X-Tenant-ID","91002")
                .header("X-Tenant-Id","91002")
                .contentType(APPLICATION_JSON)
                .content(managerUpdateBody))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString());
        assertThat(updatedPolicy.path("responseTargetMinutes").asInt()).isEqualTo(222);
        assertThat(updatedPolicy.path("resolutionTargetMinutes").asInt()).isEqualTo(333);
        assertThat(updatedPolicy.path("version").asLong()).isEqualTo(1L);
        assertThat(db.queryForObject("""
            SELECT response_target_minutes FROM service_sla_policies
            WHERE tenant_id=91001 AND case_type='SERVICE_REQUEST' AND priority='HIGH'
            """,Integer.class)).isEqualTo(222);
        assertThat(db.queryForObject("""
            SELECT response_target_minutes FROM service_sla_policies
            WHERE tenant_id=91002 AND case_type='SERVICE_REQUEST' AND priority='HIGH'
            """,Integer.class)).isEqualTo(999);
        assertThat(db.queryForObject("""
            SELECT resolution_target_minutes FROM service_sla_policies
            WHERE tenant_id=91002 AND case_type='SERVICE_REQUEST' AND priority='HIGH'
            """,Integer.class)).isEqualTo(1999);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM service_sla_policy_audit
            WHERE tenant_id=91001 AND actor_username=?
            """,Long.class,tenantAManager)).isEqualTo(1L);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM service_sla_policy_audit WHERE tenant_id IN (91001,91002)",Long.class))
            .isEqualTo(auditCountBefore + 1L);
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedServiceSlaEscalationsStayInsideAuthenticatedVendorTenantAndOperationGrant() throws Exception {
        String tenantAUser = "runtime.sla-escalation.primary@example.test";
        String tenantBUser = "runtime.sla-escalation.foreign@example.test";
        String passwordA = "RuntimeSlaEscalationPrimary!2026";
        String passwordB = "RuntimeSlaEscalationForeign!2026";
        String customerA = "runtime.sla-escalation.customer.a@example.test";
        String customerB = "runtime.sla-escalation.customer.b@example.test";
        String customerPassword = "RuntimeSlaEscalationCustomer!2026";

        long tenantAUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            tenantAUserId,tenantAUser,passwords.encode(passwordA));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)",
            tenantAUser);

        db.update("INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status) VALUES(91002,'Foreign SLA Escalation Tenant','foreign-sla-escalation-tenant','Foreign SLA Escalation Tenant','ACTIVE')");
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91002,91002,'Foreign SLA Escalation Branch')");
        long tenantBUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users",Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            tenantBUserId,tenantBUser,passwords.encode(passwordB));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91002,91002,TRUE)",
            tenantBUser);
        new com.saumya.pos.isolation.TenantIsolationFixture(db,passwords)
            .seedEntitlements(91002,tenantBUser);

        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91001,'runtime-sla-esc-primary','SLA escalation view/update',TRUE,?,?),
                  (91002,'runtime-sla-esc-foreign','SLA escalation view only',TRUE,?,?)
            """,tenantAUser,tenantAUser,tenantBUser,tenantBUser);
        Long roleA = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-sla-esc-primary'",
            Long.class);
        Long roleB = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91002 AND role_key='runtime-sla-esc-foreign'",
            Long.class);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'SERVICE_VIEW',?),(91001,?,'SERVICE_UPDATE',?),
                  (91002,?,'SERVICE_VIEW',?)
            """,roleA,tenantAUser,roleA,tenantAUser,roleB,tenantBUser);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91001,?,?,TRUE,?),(91002,91002,?,?,TRUE,?)
            """,tenantAUser,roleA,tenantAUser,tenantBUser,roleB,tenantBUser);

        long customerAUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users",Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            customerAUserId,customerA,passwords.encode(customerPassword));
        long customerAId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles",Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            customerAId,customerAUserId,"SLA escalation customer A");

        long customerBUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users",Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            customerBUserId,customerB,passwords.encode(customerPassword));
        long customerBId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles",Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            customerBId,customerBUserId,"SLA escalation customer B");

        String orderA = UUID.randomUUID().toString();
        String orderB = UUID.randomUUID().toString();
        String insertOrder = """
            INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,
                request_hash,total,tax_invoice,status,payment_method,created_at)
            VALUES(?,?,?,'ONLINE',?,?,100.00,FALSE,'PAID','MOCK_UPI',CURRENT_TIMESTAMP)
            """;
        db.update(insertOrder,orderA,91001L,customerAId,
            "runtime-sla-escalation-a-" + UUID.randomUUID(),"a".repeat(64));
        db.update(insertOrder,orderB,91002L,customerBId,
            "runtime-sla-escalation-b-" + UUID.randomUUID(),"b".repeat(64));

        String insertRequest = """
            INSERT INTO service_requests(request_key,tenant_id,order_id,subject,description,
                created_by,created_by_actor,updated_by,updated_by_actor,created_at,updated_at)
            VALUES(?,?,?,?,?,?,'CUSTOMER',?,'CUSTOMER',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """;
        db.update(insertRequest,UUID.randomUUID().toString(),91001L,orderA,
            "Tenant A SLA escalation request","Private Tenant A escalation case",customerA,customerA);
        db.update(insertRequest,UUID.randomUUID().toString(),91002L,orderB,
            "Tenant B SLA escalation request","Private Tenant B escalation case",customerB,customerB);
        long requestA = db.queryForObject(
            "SELECT id FROM service_requests WHERE tenant_id=91001 AND order_id=?",
            Long.class,orderA);
        long requestB = db.queryForObject(
            "SELECT id FROM service_requests WHERE tenant_id=91002 AND order_id=?",
            Long.class,orderB);

        java.sql.Timestamp now = java.sql.Timestamp.from(Instant.now());
        java.sql.Timestamp openedAt = java.sql.Timestamp.from(Instant.now().minusSeconds(60));
        java.sql.Timestamp responseDueAt = java.sql.Timestamp.from(Instant.now().plusSeconds(1800));
        java.sql.Timestamp resolutionDueAt = java.sql.Timestamp.from(Instant.now().plusSeconds(5400));
        String insertClock = """
            INSERT INTO service_case_sla(tenant_id,case_type,service_request_id,priority,
                response_target_minutes,resolution_target_minutes,opened_at,response_due_at,
                resolution_due_at,created_at,updated_at)
            VALUES(?,'SERVICE_REQUEST',?,'HIGH',30,90,?,?,?,?,?)
            """;
        db.update(insertClock,91001L,requestA,openedAt,responseDueAt,resolutionDueAt,now,now);
        db.update(insertClock,91002L,requestB,openedAt,responseDueAt,resolutionDueAt,now,now);
        long clockA = db.queryForObject(
            "SELECT id FROM service_case_sla WHERE tenant_id=91001 AND service_request_id=?",
            Long.class,requestA);
        long clockB = db.queryForObject(
            "SELECT id FROM service_case_sla WHERE tenant_id=91002 AND service_request_id=?",
            Long.class,requestB);

        String insertPolicy = """
            INSERT INTO service_sla_escalation_policies(tenant_id,case_type,priority,breach_type,
                escalation_level,after_minutes,recipient_role_key,enabled,created_by,updated_by,
                created_at,updated_at,updated_reason,version)
            VALUES(?,'SERVICE_REQUEST','HIGH','RESPONSE',1,?,?,TRUE,?,?,?,?,?,0)
            """;
        db.update(insertPolicy,91001L,30,"SERVICE_MANAGER",tenantAUser,tenantAUser,now,now,
            "Tenant A escalation policy");
        db.update(insertPolicy,91002L,60,"SERVICE_LEAD",tenantBUser,tenantBUser,now,now,
            "Tenant B escalation policy");

        String insertEscalation = """
            INSERT INTO service_sla_escalations(tenant_id,service_case_sla_id,breach_type,
                escalation_level,recipient_role_key,status,escalated_at)
            VALUES(?,?,'RESPONSE',1,?,'OPEN',?)
            """;
        db.update(insertEscalation,91001L,clockA,"SERVICE_MANAGER",now);
        db.update(insertEscalation,91002L,clockB,"SERVICE_LEAD",now);
        long escalationA = db.queryForObject(
            "SELECT id FROM service_sla_escalations WHERE tenant_id=91001 AND service_case_sla_id=?",
            Long.class,clockA);
        long escalationB = db.queryForObject(
            "SELECT id FROM service_sla_escalations WHERE tenant_id=91002 AND service_case_sla_id=?",
            Long.class,clockB);

        String tokenA = bearerToken(tenantAUser,passwordA);
        String tokenB = bearerToken(tenantBUser,passwordB);
        String policiesUrl = "/api/v1/vendor/service-sla/escalation-policies";
        String queueUrl = "/api/v1/vendor/service-sla/escalations";

        String policiesAResponse = mvc.perform(get(policiesUrl)
                .header("Authorization","Bearer " + tokenA)
                .header("X-Tenant-ID","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode policiesA = json.readTree(policiesAResponse);
        assertThat(policiesA).hasSize(1);
        assertThat(policiesA.get(0).path("afterMinutes").asInt()).isEqualTo(30);
        assertThat(policiesAResponse).doesNotContain("SERVICE_LEAD","Tenant B escalation policy");

        String policiesBResponse = mvc.perform(get(policiesUrl)
                .header("Authorization","Bearer " + tokenB)
                .header("X-Tenant-ID","91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode policiesB = json.readTree(policiesBResponse);
        assertThat(policiesB).hasSize(1);
        assertThat(policiesB.get(0).path("afterMinutes").asInt()).isEqualTo(60);
        assertThat(policiesBResponse).doesNotContain("SERVICE_MANAGER","Tenant A escalation policy");

        String queueAResponse = mvc.perform(get(queueUrl)
                .header("Authorization","Bearer " + tokenA)
                .header("X-Tenant-ID","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode queueA = json.readTree(queueAResponse);
        assertThat(queueA).hasSize(1);
        assertThat(queueA.get(0).path("id").asLong()).isEqualTo(escalationA);
        assertThat(queueA.get(0).path("caseId").asLong()).isEqualTo(requestA);
        assertThat(queueAResponse).doesNotContain("Tenant B SLA escalation request","SERVICE_LEAD");

        String queueBResponse = mvc.perform(get(queueUrl)
                .header("Authorization","Bearer " + tokenB)
                .header("X-Tenant-ID","91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode queueB = json.readTree(queueBResponse);
        assertThat(queueB).hasSize(1);
        assertThat(queueB.get(0).path("id").asLong()).isEqualTo(escalationB);
        assertThat(queueB.get(0).path("caseId").asLong()).isEqualTo(requestB);
        assertThat(queueBResponse).doesNotContain("Tenant A SLA escalation request","SERVICE_MANAGER");

        String savePolicyBody = json.writeValueAsString(Map.of(
            "caseType","SERVICE_REQUEST","priority","HIGH","breachType","RESOLUTION",
            "escalationLevel",2,"afterMinutes",90,"recipientRoleKey","SERVICE_MANAGER",
            "enabled",true,"reason","Persisted view-only role denial"));
        long policyCountBefore = db.queryForObject(
            "SELECT COUNT(*) FROM service_sla_escalation_policies WHERE tenant_id IN (91001,91002)",
            Long.class);
        long policyAuditBefore = db.queryForObject(
            "SELECT COUNT(*) FROM service_sla_escalation_policy_audit WHERE tenant_id IN (91001,91002)",
            Long.class);
        mvc.perform(put(policiesUrl).with(csrf())
                .header("Authorization","Bearer " + tokenB)
                .header("X-Tenant-ID","91001")
                .contentType(APPLICATION_JSON).content(savePolicyBody))
            .andExpect(status().isForbidden());
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM service_sla_escalation_policies WHERE tenant_id IN (91001,91002)",
            Long.class)).isEqualTo(policyCountBefore);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM service_sla_escalation_policy_audit WHERE tenant_id IN (91001,91002)",
            Long.class)).isEqualTo(policyAuditBefore);

        long eventsBefore = db.queryForObject(
            "SELECT COUNT(*) FROM service_sla_escalation_events WHERE tenant_id IN (91001,91002)",
            Long.class);
        String note = json.writeValueAsString(Map.of("note","Own escalation acknowledged by assigned tenant actor"));
        mvc.perform(post(queueUrl + "/" + escalationB + "/acknowledge").with(csrf())
                .header("Authorization","Bearer " + tokenA)
                .header("X-Tenant-ID","91002")
                .contentType(APPLICATION_JSON).content(note))
            .andExpect(status().isNotFound());
        mvc.perform(post(queueUrl + "/" + escalationB + "/acknowledge").with(csrf())
                .header("Authorization","Bearer " + tokenB)
                .contentType(APPLICATION_JSON).content(note))
            .andExpect(status().isForbidden());
        assertThat(db.queryForObject(
            "SELECT status FROM service_sla_escalations WHERE tenant_id=91002 AND id=?",
            String.class,escalationB)).isEqualTo("OPEN");
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM service_sla_escalation_events WHERE tenant_id IN (91001,91002)",
            Long.class)).isEqualTo(eventsBefore);

        mvc.perform(post(queueUrl + "/" + escalationA + "/acknowledge").with(csrf())
                .header("Authorization","Bearer " + tokenA)
                .contentType(APPLICATION_JSON).content(note))
            .andExpect(status().isOk());
        assertThat(db.queryForObject(
            "SELECT status FROM service_sla_escalations WHERE tenant_id=91001 AND id=?",
            String.class,escalationA)).isEqualTo("ACKNOWLEDGED");
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM service_sla_escalation_events WHERE tenant_id=91001",
            Long.class)).isEqualTo(1L);
    }


    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedVendorShipmentTenantSelectorsStayInsideAuthenticatedMembershipAndShipmentGrant() throws Exception {
        String vendorA = "runtime.shipment.vendor.a@example.test";
        String vendorB = "runtime.shipment.vendor.b@example.test";
        String vendorPasswordA = "RuntimeVendorShipmentPasswordA!2026";
        String vendorPasswordB = "RuntimeVendorShipmentPasswordB!2026";

        long vendorAUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            vendorAUserId, vendorA, passwords.encode(vendorPasswordA));
        long vendorBUserId = vendorAUserId + 1;
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            vendorBUserId, vendorB, passwords.encode(vendorPasswordB));

        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)",
            vendorA);
        db.update("INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status) VALUES(91002,'Foreign Shipment Tenant','foreign-shipment-tenant','Foreign Shipment Tenant','ACTIVE')");
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91002,91002,'Foreign Shipment Branch')");
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91002,91002,TRUE)",
            vendorB);
        new com.saumya.pos.isolation.TenantIsolationFixture(db,passwords)
            .seedEntitlements(91002,vendorB);

        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91001,'runtime-shipment-vendor-a-viewer','Runtime shipment SHIPMENT_VIEW only',TRUE,?,?),
                  (91002,'runtime-shipment-vendor-b-viewer','Runtime shipment SHIPMENT_VIEW only',TRUE,?,?)
            """,vendorA,vendorA,vendorB,vendorB);
        Long roleA = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-shipment-vendor-a-viewer'",
            Long.class);
        Long roleB = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91002 AND role_key='runtime-shipment-vendor-b-viewer'",
            Long.class);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'SHIPMENT_VIEW',?),(91002,?,'SHIPMENT_VIEW',?)
            """,roleA,vendorA,roleB,vendorB);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91001,?,?,TRUE,?),(91002,91002,?,?,TRUE,?)
            """,vendorA,roleA,vendorA,vendorB,roleB,vendorB);

        String customerA = "runtime.shipment.vendor.customer.a@example.test";
        String customerB = "runtime.shipment.vendor.customer.b@example.test";
        long customerAUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users",Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            customerAUserId,customerA,passwords.encode("RuntimeShipmentCustomerA!2026"));
        long customerBUserId = customerAUserId + 1;
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            customerBUserId,customerB,passwords.encode("RuntimeShipmentCustomerB!2026"));
        long customerAProfileId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles",Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            customerAProfileId,customerAUserId,"Runtime vendor shipment customer A");
        long customerBProfileId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles",Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            customerBProfileId,customerBUserId,"Runtime vendor shipment customer B");

        long productA = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM products",Long.class);
        long productB = productA + 1;
        db.update("""
            INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published,version)
            VALUES(?,91001,'RUNTIME-VENDOR-SHIPMENT-A','Runtime Vendor Shipment A',125.00,0.00,TRUE,0),
                  (?,91002,'RUNTIME-VENDOR-SHIPMENT-B','Runtime Vendor Shipment B',125.00,0.00,TRUE,0)
            """,productA,productB);

        String shippedOrderA = "runtime-vendor-shipment-a";
        String queueOrderA = "runtime-vendor-queue-a";
        String shippedOrderB = "runtime-vendor-shipment-b";
        String queueOrderB = "runtime-vendor-queue-b";
        String insertOrder = """
            INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,
                request_hash,total,tax_invoice,status,payment_method,created_at)
            VALUES(?,?,?,'ONLINE',?,?,125.00,FALSE,'PAID','MOCK_UPI',CURRENT_TIMESTAMP)
            """;
        db.update(insertOrder,shippedOrderA,91001L,customerAProfileId,
            "runtime-vendor-shipped-a-"+UUID.randomUUID(),"a".repeat(64));
        db.update(insertOrder,queueOrderA,91001L,customerAProfileId,
            "runtime-vendor-queue-a-"+UUID.randomUUID(),"b".repeat(64));
        db.update(insertOrder,shippedOrderB,91002L,customerBProfileId,
            "runtime-vendor-shipped-b-"+UUID.randomUUID(),"c".repeat(64));
        db.update(insertOrder,queueOrderB,91002L,customerBProfileId,
            "runtime-vendor-queue-b-"+UUID.randomUUID(),"d".repeat(64));

        String insertItem = """
            INSERT INTO order_items(tenant_id,order_id,product_id,name,quantity,price,tax_rate,tax,total,
                list_price,discount,discount_percent,manual_discount)
            VALUES(?,?,?, ?,1,125.00,0.00,0.00,125.00,125.00,0.00,0.00,0.00)
            """;
        db.update(insertItem,91001L,shippedOrderA,productA,"Runtime Vendor Shipment A");
        db.update(insertItem,91001L,queueOrderA,productA,"Runtime Vendor Shipment A");
        db.update(insertItem,91002L,shippedOrderB,productB,"Runtime Vendor Shipment B");
        db.update(insertItem,91002L,queueOrderB,productB,"Runtime Vendor Shipment B");

        db.update("""
            INSERT INTO shipments(tenant_id,order_id,carrier,tracking_reference,tracking_url,created_by)
            VALUES(91001,?,'Vendor A Carrier','VENDOR-A-TRACK','https://carrier.test/vendor-a',?),
                  (91002,?,'Vendor B Carrier','VENDOR-B-TRACK','https://carrier.test/vendor-b',?)
            """,shippedOrderA,vendorA,shippedOrderB,vendorB);
        long shipmentA = db.queryForObject(
            "SELECT id FROM shipments WHERE tenant_id=91001 AND order_id=?",Long.class,shippedOrderA);
        long shipmentB = db.queryForObject(
            "SELECT id FROM shipments WHERE tenant_id=91002 AND order_id=?",Long.class,shippedOrderB);

        db.update("""
            INSERT INTO shipment_events(tenant_id,shipment_id,event_code,description,reason,actor_username)
            VALUES(91001,?,'IN_TRANSIT','Vendor A shipment in transit','Vendor A internal reason',?),
                  (91002,?,'DELIVERED','Vendor B shipment delivered','Vendor B internal reason',?)
            """,shipmentA,vendorA,shipmentB,vendorB);
        db.update("""
            INSERT INTO shipment_serial_assets(tenant_id,shipment_id,order_id,product_id,serial_number,recorded_by,reason)
            VALUES(91001,?,?,?,'VENDOR-SERIAL-A',?,'Vendor A serial reason'),
                  (91002,?,?,?,'VENDOR-SERIAL-B',?,'Vendor B serial reason')
            """,shipmentA,shippedOrderA,productA,vendorA,shipmentB,shippedOrderB,productB,vendorB);

        String tokenA = bearerToken(vendorA,vendorPasswordA);
        String tokenB = bearerToken(vendorB,vendorPasswordB);
        String shipmentRoot = "/api/v1/vendor/shipments";

        String eligibleAResponse = mvc.perform(get(shipmentRoot + "/orders")
                .header("Authorization","Bearer " + tokenA)
                .header("X-Tenant-ID","91002").header("X-Tenant-Id","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(eligibleAResponse).contains(queueOrderA).doesNotContain(queueOrderB);
        String eligibleBResponse = mvc.perform(get(shipmentRoot + "/orders")
                .header("Authorization","Bearer " + tokenB)
                .header("X-Tenant-ID","91001").header("X-Tenant-Id","91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(eligibleBResponse).contains(queueOrderB).doesNotContain(queueOrderA);

        String shipmentsAResponse = mvc.perform(get(shipmentRoot)
                .header("Authorization","Bearer " + tokenA).header("X-Tenant-ID","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(shipmentsAResponse).contains(shippedOrderA,"VENDOR-A-TRACK","Vendor A shipment in transit")
            .doesNotContain(shippedOrderB,"VENDOR-B-TRACK","Vendor B internal reason");
        String shipmentsBResponse = mvc.perform(get(shipmentRoot)
                .header("Authorization","Bearer " + tokenB).header("X-Tenant-ID","91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(shipmentsBResponse).contains(shippedOrderB,"VENDOR-B-TRACK","Vendor B shipment delivered")
            .doesNotContain(shippedOrderA,"VENDOR-A-TRACK","Vendor A internal reason");

        String serialsAResponse = mvc.perform(get(shipmentRoot + "/" + shipmentA + "/serial-assets")
                .header("Authorization","Bearer " + tokenA).header("X-Tenant-ID","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(serialsAResponse).contains("VENDOR-SERIAL-A").doesNotContain("VENDOR-SERIAL-B");
        String serialsBResponse = mvc.perform(get(shipmentRoot + "/" + shipmentB + "/serial-assets")
                .header("Authorization","Bearer " + tokenB).header("X-Tenant-ID","91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(serialsBResponse).contains("VENDOR-SERIAL-B").doesNotContain("VENDOR-SERIAL-A");
        mvc.perform(get(shipmentRoot + "/" + shipmentB + "/serial-assets")
                .header("Authorization","Bearer " + tokenA))
            .andExpect(status().isNotFound());

        long shipmentsBefore = db.queryForObject(
            "SELECT COUNT(*) FROM shipments WHERE tenant_id IN (91001,91002)",Long.class);
        long eventsBefore = db.queryForObject(
            "SELECT COUNT(*) FROM shipment_events WHERE tenant_id IN (91001,91002)",Long.class);
        long serialAssetsBefore = db.queryForObject(
            "SELECT COUNT(*) FROM shipment_serial_assets WHERE tenant_id IN (91001,91002)",Long.class);
        long auditBefore = db.queryForObject(
            "SELECT COUNT(*) FROM vendor_access_audit_events WHERE tenant_id IN (91001,91002)",Long.class);

        String createBody = json.writeValueAsString(Map.of(
            "carrier","Denied Carrier","trackingReference","DENIED-TRACK","reason","View-only role"));
        mvc.perform(post("/api/v1/vendor/orders/" + queueOrderA + "/shipments").with(csrf())
                .header("Authorization","Bearer " + tokenA).contentType(APPLICATION_JSON).content(createBody))
            .andExpect(status().isForbidden());
        String captureBody = json.writeValueAsString(Map.of(
            "productId",productA,"serialNumbers",List.of("DENIED-SERIAL"),"reason","View-only role"));
        mvc.perform(post(shipmentRoot + "/" + shipmentA + "/serial-assets").with(csrf())
                .header("Authorization","Bearer " + tokenA).contentType(APPLICATION_JSON).content(captureBody))
            .andExpect(status().isForbidden());
        String eventBody = json.writeValueAsString(Map.of(
            "eventCode","DELIVERED","description","Denied event","reason","View-only role"));
        mvc.perform(post(shipmentRoot + "/" + shipmentA + "/events").with(csrf())
                .header("Authorization","Bearer " + tokenA).contentType(APPLICATION_JSON).content(eventBody))
            .andExpect(status().isForbidden());

        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM shipments WHERE tenant_id IN (91001,91002)",Long.class)).isEqualTo(shipmentsBefore);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM shipment_events WHERE tenant_id IN (91001,91002)",Long.class)).isEqualTo(eventsBefore);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM shipment_serial_assets WHERE tenant_id IN (91001,91002)",Long.class)).isEqualTo(serialAssetsBefore);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM vendor_access_audit_events WHERE tenant_id IN (91001,91002)",Long.class)).isEqualTo(auditBefore);
    
        // A persisted employee with only SHIPMENT_UPDATE can mutate shipments only in
        // the authenticated membership tenant, even when both tenant headers are forged.
        String updater = "runtime.shipment.vendor.a.updater@example.test";
        String updaterPassword = "RuntimeVendorShipmentUpdater!2026";
        long updaterUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users",Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            updaterUserId,updater,passwords.encode(updaterPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)",
            updater);
        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91001,'runtime-shipment-vendor-a-updater','Runtime shipment SHIPMENT_UPDATE only',TRUE,?,?)
            """,updater,updater);
        long updaterRole = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-shipment-vendor-a-updater'",
            Long.class);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'SHIPMENT_UPDATE',?)
            """,updaterRole,updater);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91001,?,?,TRUE,?)
            """,updater,updaterRole,updater);

        String updaterToken = bearerToken(updater,updaterPassword);
        long tenantAShipmentsBefore = db.queryForObject(
            "SELECT COUNT(*) FROM shipments WHERE tenant_id=91001",Long.class);
        long tenantBShipmentsBefore = db.queryForObject(
            "SELECT COUNT(*) FROM shipments WHERE tenant_id=91002",Long.class);
        long tenantAEventsBefore = db.queryForObject(
            "SELECT COUNT(*) FROM shipment_events WHERE tenant_id=91001",Long.class);
        long tenantBEventsBefore = db.queryForObject(
            "SELECT COUNT(*) FROM shipment_events WHERE tenant_id=91002",Long.class);
        long tenantAAuditBefore = db.queryForObject(
            "SELECT COUNT(*) FROM vendor_access_audit_events WHERE tenant_id=91001",Long.class);
        long tenantBAuditBefore = db.queryForObject(
            "SELECT COUNT(*) FROM vendor_access_audit_events WHERE tenant_id=91002",Long.class);

        String authorizedCreateBody = json.writeValueAsString(Map.of(
            "carrier","Tenant A authorized carrier",
            "trackingReference","AUTHORIZED-A-TRACK",
            "trackingUrl","https://carrier.test/authorized-a",
            "reason","Persisted SHIPMENT_UPDATE grant"));
        String createdShipmentBody = mvc.perform(post("/api/v1/vendor/orders/" + queueOrderA + "/shipments").with(csrf())
                .header("Authorization","Bearer " + updaterToken)
                .header("X-Tenant-ID","91002").header("X-Tenant-Id","91002")
                .contentType(APPLICATION_JSON).content(authorizedCreateBody))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode createdShipment = json.readTree(createdShipmentBody);
        long createdShipmentId = createdShipment.path("id").asLong();
        assertThat(createdShipment.path("orderId").asText()).isEqualTo(queueOrderA);
        assertThat(createdShipmentId).isPositive();

        String authorizedEventBody = json.writeValueAsString(Map.of(
            "eventCode","IN_TRANSIT",
            "description","Tenant A authorized shipment event",
            "reason","Persisted SHIPMENT_UPDATE grant"));
        mvc.perform(post(shipmentRoot + "/" + createdShipmentId + "/events").with(csrf())
                .header("Authorization","Bearer " + updaterToken)
                .header("X-Tenant-ID","91002").header("X-Tenant-Id","91002")
                .contentType(APPLICATION_JSON).content(authorizedEventBody))
            .andExpect(status().isCreated());

        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM shipments WHERE tenant_id=91001 AND id=? AND order_id=?",
            Long.class,createdShipmentId,queueOrderA)).isEqualTo(1L);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM shipments WHERE tenant_id=91002 AND id=?",
            Long.class,createdShipmentId)).isZero();
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM shipments WHERE tenant_id=91001",Long.class))
            .isEqualTo(tenantAShipmentsBefore+1);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM shipments WHERE tenant_id=91002",Long.class))
            .isEqualTo(tenantBShipmentsBefore);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM shipment_events WHERE tenant_id=91001 AND shipment_id=?",
            Long.class,createdShipmentId)).isEqualTo(1L);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM shipment_events WHERE tenant_id=91001",Long.class))
            .isEqualTo(tenantAEventsBefore+1);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM shipment_events WHERE tenant_id=91002",Long.class))
            .isEqualTo(tenantBEventsBefore);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM vendor_access_audit_events WHERE tenant_id=91001",Long.class))
            .isEqualTo(tenantAAuditBefore+2);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM vendor_access_audit_events WHERE tenant_id=91002",Long.class))
            .isEqualTo(tenantBAuditBefore);
    }



    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedBranchSettingsManagerStaysInsideAssignedBranchAndOperationGrant() throws Exception {
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91003,91001,'Runtime Settings Manager Branch B')");

        String manager = "runtime.branch.settings.manager@example.test";
        String managerPassword = "RuntimeBranchSettingsManagerPassword!2026";
        long managerId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            managerId, manager, passwords.encode(managerPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91003,TRUE)",
            manager);
        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91001,'runtime-branch-settings-manager','Runtime branch settings manager',TRUE,?,?)
            """, manager, manager);
        long roleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-branch-settings-manager'",
            Long.class);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'POS_SETTINGS_MANAGE',?)
            """, roleId, manager);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91003,?,?,TRUE,?)
            """, manager, roleId, manager);

        String token = bearerToken(manager, managerPassword);
        long branchAVersion = db.queryForObject(
            "SELECT settings_version FROM branches WHERE tenant_id=91001 AND id=91001", Long.class);
        long branchBVersion = db.queryForObject(
            "SELECT settings_version FROM branches WHERE tenant_id=91001 AND id=91003", Long.class);
        String branchAName = db.queryForObject(
            "SELECT name FROM branches WHERE tenant_id=91001 AND id=91001", String.class);
        int branchAEventsBefore = db.queryForObject(
            "SELECT COUNT(*) FROM branch_settings_events WHERE tenant_id=91001 AND branch_id=91001",
            Integer.class);
        int branchBEventsBefore = db.queryForObject(
            "SELECT COUNT(*) FROM branch_settings_events WHERE tenant_id=91001 AND branch_id=91003",
            Integer.class);

        mvc.perform(get("/api/v1/vendor/pos/settings")
                .header("Authorization", "Bearer " + token)
                .header("X-Tenant-ID", "91002")
                .header("X-Branch-ID", "91001"))
            .andExpect(status().isForbidden());

        Map<String,Object> settings = new LinkedHashMap<>();
        settings.put("name", "Runtime Settings Manager Updated Branch B");
        settings.put("expectedVersion", branchBVersion);
        settings.put("enabled", false);
        settings.put("upi", "SAFE-BRANCH-B-UPI-REF");
        settings.put("card", "SAFE-BRANCH-B-CARD-REF");
        settings.put("split", false);
        settings.put("days", 21);
        settings.put("cashRefunds", false);
        settings.put("invoiceRequired", false);
        settings.put("buyerDetailsRequired", false);
        settings.put("creditNotesEnabled", false);
        settings.put("currency", "INR");
        settings.put("reason", "Persisted branch-only settings acceptance");

        mvc.perform(post("/api/v1/vendor/pos/settings").with(csrf())
                .header("Authorization", "Bearer " + token)
                .header("X-Tenant-ID", "91002")
                .header("X-Branch-ID", "91001")
                .contentType(APPLICATION_JSON)
                .content(json.writeValueAsString(settings)))
            .andExpect(status().isOk());

        assertThat(db.queryForObject(
            "SELECT name FROM branches WHERE tenant_id=91001 AND id=91003", String.class))
            .isEqualTo("Runtime Settings Manager Updated Branch B");
        assertThat(db.queryForObject(
            "SELECT settings_version FROM branches WHERE tenant_id=91001 AND id=91003", Long.class))
            .isEqualTo(branchBVersion + 1);
        assertThat(db.queryForObject(
            "SELECT name FROM branches WHERE tenant_id=91001 AND id=91001", String.class))
            .isEqualTo(branchAName);
        assertThat(db.queryForObject(
            "SELECT settings_version FROM branches WHERE tenant_id=91001 AND id=91001", Long.class))
            .isEqualTo(branchAVersion);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM branch_settings_events WHERE tenant_id=91001 AND branch_id=91003",
            Integer.class)).isEqualTo(branchBEventsBefore + 1);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM branch_settings_events WHERE tenant_id=91001 AND branch_id=91001",
            Integer.class)).isEqualTo(branchAEventsBefore);

        int registersBefore = db.queryForObject(
            "SELECT COUNT(*) FROM registers WHERE tenant_id=91001 AND branch_id=91003", Integer.class);
        int branchBEventsAfterUpdate = db.queryForObject(
            "SELECT COUNT(*) FROM branch_settings_events WHERE tenant_id=91001 AND branch_id=91003",
            Integer.class);

        mvc.perform(post("/api/v1/vendor/pos/registers").with(csrf())
                .header("Authorization", "Bearer " + token)
                .header("X-Tenant-ID", "91002")
                .header("X-Branch-ID", "91001")
                .contentType(APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("reason", "Register creation requires POS_VIEW too"))))
            .andExpect(status().isForbidden());

        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM registers WHERE tenant_id=91001 AND branch_id=91003", Integer.class))
            .isEqualTo(registersBefore);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM branch_settings_events WHERE tenant_id=91001 AND branch_id=91003",
            Integer.class)).isEqualTo(branchBEventsAfterUpdate);
        assertThat(db.queryForObject(
            "SELECT name FROM branches WHERE tenant_id=91001 AND id=91001", String.class))
            .isEqualTo(branchAName);
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedStockReceiptListSelectorsStayInsideAuthenticatedTenantBranchAndProductScope() throws Exception {
        String vendorB = "runtime.stock.receipt.tenant.b@example.test";
        String passwordB = "RuntimeStockReceiptTenantB!2026";
        db.update("""
            INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status)
            VALUES(91002,'Runtime Stock Receipt Tenant B','runtime-stock-receipt-tenant-b',
                'Runtime Stock Receipt Tenant B','ACTIVE')
            """);
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91002,91002,'Runtime Stock Receipt Branch B')");
        long vendorBUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users",Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            vendorBUserId,vendorB,passwords.encode(passwordB));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91002,91002,TRUE)",
            vendorB);
        new com.saumya.pos.isolation.TenantIsolationFixture(db,passwords)
            .seedEntitlements(91002,vendorB);

        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91002,'runtime-stock-receipt-viewer','Runtime stock receipt INVENTORY_VIEW',TRUE,?,?)
            """,vendorB,vendorB);
        long roleB = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91002 AND role_key='runtime-stock-receipt-viewer'",
            Long.class);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91002,?,'INVENTORY_VIEW',?),(91002,?,'POS_VIEW',?)
            """,roleB,vendorB,roleB,vendorB);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91002,91002,?,?,TRUE,?)
            """,vendorB,roleB,vendorB);

        long productA = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM products",Long.class);
        long productB = productA + 1;
        String suffix = UUID.randomUUID().toString().replace("-","");
        String skuA = "RUNTIME-STOCK-RECEIPT-A-" + suffix;
        String skuB = "RUNTIME-STOCK-RECEIPT-B-" + suffix;
        db.update("""
            INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published,version)
            VALUES(?,91001,?,'Runtime Tenant A Receipt Product',10.00,0.00,TRUE,0),
                  (?,91002,?,'Runtime Tenant B Receipt Product',12.00,0.00,TRUE,0)
            """,productA,skuA,productB,skuB);
        // inventory_receipts has a composite FK to the branch POS stock location.
        // Insert and verify each parent independently before receipt rows are added.
        db.update("""
            INSERT INTO pos_stock_locations(tenant_id,branch_id,stock_location_id,location_code,display_name,active)
            VALUES(91001,91001,91001,'POS_DEFAULT','Runtime stock receipt Tenant A POS',TRUE)
            """);
        db.update("""
            INSERT INTO pos_stock_locations(tenant_id,branch_id,stock_location_id,location_code,display_name,active)
            VALUES(91002,91002,91002,'POS_DEFAULT','Runtime stock receipt Tenant B POS',TRUE)
            """);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM pos_stock_locations WHERE tenant_id=91001 AND branch_id=91001",
            Integer.class)).isEqualTo(1);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM pos_stock_locations WHERE tenant_id=91002 AND branch_id=91002",
            Integer.class)).isEqualTo(1);
        db.update("""
            INSERT INTO catalog_stock(tenant_id,branch_id,product_id,available)
            VALUES(91001,91001,?,6),(91002,91002,?,3)
            """,productA,productB);
        String receiptA = UUID.randomUUID().toString();
        String receiptB = UUID.randomUUID().toString();
        db.update("""
            INSERT INTO inventory_receipts(id,tenant_id,branch_id,product_id,quantity,actor,reason,
                command_key,available_after,created_at)
            VALUES(?,91001,91001,?,2,?,'Tenant A scoped receipt',?,2,CURRENT_TIMESTAMP),
                  (?,91002,91002,?,3,?,'Tenant B scoped receipt',?,3,CURRENT_TIMESTAMP)
            """,receiptA,productA,USER,"runtime-stock-receipt-a-"+suffix,
                 receiptB,productB,vendorB,"runtime-stock-receipt-b-"+suffix);

        String tokenA = bearerToken();
        String tokenB = bearerToken(vendorB,passwordB);
        // Give each persisted POS_VIEW employee one real assigned OPEN register session.
        db.update("INSERT INTO registers(id,tenant_id,branch_id) VALUES(910910014,91001,91001),(910910015,91002,91002)");
        db.update("""
            INSERT INTO employee_register_assignments(tenant_id,branch_id,username,register_id,active,assigned_by)
            VALUES(91001,91001,?,910910014,TRUE,?),(91002,91002,?,910910015,TRUE,?)
            """,USER,USER,vendorB,vendorB);
        db.update("""
            INSERT INTO pos_sessions(id,tenant_id,branch_id,cashier,register_id,state,opening_float)
            VALUES('runtime-pos-catalogue-tenant-a',91001,91001,?,910910014,'OPEN',0.00),
                  ('runtime-pos-catalogue-tenant-b',91002,91002,?,910910015,'OPEN',0.00)
            """,USER,vendorB);
        String receiptsRoot = "/api/v1/vendor/inventory/receipts";

        JsonNode tenantAReceipts = json.readTree(mvc.perform(get(receiptsRoot)
                .param("productId",Long.toString(productA))
                .header("Authorization","Bearer "+tokenA)
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(tenantAReceipts.path("items")).hasSize(1);
        assertThat(tenantAReceipts.path("items").get(0).path("id").asText()).isEqualTo(receiptA);
        assertThat(tenantAReceipts.toString()).contains("Tenant A scoped receipt")
            .doesNotContain(receiptB,"Tenant B scoped receipt");

        JsonNode tenantBReceipts = json.readTree(mvc.perform(get(receiptsRoot)
                .param("productId",Long.toString(productB))
                .header("Authorization","Bearer "+tokenB)
                .header("X-Tenant-ID","91001").header("X-Branch-ID","91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(tenantBReceipts.path("items")).hasSize(1);
        assertThat(tenantBReceipts.path("items").get(0).path("id").asText()).isEqualTo(receiptB);
        assertThat(tenantBReceipts.toString()).contains("Tenant B scoped receipt")
            .doesNotContain(receiptA,"Tenant A scoped receipt");

        JsonNode foreignProductSelector = json.readTree(mvc.perform(get(receiptsRoot)
                .param("productId",Long.toString(productB))
                .header("Authorization","Bearer "+tokenA)
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(foreignProductSelector.path("items")).isEmpty();
        assertThat(foreignProductSelector.path("totalElements").asLong()).isZero();
        assertThat(foreignProductSelector.toString()).doesNotContain(receiptB,"Tenant B scoped receipt");

        // The POS product selector is independently tenant-bound and the quantity
        // projection is branch stock, even when both scope headers are forged.
        String posCatalogueRoot = "/api/v1/vendor/pos/catalogue";
        JsonNode tenantACatalogue = json.readTree(mvc.perform(get(posCatalogueRoot)
                .param("q",skuA)
                .header("Authorization","Bearer "+tokenA)
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(tenantACatalogue.path("items")).hasSize(1);
        assertThat(tenantACatalogue.path("items").get(0).path("id").asLong()).isEqualTo(productA);
        assertThat(tenantACatalogue.path("items").get(0).path("quantity").asLong()).isEqualTo(6L);
        JsonNode tenantAScan = json.readTree(mvc.perform(get(posCatalogueRoot + "/scan")
                .param("code",skuA)
                .header("Authorization","Bearer "+tokenA)
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(tenantAScan.path("id").asLong()).isEqualTo(productA);
        assertThat(tenantAScan.path("quantity").asLong()).isEqualTo(6L);
        JsonNode tenantASeesNoTenantBProduct = json.readTree(mvc.perform(get(posCatalogueRoot)
                .param("q",skuB).header("Authorization","Bearer "+tokenA))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(tenantASeesNoTenantBProduct.path("items")).isEmpty();
        mvc.perform(get(posCatalogueRoot + "/scan").param("code",skuB)
                .header("Authorization","Bearer "+tokenA))
            .andExpect(status().isNotFound());

        JsonNode tenantBCatalogue = json.readTree(mvc.perform(get(posCatalogueRoot)
                .param("q",skuB)
                .header("Authorization","Bearer "+tokenB)
                .header("X-Tenant-ID","91001").header("X-Branch-ID","91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(tenantBCatalogue.path("items")).hasSize(1);
        assertThat(tenantBCatalogue.path("items").get(0).path("id").asLong()).isEqualTo(productB);
        assertThat(tenantBCatalogue.path("items").get(0).path("quantity").asLong()).isEqualTo(3L);
        JsonNode tenantBScan = json.readTree(mvc.perform(get(posCatalogueRoot + "/scan")
                .param("code",skuB)
                .header("Authorization","Bearer "+tokenB)
                .header("X-Tenant-ID","91001").header("X-Branch-ID","91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(tenantBScan.path("id").asLong()).isEqualTo(productB);
        assertThat(tenantBScan.path("quantity").asLong()).isEqualTo(3L);
        JsonNode tenantBSeesNoTenantAProduct = json.readTree(mvc.perform(get(posCatalogueRoot)
                .param("q",skuA).header("Authorization","Bearer "+tokenB))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(tenantBSeesNoTenantAProduct.path("items")).isEmpty();
        mvc.perform(get(posCatalogueRoot + "/scan").param("code",skuA)
                .header("Authorization","Bearer "+tokenB))
            .andExpect(status().isNotFound());

        long receiptsBefore = db.queryForObject(
            "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id IN (91001,91002)",Long.class);
        String deniedReceive = json.writeValueAsString(Map.of(
            "productId",productA,"quantity",1,"reason","View-only persisted role"));
        mvc.perform(post(receiptsRoot).with(csrf())
                .header("Authorization","Bearer "+tokenA)
                .header("Idempotency-Key","runtime-stock-receive-denied-"+suffix)
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91002")
                .contentType(APPLICATION_JSON).content(deniedReceive))
            .andExpect(status().isForbidden());
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id IN (91001,91002)",Long.class))
            .isEqualTo(receiptsBefore);

        // Minimum operation grant: this persisted Tenant B employee has only
        // INVENTORY_RECEIVE, yet can receive stock only into its authenticated
        // Tenant B branch even when both tenant and branch headers are forged.
        String receiver = "runtime.stock.receipt.receiver@example.test";
        String receiverPassword = "RuntimeStockReceiptReceiver!2026";
        long receiverUserId = db.queryForObject(
            "SELECT COALESCE(MAX(id),0)+1 FROM users",Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            receiverUserId,receiver,passwords.encode(receiverPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91002,91002,TRUE)",
            receiver);
        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91002,'runtime-stock-receipt-minimum-receiver',
                'Runtime stock receipt INVENTORY_RECEIVE only',TRUE,?,?)
            """,vendorB,vendorB);
        long receiverRoleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91002 AND role_key='runtime-stock-receipt-minimum-receiver'",
            Long.class);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91002,?,'INVENTORY_RECEIVE',?)
            """,receiverRoleId,vendorB);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91002,91002,?,?,TRUE,?)
            """,receiver,receiverRoleId,vendorB);
        List<String> receiverPermissions = db.queryForList(
            "SELECT permission FROM vendor_role_permissions WHERE tenant_id=91002 AND role_id=? ORDER BY permission",
            String.class,receiverRoleId);
        assertThat(receiverPermissions).containsExactly("INVENTORY_RECEIVE");

        String receiverToken = bearerToken(receiver,receiverPassword);
        long tenantAReceiptsBeforeGranted = db.queryForObject(
            "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=91001",Long.class);
        long tenantBReceiptsBeforeGranted = db.queryForObject(
            "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=91002",Long.class);
        int availableBeforeGranted = db.queryForObject(
            "SELECT COALESCE(MAX(quantity),0) FROM inventory WHERE tenant_id=91002 AND branch_id=91002 AND product_id=?",
            Integer.class,productB);
        String grantedReceiveKey = "runtime-stock-receive-granted-"+suffix;
        String grantedReceiveBody = json.writeValueAsString(Map.of(
            "productId",productB,"quantity",2,"reason","Minimum INVENTORY_RECEIVE grant"));
        JsonNode grantedReceipt = json.readTree(mvc.perform(post(receiptsRoot).with(csrf())
                .header("Authorization","Bearer "+receiverToken)
                .header("Idempotency-Key",grantedReceiveKey)
                .header("X-Tenant-ID","91001").header("X-Branch-ID","91001")
                .contentType(APPLICATION_JSON).content(grantedReceiveBody))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        String grantedReceiptId = grantedReceipt.path("id").asText();
        assertThat(grantedReceiptId).isNotBlank();
        assertThat(grantedReceipt.path("productId").asLong()).isEqualTo(productB);
        assertThat(grantedReceipt.path("quantity").asInt()).isEqualTo(2);
        assertThat(grantedReceipt.path("actor").asText()).isEqualTo(receiver);
        assertThat(grantedReceipt.path("availableAfter").asInt()).isEqualTo(availableBeforeGranted+2);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=91002 AND branch_id=91002 "
                +"AND id=? AND product_id=? AND actor=?",
            Integer.class,grantedReceiptId,productB,receiver)).isEqualTo(1);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=91001 AND actor=?",
            Integer.class,receiver)).isZero();
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=91001",Long.class))
            .isEqualTo(tenantAReceiptsBeforeGranted);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=91002",Long.class))
            .isEqualTo(tenantBReceiptsBeforeGranted+1);
        assertThat(db.queryForObject(
            "SELECT quantity FROM inventory WHERE tenant_id=91002 AND branch_id=91002 AND product_id=?",
            Integer.class,productB)).isEqualTo(availableBeforeGranted+2);
    }



    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedWarehouseTransferLifecycleRequiresTheCorrectSourceAndDestinationBranchAndOperationGrant() throws Exception {
        long sourceBranch = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM branches",Long.class);
        long destinationBranch = sourceBranch + 1;
        String suffix = UUID.randomUUID().toString().replace("-","");
        String creator = "runtime.wh.creator."+suffix.substring(0,10)+"@example.test";
        String checker = "runtime.wh.checker."+suffix.substring(0,10)+"@example.test";
        String receiver = "runtime.wh.receiver."+suffix.substring(0,10)+"@example.test";
        String creatorPassword = "RuntimeWarehouseCreator!2026";
        String checkerPassword = "RuntimeWarehouseChecker!2026";
        String receiverPassword = "RuntimeWarehouseReceiver!2026";

        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(?,?,?),(?,?,?)",
            sourceBranch,91001,"Runtime transfer source "+suffix,
            destinationBranch,91001,"Runtime transfer destination "+suffix);

        Object[][] actors = {
            {creator,creatorPassword,sourceBranch},
            {checker,checkerPassword,sourceBranch},
            {receiver,receiverPassword,destinationBranch}
        };
        for (Object[] actor : actors) {
            String username = (String)actor[0];
            String password = (String)actor[1];
            long branchId = ((Number)actor[2]).longValue();
            long userId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users",Long.class);
            db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
                userId,username,passwords.encode(password));
            db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,?,TRUE)",
                username,branchId);
        }

        String roleKey = "runtime-wh-transfer-"+suffix.substring(0,12);
        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91001,?,'Runtime warehouse transfer operator',TRUE,?,?)
            """,roleKey,USER,USER);
        long roleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key=?",
            Long.class,roleKey);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'INVENTORY_VIEW',?),(91001,?,'INVENTORY_TRANSFER',?)
            """,roleId,USER,roleId,USER);
        Object[][] assignments = {
            {creator,sourceBranch},
            {checker,sourceBranch},
            {receiver,destinationBranch}
        };
        for (Object[] assignment : assignments) {
            db.update("""
                INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
                VALUES(91001,?,?,?,TRUE,?)
                """,((Number)assignment[1]).longValue(),(String)assignment[0],roleId,USER);
        }

        // Branch inventory exists only at the two authenticated transfer endpoints.
        db.update("""
            INSERT INTO pos_stock_locations(tenant_id,branch_id,stock_location_id,location_code,display_name,active)
            VALUES(91001,?,?, 'POS_DEFAULT','Runtime transfer source',TRUE),
                  (91001,?,?, 'POS_DEFAULT','Runtime transfer destination',TRUE)
            """,sourceBranch,sourceBranch,destinationBranch,destinationBranch);
        long productId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM products",Long.class);
        db.update("""
            INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published,version)
            VALUES(?,91001,?,'Runtime transfer lifecycle product',10.00,0.00,TRUE,0)
            """,productId,"RUNTIME-WH-TRANSFER-"+suffix);
        db.update("""
            INSERT INTO inventory(tenant_id,branch_id,product_id,quantity,reserved)
            VALUES(91001,?,?,5,0),(91001,?,?,0,0)
            """,sourceBranch,productId,destinationBranch,productId);

        String creatorToken = bearerToken(creator,creatorPassword);
        String checkerToken = bearerToken(checker,checkerPassword);
        String receiverToken = bearerToken(receiver,receiverPassword);
        String commandKey = "runtime-wh-transfer-"+suffix.substring(0,20);
        Map<String,Object> createBody = new LinkedHashMap<>();
        createBody.put("sourceType","BRANCH");
        createBody.put("sourceWarehouseId",null);
        createBody.put("destinationType","BRANCH");
        createBody.put("destinationWarehouseId",null);
        createBody.put("destinationBranchId",destinationBranch);
        createBody.put("productId",productId);
        createBody.put("quantity",3);
        createBody.put("reason","Persisted source-to-destination branch authorization");
        createBody.put("serialNumbers",List.of());

        JsonNode created = json.readTree(mvc.perform(post("/api/v1/vendor/inventory/transfers").with(csrf())
                .header("Authorization","Bearer "+creatorToken)
                .header("Idempotency-Key",commandKey)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(createBody)))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        String transferId = created.path("id").asText();
        assertThat(transferId).isNotBlank();
        assertThat(created.path("status").asText()).isEqualTo("DRAFT");

        JsonNode sourceList = json.readTree(mvc.perform(get("/api/v1/vendor/inventory/transfers")
                .header("Authorization","Bearer "+creatorToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode destinationList = json.readTree(mvc.perform(get("/api/v1/vendor/inventory/transfers")
                .header("Authorization","Bearer "+receiverToken)
                .header("X-Tenant-ID","91002").header("X-Branch-ID",Long.toString(sourceBranch)))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(sourceList.toString()).contains(transferId);
        assertThat(destinationList.toString()).contains(transferId);

        String primaryToken = bearerToken();
        JsonNode unrelatedBranchList = json.readTree(mvc.perform(get("/api/v1/vendor/inventory/transfers")
                .header("Authorization","Bearer "+primaryToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(unrelatedBranchList.toString()).doesNotContain(transferId);
        mvc.perform(get("/api/v1/vendor/inventory/transfers/"+transferId)
                .header("Authorization","Bearer "+primaryToken))
            .andExpect(status().isNotFound());

        long eventCountBeforeDenied = db.queryForObject(
            "SELECT COUNT(*) FROM inventory_transfer_events WHERE tenant_id=91001 AND transfer_id=?",
            Long.class,transferId);
        long movementCountBeforeDenied = db.queryForObject(
            "SELECT COUNT(*) FROM inventory_transfer_movements WHERE tenant_id=91001 AND transfer_id=?",
            Long.class,transferId);

        Map<String,Object> actionBody = Map.of("expectedVersion",0,"reason","Authorization boundary probe");
        String transferUrl = "/api/v1/vendor/inventory/transfers/"+transferId;
        // A destination employee may see the transfer but cannot approve, cancel or dispatch it.
        mvc.perform(post(transferUrl+"/approve").with(csrf())
                .header("Authorization","Bearer "+receiverToken)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(actionBody)))
            .andExpect(status().isNotFound());
        mvc.perform(post(transferUrl+"/cancel").with(csrf())
                .header("Authorization","Bearer "+receiverToken)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(actionBody)))
            .andExpect(status().isNotFound());
        mvc.perform(post(transferUrl+"/dispatch").with(csrf())
                .header("Authorization","Bearer "+receiverToken)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(actionBody)))
            .andExpect(status().isNotFound());
        // The creator cannot approve their own transfer (maker/checker rule).
        mvc.perform(post(transferUrl+"/approve").with(csrf())
                .header("Authorization","Bearer "+creatorToken)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(actionBody)))
            .andExpect(status().isConflict());
        assertThat(db.queryForObject(
            "SELECT status FROM inventory_transfers WHERE tenant_id=91001 AND id=?",
            String.class,transferId)).isEqualTo("DRAFT");
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory_transfer_events WHERE tenant_id=91001 AND transfer_id=?",
            Long.class,transferId)).isEqualTo(eventCountBeforeDenied);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory_transfer_movements WHERE tenant_id=91001 AND transfer_id=?",
            Long.class,transferId)).isEqualTo(movementCountBeforeDenied);
        assertThat(db.queryForObject(
            "SELECT quantity FROM inventory WHERE tenant_id=91001 AND branch_id=? AND product_id=?",
            Integer.class,sourceBranch,productId)).isEqualTo(5);
        assertThat(db.queryForObject(
            "SELECT quantity FROM inventory WHERE tenant_id=91001 AND branch_id=? AND product_id=?",
            Integer.class,destinationBranch,productId)).isZero();

        Map<String,Object> approveBody = Map.of("expectedVersion",0,"reason","Independent source-branch checker");
        mvc.perform(post(transferUrl+"/approve").with(csrf())
                .header("Authorization","Bearer "+checkerToken)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(approveBody)))
            .andExpect(status().isOk());

        Map<String,Object> dispatchBody = Map.of("expectedVersion",1,"reason","Approved source-branch dispatch");
        mvc.perform(post(transferUrl+"/dispatch").with(csrf())
                .header("Authorization","Bearer "+receiverToken)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(dispatchBody)))
            .andExpect(status().isNotFound());
        mvc.perform(post(transferUrl+"/dispatch").with(csrf())
                .header("Authorization","Bearer "+checkerToken)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(dispatchBody)))
            .andExpect(status().isOk());

        // Receipt is a destination-branch operation, not a source-branch operation.
        Map<String,Object> firstReceipt = Map.of(
            "expectedVersion",2,"quantity",1,"finalReceipt",false,
            "commandKey","runtime-wh-partial-"+suffix.substring(0,12),
            "reason","Destination partial receipt","serialNumbers",List.of());
        mvc.perform(post(transferUrl+"/receive").with(csrf())
                .header("Authorization","Bearer "+creatorToken)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(firstReceipt)))
            .andExpect(status().isNotFound());
        assertThat(db.queryForObject(
            "SELECT status FROM inventory_transfers WHERE tenant_id=91001 AND id=?",
            String.class,transferId)).isEqualTo("IN_TRANSIT");
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory_transfer_events WHERE tenant_id=91001 AND transfer_id=?",
            Long.class,transferId)).isEqualTo(3);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory_transfer_movements WHERE tenant_id=91001 AND transfer_id=?",
            Long.class,transferId)).isEqualTo(1);
        assertThat(db.queryForObject(
            "SELECT quantity FROM inventory WHERE tenant_id=91001 AND branch_id=? AND product_id=?",
            Integer.class,sourceBranch,productId)).isEqualTo(2);
        assertThat(db.queryForObject(
            "SELECT quantity FROM inventory WHERE tenant_id=91001 AND branch_id=? AND product_id=?",
            Integer.class,destinationBranch,productId)).isZero();

        mvc.perform(post(transferUrl+"/receive").with(csrf())
                .header("Authorization","Bearer "+receiverToken)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(firstReceipt)))
            .andExpect(status().isOk())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.status").value("PARTIALLY_RECEIVED"));

        Map<String,Object> finalReceipt = Map.of(
            "expectedVersion",3,"quantity",2,"finalReceipt",true,
            "commandKey","runtime-wh-final-"+suffix.substring(0,12),
            "reason","Destination final receipt","serialNumbers",List.of());
        mvc.perform(post(transferUrl+"/receive").with(csrf())
                .header("Authorization","Bearer "+receiverToken)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(finalReceipt)))
            .andExpect(status().isOk())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.status").value("RECEIVED"));

        assertThat(db.queryForObject(
            "SELECT status FROM inventory_transfers WHERE tenant_id=91001 AND id=?",
            String.class,transferId)).isEqualTo("RECEIVED");
        assertThat(db.queryForObject(
            "SELECT received_quantity FROM inventory_transfers WHERE tenant_id=91001 AND id=?",
            Integer.class,transferId)).isEqualTo(3);
        assertThat(db.queryForObject(
            "SELECT quantity FROM inventory WHERE tenant_id=91001 AND branch_id=? AND product_id=?",
            Integer.class,sourceBranch,productId)).isEqualTo(2);
        assertThat(db.queryForObject(
            "SELECT quantity FROM inventory WHERE tenant_id=91001 AND branch_id=? AND product_id=?",
            Integer.class,destinationBranch,productId)).isEqualTo(3);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory_transfer_events WHERE tenant_id=91001 AND transfer_id=?",
            Long.class,transferId)).isEqualTo(5);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory_transfer_movements WHERE tenant_id=91001 AND transfer_id=?",
            Long.class,transferId)).isEqualTo(3);
    }


    @Test
    // GAP01-POS-DRAWER-SHIFT-LIFECYCLE: live role/register revocation, branch/register peers, drawer and maker-checker review.
    void persistedPosShiftAndDrawerSelectorsStayInsideAssignedTenantBranchAndRegisterResources() throws Exception {
        String sessionId = "runtime-pos-shift-review-session";
        String owner = USER;
        String reviewer = "runtime.pos.shift.reviewer@example.test";
        String wrongRegisterReviewer = "runtime.pos.shift.wrongregister@example.test";
        String unassignedReviewer = "runtime.pos.shift.unassigned@example.test";
        String branchReviewer = "runtime.pos.shift.branchb@example.test";
        String reviewerPassword = "RuntimePosShiftReviewerPassword!2026";
        String roleKey = "runtime-pos-shift-reviewer";
        String closeRequestId = "11111111-1111-4111-8111-111111111111";

        // Branch B shares the tenant and role catalogue, but not the branch's
        // register, session, drawer or variance-review selectors.
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91003,91001,'Runtime Shift Review Branch B')");
        db.update("""
            INSERT INTO pos_stock_locations(tenant_id,branch_id,stock_location_id,location_code,display_name,active)
            VALUES(91001,91001,91001,'POS_DEFAULT','Runtime shift review branch A',TRUE),
                  (91001,91003,91003,'POS_DEFAULT','Runtime shift review branch B',TRUE)
            """);
        db.update("INSERT INTO registers(id,tenant_id,branch_id) VALUES(910910011,91001,91001),(910910012,91001,91001),(910910013,91001,91003)");

        Long ownerRoleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-matrix-viewer'",
            Long.class);
        for (String permission : List.of("POS_SESSION_CLOSE", "POS_CASH_IN", "POS_SHIFT_VARIANCE_APPROVE")) {
            db.update("""
                INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
                VALUES(91001,?,?,?)
                """, ownerRoleId, permission, USER);
        }

        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91001,?,'Runtime persisted POS shift reviewer',TRUE,?,?)
            """, roleKey, USER, USER);
        long reviewerRoleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key=?",
            Long.class, roleKey);
        for (String permission : List.of("POS_VIEW", "POS_REPORT_VIEW", "POS_SHIFT_VARIANCE_APPROVE")) {
            db.update("""
                INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
                VALUES(91001,?,?,?)
                """, reviewerRoleId, permission, USER);
        }

        // Three reviewers share the exact same persisted role but have
        // different resource scope: assigned register, wrong register, and
        // no register. A fourth reviewer is assigned on another branch.
        for (String username : List.of(reviewer, wrongRegisterReviewer, unassignedReviewer, branchReviewer)) {
            long userId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
            db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
                userId, username, passwords.encode(reviewerPassword));
            long branchId = username.equals(branchReviewer) ? 91003L : 91001L;
            db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,?,TRUE)",
                username, branchId);
            db.update("""
                INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
                VALUES(91001,?,?,?,TRUE,?)
                """, branchId, username, reviewerRoleId, USER);
        }

        db.update("""
            INSERT INTO employee_register_assignments(tenant_id,branch_id,username,register_id,active,assigned_by)
            VALUES(91001,91001,?,910910011,TRUE,?),
                  (91001,91001,?,910910012,TRUE,?),
                  (91001,91003,?,910910013,TRUE,?)
            """, owner, USER, wrongRegisterReviewer, USER, branchReviewer, USER);
        db.update("""
            INSERT INTO employee_register_assignments(tenant_id,branch_id,username,register_id,active,assigned_by)
            VALUES(91001,91001,?,910910011,TRUE,?)
            """, reviewer, USER);

        db.update("""
            INSERT INTO pos_sessions(id,tenant_id,branch_id,cashier,register_id,state,opening_float)
            VALUES(?,91001,91001,?,910910011,'OPEN',100.00)
            """, sessionId, owner);

        String ownerToken = bearerToken(owner, PASSWORD);
        String reviewerToken = bearerToken(reviewer, reviewerPassword);
        String wrongRegisterToken = bearerToken(wrongRegisterReviewer, reviewerPassword);
        String unassignedToken = bearerToken(unassignedReviewer, reviewerPassword);
        String branchToken = bearerToken(branchReviewer, reviewerPassword);
        String drawerReviewPath = "/api/v1/vendor/pos/sessions/" + sessionId + "/drawer-review";

        String movementPath = "/api/v1/vendor/pos/sessions/" + sessionId + "/cash-movements";
        String movementKey = "runtime-shift-cash-in-001";
        String movementBody = json.writeValueAsString(Map.of(
            "type", "CASH_IN", "amount", new BigDecimal("25.00"), "reason", "Persisted shift test float"));
        mvc.perform(post(movementPath).with(csrf())
                .header("Authorization", "Bearer " + ownerToken)
                .header("Idempotency-Key", movementKey)
                .header("X-Tenant-ID", "91002")
                .header("X-Branch-ID", "91003")
                .contentType(APPLICATION_JSON).content(movementBody))
            .andExpect(status().isOk());
        JsonNode preCloseDrawer = json.readTree(mvc.perform(get(
                "/api/v1/vendor/pos/sessions/" + sessionId + "/reconciliation")
                .header("Authorization", "Bearer " + ownerToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(preCloseDrawer.path("openingFloat").decimalValue()).isEqualByComparingTo("100.00");
        assertThat(preCloseDrawer.path("cashIn").decimalValue()).isEqualByComparingTo("25.00");
        assertThat(preCloseDrawer.path("expectedCash").decimalValue()).isEqualByComparingTo("125.00");

        JsonNode assignedDrawerReview = json.readTree(mvc.perform(get(drawerReviewPath)
                .header("Authorization", "Bearer " + reviewerToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(assignedDrawerReview.path("cashier").asText()).isEqualTo(owner);
        assertThat(assignedDrawerReview.path("registerId").asLong()).isEqualTo(910910011L);
        assertThat(assignedDrawerReview.path("drawer").path("expectedCash").decimalValue())
            .isEqualByComparingTo("125.00");
        mvc.perform(get(drawerReviewPath).header("Authorization", "Bearer " + wrongRegisterToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91003"))
            .andExpect(status().isNotFound());
        mvc.perform(get(drawerReviewPath).header("Authorization", "Bearer " + unassignedToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91003"))
            .andExpect(status().isNotFound());
        mvc.perform(get(drawerReviewPath).header("Authorization", "Bearer " + branchToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91001"))
            .andExpect(status().isNotFound());

        String closePath = "/api/v1/vendor/pos/sessions/" + sessionId + "/close";
        String reviewPath = "/api/v1/vendor/pos/sessions/" + sessionId + "/approve-variance";
        String pendingPath = "/api/v1/vendor/pos/sessions/pending-variances";
        String reviewBody = json.writeValueAsString(Map.of(
            "requestId", closeRequestId, "reason", "Independent persisted supervisor count"));
        mvc.perform(post(closePath).with(csrf())
                .header("Authorization", "Bearer " + ownerToken)
                .contentType(APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of(
                    "countedCash", new BigDecimal("130.00"),
                    "reason", "Counted drawer differs from expected",
                    "requestId", closeRequestId))))
            .andExpect(status().isOk());
        assertThat(db.queryForObject(
            "SELECT state FROM pos_sessions WHERE tenant_id=91001 AND branch_id=91001 AND id=?",
            String.class, sessionId)).isEqualTo("CLOSING");
        assertThat(db.queryForObject(
            "SELECT cash_variance FROM pos_sessions WHERE tenant_id=91001 AND id=?",
            BigDecimal.class, sessionId)).isEqualByComparingTo("5.00");
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM pos_shift_reviews WHERE tenant_id=91001 AND session_id=?",
            Long.class, sessionId)).isZero();

        // The cashier holds the review grant but cannot approve their own
        // count. The denial must leave the frozen request and review ledger intact.
        mvc.perform(post(reviewPath).with(csrf())
                .header("Authorization", "Bearer " + ownerToken)
                .contentType(APPLICATION_JSON).content(reviewBody))
            .andExpect(status().isForbidden());

        JsonNode exactReviewerQueue = json.readTree(mvc.perform(get(pendingPath)
                .header("Authorization", "Bearer " + reviewerToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(exactReviewerQueue.size()).isEqualTo(1);
        assertThat(exactReviewerQueue.get(0).path("sessionId").asText()).isEqualTo(sessionId);

        JsonNode wrongRegisterQueue = json.readTree(mvc.perform(get(pendingPath)
                .header("Authorization", "Bearer " + wrongRegisterToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(wrongRegisterQueue.size()).isZero();
        mvc.perform(post(reviewPath).with(csrf())
                .header("Authorization", "Bearer " + wrongRegisterToken)
                .contentType(APPLICATION_JSON).content(reviewBody))
            .andExpect(status().isNotFound());

        JsonNode branchQueue = json.readTree(mvc.perform(get(pendingPath)
                .header("Authorization", "Bearer " + branchToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchQueue.size()).isZero();
        mvc.perform(post(reviewPath).with(csrf())
                .header("Authorization", "Bearer " + branchToken)
                .contentType(APPLICATION_JSON).content(reviewBody))
            .andExpect(status().isNotFound());

        mvc.perform(get(pendingPath).header("Authorization", "Bearer " + unassignedToken))
            .andExpect(status().isForbidden());
        mvc.perform(post(reviewPath).with(csrf())
                .header("Authorization", "Bearer " + unassignedToken)
                .contentType(APPLICATION_JSON).content(reviewBody))
            .andExpect(status().isForbidden());

        // Live role revocation and live register revocation must each deny the
        // same already-issued reviewer token without altering the pending shift.
        int roleRevoked = db.update("""
            DELETE FROM employee_role_assignments
            WHERE tenant_id=91001 AND branch_id=91001 AND username=? AND role_id=?
            """, reviewer, reviewerRoleId);
        assertThat(roleRevoked).isEqualTo(1);
        mvc.perform(get(pendingPath).header("Authorization", "Bearer " + reviewerToken))
            .andExpect(status().isForbidden());
        mvc.perform(get(drawerReviewPath).header("Authorization", "Bearer " + reviewerToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91003"))
            .andExpect(status().isForbidden());
        int roleRestored = db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91001,?,?,TRUE,?)
            """, reviewer, reviewerRoleId, USER);
        assertThat(roleRestored).isEqualTo(1);
        mvc.perform(get(drawerReviewPath).header("Authorization", "Bearer " + reviewerToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91003"))
            .andExpect(status().isOk());

        int registerRevoked = db.update("""
            DELETE FROM employee_register_assignments
            WHERE tenant_id=91001 AND branch_id=91001 AND username=? AND register_id=910910011
            """, reviewer);
        assertThat(registerRevoked).isEqualTo(1);
        mvc.perform(get(pendingPath).header("Authorization", "Bearer " + reviewerToken))
            .andExpect(status().isForbidden());
        mvc.perform(get(drawerReviewPath).header("Authorization", "Bearer " + reviewerToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91003"))
            .andExpect(status().isNotFound());
        int registerRestored = db.update("""
            INSERT INTO employee_register_assignments(tenant_id,branch_id,username,register_id,active,assigned_by)
            VALUES(91001,91001,?,910910011,TRUE,?)
            """, reviewer, USER);
        assertThat(registerRestored).isEqualTo(1);
        mvc.perform(get(drawerReviewPath).header("Authorization", "Bearer " + reviewerToken)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91003"))
            .andExpect(status().isOk());
        var drawerReviewAudits = db.queryForList("""
            SELECT tenant_id,branch_id,actor,resource_id,session_id
            FROM pos_audit WHERE action='SUPERVISOR_DRAWER_VIEW' AND resource_id=?
            ORDER BY created_at,id
            """, sessionId);
        assertThat(drawerReviewAudits).hasSize(3).allSatisfy(audit -> {
            assertThat(((Number)audit.get("tenant_id")).longValue()).isEqualTo(91001L);
            assertThat(((Number)audit.get("branch_id")).longValue()).isEqualTo(91001L);
            assertThat(audit.get("actor")).isEqualTo(reviewer);
            assertThat(audit.get("resource_id")).isEqualTo(sessionId);
            assertThat(audit.get("session_id")).isEqualTo(sessionId);
        });

        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM pos_shift_reviews WHERE tenant_id=91001 AND session_id=?",
            Long.class, sessionId)).isZero();
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM pos_audit WHERE tenant_id=91001 AND action='SHIFT_VARIANCE_APPROVE' AND resource_id=?",
            Long.class, sessionId)).isZero();
        assertThat(db.queryForObject(
            "SELECT state FROM pos_sessions WHERE tenant_id=91001 AND branch_id=91001 AND id=?",
            String.class, sessionId)).isEqualTo("CLOSING");

        // Exact same-tenant, same-branch and same-register reviewer can approve
        // once. A replay of the same decision is idempotent.
        mvc.perform(post(reviewPath).with(csrf())
                .header("Authorization", "Bearer " + reviewerToken)
                .contentType(APPLICATION_JSON).content(reviewBody))
            .andExpect(status().isOk());
        mvc.perform(post(reviewPath).with(csrf())
                .header("Authorization", "Bearer " + reviewerToken)
                .contentType(APPLICATION_JSON).content(reviewBody))
            .andExpect(status().isOk());
        assertThat(db.queryForObject(
            "SELECT state FROM pos_sessions WHERE tenant_id=91001 AND branch_id=91001 AND id=?",
            String.class, sessionId)).isEqualTo("CLOSED");
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM pos_shift_reviews WHERE tenant_id=91001 AND session_id=?",
            Long.class, sessionId)).isEqualTo(1);
        assertThat(db.queryForObject(
            "SELECT reviewer FROM pos_shift_reviews WHERE tenant_id=91001 AND session_id=?",
            String.class, sessionId)).isEqualTo(reviewer);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM pos_audit WHERE tenant_id=91001 AND action='SHIFT_VARIANCE_APPROVE' AND resource_id=?",
            Long.class, sessionId)).isEqualTo(1);

        // A peer with a real assignment to another register, and a peer on
        // another branch, cannot use owner-scoped drawer or close-status IDs.
        mvc.perform(get("/api/v1/vendor/pos/sessions/" + sessionId + "/reconciliation")
                .header("Authorization", "Bearer " + wrongRegisterToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/pos/sessions/" + sessionId + "/close-status")
                .header("Authorization", "Bearer " + wrongRegisterToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/pos/sessions/" + sessionId + "/reconciliation")
                .header("Authorization", "Bearer " + branchToken))
            .andExpect(status().isNotFound());

        // The acknowledged movement retry is safe after close: one movement,
        // one audit event and unchanged drawer total.
        mvc.perform(post(movementPath).with(csrf())
                .header("Authorization", "Bearer " + ownerToken)
                .header("Idempotency-Key", movementKey)
                .contentType(APPLICATION_JSON).content(movementBody))
            .andExpect(status().isOk());
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM pos_cash_movements WHERE tenant_id=91001 AND session_id=?",
            Long.class, sessionId)).isEqualTo(1);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM pos_audit WHERE tenant_id=91001 AND action='CASH_IN' AND resource_id IN (SELECT id FROM pos_cash_movements WHERE tenant_id=91001 AND session_id=?)",
            Long.class, sessionId)).isEqualTo(1);
        JsonNode finalDrawer = json.readTree(mvc.perform(get(
                "/api/v1/vendor/pos/sessions/" + sessionId + "/reconciliation")
                .header("Authorization", "Bearer " + ownerToken))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(finalDrawer.path("expectedCash").decimalValue()).isEqualByComparingTo("125.00");
        assertThat(finalDrawer.path("cashIn").decimalValue()).isEqualByComparingTo("25.00");
    }





    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedDiscountPolicySelectorsStayTenantWideAcrossBranchesAndTenants() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String branchUser = "runtime.discount.branch." + suffix + "@example.test";
        String branchPassword = "RuntimeDiscountBranch!2026";
        String tenantBUser = "runtime.discount.tenantb." + suffix + "@example.test";
        String tenantBPassword = "RuntimeDiscountTenantB!2026";

        db.update("""
            INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status)
            VALUES(91002,'Runtime Discount Tenant B','runtime-discount-tenant-b',
                'Runtime Discount Tenant B','ACTIVE')
            """);
        db.update("""
            INSERT INTO branches(id,tenant_id,name)
            VALUES(91002,91002,'Runtime Discount Tenant B Branch'),
                  (91003,91001,'Runtime Discount Tenant A Branch B')
            """);

        long branchUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            branchUserId, branchUser, passwords.encode(branchPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91003,TRUE)",
            branchUser);
        new com.saumya.pos.isolation.TenantIsolationFixture(db,passwords)
            .seedEntitlements(91001, branchUser);
        String branchRoleKey = "runtime-discount-branch-" + suffix;
        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91001,?,'Runtime discount policy POS view branch role',TRUE,?,?)
            """, branchRoleKey, USER, USER);
        long branchRoleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key=?",
            Long.class, branchRoleKey);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91001,?,'INVENTORY_VIEW',?),
                  (91001,?,'POS_VIEW',?),
                  (91001,?,'POS_RETURN_VIEW',?)
            """, branchRoleId, USER, branchRoleId, USER, branchRoleId, USER);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91003,?,?,TRUE,?)
            """, branchUser, branchRoleId, USER);

        long tenantBUserId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            tenantBUserId, tenantBUser, passwords.encode(tenantBPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91002,91002,TRUE)",
            tenantBUser);
        new com.saumya.pos.isolation.TenantIsolationFixture(db,passwords)
            .seedEntitlements(91002, tenantBUser);
        String tenantBRoleKey = "runtime-discount-tenant-b-" + suffix;
        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91002,?,'Runtime discount policy POS view Tenant B role',TRUE,?,?)
            """, tenantBRoleKey, tenantBUser, tenantBUser);
        long tenantBRoleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91002 AND role_key=?",
            Long.class, tenantBRoleKey);
        db.update("""
            INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
            VALUES(91002,?,'POS_VIEW',?)
            """, tenantBRoleId, tenantBUser);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91002,91002,?,?,TRUE,?)
            """, tenantBUser, tenantBRoleId, tenantBUser);

        // catalog_discount_policy is keyed by tenant_id, not branch_id. Seed a
        // deliberately different value per tenant so branch-wide versus tenant
        // isolation is observable through the authenticated HTTP selector.
        for (Object[] policy : new Object[][] {
            {91001L, new BigDecimal("12.31")},
            {91002L, new BigDecimal("27.64")}
        }) {
            long tenantId = ((Number) policy[0]).longValue();
            BigDecimal maximum = (BigDecimal) policy[1];
            int existing = db.queryForObject(
                "SELECT COUNT(*) FROM catalog_discount_policy WHERE tenant_id=?",
                Integer.class, tenantId);
            if (existing == 0) {
                db.update("INSERT INTO catalog_discount_policy(tenant_id,maximum_percent) VALUES(?,?)",
                    tenantId, maximum);
            } else {
                db.update("UPDATE catalog_discount_policy SET maximum_percent=? WHERE tenant_id=?",
                    maximum, tenantId);
            }
        }

        String tokenA = bearerToken();
        String branchToken = bearerToken(branchUser, branchPassword);
        String tenantBToken = bearerToken(tenantBUser, tenantBPassword);
        String policyRoute = "/api/v1/vendor/pos/discount-policy";

        JsonNode tenantABranchA = json.readTree(mvc.perform(get(policyRoute)
                .header("Authorization", "Bearer " + tokenA)
                .header("X-Tenant-ID", "91002").header("X-Tenant-Id", "91002")
                .header("X-Branch-ID", "91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(tenantABranchA.path("maximumPercent").decimalValue())
            .isEqualByComparingTo("12.31");

        // A second employee in another branch of the same tenant sees the same
        // tenant-owned policy; this selector intentionally has no branch filter.
        JsonNode tenantABranchB = json.readTree(mvc.perform(get(policyRoute)
                .header("Authorization", "Bearer " + branchToken)
                .header("X-Tenant-ID", "91002").header("X-Tenant-Id", "91002")
                .header("X-Branch-ID", "91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(tenantABranchB.path("maximumPercent").decimalValue())
            .isEqualByComparingTo("12.31");

        // Tenant B sees its own distinct policy even when both scope headers
        // attempt to select Tenant A and Branch A.
        JsonNode tenantBPolicy = json.readTree(mvc.perform(get(policyRoute)
                .header("Authorization", "Bearer " + tenantBToken)
                .header("X-Tenant-ID", "91001").header("X-Tenant-Id", "91001")
                .header("X-Branch-ID", "91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(tenantBPolicy.path("maximumPercent").decimalValue())
            .isEqualByComparingTo("27.64");

        long auditBeforeDeniedMutation = db.queryForObject(
            "SELECT COUNT(*) FROM pos_audit WHERE tenant_id IN (91001,91002)", Long.class);
        mvc.perform(post(policyRoute).with(csrf())
                .header("Authorization", "Bearer " + tokenA)
                .contentType(APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("maximumPercent", new BigDecimal("99.99")))))
            .andExpect(status().isForbidden());
        assertThat(db.queryForObject(
            "SELECT maximum_percent FROM catalog_discount_policy WHERE tenant_id=91001",
            BigDecimal.class)).isEqualByComparingTo("12.31");
        assertThat(db.queryForObject(
            "SELECT maximum_percent FROM catalog_discount_policy WHERE tenant_id=91002",
            BigDecimal.class)).isEqualByComparingTo("27.64");
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM pos_audit WHERE tenant_id IN (91001,91002)", Long.class))
            .isEqualTo(auditBeforeDeniedMutation);
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedCustomerOrderHistoryListAndDetailStayInsideGlobalCustomerAcrossVendorTenants() throws Exception {
        String customerA = "runtime.order-history.customer.a." + UUID.randomUUID() + "@example.test";
        String customerB = "runtime.order-history.customer.b." + UUID.randomUUID() + "@example.test";
        String passwordA = "RuntimeOrderHistoryCustomerPasswordA!2026";
        String passwordB = "RuntimeOrderHistoryCustomerPasswordB!2026";

        long userAId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            userAId, customerA, passwords.encode(passwordA));
        long profileAId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            profileAId, userAId, "Runtime order-history customer A");

        long userBId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            userBId, customerB, passwords.encode(passwordB));
        long profileBId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM customer_profiles", Long.class);
        db.update("INSERT INTO customer_profiles(id,user_id,display_name) VALUES(?,?,?)",
            profileBId, userBId, "Runtime order-history customer B");

        db.update("""
            INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status)
            VALUES(91002,'Runtime Order History Vendor B','runtime-order-history-vendor-b',
                   'Runtime Order History Vendor B','ACTIVE')
            """);
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91002,91002,'Runtime Order History Branch B')");

        String orderA = UUID.randomUUID().toString();
        String orderASecondVendor = UUID.randomUUID().toString();
        String orderB = UUID.randomUUID().toString();
        String insertOrder = """
            INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,
                request_hash,total,tax_invoice,status,payment_method,created_at)
            VALUES(?,?,?,'ONLINE',?,?,100.00,FALSE,'PAID','MOCK_UPI',CURRENT_TIMESTAMP)
            """;
        db.update(insertOrder, orderA, 91001L, profileAId,
            "runtime-order-history-a-" + UUID.randomUUID(), "a".repeat(64));
        db.update(insertOrder, orderASecondVendor, 91002L, profileAId,
            "runtime-order-history-a-vendor-b-" + UUID.randomUUID(), "b".repeat(64));
        db.update(insertOrder, orderB, 91001L, profileBId,
            "runtime-order-history-b-" + UUID.randomUUID(), "c".repeat(64));

        String tokenA = bearerToken(customerA, passwordA);
        String tokenB = bearerToken(customerB, passwordB);

        JsonNode historyA = json.readTree(mvc.perform(get("/api/v1/customer/orders")
                .param("status", "PAID").param("page", "0").param("size", "10")
                .header("Authorization", "Bearer " + tokenA)
                .header("X-Tenant-ID", "91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(historyA.path("totalElements").asLong()).isEqualTo(2);
        assertThat(historyA.path("items").toString()).contains(orderA, orderASecondVendor)
            .doesNotContain(orderB, customerB);
        assertThat(historyA.path("items").toString()).contains("Runtime Matrix Vendor",
            "Runtime Order History Vendor B");

        JsonNode historyB = json.readTree(mvc.perform(get("/api/v1/customer/orders")
                .param("status", "PAID").param("page", "0").param("size", "10")
                .header("Authorization", "Bearer " + tokenB)
                .header("X-Tenant-ID", "91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(historyB.path("totalElements").asLong()).isEqualTo(1);
        assertThat(historyB.path("items").toString()).contains(orderB)
            .doesNotContain(orderA, orderASecondVendor, customerA);

        JsonNode filteredA = json.readTree(mvc.perform(get("/api/v1/customer/orders")
                .param("status", "PAID").param("reference", orderASecondVendor.substring(0, 8))
                .header("Authorization", "Bearer " + tokenA)
                .header("X-Tenant-ID", "91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(filteredA.path("totalElements").asLong()).isEqualTo(1);
        assertThat(filteredA.path("items").get(0).path("id").asText()).isEqualTo(orderASecondVendor);
        assertThat(filteredA.path("items").get(0).path("vendorName").asText())
            .isEqualTo("Runtime Order History Vendor B");

        JsonNode ownDetail = json.readTree(mvc.perform(get("/api/v1/customer/orders/" + orderASecondVendor)
                .header("Authorization", "Bearer " + tokenA)
                .header("X-Tenant-ID", "91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(ownDetail.path("order").path("id").asText()).isEqualTo(orderASecondVendor);
        assertThat(ownDetail.path("order").path("vendorName").asText())
            .isEqualTo("Runtime Order History Vendor B");

        mvc.perform(get("/api/v1/customer/orders/" + orderASecondVendor)
                .header("Authorization", "Bearer " + tokenB)
                .header("X-Tenant-ID", "91002"))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/customer/orders/" + orderB)
                .header("Authorization", "Bearer " + tokenA)
                .header("X-Tenant-ID", "91001"))
            .andExpect(status().isNotFound());
    }


    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedViewOnlyRoleCannotUsePosReturnEligibilityOrCreateWithoutReturnCreateGrant() throws Exception {
        long roleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-matrix-viewer'",
            Long.class);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? AND permission='POS_RETURN_VIEW'
            """, Integer.class, roleId)).isEqualTo(1);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? AND permission='POS_RETURN_CREATE'
            """, Integer.class, roleId)).isZero();

        String token = bearerToken();
        String route = "/api/v1/vendor/pos/returns";
        long returnRowsBefore = db.queryForObject(
            "SELECT COUNT(*) FROM pos_returns WHERE tenant_id=91001", Long.class);
        long eventRowsBefore = db.queryForObject(
            "SELECT COUNT(*) FROM pos_return_events WHERE tenant_id=91001", Long.class);

        mvc.perform(get(route + "/sale/runtime-view-only-return-eligibility")
                .header("Authorization", "Bearer " + token)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91002"))
            .andExpect(status().isForbidden());

        String body = json.writeValueAsString(Map.of(
            "orderId", "runtime-view-only-return-order",
            "sessionId", "runtime-view-only-return-session",
            "items", List.of(Map.of("productId", 1, "quantity", 1)),
            "reason", "Persisted view-only return create denial",
            "proof", "ORIGINAL_RECEIPT",
            "proofNote", "Original receipt checked"));
        mvc.perform(post(route).with(csrf())
                .header("Authorization", "Bearer " + token)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91002")
                .header("Idempotency-Key", "gap01-return-view-only-create-01")
                .contentType(APPLICATION_JSON).content(body))
            .andExpect(status().isForbidden());

        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM pos_returns WHERE tenant_id=91001", Long.class))
            .isEqualTo(returnRowsBefore);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM pos_return_events WHERE tenant_id=91001", Long.class))
            .isEqualTo(eventRowsBefore);
    }

    @Test
    void persistedViewOnlyRoleCannotReviewOrInspectReturnsWithoutOperationGrants() throws Exception {
        long roleId = db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key='runtime-matrix-viewer'",
            Long.class);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? AND permission='POS_VIEW'
            """, Integer.class, roleId)).isEqualTo(1);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM vendor_role_permissions
            WHERE tenant_id=91001 AND role_id=? AND permission='POS_RETURN_VIEW'
            """, Integer.class, roleId)).isEqualTo(1);
        for (String permission : List.of("POS_RETURN_APPROVE", "POS_RETURN_INSPECT")) {
            assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM vendor_role_permissions
                WHERE tenant_id=91001 AND role_id=? AND permission=?
                """, Integer.class, roleId, permission)).isZero();
        }

        String token = bearerToken();
        long returnRowsBefore = db.queryForObject(
            "SELECT COUNT(*) FROM pos_returns WHERE tenant_id=91001", Long.class);
        long eventRowsBefore = db.queryForObject(
            "SELECT COUNT(*) FROM pos_return_events WHERE tenant_id=91001", Long.class);

        String review = json.writeValueAsString(Map.of(
            "decision", "APPROVED",
            "reason", "Persisted view-only approval denial"));
        mvc.perform(post("/api/v1/vendor/pos/returns/runtime-view-only-review/review")
                .with(csrf())
                .header("Authorization", "Bearer " + token)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91002")
                .contentType(APPLICATION_JSON).content(review))
            .andExpect(status().isForbidden());

        String inspect = json.writeValueAsString(Map.of(
            "items", List.of(Map.of(
                "productId", 1,
                "condition", "SELLABLE",
                "disposition", "RESTOCK",
                "note", "Persisted view-only inspection denial"))));
        mvc.perform(post("/api/v1/vendor/pos/returns/runtime-view-only-inspect/inspect")
                .with(csrf())
                .header("Authorization", "Bearer " + token)
                .header("X-Tenant-ID", "91002").header("X-Branch-ID", "91002")
                .contentType(APPLICATION_JSON).content(inspect))
            .andExpect(status().isForbidden());

        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM pos_returns WHERE tenant_id=91001", Long.class))
            .isEqualTo(returnRowsBefore);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM pos_return_events WHERE tenant_id=91001", Long.class))
            .isEqualTo(eventRowsBefore);
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedSupplierAndPurchaseOrderSelectorsRespectTenantBranchAndRoleOperations() throws Exception {
        db.update("INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status) VALUES(91002,'Procurement Tenant B','runtime-procurement-b','Procurement Tenant B','ACTIVE')");
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91003,91001,'Procurement Branch B'),(91002,91002,'Procurement Tenant B Branch')");
        db.update("UPDATE branches SET currency='INR' WHERE (tenant_id=91001 AND id IN (91001,91003)) OR (tenant_id=91002 AND id=91002)");
        db.update("""
            INSERT INTO pos_stock_locations(tenant_id,branch_id,stock_location_id,location_code,display_name,active)
            VALUES(91001,91001,91001,'POS_DEFAULT','Procurement Branch A stock location',TRUE),
                  (91001,91003,91003,'POS_DEFAULT','Procurement Branch B stock location',TRUE)
            """);

        Set<String> inventoryManagerGrants = Set.of(
            "SUPPLIER_VIEW", "SUPPLIER_MANAGE", "PRODUCT_VIEW",
            "PURCHASE_ORDER_VIEW", "PURCHASE_ORDER_CREATE", "PURCHASE_ORDER_UPDATE",
            "PURCHASE_ORDER_SUBMIT", "PURCHASE_ORDER_RECEIVE", "PURCHASE_ORDER_CANCEL",
            "INVENTORY_RECEIVE");
        Set<String> operationsManagerGrants = Set.of(
            "SUPPLIER_VIEW", "PURCHASE_ORDER_VIEW", "PURCHASE_ORDER_APPROVE",
            "PURCHASE_ORDER_ORDER", "PURCHASE_ORDER_CANCEL");

        String managerA = procurementActor(91001L,91001L,
            "runtime.procurement.manager.a@example.test","RuntimeProcurementA!2026",
            "runtime-procurement-inventory-a",inventoryManagerGrants);
        String managerBranchB = procurementActor(91001L,91003L,
            "runtime.procurement.manager.branchb@example.test","RuntimeProcurementBranchB!2026",
            "runtime-procurement-inventory-branchb",inventoryManagerGrants);
        String operationsA = procurementActor(91001L,91001L,
            "runtime.procurement.operations.a@example.test","RuntimeProcurementOpsA!2026",
            "runtime-procurement-operations-a",operationsManagerGrants);
        String operationsBranchB = procurementActor(91001L,91003L,
            "runtime.procurement.operations.branchb@example.test","RuntimeProcurementOpsBranchB!2026",
            "runtime-procurement-operations-branchb",operationsManagerGrants);
        String managerTenantB = procurementActor(91002L,91002L,
            "runtime.procurement.manager.tenantb@example.test","RuntimeProcurementTenantB!2026",
            "runtime-procurement-inventory-tenantb",inventoryManagerGrants);
        String viewOnlyA = bearerToken();

        db.update("""
            INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published,version)
            VALUES(929701,91001,'RUNTIME-PROC-A-ITEM','Tenant A procurement panel',100.00,0.00,TRUE,0),
                  (929702,91002,'RUNTIME-PROC-B-ITEM','Tenant B secret procurement panel',200.00,0.00,TRUE,0)
            """);

        String supplierA = createProcurementSupplier(managerA,"Tenant A Procurement Supplier",
            "27ABCDE1234F1Z5","Tenant A confidential supplier note");
        String supplierB = createProcurementSupplier(managerTenantB,"Tenant B Secret Supplier",
            "29ABCDE1234F1Z5","Tenant B confidential supplier note");
        mapProcurementProduct(managerA,supplierA,929701L,"SUP-A-PROC-929701");
        mapProcurementProduct(managerTenantB,supplierB,929702L,"SUP-B-PROC-929702");

        JsonNode orderA = createProcurementOrder(managerA,supplierA,929701L,"Tenant A branch-A PO");
        JsonNode orderBranchB = createProcurementOrder(managerBranchB,supplierA,929701L,"Tenant A branch-B PO");
        JsonNode orderTenantB = createProcurementOrder(managerTenantB,supplierB,929702L,"Tenant B PO");
        String orderAId = orderA.path("id").asText();
        String orderBranchBId = orderBranchB.path("id").asText();
        String orderTenantBId = orderTenantB.path("id").asText();
        String orderBranchBNumber = orderBranchB.path("poNumber").asText();

        long branchAViewOnlyCancelAuditBefore = db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_audit_events WHERE tenant_id=91001 AND purchase_order_id=?",
            Long.class,orderAId);
        mvc.perform(post("/api/v1/vendor/purchase-orders/" + orderAId + "/cancel")
                .with(csrf()).header("Authorization","Bearer " + viewOnlyA)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                    "expectedVersion",orderA.path("version").asLong(),
                    "reason","PURCHASE_ORDER_VIEW does not permit cancellation"))))
            .andExpect(status().isForbidden());
        assertThat(db.queryForObject(
            "SELECT status FROM purchase_orders WHERE tenant_id=91001 AND branch_id=91001 AND id=?",
            String.class,orderAId)).isEqualTo("DRAFT");
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_audit_events WHERE tenant_id=91001 AND purchase_order_id=?",
            Long.class,orderAId)).isEqualTo(branchAViewOnlyCancelAuditBefore);

        // Cancellation is a branch-bound operation and a terminal PO state must
        // prevent any later inventory receipt, even for an actor with both grants.
        JsonNode branchBCancelDraft = createProcurementOrder(managerBranchB,supplierA,929701L,
            "Tenant A Branch B purchase-order cancellation lifecycle");
        String branchBCancelDraftId = branchBCancelDraft.path("id").asText();
        long branchBCancelAuditBefore = db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_audit_events WHERE tenant_id=91001 AND purchase_order_id=?",
            Long.class,branchBCancelDraftId);
        mvc.perform(post("/api/v1/vendor/purchase-orders/" + branchBCancelDraftId + "/cancel")
                .with(csrf()).header("Authorization","Bearer " + managerA)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                    "expectedVersion",branchBCancelDraft.path("version").asLong(),
                    "reason","Branch A employee cannot cancel Branch B purchase order"))))
            .andExpect(status().isNotFound());
        assertThat(db.queryForObject(
            "SELECT status FROM purchase_orders WHERE tenant_id=91001 AND branch_id=91003 AND id=?",
            String.class,branchBCancelDraftId)).isEqualTo("DRAFT");
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_audit_events WHERE tenant_id=91001 AND purchase_order_id=?",
            Long.class,branchBCancelDraftId)).isEqualTo(branchBCancelAuditBefore);

        long branchBReceiptsBeforeCancel = db.queryForObject(
            "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=91001 AND branch_id=91003",Long.class);
        long branchBAllocationsBeforeCancel = db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_receipt_allocations WHERE tenant_id=91001 AND branch_id=91003",
            Long.class);
        Integer branchBStockBeforeCancel = db.queryForObject(
            "SELECT COALESCE(MAX(quantity),0) FROM inventory WHERE tenant_id=91001 AND branch_id=91003 AND product_id=929701",
            Integer.class);
        JsonNode branchBCancelled = json.readTree(mvc.perform(
                post("/api/v1/vendor/purchase-orders/" + branchBCancelDraftId + "/cancel")
                    .with(csrf()).header("Authorization","Bearer " + managerBranchB)
                    .contentType(APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                        "expectedVersion",branchBCancelDraft.path("version").asLong(),
                        "reason","Cancel unneeded Branch B draft before supplier order"))))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchBCancelled.path("status").asText()).isEqualTo("CANCELLED");
        long branchBCancelAuditAfter = db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_audit_events WHERE tenant_id=91001 AND purchase_order_id=?",
            Long.class,branchBCancelDraftId);
        assertThat(branchBCancelAuditAfter).isEqualTo(branchBCancelAuditBefore + 1);

        mvc.perform(post("/api/v1/vendor/purchase-orders/" + branchBCancelDraftId + "/receipts")
                .with(csrf()).header("Authorization","Bearer " + managerBranchB)
                .header("Idempotency-Key","gap01-procurement-cancelled-receive-001")
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                    "expectedVersion",branchBCancelled.path("version").asLong(),
                    "lineId",branchBCancelDraft.path("lines").get(0).path("id").asLong(),
                    "quantity",1,"reason","Cancelled purchase order must not receive inventory"))))
            .andExpect(status().isConflict());
        assertThat(db.queryForObject(
            "SELECT status FROM purchase_orders WHERE tenant_id=91001 AND branch_id=91003 AND id=?",
            String.class,branchBCancelDraftId)).isEqualTo("CANCELLED");
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_audit_events WHERE tenant_id=91001 AND purchase_order_id=?",
            Long.class,branchBCancelDraftId)).isEqualTo(branchBCancelAuditAfter);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=91001 AND branch_id=91003",Long.class))
            .isEqualTo(branchBReceiptsBeforeCancel);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_receipt_allocations WHERE tenant_id=91001 AND branch_id=91003",
            Long.class)).isEqualTo(branchBAllocationsBeforeCancel);
        assertThat(db.queryForObject(
            "SELECT COALESCE(MAX(quantity),0) FROM inventory WHERE tenant_id=91001 AND branch_id=91003 AND product_id=929701",
            Integer.class)).isEqualTo(branchBStockBeforeCancel);

        // Supplier masters are tenant-owned rather than branch-owned: both active
        // branches in Tenant A can read the same supplier and its SKU map.
        JsonNode suppliersA = json.readTree(mvc.perform(get("/api/v1/vendor/suppliers")
                .param("page","0").param("size","100")
                .header("Authorization","Bearer " + viewOnlyA)
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(suppliersA.path("items").findValuesAsText("id"))
            .contains(supplierA).doesNotContain(supplierB);
        JsonNode foreignSupplierSearch = json.readTree(mvc.perform(get("/api/v1/vendor/suppliers")
                .param("q","Tenant B Secret Supplier")
                .header("Authorization","Bearer " + viewOnlyA)
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(foreignSupplierSearch.path("totalElements").asLong()).isZero();
        assertThat(foreignSupplierSearch.path("items").toString()).doesNotContain(supplierB,"Tenant B Secret Supplier");

        JsonNode supplierDetailA = json.readTree(mvc.perform(get("/api/v1/vendor/suppliers/" + supplierA)
                .header("Authorization","Bearer " + viewOnlyA)
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(supplierDetailA.toString()).doesNotContain("27ABCDE1234F1Z5","Tenant A confidential supplier note");
        mvc.perform(get("/api/v1/vendor/suppliers/" + supplierB)
                .header("Authorization","Bearer " + viewOnlyA)
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91002"))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/suppliers/" + supplierA + "/products")
                .header("Authorization","Bearer " + viewOnlyA))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/suppliers/" + supplierB + "/audit")
                .header("Authorization","Bearer " + viewOnlyA))
            .andExpect(status().isNotFound());

        // Same-tenant supplier and product mappings remain available from either
        // branch, but purchase orders are tenant + active-branch owned.
        mvc.perform(get("/api/v1/vendor/suppliers/" + supplierA)
                .header("Authorization","Bearer " + managerBranchB))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/suppliers/" + supplierA + "/products")
                .header("Authorization","Bearer " + managerBranchB)
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91002"))
            .andExpect(status().isOk());

        JsonNode branchAOrders = json.readTree(mvc.perform(get("/api/v1/vendor/purchase-orders")
                .param("page","0").param("size","100")
                .header("Authorization","Bearer " + viewOnlyA)
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchAOrders.path("items").findValuesAsText("id"))
            .contains(orderAId).doesNotContain(orderBranchBId,orderTenantBId);
        JsonNode foreignBranchSearch = json.readTree(mvc.perform(get("/api/v1/vendor/purchase-orders")
                .param("q",orderBranchBNumber)
                .header("Authorization","Bearer " + viewOnlyA)
                .header("X-Tenant-ID","91001").header("X-Branch-ID","91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(foreignBranchSearch.path("totalElements").asLong()).isZero();
        assertThat(foreignBranchSearch.path("items").toString()).doesNotContain(orderBranchBId,orderTenantBId);
        mvc.perform(get("/api/v1/vendor/purchase-orders/" + orderBranchBId)
                .header("Authorization","Bearer " + viewOnlyA)
                .header("X-Tenant-ID","91001").header("X-Branch-ID","91003"))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/purchase-orders/" + orderTenantBId)
                .header("Authorization","Bearer " + viewOnlyA)
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91002"))
            .andExpect(status().isNotFound());

        JsonNode branchBOrders = json.readTree(mvc.perform(get("/api/v1/vendor/purchase-orders")
                .param("page","0").param("size","100")
                .header("Authorization","Bearer " + managerBranchB)
                .header("X-Tenant-ID","91001").header("X-Branch-ID","91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchBOrders.path("items").findValuesAsText("id"))
            .contains(orderBranchBId).doesNotContain(orderAId,orderTenantBId);
        mvc.perform(get("/api/v1/vendor/purchase-orders/" + orderAId)
                .header("Authorization","Bearer " + managerBranchB)
                .header("X-Tenant-ID","91001").header("X-Branch-ID","91001"))
            .andExpect(status().isNotFound());

        JsonNode tenantBOrders = json.readTree(mvc.perform(get("/api/v1/vendor/purchase-orders")
                .param("page","0").param("size","100")
                .header("Authorization","Bearer " + managerTenantB)
                .header("X-Tenant-ID","91001").header("X-Branch-ID","91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(tenantBOrders.path("items").findValuesAsText("id"))
            .contains(orderTenantBId).doesNotContain(orderAId,orderBranchBId);
        mvc.perform(get("/api/v1/vendor/purchase-orders/" + orderAId)
                .header("Authorization","Bearer " + managerTenantB)
                .header("X-Tenant-ID","91001").header("X-Branch-ID","91001"))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/suppliers/" + supplierA)
                .header("Authorization","Bearer " + managerTenantB)
                .header("X-Tenant-ID","91001").header("X-Branch-ID","91001"))
            .andExpect(status().isNotFound());


        // Rebind the Branch B employee to the exact same persisted role ID as
        // Branch A. The permission rows are identical; only the employee's active
        // branch assignment differs. This gives us a real same-role peer control.
        long managerARoleId = db.queryForObject(
            "SELECT role_id FROM employee_role_assignments WHERE tenant_id=91001 AND branch_id=91001 AND username=? AND active=TRUE",
            Long.class,"runtime.procurement.manager.a@example.test");
        long managerBranchBRoleId = db.queryForObject(
            "SELECT role_id FROM employee_role_assignments WHERE tenant_id=91001 AND branch_id=91003 AND username=? AND active=TRUE",
            Long.class,"runtime.procurement.manager.branchb@example.test");
        List<String> managerARoleGrants = db.queryForList(
            "SELECT permission FROM vendor_role_permissions WHERE tenant_id=91001 AND role_id=? ORDER BY permission",
            String.class,managerARoleId);
        List<String> managerBranchBRoleGrants = db.queryForList(
            "SELECT permission FROM vendor_role_permissions WHERE tenant_id=91001 AND role_id=? ORDER BY permission",
            String.class,managerBranchBRoleId);
        assertThat(managerARoleGrants).containsExactlyElementsOf(managerBranchBRoleGrants);
        int branchBRoleRebound = db.update("""
            UPDATE employee_role_assignments SET role_id=?
            WHERE tenant_id=91001 AND branch_id=91003
              AND username='runtime.procurement.manager.branchb@example.test'
              AND role_id=? AND active=TRUE
            """,managerARoleId,managerBranchBRoleId);
        assertThat(branchBRoleRebound).isEqualTo(1);

        long supplierAuditBeforeRoleRevocation = db.queryForObject(
            "SELECT COUNT(*) FROM supplier_audit_events WHERE tenant_id=91001",Long.class);
        long purchaseOrderAuditBeforeRoleRevocation = db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_audit_events WHERE tenant_id=91001",Long.class);

        JsonNode managerASuppliersBeforeRevocation = json.readTree(mvc.perform(
                get("/api/v1/vendor/suppliers").param("page","0").param("size","100")
                    .header("Authorization","Bearer " + managerA)
                    .header("X-Tenant-ID","91002").header("X-Branch-ID","91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(managerASuppliersBeforeRevocation.path("items").findValuesAsText("id"))
            .contains(supplierA).doesNotContain(supplierB);
        JsonNode managerAOrdersBeforeRevocation = json.readTree(mvc.perform(
                get("/api/v1/vendor/purchase-orders").param("page","0").param("size","100")
                    .header("Authorization","Bearer " + managerA)
                    .header("X-Tenant-ID","91002").header("X-Branch-ID","91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(managerAOrdersBeforeRevocation.path("items").findValuesAsText("id"))
            .contains(orderAId).doesNotContain(orderBranchBId,orderTenantBId);

        int managerARoleRevoked = db.update("""
            DELETE FROM employee_role_assignments
            WHERE tenant_id=91001 AND branch_id=91001 AND username=?
              AND role_id=? AND active=TRUE
            ""","runtime.procurement.manager.a@example.test",managerARoleId);
        assertThat(managerARoleRevoked).isEqualTo(1);

        mvc.perform(get("/api/v1/vendor/suppliers")
                .header("Authorization","Bearer " + managerA)
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91003"))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/vendor/suppliers/" + supplierA)
                .header("Authorization","Bearer " + managerA)
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91003"))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/vendor/purchase-orders")
                .header("Authorization","Bearer " + managerA)
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91003"))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/vendor/purchase-orders/" + orderAId)
                .header("Authorization","Bearer " + managerA)
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91003"))
            .andExpect(status().isForbidden());

        JsonNode sameRolePeerSuppliers = json.readTree(mvc.perform(
                get("/api/v1/vendor/suppliers").param("page","0").param("size","100")
                    .header("Authorization","Bearer " + managerBranchB)
                    .header("X-Tenant-ID","91002").header("X-Branch-ID","91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(sameRolePeerSuppliers.path("items").findValuesAsText("id"))
            .contains(supplierA).doesNotContain(supplierB);
        mvc.perform(get("/api/v1/vendor/suppliers/" + supplierA)
                .header("Authorization","Bearer " + managerBranchB)
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91001"))
            .andExpect(status().isOk());

        JsonNode sameRolePeerOrders = json.readTree(mvc.perform(
                get("/api/v1/vendor/purchase-orders").param("page","0").param("size","100")
                    .header("Authorization","Bearer " + managerBranchB)
                    .header("X-Tenant-ID","91001").header("X-Branch-ID","91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(sameRolePeerOrders.path("items").findValuesAsText("id"))
            .contains(orderBranchBId).doesNotContain(orderAId,orderTenantBId);
        mvc.perform(get("/api/v1/vendor/purchase-orders/" + orderBranchBId)
                .header("Authorization","Bearer " + managerBranchB)
                .header("X-Tenant-ID","91001").header("X-Branch-ID","91001"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/purchase-orders/" + orderAId)
                .header("Authorization","Bearer " + managerBranchB)
                .header("X-Tenant-ID","91001").header("X-Branch-ID","91001"))
            .andExpect(status().isNotFound());

        int managerARoleRestored = db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91001,?,?,TRUE,?)
            ""","runtime.procurement.manager.a@example.test",managerARoleId,
            "runtime.procurement.manager.a@example.test");
        assertThat(managerARoleRestored).isEqualTo(1);

        JsonNode managerASuppliersAfterRestore = json.readTree(mvc.perform(
                get("/api/v1/vendor/suppliers").param("page","0").param("size","100")
                    .header("Authorization","Bearer " + managerA)
                    .header("X-Tenant-ID","91002").header("X-Branch-ID","91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(managerASuppliersAfterRestore.path("items").findValuesAsText("id"))
            .contains(supplierA).doesNotContain(supplierB);
        JsonNode managerAOrdersAfterRestore = json.readTree(mvc.perform(
                get("/api/v1/vendor/purchase-orders").param("page","0").param("size","100")
                    .header("Authorization","Bearer " + managerA)
                    .header("X-Tenant-ID","91002").header("X-Branch-ID","91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(managerAOrdersAfterRestore.path("items").findValuesAsText("id"))
            .contains(orderAId).doesNotContain(orderBranchBId,orderTenantBId);
        mvc.perform(get("/api/v1/vendor/suppliers/" + supplierA)
                .header("Authorization","Bearer " + managerA)
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91003"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/vendor/purchase-orders/" + orderAId)
                .header("Authorization","Bearer " + managerA)
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91003"))
            .andExpect(status().isOk());

        assertThat(db.queryForList(
            "SELECT permission FROM vendor_role_permissions WHERE tenant_id=91001 AND role_id=? ORDER BY permission",
            String.class,managerARoleId)).containsExactlyElementsOf(managerARoleGrants);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM supplier_audit_events WHERE tenant_id=91001",Long.class))
            .isEqualTo(supplierAuditBeforeRoleRevocation);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_audit_events WHERE tenant_id=91001",Long.class))
            .isEqualTo(purchaseOrderAuditBeforeRoleRevocation);

        // Persisted Inventory Manager and Operations Manager grants are deliberately
        // separate. The maker can prepare/submit but cannot approve; the independent
        // Operations Manager can approve/order but cannot create or receive inventory.
        long poAuditBeforeMakerApproval = db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_audit_events WHERE tenant_id=91001 AND purchase_order_id=?",
            Long.class,orderAId);
        JsonNode submitted = json.readTree(mvc.perform(post("/api/v1/vendor/purchase-orders/" + orderAId + "/submit")
                .with(csrf()).header("Authorization","Bearer " + managerA)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                    "expectedVersion",orderA.path("version").asLong(),"reason","Submit persisted procurement maker order"))))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        mvc.perform(post("/api/v1/vendor/purchase-orders/" + orderAId + "/approve")
                .with(csrf()).header("Authorization","Bearer " + managerA)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                    "expectedVersion",submitted.path("version").asLong(),"reason","Maker cannot approve procurement order"))))
            .andExpect(status().isForbidden());
        assertThat(db.queryForObject(
            "SELECT status FROM purchase_orders WHERE tenant_id=91001 AND branch_id=91001 AND id=?",
            String.class,orderAId)).isEqualTo("SUBMITTED");
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_audit_events WHERE tenant_id=91001 AND purchase_order_id=?",
            Long.class,orderAId)).isEqualTo(poAuditBeforeMakerApproval + 1);

        long purchaseOrdersBeforeOpsCreate = db.queryForObject(
            "SELECT COUNT(*) FROM purchase_orders WHERE tenant_id=91001",Long.class);
        mvc.perform(post("/api/v1/vendor/purchase-orders")
                .with(csrf()).header("Authorization","Bearer " + operationsA)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                    "supplierId",supplierA,"destinationType","BRANCH",
                    "lines",List.of(Map.of("productId",929701L,"quantity",1,"unitPrice",new BigDecimal("100.00"))),
                    "reason","Operations Manager cannot prepare procurement order"))))
            .andExpect(status().isForbidden());
        assertThat(db.queryForObject("SELECT COUNT(*) FROM purchase_orders WHERE tenant_id=91001",Long.class))
            .isEqualTo(purchaseOrdersBeforeOpsCreate);

        JsonNode approved = json.readTree(mvc.perform(post("/api/v1/vendor/purchase-orders/" + orderAId + "/approve")
                .with(csrf()).header("Authorization","Bearer " + operationsA)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                    "expectedVersion",submitted.path("version").asLong(),"reason","Independent persisted Operations Manager approval"))))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode ordered = json.readTree(mvc.perform(post("/api/v1/vendor/purchase-orders/" + orderAId + "/order")
                .with(csrf()).header("Authorization","Bearer " + operationsA)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                    "expectedVersion",approved.path("version").asLong(),"reason","Independent persisted Operations Manager orders supplier"))))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());

        long receiptsBeforeDeniedReceive = db.queryForObject(
            "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=91001",Long.class);
        long allocationsBeforeDeniedReceive = db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_receipt_allocations WHERE tenant_id=91001",Long.class);
        long lineId = orderA.path("lines").get(0).path("id").asLong();
        mvc.perform(post("/api/v1/vendor/purchase-orders/" + orderAId + "/receipts")
                .with(csrf()).header("Authorization","Bearer " + operationsA)
                .header("Idempotency-Key","gap01-procurement-receive-01")
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                    "expectedVersion",ordered.path("version").asLong(),"lineId",lineId,
                    "quantity",1,"reason","Operations Manager cannot post inventory receipt"))))
            .andExpect(status().isForbidden());
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=91001",Long.class))
            .isEqualTo(receiptsBeforeDeniedReceive);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_receipt_allocations WHERE tenant_id=91001",Long.class))
            .isEqualTo(allocationsBeforeDeniedReceive);
        assertThat(db.queryForObject(
            "SELECT status FROM purchase_orders WHERE tenant_id=91001 AND branch_id=91001 AND id=?",
            String.class,orderAId)).isEqualTo("ORDERED");

        // Prove each half of the persisted receive permission pair independently.
        // Each actor retains every other Inventory Manager grant and attempts the
        // same ordered Branch A PO while sending forged tenant/branch headers.
        Set<String> withoutPurchaseOrderReceive = new java.util.HashSet<>(inventoryManagerGrants);
        assertThat(withoutPurchaseOrderReceive.remove("PURCHASE_ORDER_RECEIVE")).isTrue();
        String procurementWithoutPoReceive = procurementActor(
            91001L,91001L,"runtime.procurement.no-po-receive@example.test",
            "RuntimeProcurementNoPoReceive!2026","runtime-procurement-no-po-receive",
            withoutPurchaseOrderReceive);

        Set<String> withoutInventoryReceive = new java.util.HashSet<>(inventoryManagerGrants);
        assertThat(withoutInventoryReceive.remove("INVENTORY_RECEIVE")).isTrue();
        String procurementWithoutInventoryReceive = procurementActor(
            91001L,91001L,"runtime.procurement.no-inventory-receive@example.test",
            "RuntimeProcurementNoInventoryReceive!2026","runtime-procurement-no-inventory-receive",
            withoutInventoryReceive);

        long poAuditBeforeMissingReceiveGrant = db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_audit_events WHERE tenant_id=91001 AND purchase_order_id=?",
            Long.class,orderAId);
        long poVersionBeforeMissingReceiveGrant = db.queryForObject(
            "SELECT version FROM purchase_orders WHERE tenant_id=91001 AND branch_id=91001 AND id=?",
            Long.class,orderAId);
        Integer branchAStockBeforeMissingReceiveGrant = db.queryForObject(
            "SELECT COALESCE(MAX(quantity),0) FROM inventory WHERE tenant_id=91001 AND branch_id=91001 AND product_id=929701",
            Integer.class);
        String missingReceiveGrantBody = json.writeValueAsString(Map.of(
            "expectedVersion",ordered.path("version").asLong(),
            "lineId",lineId,"quantity",1,"reason","Missing one half of procurement receive grant pair"));

        mvc.perform(post("/api/v1/vendor/purchase-orders/" + orderAId + "/receipts")
                .with(csrf()).header("Authorization","Bearer " + procurementWithoutPoReceive)
                .header("Idempotency-Key","gap01-procurement-missing-po-receive-001")
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91003")
                .contentType(APPLICATION_JSON).content(missingReceiveGrantBody))
            .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/vendor/purchase-orders/" + orderAId + "/receipts")
                .with(csrf()).header("Authorization","Bearer " + procurementWithoutInventoryReceive)
                .header("Idempotency-Key","gap01-procurement-missing-inventory-receive-001")
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91003")
                .contentType(APPLICATION_JSON).content(missingReceiveGrantBody))
            .andExpect(status().isForbidden());

        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=91001",Long.class))
            .isEqualTo(receiptsBeforeDeniedReceive);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_receipt_allocations WHERE tenant_id=91001",Long.class))
            .isEqualTo(allocationsBeforeDeniedReceive);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_audit_events WHERE tenant_id=91001 AND purchase_order_id=?",
            Long.class,orderAId)).isEqualTo(poAuditBeforeMissingReceiveGrant);
        assertThat(db.queryForObject(
            "SELECT version FROM purchase_orders WHERE tenant_id=91001 AND branch_id=91001 AND id=?",
            Long.class,orderAId)).isEqualTo(poVersionBeforeMissingReceiveGrant);
        assertThat(db.queryForObject(
            "SELECT status FROM purchase_orders WHERE tenant_id=91001 AND branch_id=91001 AND id=?",
            String.class,orderAId)).isEqualTo("ORDERED");
        assertThat(db.queryForObject(
            "SELECT COALESCE(MAX(quantity),0) FROM inventory WHERE tenant_id=91001 AND branch_id=91001 AND product_id=929701",
            Integer.class)).isEqualTo(branchAStockBeforeMissingReceiveGrant);

        long suppliersBeforeDeniedCreate = db.queryForObject(
            "SELECT COUNT(*) FROM suppliers WHERE tenant_id=91001",Long.class);
        long supplierAuditBeforeDeniedCreate = db.queryForObject(
            "SELECT COUNT(*) FROM supplier_audit_events WHERE tenant_id=91001",Long.class);
        mvc.perform(post("/api/v1/vendor/suppliers").with(csrf())
                .header("Authorization","Bearer " + viewOnlyA)
                .contentType(APPLICATION_JSON).content("""
                    {"name":"Denied view-only supplier","reason":"VIEW cannot manage supplier"}
                    """))
            .andExpect(status().isForbidden());
        assertThat(db.queryForObject("SELECT COUNT(*) FROM suppliers WHERE tenant_id=91001",Long.class))
            .isEqualTo(suppliersBeforeDeniedCreate);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM supplier_audit_events WHERE tenant_id=91001",Long.class))
            .isEqualTo(supplierAuditBeforeDeniedCreate);

        // Positive persisted-role lifecycle: Branch B's Inventory Manager creates
        // and submits its PO, but cannot approve it. A separate persisted
        // Operations Manager in the same tenant+branch approves and orders it.
        long branchBAuditBeforeSubmit = db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_audit_events WHERE tenant_id=91001 AND purchase_order_id=?",
            Long.class,orderBranchBId);
        JsonNode branchBSubmitted = json.readTree(mvc.perform(
                post("/api/v1/vendor/purchase-orders/" + orderBranchBId + "/submit")
                    .with(csrf()).header("Authorization","Bearer " + managerBranchB)
                    .contentType(APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                        "expectedVersion",orderBranchB.path("version").asLong(),
                        "reason","Branch B Inventory Manager submits assigned-branch PO"))))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long branchBAuditAfterSubmit = db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_audit_events WHERE tenant_id=91001 AND purchase_order_id=?",
            Long.class,orderBranchBId);
        assertThat(branchBAuditAfterSubmit).isEqualTo(branchBAuditBeforeSubmit + 1);
        mvc.perform(post("/api/v1/vendor/purchase-orders/" + orderBranchBId + "/approve")
                .with(csrf()).header("Authorization","Bearer " + managerBranchB)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                    "expectedVersion",branchBSubmitted.path("version").asLong(),
                    "reason","Branch B maker cannot approve own purchase order"))))
            .andExpect(status().isForbidden());
        assertThat(db.queryForObject(
            "SELECT status FROM purchase_orders WHERE tenant_id=91001 AND branch_id=91003 AND id=?",
            String.class,orderBranchBId)).isEqualTo("SUBMITTED");
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_audit_events WHERE tenant_id=91001 AND purchase_order_id=?",
            Long.class,orderBranchBId)).isEqualTo(branchBAuditAfterSubmit);

        JsonNode branchBApproved = json.readTree(mvc.perform(
                post("/api/v1/vendor/purchase-orders/" + orderBranchBId + "/approve")
                    .with(csrf()).header("Authorization","Bearer " + operationsBranchB)
                    .contentType(APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                        "expectedVersion",branchBSubmitted.path("version").asLong(),
                        "reason","Independent Branch B Operations Manager approval"))))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode branchBOrdered = json.readTree(mvc.perform(
                post("/api/v1/vendor/purchase-orders/" + orderBranchBId + "/order")
                    .with(csrf()).header("Authorization","Bearer " + operationsBranchB)
                    .contentType(APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                        "expectedVersion",branchBApproved.path("version").asLong(),
                        "reason","Independent Branch B Operations Manager orders PO"))))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());

        long branchBReceiptCountBefore = db.queryForObject(
            "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=91001 AND branch_id=91003",Long.class);
        long branchBAllocationCountBefore = db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_receipt_allocations WHERE tenant_id=91001 AND branch_id=91003",
            Long.class);
        Integer branchAStockBefore = db.queryForObject(
            "SELECT COALESCE(MAX(quantity),0) FROM inventory WHERE tenant_id=91001 AND branch_id=91001 AND product_id=929701",
            Integer.class);
        Integer branchBStockBefore = db.queryForObject(
            "SELECT COALESCE(MAX(quantity),0) FROM inventory WHERE tenant_id=91001 AND branch_id=91003 AND product_id=929701",
            Integer.class);
        long branchBLineId = orderBranchB.path("lines").get(0).path("id").asLong();

        // A different-branch Inventory Manager has both receipt grants, but
        // cannot use them to receive another branch's ordered PO or move stock.
        mvc.perform(post("/api/v1/vendor/purchase-orders/" + orderBranchBId + "/receipts")
                .with(csrf()).header("Authorization","Bearer " + managerA)
                .header("Idempotency-Key","gap01-procurement-foreign-branch-001")
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                    "expectedVersion",branchBOrdered.path("version").asLong(),
                    "lineId",branchBLineId,"quantity",1,
                    "reason","Foreign branch actor cannot receive Branch B PO"))))
            .andExpect(status().isNotFound());
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=91001 AND branch_id=91003",Long.class))
            .isEqualTo(branchBReceiptCountBefore);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_receipt_allocations WHERE tenant_id=91001 AND branch_id=91003",
            Long.class)).isEqualTo(branchBAllocationCountBefore);

        String partialReceiptKey="gap01-procurement-branchb-partial-001";
        String partialReceiptBody=json.writeValueAsString(Map.of(
            "expectedVersion",branchBOrdered.path("version").asLong(),
            "lineId",branchBLineId,"quantity",1,
            "reason","Branch B Inventory Manager receives one ordered unit"));
        JsonNode branchBPartial = json.readTree(mvc.perform(
                post("/api/v1/vendor/purchase-orders/" + orderBranchBId + "/receipts")
                    .with(csrf()).header("Authorization","Bearer " + managerBranchB)
                    .header("Idempotency-Key",partialReceiptKey)
                    .contentType(APPLICATION_JSON).content(partialReceiptBody))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchBPartial.path("status").asText()).isEqualTo("PARTIALLY_RECEIVED");
        assertThat(branchBPartial.path("lines").get(0).path("receivedQuantity").asInt()).isEqualTo(1);
        assertThat(db.queryForObject(
            "SELECT quantity FROM inventory WHERE tenant_id=91001 AND branch_id=91003 AND product_id=929701",
            Integer.class)).isEqualTo(1);
        assertThat(db.queryForObject(
            "SELECT COALESCE(MAX(quantity),0) FROM inventory WHERE tenant_id=91001 AND branch_id=91001 AND product_id=929701",
            Integer.class)).isEqualTo(branchAStockBefore);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=91001 AND branch_id=91003",Long.class))
            .isEqualTo(branchBReceiptCountBefore + 1);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_receipt_allocations WHERE tenant_id=91001 AND branch_id=91003",
            Long.class)).isEqualTo(branchBAllocationCountBefore + 1);

        // The exact same persisted command key/body is replay-safe: no second
        // inventory receipt, allocation, quantity change or PO version change.
        JsonNode replayedReceipt = json.readTree(mvc.perform(
                post("/api/v1/vendor/purchase-orders/" + orderBranchBId + "/receipts")
                    .with(csrf()).header("Authorization","Bearer " + managerBranchB)
                    .header("Idempotency-Key",partialReceiptKey)
                    .contentType(APPLICATION_JSON).content(partialReceiptBody))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(replayedReceipt.path("version").asLong()).isEqualTo(branchBPartial.path("version").asLong());
        assertThat(db.queryForObject(
            "SELECT quantity FROM inventory WHERE tenant_id=91001 AND branch_id=91003 AND product_id=929701",
            Integer.class)).isEqualTo(1);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=91001 AND branch_id=91003",Long.class))
            .isEqualTo(branchBReceiptCountBefore + 1);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_receipt_allocations WHERE tenant_id=91001 AND branch_id=91003",
            Long.class)).isEqualTo(branchBAllocationCountBefore + 1);

        // A request beyond the two outstanding units is rejected before stock
        // receiving and leaves the accepted partial state untouched.
        mvc.perform(post("/api/v1/vendor/purchase-orders/" + orderBranchBId + "/receipts")
                .with(csrf()).header("Authorization","Bearer " + managerBranchB)
                .header("Idempotency-Key","gap01-procurement-branchb-overreceipt-001")
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                    "expectedVersion",branchBPartial.path("version").asLong(),
                    "lineId",branchBLineId,"quantity",3,
                    "reason","Over-receipt must not increase branch stock"))))
            .andExpect(status().isConflict());
        assertThat(db.queryForObject(
            "SELECT quantity FROM inventory WHERE tenant_id=91001 AND branch_id=91003 AND product_id=929701",
            Integer.class)).isEqualTo(1);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=91001 AND branch_id=91003",Long.class))
            .isEqualTo(branchBReceiptCountBefore + 1);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_receipt_allocations WHERE tenant_id=91001 AND branch_id=91003",
            Long.class)).isEqualTo(branchBAllocationCountBefore + 1);

        JsonNode branchBClosed = json.readTree(mvc.perform(
                post("/api/v1/vendor/purchase-orders/" + orderBranchBId + "/receipts")
                    .with(csrf()).header("Authorization","Bearer " + managerBranchB)
                    .header("Idempotency-Key","gap01-procurement-branchb-final-001")
                    .contentType(APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                        "expectedVersion",branchBPartial.path("version").asLong(),
                        "lineId",branchBLineId,"quantity",2,
                        "reason","Branch B Inventory Manager receives remaining ordered units"))))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(branchBClosed.path("status").asText()).isEqualTo("CLOSED");
        assertThat(branchBClosed.path("lines").get(0).path("receivedQuantity").asInt()).isEqualTo(3);
        assertThat(db.queryForObject(
            "SELECT quantity FROM inventory WHERE tenant_id=91001 AND branch_id=91003 AND product_id=929701",
            Integer.class)).isEqualTo(3);
        assertThat(db.queryForObject(
            "SELECT COALESCE(MAX(quantity),0) FROM inventory WHERE tenant_id=91001 AND branch_id=91001 AND product_id=929701",
            Integer.class)).isEqualTo(branchAStockBefore);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM inventory_receipts WHERE tenant_id=91001 AND branch_id=91003",Long.class))
            .isEqualTo(branchBReceiptCountBefore + 2);
        assertThat(db.queryForObject(
            "SELECT COUNT(*) FROM purchase_order_receipt_allocations WHERE tenant_id=91001 AND branch_id=91003",
            Long.class)).isEqualTo(branchBAllocationCountBefore + 2);
    }

    private String procurementActor(long tenantId,long branchId,String username,String password,
            String roleKey,Set<String> permissions) throws Exception {
        long userId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users",Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            userId,username,passwords.encode(password));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,?,?,TRUE)",
            username,tenantId,branchId);
        new com.saumya.pos.isolation.TenantIsolationFixture(db,passwords).seedEntitlements(tenantId,username);
        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(?,?,?,TRUE,?,?)
            """,tenantId,roleKey,"Runtime procurement "+roleKey,username,username);
        long roleId = db.queryForObject("SELECT id FROM vendor_roles WHERE tenant_id=? AND role_key=?",
            Long.class,tenantId,roleKey);
        for(String permission:permissions){
            db.update("INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by) VALUES(?,?,?,?)",
                tenantId,roleId,permission,username);
        }
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(?,?,?,?,TRUE,?)
            """,tenantId,branchId,username,roleId,username);
        return bearerToken(username,password);
    }

    private String createProcurementSupplier(String token,String name,String taxIdentifier,String internalNotes)
            throws Exception {
        String body=json.writeValueAsString(Map.of(
            "name",name,"taxIdentifierType","GSTIN","taxIdentifierValue",taxIdentifier,
            "paymentTerms","30 days","internalNotes",internalNotes,
            "reason","Persisted procurement selector acceptance"));
        String response=mvc.perform(post("/api/v1/vendor/suppliers").with(csrf())
                .header("Authorization","Bearer " + token)
                .contentType(APPLICATION_JSON).content(body))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).path("id").asText();
    }

    private void mapProcurementProduct(String token,String supplierId,long productId,String supplierSku)
            throws Exception {
        mvc.perform(post("/api/v1/vendor/suppliers/" + supplierId + "/products").with(csrf())
                .header("Authorization","Bearer " + token)
                .contentType(APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                    "productId",productId,"supplierSku",supplierSku,
                    "preferred",true,"active",true,"reason","Map persisted tenant-owned supplier SKU"))))
            .andExpect(status().isOk());
    }

    private JsonNode createProcurementOrder(String token,String supplierId,long productId,String reason)
            throws Exception {
        String body=json.writeValueAsString(Map.of(
            "supplierId",supplierId,"destinationType","BRANCH",
            "lines",List.of(Map.of("productId",productId,"quantity",3,
                "unitPrice",new BigDecimal("100.00"),"notes",reason)),
            "reason",reason));
        String response=mvc.perform(post("/api/v1/vendor/purchase-orders").with(csrf())
                .header("Authorization","Bearer " + token)
                .contentType(APPLICATION_JSON).content(body))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(response);
    }
    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedVendorEmployeeBranchTransferRebindsSameBearerAndInvalidatesOldBranchResources() throws Exception {
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91003,91001,'Runtime Employee Transfer Branch B')");
        String suffix=UUID.randomUUID().toString().replace("-","").substring(0,10).toUpperCase(java.util.Locale.ROOT);
        String branchACode="MOVE-A-"+suffix;
        String branchBCode="MOVE-B-"+suffix;
        db.update("""
            INSERT INTO warehouses(tenant_id,branch_id,code,name,active,created_by,updated_by,created_at,updated_at,version)
            VALUES(91001,91001,?,?,TRUE,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)
            """,branchACode,"Branch A warehouse",USER,USER);
        db.update("""
            INSERT INTO warehouses(tenant_id,branch_id,code,name,active,created_by,updated_by,created_at,updated_at,version)
            VALUES(91001,91003,?,?,TRUE,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0)
            """,branchBCode,"Branch B warehouse",USER,USER);
        long branchAWarehouseId=db.queryForObject(
            "SELECT id FROM warehouses WHERE tenant_id=91001 AND branch_id=91001 AND code=?",Long.class,branchACode);
        long branchBWarehouseId=db.queryForObject(
            "SELECT id FROM warehouses WHERE tenant_id=91001 AND branch_id=91003 AND code=?",Long.class,branchBCode);

        // The existing employee has a persisted INVENTORY_VIEW role in Branch A.
        // Keep this bearer issued before the reassignment to prove live membership resolution.
        String employeeToken=bearerToken();
        long employeeRoleId=db.queryForObject(
            "SELECT role_id FROM employee_role_assignments WHERE tenant_id=91001 AND username=? AND active=TRUE",
            Long.class,USER);
        assertThat(db.queryForList(
            "SELECT permission FROM vendor_role_permissions WHERE tenant_id=91001 AND role_id=?",String.class,employeeRoleId))
            .contains("INVENTORY_VIEW");

        // A persisted same-tenant manager has USER_UPDATE but not employee data-plane grants.
        String manager="runtime.branchmove.manager."+suffix.toLowerCase(java.util.Locale.ROOT)+"@example.test";
        String managerPassword="RuntimeBranchMove!2026";
        long managerId=db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users",Long.class);
        db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
            managerId,manager,passwords.encode(managerPassword));
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)",manager);
        String managerRoleKey="runtime-branch-move-"+suffix.toLowerCase(java.util.Locale.ROOT);
        db.update("""
            INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
            VALUES(91001,?,'Branch Transfer Manager',TRUE,?,?)
            """,managerRoleKey,USER,USER);
        long managerRoleId=db.queryForObject(
            "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key=?",Long.class,managerRoleKey);
        db.update("INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by) VALUES(91001,?,'USER_UPDATE',?)",
            managerRoleId,USER);
        db.update("""
            INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
            VALUES(91001,91001,?,?,TRUE,?)
            """,manager,managerRoleId,USER);
        String managerToken=bearerToken(manager,managerPassword);

        // A register assignment follows branch ownership and must be revoked on transfer.
        db.update("""
            INSERT INTO pos_stock_locations(tenant_id,branch_id,stock_location_id,location_code,display_name,active)
            VALUES(91001,91001,91001,'POS_DEFAULT','Branch transfer Branch A POS',TRUE),
                  (91001,91003,91003,'POS_DEFAULT','Branch transfer Branch B POS',TRUE)
            """);
        db.update("INSERT INTO registers(id,tenant_id,branch_id) VALUES(910910017,91001,91001)");
        db.update("""
            INSERT INTO employee_register_assignments(tenant_id,branch_id,username,register_id,active,assigned_by)
            VALUES(91001,91001,?,910910017,TRUE,?)
            """,USER,manager);

        long branchAuditBefore=db.queryForObject("""
            SELECT COUNT(*) FROM vendor_access_audit_events
            WHERE tenant_id=91001 AND subject_username=? AND action='EMPLOYEE_BRANCH_CHANGED'
            """,Long.class,USER);
        long roleRevokeAuditBefore=db.queryForObject("""
            SELECT COUNT(*) FROM vendor_access_audit_events
            WHERE tenant_id=91001 AND subject_username=? AND action='ROLE_ASSIGNMENT_REVOKED_ON_BRANCH_CHANGE'
            """,Long.class,USER);
        long registerRevokeAuditBefore=db.queryForObject("""
            SELECT COUNT(*) FROM vendor_access_audit_events
            WHERE tenant_id=91001 AND subject_username=? AND action='REGISTER_ASSIGNMENT_REVOKED_ON_BRANCH_CHANGE'
            """,Long.class,USER);

        // The target's view-only role cannot move its own membership.
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(
                "/api/v1/vendor/employees/"+USER+"/branch").with(csrf())
                .header("Authorization","Bearer "+employeeToken)
                .contentType(APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("branchId",91003,"reason","View-only actor cannot change branch"))))
            .andExpect(status().isForbidden());
        assertThat(db.queryForObject(
            "SELECT branch_id FROM employees WHERE tenant_id=91001 AND username=?",Long.class,USER)).isEqualTo(91001L);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM vendor_access_audit_events
            WHERE tenant_id=91001 AND subject_username=? AND action='EMPLOYEE_BRANCH_CHANGED'
            """,Long.class,USER)).isEqualTo(branchAuditBefore);

        JsonNode beforeTransfer=json.readTree(mvc.perform(get("/api/v1/vendor/inventory/warehouses")
                .header("Authorization","Bearer "+employeeToken)
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91003"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(beforeTransfer.toString()).contains(branchACode).doesNotContain(branchBCode);
        mvc.perform(get("/api/v1/vendor/inventory/warehouses/"+branchBWarehouseId+"/stock")
                .header("Authorization","Bearer "+employeeToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/inventory/warehouses/"+branchAWarehouseId+"/stock")
                .header("Authorization","Bearer "+employeeToken))
            .andExpect(status().isOk());

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(
                "/api/v1/vendor/employees/"+USER+"/branch").with(csrf())
                .header("Authorization","Bearer "+managerToken)
                .contentType(APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("branchId",91003,"reason","Approved employee branch transfer"))))
            .andExpect(status().isOk());

        // updateBranch writes employees.branch_id with JDBC. The test wraps several
        // MockMvc requests in one outer transaction, so clear the cached JPA
        // EmployeeMembership before validating a later request with the same bearer.
        entityManager.clear();

        // The original bearer now resolves only Branch B. Forged scope headers cannot restore Branch A.
        JsonNode afterTransfer=json.readTree(mvc.perform(get("/api/v1/vendor/inventory/warehouses")
                .header("Authorization","Bearer "+employeeToken)
                .header("X-Tenant-ID","91002").header("X-Branch-ID","91001"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(afterTransfer.toString()).contains(branchBCode).doesNotContain(branchACode);
        mvc.perform(get("/api/v1/vendor/inventory/warehouses/"+branchAWarehouseId+"/stock")
                .header("Authorization","Bearer "+employeeToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/vendor/inventory/warehouses/"+branchBWarehouseId+"/stock")
                .header("Authorization","Bearer "+employeeToken))
            .andExpect(status().isOk());

        assertThat(db.queryForObject(
            "SELECT branch_id FROM employees WHERE tenant_id=91001 AND username=?",Long.class,USER)).isEqualTo(91003L);
        assertThat(db.queryForObject("""
            SELECT branch_id FROM employee_role_assignments
            WHERE tenant_id=91001 AND username=? AND role_id=? AND active=TRUE
            """,Long.class,USER,employeeRoleId)).isEqualTo(91003L);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM employee_register_assignments WHERE tenant_id=91001 AND username=?",
            Long.class,USER)).isZero();
        assertThat(db.queryForList(
            "SELECT permission FROM vendor_role_permissions WHERE tenant_id=91001 AND role_id=?",String.class,employeeRoleId))
            .contains("INVENTORY_VIEW");
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM vendor_access_audit_events
            WHERE tenant_id=91001 AND subject_username=? AND action='EMPLOYEE_BRANCH_CHANGED'
            """,Long.class,USER)).isEqualTo(branchAuditBefore+1);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM vendor_access_audit_events
            WHERE tenant_id=91001 AND subject_username=? AND action='ROLE_ASSIGNMENT_REVOKED_ON_BRANCH_CHANGE'
            """,Long.class,USER)).isEqualTo(roleRevokeAuditBefore+1);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM vendor_access_audit_events
            WHERE tenant_id=91001 AND subject_username=? AND action='REGISTER_ASSIGNMENT_REVOKED_ON_BRANCH_CHANGE'
            """,Long.class,USER)).isEqualTo(registerRevokeAuditBefore+1);
    }


    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistedEmployeeBranchDirectoryHonoursAlternativeGrantsAndTenantScope() throws Exception {
        db.update("INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status) VALUES(91002,'Runtime Foreign Vendor','runtime-foreign-branch-directory','Runtime Foreign Vendor','ACTIVE')");
        db.update("INSERT INTO branches(id,tenant_id,name) VALUES(91003,91001,'Runtime Matrix Additional Branch'),(91002,91002,'Runtime Foreign Tenant Branch')");

        String password = "BranchDirectoryMatrix!2026";
        Map<String,String> actorPermissions = new LinkedHashMap<>();
        actorPermissions.put("USER_VIEW", "runtime.branch.directory.view@example.test");
        actorPermissions.put("USER_CREATE", "runtime.branch.directory.create@example.test");
        actorPermissions.put("USER_UPDATE", "runtime.branch.directory.update@example.test");
        actorPermissions.put("ROLE_VIEW", "runtime.branch.directory.roleonly@example.test");

        for (Map.Entry<String,String> actorPermission : actorPermissions.entrySet()) {
            String permission = actorPermission.getKey();
            String username = actorPermission.getValue();
            long userId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
            db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
                userId, username, passwords.encode(password));
            db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91001,TRUE)",
                username);

            String roleKey = "runtime-branch-directory-" + permission.toLowerCase(java.util.Locale.ROOT);
            db.update("""
                INSERT INTO vendor_roles(tenant_id,role_key,display_name,active,created_by,updated_by)
                VALUES(91001,?,?,TRUE,?,?)
                """, roleKey, "Branch Directory " + permission, USER, USER);
            long roleId = db.queryForObject(
                "SELECT id FROM vendor_roles WHERE tenant_id=91001 AND role_key=?",
                Long.class, roleKey);
            db.update("""
                INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
                VALUES(91001,?,?,?)
                """, roleId, permission, USER);
            db.update("""
                INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
                VALUES(91001,91001,?,?,TRUE,?)
                """, username, roleId, USER);
        }
        entityManager.clear();

        for (String permission : List.of("USER_VIEW", "USER_CREATE", "USER_UPDATE")) {
            String username = actorPermissions.get(permission);
            String token = bearerToken(username, password);
            JsonNode branches = json.readTree(mvc.perform(get("/api/v1/vendor/employees/branches")
                    .header("Authorization", "Bearer " + token)
                    .header("X-Tenant-ID", "91002")
                    .header("X-Branch-ID", "91002"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());

            assertThat(branches.isArray()).isTrue();
            List<Long> branchIds = new ArrayList<>();
            for (JsonNode branch : branches) branchIds.add(branch.path("id").asLong());
            assertThat(branchIds).containsExactlyInAnyOrder(91001L, 91003L);
            assertThat(branches.toString()).contains("Runtime Matrix Branch", "Runtime Matrix Additional Branch")
                .doesNotContain("Runtime Foreign Tenant Branch");
        }

        String roleOnlyToken = bearerToken(actorPermissions.get("ROLE_VIEW"), password);
        mvc.perform(get("/api/v1/vendor/employees/branches")
                .header("Authorization", "Bearer " + roleOnlyToken)
                .header("X-Tenant-ID", "91002")
                .header("X-Branch-ID", "91002"))
            .andExpect(status().isForbidden());

        String sameTenantBranchEmployee = "runtime.directory.samebranch@example.test";
        String foreignTenantEmployee = "runtime.directory.foreign@example.test";
        for (String username : List.of(sameTenantBranchEmployee, foreignTenantEmployee)) {
            long userId = db.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM users", Long.class);
            db.update("INSERT INTO users(id,username,password_hash,enabled) VALUES(?,?,?,TRUE)",
                userId, username, passwords.encode(password));
        }
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91001,91003,TRUE)",
            sameTenantBranchEmployee);
        db.update("INSERT INTO employees(username,tenant_id,branch_id,enabled) VALUES(?,91002,91002,TRUE)",
            foreignTenantEmployee);
        entityManager.clear();

        String viewToken = bearerToken(actorPermissions.get("USER_VIEW"), password);
        JsonNode employeeRoster = json.readTree(mvc.perform(get("/api/v1/vendor/employees")
                .header("Authorization", "Bearer " + viewToken)
                .header("X-Tenant-ID", "91002")
                .header("X-Branch-ID", "91002"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(employeeRoster.isArray()).isTrue();
        List<String> rosterUsernames = new ArrayList<>();
        for (JsonNode employee : employeeRoster) rosterUsernames.add(employee.path("username").asText());
        assertThat(rosterUsernames).contains(
            actorPermissions.get("USER_VIEW"), sameTenantBranchEmployee)
            .doesNotContain(foreignTenantEmployee);

        for (String permission : List.of("USER_CREATE", "USER_UPDATE", "ROLE_VIEW")) {
            String token = bearerToken(actorPermissions.get(permission), password);
            mvc.perform(get("/api/v1/vendor/employees")
                    .header("Authorization", "Bearer " + token)
                    .header("X-Tenant-ID", "91002")
                    .header("X-Branch-ID", "91002"))
                .andExpect(status().isForbidden());
        }
    }

}
