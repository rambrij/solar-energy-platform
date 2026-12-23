package db.migration;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * P2-02 MySQL 8.4 migration contract tests. These tests deliberately use the
 * same MySQL service as the backend CI matrix; H2 is not accepted as evidence.
 */
class P202MysqlPersistenceIntegrationTest {

    @Test
    void cleanInstallAppliesAllMigrationsAndRepeatStartupIsANoOp() throws Exception {
        withSchema((url, user, password, schema) -> {
            Flyway flyway = flyway(url, user, password, schema);
            flyway.migrate();
            flyway.validate();
            
            var applied = Arrays.stream(flyway.info().applied()).toList();
            assertThat(applied).hasSize(13);
            assertThat(applied.get(0).getScript()).isEqualTo("V1__base_schema.sql");
            assertThat(applied.get(0).getVersion().getVersion()).isEqualTo("1");
            assertThat(applied.getLast().getScript()).isEqualTo("V13__append_only_subscription_audit_snapshots.sql");
            
            // A second application startup must be a no-op and validation must
            // still pass with the exact same applied migrations.
            assertThat(flyway.migrate().migrationsExecuted).isZero();
            flyway.validate();
            assertThat(Arrays.stream(flyway.info().applied())
                    .map(migration -> migration.getVersion().getVersion()).toList())
                    .containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13");
        });
    }

    @Test
    void orderTenantForeignKeyUpgradePreservesValidOnlineOrdersWithoutPosContext() throws Exception {
        withSchema((url, user, password, schema) -> {
            Flyway.configure().dataSource(url, user, password).locations("classpath:db/migration")
                    .schemas(schema).defaultSchema(schema).target("4").load().migrate();
            JdbcTemplate db = jdbc(url, user, password);
            db.update("INSERT INTO tenants(id,name,slug,legal_name,lifecycle_status) "
                    + "VALUES(998001,'Legacy vendor','legacy-vendor-998001','Legacy vendor','ACTIVE')");
            db.update("INSERT INTO users(id,username,password_hash,enabled) "
                    + "VALUES(998002,'legacy-buyer','not-a-login-secret',TRUE)");
            db.update("INSERT INTO customer_profiles(id,user_id) VALUES(998002,998002)");
            db.update("""
                    INSERT INTO orders(id,tenant_id,customer_id,sales_channel,idempotency_key,request_hash,total,tax_invoice)
                    VALUES('legacy-online',998001,998002,'ONLINE','legacy-order-key',REPEAT('f',64),10.00,FALSE)
                    """);

            db.update("""
                    INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published)
                    VALUES(998003,998001,'LEGACY-998003','Legacy panel',10.00,0,TRUE)
                    """);
            db.update("""
                    INSERT INTO order_items(tenant_id,order_id,product_id,name,quantity,price,tax_rate,tax,total,list_price)
                    VALUES(998001,'legacy-online',998003,'Saved legacy panel',1,10,0,0,10,10)
                    """);
            assertThat(flyway(url, user, password, schema).migrate().migrationsExecuted).isEqualTo(9);
            assertThat(db.queryForObject("""
                    SELECT COUNT(*) FROM orders
                    WHERE id='legacy-online' AND tenant_id=998001 AND customer_id=998002
                    AND branch_id IS NULL AND cashier IS NULL AND session_id IS NULL AND stock_branch_id IS NULL
                    AND guest_receipt_digest IS NULL
                    """, Long.class)).isEqualTo(1);
            assertThat(db.queryForObject("""
                    SELECT COUNT(*) FROM order_items
                    WHERE tenant_id=998001 AND order_id='legacy-online' AND name='Saved legacy panel'
                    AND description_snapshot IS NULL
                    """, Long.class)).isEqualTo(1);
            assertThatThrownBy(() -> db.update("DELETE FROM tenants WHERE id=998001"))
                    .hasMessageContaining("fk_orders_tenant");
        });
    }

    @Test
    void mysqlSchemaEnforcesCoreTenantOwnershipChecksGeneratedColumnsAndFinancialPrecision() throws Exception {
        withSchema((url, user, password, schema) -> {
            Flyway flyway = flyway(url, user, password, schema);
            flyway.migrate();
            JdbcTemplate db = jdbc(url, user, password);

            for (String table : Set.of("branches", "employees", "registers", "pos_sessions",
                    "products", "inventory", "orders", "order_items", "inventory_ledger", "marketplace_enquiries",
                    "pos_audit", "vendor_roles", "vendor_role_permissions",
                    "employee_role_assignments", "employee_register_assignments",
                    "tenant_subscriptions", "subscription_invoices", "subscription_payments",
                    "subscription_events", "pos_stock_locations", "inventory_receipt_serial_assets",
                    "inventory_serial_asset_positions", "inventory_transfer_serial_assets",
                    "inventory_serial_asset_movements")) {
                assertThat(db.queryForObject("""
                        SELECT is_nullable FROM information_schema.columns
                        WHERE table_schema=? AND table_name=? AND column_name='tenant_id'
                        """, String.class, schema, table))
                        .as("%s.tenant_id must be NOT NULL on MySQL 8.4", table)
                        .isEqualTo("NO");
            }

            assertConstraint(db, schema, "orders", "fk_orders_tenant", "FOREIGN KEY");
            assertThat(constraintCount(db, schema, "orders", "chk_pos_order_uses_its_branch_stock")).isEqualTo(1);
            assertThat(constraintCount(db, schema, "pos_stock_locations", "chk_pos_stock_location_branch_key")).isEqualTo(1);
            assertThat(constraintCount(db, schema, "pos_stock_locations", "chk_pos_stock_location_code")).isEqualTo(1);
            assertThat(constraintCount(db, schema, "inventory_ledger", "fk_inventory_ledger_order_stock_branch")).isEqualTo(1);
            assertThat(constraintCount(db, schema, "stock_reservations", "fk_stock_reservations_order_stock_branch")).isEqualTo(1);
            assertThat(constraintCount(db, schema, "inventory_serial_asset_positions", "fk_inventory_serial_asset_position_source")).isEqualTo(1);
            assertThat(constraintCount(db, schema, "inventory_serial_asset_positions", "fk_inventory_serial_asset_position_reserved_transfer")).isEqualTo(1);
            assertThat(constraintCount(db, schema, "inventory_transfer_serial_assets", "fk_inventory_transfer_serial_source")).isEqualTo(1);
            assertThat(constraintCount(db, schema, "inventory_serial_asset_movements", "fk_inventory_serial_asset_movement_actor")).isEqualTo(1);

            assertThat(db.queryForObject("""
                    SELECT extra FROM information_schema.columns
                    WHERE table_schema=? AND table_name='pos_sessions' AND column_name='active_register'
                    """, String.class, schema).toUpperCase()).contains("GENERATED");
            assertThat(db.queryForObject("""
                    SELECT CONCAT(numeric_precision, ':', numeric_scale)
                    FROM information_schema.columns
                    WHERE table_schema=? AND table_name='orders' AND column_name='total'
                    """, String.class, schema)).isEqualTo("19:2");

            assertThat(indexHasLeadingTenant(db, schema, "orders", "tenant_id")).isTrue();
            assertThat(indexHasLeadingTenant(db, schema, "inventory", "tenant_id")).isTrue();
            assertThat(indexHasLeadingTenant(db, schema, "subscription_invoices", "tenant_id")).isTrue();
            assertThat(indexHasLeadingTenant(db, schema, "service_requests", "tenant_id")).isTrue();
            assertThat(indexHasLeadingTenant(db, schema, "service_request_events", "tenant_id")).isTrue();
            assertThat(indexHasLeadingTenant(db, schema, "suppliers", "tenant_id")).isTrue();
            assertThat(indexHasLeadingTenant(db, schema, "supplier_products", "tenant_id")).isTrue();
            assertThat(indexHasLeadingTenant(db, schema, "purchase_orders", "tenant_id")).isTrue();
            assertThat(indexHasLeadingTenant(db, schema, "purchase_order_items", "tenant_id")).isTrue();
            assertThat(indexHasLeadingTenant(db, schema, "supplier_audit_events", "tenant_id")).isTrue();
            assertThat(indexHasLeadingTenant(db, schema, "purchase_order_audit_events", "tenant_id")).isTrue();
            assertThat(indexHasLeadingTenant(db, schema, "purchase_order_receipt_allocations", "tenant_id")).isTrue();
            assertThat(indexHasLeadingTenant(db, schema, "warranty_records", "tenant_id")).isTrue();
            assertThat(indexHasLeadingTenant(db, schema, "warranty_events", "tenant_id")).isTrue();
            assertThat(indexHasLeadingTenant(db, schema, "warranty_claims", "tenant_id")).isTrue();
            assertThat(indexHasLeadingTenant(db, schema, "warranty_claim_events", "tenant_id")).isTrue();
            assertThat(indexHasLeadingTenant(db, schema, "warranty_claim_evidence", "tenant_id")).isTrue();
            assertConstraint(db, schema, "warranty_records", "chk_warranty_coverage_dates", "CHECK");
            assertConstraint(db, schema, "warranty_records", "fk_warranty_order_item", "FOREIGN KEY");
            assertConstraint(db, schema, "warranty_records", "fk_warranty_installation", "FOREIGN KEY");
            assertConstraint(db, schema, "warranty_records", "uk_warranty_order_item", "UNIQUE");
            assertConstraint(db, schema, "warranty_events", "fk_warranty_event_record", "FOREIGN KEY");
            assertConstraint(db, schema, "warranty_claims", "fk_warranty_claim_coverage", "FOREIGN KEY");
            assertConstraint(db, schema, "warranty_claims", "chk_warranty_claim_status", "CHECK");
            assertConstraint(db, schema, "warranty_claims", "uk_warranty_claim_tenant_key", "UNIQUE");
            assertConstraint(db, schema, "warranty_claims", "chk_warranty_claim_decision_status", "CHECK");
            assertConstraint(db, schema, "warranty_claim_events", "fk_warranty_claim_event_claim", "FOREIGN KEY");
            assertConstraint(db, schema, "warranty_claim_evidence", "fk_warranty_claim_evidence_claim", "FOREIGN KEY");
            assertConstraint(db, schema, "warranty_claim_evidence", "chk_warranty_claim_evidence_size", "CHECK");
            assertConstraint(db, schema, "service_requests", "chk_service_request_priority", "CHECK");
            assertConstraint(db, schema, "service_requests", "chk_service_request_status", "CHECK");
            assertConstraint(db, schema, "service_requests", "chk_service_request_resolution", "CHECK");
            assertConstraint(db, schema, "service_request_events", "chk_service_request_event_actor", "CHECK");
            assertConstraint(db, schema, "service_request_events", "chk_service_request_event_type", "CHECK");
            assertConstraint(db, schema, "service_requests", "fk_service_request_order", "FOREIGN KEY");
            assertConstraint(db, schema, "service_requests", "fk_service_request_installation", "FOREIGN KEY");
            assertConstraint(db, schema, "service_requests", "fk_service_request_assignee", "FOREIGN KEY");
            assertConstraint(db, schema, "service_requests", "uk_service_request_tenant_request_key", "UNIQUE");
            assertConstraint(db, schema, "service_request_events", "fk_service_request_event_request", "FOREIGN KEY");
        });
    }


    @Test
    void tenantOwnedTableInventoryAndCompositeParentKeysAreAssertedOnMysql() throws Exception {
        withSchema((url, user, password, schema) -> {
            flyway(url, user, password, schema).migrate();
            JdbcTemplate db = jdbc(url, user, password);

            // Explicit ownership classification for every table containing tenant_id
            // after the full Flyway migration chain. POS document/credit-note tables are
            // added by V9; platform audit and refresh-token rows are shared actor-context tables.
            Set<String> expectedTenantTables = Set.of(
                    "branches", "employees", "registers", "pos_sessions", "products",
                    "inventory", "orders", "order_items", "inventory_ledger", "pos_audit",
                    "pos_document_records", "pos_credit_notes",
                    "vendor_invoices", "pos_cash_movements", "carts", "cart_items",
                    "catalog_categories", "product_categories", "catalog_promotions",
                    "catalog_promotion_audit", "pos_returns", "pos_return_items",
                    "pos_return_events", "inventory_return_dispositions", "pos_cash_refunds",
                    "pos_cash_refund_items", "report_export_audit", "receipt_document_audit",
                    "vendor_payment_attempts", "tenant_customers", "pos_customer_challenges",
                    "branch_settings_events", "catalog_stock", "catalog_change_events",
                    "pos_drawer_tenders", "inventory_receipts", "inventory_receipt_serial_assets", "order_buyer_snapshots",
                    "pos_active_drafts", "tenant_subscriptions", "subscription_invoices",
                    "subscription_payments", "subscription_events", "vendor_roles",
                    "vendor_role_permissions", "employee_role_assignments",
                    "employee_register_assignments", "vendor_access_audit_events",
                    "pos_stock_locations", "catalog_discount_policy", "pos_shift_reviews",
                    "platform_support_access", "stock_reservations", "vendor_customer_crm_notes",
                    "shipments", "shipment_events", "marketplace_enquiries", "marketplace_enquiry_status_events", "tenant_profile_audit_events", "solar_packages", "solar_package_items", "cart_package_items", "order_package_lines", "order_package_components", "product_image_metadata", "site_surveys", "quotations", "quotation_revisions", "quotation_lines", "quotation_audit_events", "vendor_payment_accounts", "vendor_payment_account_events",
                    "installation_jobs", "installation_events", "installation_checklist_items", "installation_checklist_events", "service_requests", "service_request_events", "warranty_records", "warranty_events", "warranty_claims", "warranty_claim_events", "warranty_claim_evidence", "service_visits", "service_visit_events", "service_sla_policies", "service_case_sla", "service_sla_events", "service_sla_policy_audit",
                    "service_sla_escalation_policies", "service_sla_escalations", "service_sla_escalation_events", "service_sla_escalation_policy_audit",
                    "warehouses", "warehouse_inventory", "inventory_transfers",
                    "inventory_transfer_events", "inventory_transfer_movements", "warehouse_audit_events",
                    "inventory_serial_asset_positions", "inventory_transfer_serial_assets",
                    "inventory_serial_asset_movements",
                    "online_return_policies", "online_return_policy_events", "online_returns",
                    "online_return_items", "online_return_events", "shipment_serial_assets", "installation_serial_asset_links", "shipment_serial_asset_events",
                    "suppliers", "supplier_products", "supplier_audit_events", "purchase_orders", "purchase_order_items",
                    "purchase_order_audit_events", "purchase_order_receipt_allocations");

            Set<String> discovered = new HashSet<>(db.queryForList("""
                    SELECT DISTINCT table_name FROM information_schema.columns
                    WHERE table_schema=? AND column_name='tenant_id'
                    """, String.class, schema));
            // tenant_id is also an optional actor-context column on platform-owned
            // audit and refresh-token rows. Keep those explicitly classified rather
            // than incorrectly requiring NOT NULL on them.
            Set<String> optionalScopeTables = Set.of("platform_audit_events", "identity_security_audit_events", "identity_refresh_tokens", "integration_outbox", "integration_inbox");
            Set<String> classifiedTables = new HashSet<>(expectedTenantTables);
            classifiedTables.addAll(optionalScopeTables);
            assertThat(discovered).containsExactlyInAnyOrderElementsOf(classifiedTables);

            for (String table : expectedTenantTables) {
                assertThat(db.queryForObject("""
                        SELECT is_nullable FROM information_schema.columns
                        WHERE table_schema=? AND table_name=? AND column_name='tenant_id'
                        """, String.class, schema, table))
                        .as("%s.tenant_id must be NOT NULL", table)
                        .isEqualTo("NO");
            }

            // Verify every schema-discovered FK edge between tenant-owned tables
            // carries tenant_id on both sides. This catches omissions as migrations
            // add new commercial, financial or operational tables.
            Set<String> nonCompositeTenantEdges = new HashSet<>(db.queryForList("""
                    SELECT constraint_name FROM (
                      SELECT k.constraint_name,k.table_name,k.referenced_table_name,
                             SUM(k.column_name='tenant_id') AS child_tenant_columns,
                             SUM(k.referenced_column_name='tenant_id') AS parent_tenant_columns
                        FROM information_schema.key_column_usage k
                       WHERE k.table_schema=? AND k.referenced_table_name IS NOT NULL
                         AND EXISTS (
                           SELECT 1 FROM information_schema.columns child
                            WHERE child.table_schema=k.table_schema
                              AND child.table_name=k.table_name
                              AND child.column_name='tenant_id'
                         )
                         AND EXISTS (
                           SELECT 1 FROM information_schema.columns parent
                            WHERE parent.table_schema=k.referenced_table_schema
                              AND parent.table_name=k.referenced_table_name
                              AND parent.column_name='tenant_id'
                         )
                       GROUP BY k.constraint_name,k.table_name,k.referenced_table_name
                      HAVING child_tenant_columns=0 OR parent_tenant_columns=0
                    ) incomplete_tenant_edges
                    """, String.class, schema));
            // The three single-column subscription FKs are retained for
            // historical constraint compatibility and strengthened by composite owner
            // FKs. The composite equivalents are asserted below; no other
            // tenant-to-tenant relationship may omit tenant_id.
            assertThat(nonCompositeTenantEdges).containsExactlyInAnyOrder(
                    "fk_sub_invoice_subscription", "fk_sub_payment_invoice",
                    "fk_sub_event_subscription");

            // Pin every tenant-owned composite FK declared by V1. Comparing the
            // complete ordered tuple (child table + constraint + child columns +
            // parent table + referenced columns) prevents a migration from silently
            // dropping, weakening, or reordering a tenant key while leaving unrelated
            // tenant_id indexes in place.
            Set<String> expectedCompositeTenantEdges = Set.of(
                    "branch_settings_events|branch_settings_events_ibfk_1|tenant_id,branch_id|branches|tenant_id,id",
                    "catalog_promotion_audit|catalog_promotion_audit_ibfk_1|tenant_id,product_id|products|tenant_id,id",
                    "catalog_promotions|catalog_promotions_ibfk_1|tenant_id,product_id|products|tenant_id,id",
                    "employees|employees_ibfk_1|tenant_id,branch_id|branches|tenant_id,id",
                    "pos_stock_locations|fk_pos_stock_location_branch|tenant_id,branch_id|branches|tenant_id,id",
                    "product_categories|product_categories_ibfk_1|tenant_id,product_id|products|tenant_id,id",
                    "product_categories|product_categories_ibfk_2|tenant_id,category_id|catalog_categories|tenant_id,id",
                    "cart_items|cart_items_ibfk_1|tenant_id,cart_id|carts|tenant_id,id",
                    "cart_items|cart_items_ibfk_2|tenant_id,product_id|products|tenant_id,id",
                    "catalog_stock|catalog_stock_ibfk_1|tenant_id,product_id|products|tenant_id,id",
                    "catalog_stock|catalog_stock_ibfk_2|tenant_id,branch_id|branches|tenant_id,id",
                    "catalog_stock|fk_catalog_stock_pos_stock_location|tenant_id,branch_id|pos_stock_locations|tenant_id,branch_id",
                    "inventory|fk_inventory_pos_stock_location|tenant_id,branch_id|pos_stock_locations|tenant_id,branch_id",
                    "inventory|inventory_ibfk_1|tenant_id,branch_id|branches|tenant_id,id",
                    "inventory|inventory_ibfk_2|tenant_id,product_id|products|tenant_id,id",
                    "inventory_receipts|fk_inventory_receipts_pos_stock_location|tenant_id,branch_id|pos_stock_locations|tenant_id,branch_id",
                    "inventory_receipts|inventory_receipts_ibfk_1|tenant_id,branch_id|branches|tenant_id,id",
                    "inventory_receipts|inventory_receipts_ibfk_2|tenant_id,product_id|products|tenant_id,id",
                    "registers|fk_registers_pos_stock_location|tenant_id,branch_id|pos_stock_locations|tenant_id,branch_id",
                    "registers|registers_ibfk_1|tenant_id,branch_id|branches|tenant_id,id",
                    "report_export_audit|report_export_audit_ibfk_1|tenant_id,branch_id,actor|employees|tenant_id,branch_id,username",
                    "subscription_events|fk_sub_event_subscription_owner|tenant_id,subscription_id|tenant_subscriptions|tenant_id,id",
                    "subscription_invoices|fk_sub_invoice_subscription_owner|tenant_id,subscription_id|tenant_subscriptions|tenant_id,id",
                    "vendor_access_audit_events|fk_vendor_access_audit_actor|tenant_id,actor_username|employees|tenant_id,username",
                    "vendor_access_audit_events|fk_vendor_access_audit_subject|tenant_id,subject_username|employees|tenant_id,username",
                    "vendor_roles|fk_vendor_role_created_by|tenant_id,created_by|employees|tenant_id,username",
                    "vendor_roles|fk_vendor_role_updated_by|tenant_id,updated_by|employees|tenant_id,username",
                    "employee_register_assignments|fk_employee_register_assigned_by|tenant_id,assigned_by|employees|tenant_id,username",
                    "employee_register_assignments|fk_employee_register_employee|tenant_id,branch_id,username|employees|tenant_id,branch_id,username",
                    "employee_register_assignments|fk_employee_register_register|tenant_id,branch_id,register_id|registers|tenant_id,branch_id,id",
                    "employee_register_assignments|fk_employee_register_revoked_by|tenant_id,revoked_by|employees|tenant_id,username",
                    "employee_role_assignments|fk_employee_role_assigned_by|tenant_id,assigned_by|employees|tenant_id,username",
                    "employee_role_assignments|fk_employee_role_employee|tenant_id,branch_id,username|employees|tenant_id,branch_id,username",
                    "employee_role_assignments|fk_employee_role_revoked_by|tenant_id,revoked_by|employees|tenant_id,username",
                    "employee_role_assignments|fk_employee_role_role|tenant_id,role_id|vendor_roles|tenant_id,id",
                    "pos_sessions|fk_pos_sessions_stock_location|tenant_id,branch_id|pos_stock_locations|tenant_id,branch_id",
                    "pos_sessions|fk_session_reviewer|tenant_id,branch_id,reviewed_by|employees|tenant_id,branch_id,username",
                    "pos_sessions|pos_sessions_ibfk_1|tenant_id,branch_id,cashier|employees|tenant_id,branch_id,username",
                    "pos_sessions|pos_sessions_ibfk_2|tenant_id,branch_id,register_id|registers|tenant_id,branch_id,id",
                    "subscription_payments|fk_sub_payment_invoice_owner|tenant_id,subscription_invoice_id|subscription_invoices|tenant_id,id",
                    "vendor_role_permissions|fk_vendor_role_permission_actor|tenant_id,created_by|employees|tenant_id,username",
                    "vendor_role_permissions|fk_vendor_role_permission_role|tenant_id,role_id|vendor_roles|tenant_id,id",
                    "orders|fk_order_stock_branch|tenant_id,stock_branch_id|branches|tenant_id,id",
                    "orders|fk_orders_inventory_stock_location|tenant_id,stock_branch_id|pos_stock_locations|tenant_id,branch_id",
                    "orders|fk_orders_pos_branch_stock_location|tenant_id,branch_id|pos_stock_locations|tenant_id,branch_id",
                    "orders|orders_ibfk_1|tenant_id,branch_id,cashier,session_id|pos_sessions|tenant_id,branch_id,cashier,id",
                    "pos_cash_movements|fk_cash_movement_session|tenant_id,branch_id,cashier,session_id|pos_sessions|tenant_id,branch_id,cashier,id",
                    "pos_shift_reviews|pos_shift_reviews_ibfk_1|tenant_id,branch_id,cashier,session_id|pos_sessions|tenant_id,branch_id,cashier,id",
                    "pos_shift_reviews|pos_shift_reviews_ibfk_2|tenant_id,branch_id,reviewer|employees|tenant_id,branch_id,username",
                    "inventory_ledger|fk_inventory_ledger_order_stock_branch|tenant_id,branch_id,order_id|orders|tenant_id,stock_branch_id,id",
                    "inventory_ledger|fk_inventory_ledger_pos_stock_location|tenant_id,branch_id|pos_stock_locations|tenant_id,branch_id",
                    "inventory_ledger|inventory_ledger_ibfk_1|tenant_id,order_id|orders|tenant_id,id",
                    "inventory_ledger|inventory_ledger_ibfk_2|tenant_id,branch_id,product_id|inventory|tenant_id,branch_id,product_id",
                    "order_buyer_snapshots|order_buyer_snapshots_ibfk_1|tenant_id,order_id|orders|tenant_id,id",
                    "order_items|order_items_ibfk_1|tenant_id,order_id|orders|tenant_id,id",
                    "order_items|order_items_ibfk_2|tenant_id,product_id|products|tenant_id,id",
                    "pos_active_drafts|fk_pos_active_draft_order|tenant_id,branch_id,cashier,session_id,order_reference|orders|tenant_id,branch_id,cashier,session_id,id",
                    "pos_active_drafts|pos_active_drafts_ibfk_1|tenant_id,branch_id,cashier,session_id|pos_sessions|tenant_id,branch_id,cashier,id",
                    "pos_customer_challenges|pos_customer_challenges_ibfk_1|tenant_id,order_id|orders|tenant_id,id",
                    "pos_drawer_tenders|fk_pos_drawer_tender_branch|tenant_id,branch_id|branches|tenant_id,id",
                    "pos_drawer_tenders|fk_pos_drawer_tender_order|tenant_id,branch_id,session_id,order_reference|orders|tenant_id,branch_id,session_id,id",
                    "pos_drawer_tenders|fk_pos_drawer_tender_session|tenant_id,branch_id,session_id|pos_sessions|tenant_id,branch_id,id",
                    "pos_returns|pos_returns_ibfk_1|tenant_id,branch_id,order_id|orders|tenant_id,branch_id,id",
                    "pos_returns|pos_returns_ibfk_2|tenant_id,branch_id,requester,session_id|pos_sessions|tenant_id,branch_id,cashier,id",
                    "receipt_document_audit|receipt_document_audit_ibfk_1|tenant_id,branch_id,order_id|orders|tenant_id,branch_id,id",
                    "receipt_document_audit|receipt_document_audit_ibfk_2|tenant_id,branch_id,actor|employees|tenant_id,branch_id,username",
                    "stock_reservations|fk_stock_reservations_order_stock_branch|tenant_id,branch_id,order_id|orders|tenant_id,stock_branch_id,id",
                    "stock_reservations|fk_stock_reservations_pos_stock_location|tenant_id,branch_id|pos_stock_locations|tenant_id,branch_id",
                    "stock_reservations|stock_reservations_ibfk_1|tenant_id,order_id|orders|tenant_id,id",
                    "stock_reservations|stock_reservations_ibfk_2|tenant_id,branch_id,product_id|inventory|tenant_id,branch_id,product_id",
                    "vendor_invoices|vendor_invoices_ibfk_1|tenant_id,order_id|orders|tenant_id,id",
                    "vendor_payment_attempts|vendor_payment_attempts_ibfk_1|tenant_id,order_id|orders|tenant_id,id",
                    "pos_cash_refunds|pos_cash_refunds_ibfk_1|tenant_id,branch_id,return_id|pos_returns|tenant_id,branch_id,id",
                    "pos_cash_refunds|pos_cash_refunds_ibfk_2|tenant_id,branch_id,order_id|orders|tenant_id,branch_id,id",
                    "pos_cash_refunds|pos_cash_refunds_ibfk_3|tenant_id,branch_id,cashier,session_id|pos_sessions|tenant_id,branch_id,cashier,id",
                    "pos_return_events|pos_return_events_ibfk_1|tenant_id,return_id|pos_returns|tenant_id,id",
                    "pos_return_items|pos_return_items_ibfk_1|tenant_id,return_id,order_id|pos_returns|tenant_id,id,order_id",
                    "pos_return_items|pos_return_items_ibfk_2|tenant_id,order_id,product_id|order_items|tenant_id,order_id,product_id",
                    "inventory_return_dispositions|fk_return_dispositions_pos_stock_location|tenant_id,branch_id|pos_stock_locations|tenant_id,branch_id",
                    "inventory_return_dispositions|inventory_return_dispositions_ibfk_1|tenant_id,branch_id,return_id|pos_returns|tenant_id,branch_id,id",
                    "inventory_return_dispositions|inventory_return_dispositions_ibfk_2|tenant_id,return_id,product_id|pos_return_items|tenant_id,return_id,product_id",
                    "inventory_return_dispositions|inventory_return_dispositions_ibfk_3|tenant_id,branch_id,product_id|inventory|tenant_id,branch_id,product_id",
                    "pos_cash_refund_items|pos_cash_refund_items_ibfk_1|tenant_id,refund_id,order_id|pos_cash_refunds|tenant_id,id,order_id",
                    "pos_cash_refund_items|pos_cash_refund_items_ibfk_2|tenant_id,return_id,product_id|pos_return_items|tenant_id,return_id,product_id",
                    "pos_cash_refund_items|pos_cash_refund_items_ibfk_3|tenant_id,order_id,product_id|order_items|tenant_id,order_id,product_id",
                    "vendor_customer_crm_notes|fk_vendor_crm_note_relationship|tenant_id,tenant_customer_id|tenant_customers|tenant_id,id",
                    "vendor_customer_crm_notes|fk_vendor_crm_note_created_by|tenant_id,created_by|employees|tenant_id,username",
                    "vendor_customer_crm_notes|fk_vendor_crm_note_updated_by|tenant_id,updated_by|employees|tenant_id,username",
                    "shipments|fk_shipments_order|tenant_id,order_id|orders|tenant_id,id",
                    "shipments|fk_shipments_actor|tenant_id,created_by|employees|tenant_id,username",
                    "shipment_events|fk_shipment_events_shipment|tenant_id,shipment_id|shipments|tenant_id,id",
                    "shipment_events|fk_shipment_events_actor|tenant_id,actor_username|employees|tenant_id,username",
                    "marketplace_enquiries|fk_marketplace_enquiry_customer|tenant_id,customer_id|tenant_customers|tenant_id,customer_id",
                    "marketplace_enquiries|fk_marketplace_enquiry_product|tenant_id,product_id|products|tenant_id,id",
                    "tenant_profile_audit_events|fk_tenant_profile_audit_actor|tenant_id,actor_username|employees|tenant_id,username",
                    "solar_package_items|fk_solar_package_item_package|tenant_id,package_id|solar_packages|tenant_id,id",
                    "solar_package_items|fk_solar_package_item_product|tenant_id,product_id|products|tenant_id,id",
                    "product_image_metadata|fk_product_image_product|tenant_id,product_id|products|tenant_id,id",
                    "product_image_metadata|fk_product_image_actor|tenant_id,created_by|employees|tenant_id,username",
                    "site_surveys|fk_site_survey_enquiry|tenant_id,enquiry_id|marketplace_enquiries|tenant_id,id",
                    "site_surveys|fk_site_survey_assignee|tenant_id,assigned_to|employees|tenant_id,username",
                    "site_surveys|fk_site_survey_creator|tenant_id,created_by|employees|tenant_id,username",
                    "site_surveys|fk_site_survey_updater|tenant_id,updated_by|employees|tenant_id,username",
                    "quotations|fk_quotation_enquiry|tenant_id,enquiry_id|marketplace_enquiries|tenant_id,id",
                    "quotations|fk_quotation_customer|tenant_id,customer_id|tenant_customers|tenant_id,customer_id",
                    "quotations|fk_quotation_order|tenant_id,converted_order_id|orders|tenant_id,id",
                    "quotations|fk_quotation_created_by|tenant_id,created_by|employees|tenant_id,username",
                    "quotations|fk_quotation_updated_by|tenant_id,updated_by|employees|tenant_id,username",
                    "quotation_revisions|fk_quotation_revision_root|tenant_id,quotation_id|quotations|tenant_id,id",
                    "quotation_revisions|fk_quotation_revision_actor|tenant_id,created_by|employees|tenant_id,username",
                    "quotation_lines|fk_quotation_line_root|tenant_id,quotation_id|quotations|tenant_id,id",
                    "quotation_lines|fk_quotation_line_revision|tenant_id,quotation_revision_id|quotation_revisions|tenant_id,id",
                    "quotation_lines|fk_quotation_line_product|tenant_id,product_id|products|tenant_id,id",
                    "quotation_audit_events|fk_quotation_audit_root|tenant_id,quotation_id|quotations|tenant_id,id",
                    "quotation_audit_events|fk_quotation_audit_revision|tenant_id,revision_id|quotation_revisions|tenant_id,id",
                    "vendor_payment_accounts|fk_vendor_payment_account_submitted_by|tenant_id,submitted_by|employees|tenant_id,username",
                    "vendor_payment_accounts|fk_vendor_payment_account_updated_by|tenant_id,updated_by|employees|tenant_id,username",
                    "vendor_payment_account_events|fk_vendor_payment_account_event_account|tenant_id,account_id|vendor_payment_accounts|tenant_id,id",
                    "vendor_payment_account_events|fk_vendor_payment_account_event_actor|tenant_id,actor_username|employees|tenant_id,username",
                    "installation_jobs|fk_installation_job_order|tenant_id,order_id|orders|tenant_id,id",
                    "installation_jobs|fk_installation_job_assignee|tenant_id,assigned_to|employees|tenant_id,username",
                    "installation_jobs|fk_installation_job_created_by|tenant_id,created_by|employees|tenant_id,username",
                    "installation_jobs|fk_installation_job_updated_by|tenant_id,updated_by|employees|tenant_id,username",
                    "installation_events|fk_installation_event_job|tenant_id,installation_id|installation_jobs|tenant_id,id",
                    "installation_events|fk_installation_event_actor|tenant_id,actor_username|employees|tenant_id,username",
                    "service_requests|fk_service_request_order|tenant_id,order_id|orders|tenant_id,id",
                    "service_requests|fk_service_request_installation|tenant_id,installation_id|installation_jobs|tenant_id,id",
                    "service_requests|fk_service_request_assignee|tenant_id,assigned_to|employees|tenant_id,username",
                    "service_request_events|fk_service_request_event_request|tenant_id,service_request_id|service_requests|tenant_id,id",
                    "warranty_records|fk_warranty_order_item|tenant_id,order_id,product_id|order_items|tenant_id,order_id,product_id",
                    "warranty_records|fk_warranty_installation|tenant_id,installation_id|installation_jobs|tenant_id,id",
                    "warranty_records|fk_warranty_registered_by|tenant_id,registered_by|employees|tenant_id,username",
                    "warranty_events|fk_warranty_event_record|tenant_id,warranty_id|warranty_records|tenant_id,id",
                    "warranty_events|fk_warranty_event_actor|tenant_id,actor_id|employees|tenant_id,username",
                    "warranty_claims|fk_warranty_claim_coverage|tenant_id,warranty_id|warranty_records|tenant_id,id",
                    "warranty_claims|fk_warranty_claim_assignee|tenant_id,assigned_to|employees|tenant_id,username",
                    "warranty_claim_events|fk_warranty_claim_event_claim|tenant_id,claim_id|warranty_claims|tenant_id,id",
                    "warranty_claim_evidence|fk_warranty_claim_evidence_claim|tenant_id,claim_id|warranty_claims|tenant_id,id",
                    "service_visits|fk_service_visit_claim|tenant_id,warranty_claim_id|warranty_claims|tenant_id,id",
                    "service_visits|fk_service_visit_request|tenant_id,service_request_id|service_requests|tenant_id,id",
                    "service_visits|fk_service_visit_assignee|tenant_id,assigned_to|employees|tenant_id,username",
                    "service_visits|fk_service_visit_created_by|tenant_id,created_by|employees|tenant_id,username",
                    "service_visits|fk_service_visit_updated_by|tenant_id,updated_by|employees|tenant_id,username",
                    "service_visit_events|fk_service_visit_event_visit|tenant_id,service_visit_id|service_visits|tenant_id,id",
                    "service_visit_events|fk_service_visit_event_actor|tenant_id,actor_username|employees|tenant_id,username",
                    "service_sla_policies|fk_service_sla_policy_actor|tenant_id,updated_by|employees|tenant_id,username",
                    "service_case_sla|fk_service_case_sla_request|tenant_id,service_request_id|service_requests|tenant_id,id",
                    "service_case_sla|fk_service_case_sla_claim|tenant_id,warranty_claim_id|warranty_claims|tenant_id,id",
                    "service_sla_events|fk_service_sla_event_clock|tenant_id,service_case_sla_id|service_case_sla|tenant_id,id",
                    "service_sla_policy_audit|fk_service_sla_policy_audit_policy|tenant_id,case_type,priority|service_sla_policies|tenant_id,case_type,priority",
                    "service_sla_policy_audit|fk_service_sla_policy_audit_actor|tenant_id,actor_username|employees|tenant_id,username",
                    "warehouses|fk_warehouses_branch|tenant_id,branch_id|branches|tenant_id,id",
                    "warehouses|fk_warehouses_created_by|tenant_id,created_by|employees|tenant_id,username",
                    "warehouses|fk_warehouses_updated_by|tenant_id,updated_by|employees|tenant_id,username",
                    "warehouse_inventory|fk_warehouse_inventory_warehouse|tenant_id,warehouse_id|warehouses|tenant_id,id",
                    "warehouse_inventory|fk_warehouse_inventory_product|tenant_id,product_id|products|tenant_id,id",
                    "inventory_transfers|fk_inventory_transfer_source_branch|tenant_id,source_branch_id|branches|tenant_id,id",
                    "inventory_transfers|fk_inventory_transfer_destination_branch|tenant_id,destination_branch_id|branches|tenant_id,id",
                    "inventory_transfers|fk_inventory_transfer_source_warehouse|tenant_id,source_branch_id,source_warehouse_id|warehouses|tenant_id,branch_id,id",
                    "inventory_transfers|fk_inventory_transfer_destination_warehouse|tenant_id,destination_branch_id,destination_warehouse_id|warehouses|tenant_id,branch_id,id",
                    "inventory_transfers|fk_inventory_transfer_product|tenant_id,product_id|products|tenant_id,id",
                    "inventory_transfers|fk_inventory_transfer_created_by|tenant_id,created_by|employees|tenant_id,username",
                    "inventory_transfers|fk_inventory_transfer_approved_by|tenant_id,approved_by|employees|tenant_id,username",
                    "inventory_transfers|fk_inventory_transfer_dispatched_by|tenant_id,dispatched_by|employees|tenant_id,username",
                    "inventory_transfers|fk_inventory_transfer_completed_by|tenant_id,completed_by|employees|tenant_id,username",
                    "inventory_transfer_events|fk_inventory_transfer_event_transfer|tenant_id,transfer_id|inventory_transfers|tenant_id,id",
                    "inventory_transfer_events|fk_inventory_transfer_event_actor|tenant_id,actor_username|employees|tenant_id,username",
                    "inventory_transfer_movements|fk_inventory_transfer_movement_transfer|tenant_id,transfer_id|inventory_transfers|tenant_id,id",
                    "inventory_transfer_movements|fk_inventory_transfer_movement_branch|tenant_id,branch_id|branches|tenant_id,id",
                    "inventory_transfer_movements|fk_inventory_transfer_movement_warehouse|tenant_id,branch_id,warehouse_id|warehouses|tenant_id,branch_id,id",
                    "inventory_transfer_movements|fk_inventory_transfer_movement_product|tenant_id,product_id|products|tenant_id,id",
                    "inventory_transfer_movements|fk_inventory_transfer_movement_actor|tenant_id,actor_username|employees|tenant_id,username",
                    "warehouse_audit_events|fk_warehouse_audit_warehouse|tenant_id,warehouse_id|warehouses|tenant_id,id",
                    "warehouse_audit_events|fk_warehouse_audit_actor|tenant_id,actor_username|employees|tenant_id,username",
                    "online_return_policies|fk_online_return_policy_actor|tenant_id,updated_by|employees|tenant_id,username",
                    "online_return_policy_events|fk_online_return_policy_event_actor|tenant_id,actor_username|employees|tenant_id,username",
                    "online_returns|fk_online_return_order|tenant_id,order_id|orders|tenant_id,id",
                    "online_returns|fk_online_return_reviewer|tenant_id,reviewed_by|employees|tenant_id,username",
                    "online_return_items|fk_online_return_item_return|tenant_id,return_id|online_returns|tenant_id,id",
                    "online_return_items|fk_online_return_item_order_line|tenant_id,order_id,product_id|order_items|tenant_id,order_id,product_id",
                    "online_return_events|fk_online_return_event_return|tenant_id,return_id|online_returns|tenant_id,id",
                    "service_sla_escalation_policies|fk_service_sla_escalation_policy_creator|tenant_id,created_by|employees|tenant_id,username",
                    "service_sla_escalation_policies|fk_service_sla_escalation_policy_updater|tenant_id,updated_by|employees|tenant_id,username",
                    "service_sla_escalations|fk_service_sla_escalation_clock|tenant_id,service_case_sla_id|service_case_sla|tenant_id,id",
                    "service_sla_escalations|fk_service_sla_escalation_ack_actor|tenant_id,acknowledged_by|employees|tenant_id,username",
                    "service_sla_escalation_events|fk_service_sla_escalation_event|tenant_id,escalation_id|service_sla_escalations|tenant_id,id",
                    "service_sla_escalation_policy_audit|fk_service_sla_escalation_policy_audit_policy|tenant_id,policy_id|service_sla_escalation_policies|tenant_id,id",
                    "service_sla_escalation_policy_audit|fk_service_sla_escalation_policy_audit_actor|tenant_id,actor_username|employees|tenant_id,username",
                    "shipment_serial_assets|fk_shipment_serial_asset_shipment|tenant_id,shipment_id|shipments|tenant_id,id",
                    "shipment_serial_assets|fk_shipment_serial_asset_order|tenant_id,order_id|orders|tenant_id,id",
                    "shipment_serial_assets|fk_shipment_serial_asset_order_item|tenant_id,order_id,product_id|order_items|tenant_id,order_id,product_id",
                    "shipment_serial_assets|fk_shipment_serial_asset_product|tenant_id,product_id|products|tenant_id,id",
                    "shipment_serial_assets|fk_shipment_serial_asset_actor|tenant_id,recorded_by|employees|tenant_id,username",
                    "installation_serial_asset_links|fk_installation_serial_asset_asset|tenant_id,serial_asset_id,order_id|shipment_serial_assets|tenant_id,id,order_id",
                    "installation_serial_asset_links|fk_installation_serial_asset_job|tenant_id,order_id,installation_id|installation_jobs|tenant_id,order_id,id",
                    "installation_serial_asset_links|fk_installation_serial_asset_actor|tenant_id,linked_by|employees|tenant_id,username",
                    "shipment_serial_asset_events|fk_shipment_serial_asset_event_asset|tenant_id,serial_asset_id|shipment_serial_assets|tenant_id,id",
                    "shipment_serial_asset_events|fk_shipment_serial_asset_event_actor|tenant_id,actor_username|employees|tenant_id,username",
                    "inventory_receipt_serial_assets|fk_inventory_receipt_serial_asset_receipt|tenant_id,branch_id,receipt_id,product_id|inventory_receipts|tenant_id,branch_id,id,product_id",
                    "inventory_receipt_serial_assets|fk_inventory_receipt_serial_asset_product|tenant_id,product_id|products|tenant_id,id",
                    "inventory_receipt_serial_assets|fk_inventory_receipt_serial_asset_actor|tenant_id,recorded_by|employees|tenant_id,username",
                    "inventory_serial_asset_positions|fk_inventory_serial_asset_position_source|tenant_id,serial_asset_id,product_id|inventory_receipt_serial_assets|tenant_id,id,product_id",
                    "inventory_serial_asset_positions|fk_inventory_serial_asset_position_branch|tenant_id,branch_id|branches|tenant_id,id",
                    "inventory_serial_asset_positions|fk_inventory_serial_asset_position_warehouse|tenant_id,branch_id,warehouse_id|warehouses|tenant_id,branch_id,id",
                    "inventory_serial_asset_positions|fk_inventory_serial_asset_position_reserved_transfer|tenant_id,reserved_transfer_id,product_id|inventory_transfers|tenant_id,id,product_id",
                    "inventory_serial_asset_positions|fk_inventory_serial_asset_position_transit_transfer|tenant_id,in_transit_transfer_id,product_id|inventory_transfers|tenant_id,id,product_id",
                    "inventory_transfer_serial_assets|fk_inventory_transfer_serial_transfer|tenant_id,transfer_id,product_id|inventory_transfers|tenant_id,id,product_id",
                    "inventory_transfer_serial_assets|fk_inventory_transfer_serial_source|tenant_id,receipt_serial_asset_id,product_id|inventory_receipt_serial_assets|tenant_id,id,product_id",
                    "inventory_serial_asset_movements|fk_inventory_serial_asset_movement_source|tenant_id,serial_asset_id,product_id|inventory_receipt_serial_assets|tenant_id,id,product_id",
                    "inventory_serial_asset_movements|fk_inventory_serial_asset_movement_transfer|tenant_id,transfer_id,product_id|inventory_transfers|tenant_id,id,product_id",
                    "inventory_serial_asset_movements|fk_inventory_serial_asset_movement_actor|tenant_id,actor_username|employees|tenant_id,username",
                    "installation_checklist_items|fk_installation_checklist_job|tenant_id,installation_id|installation_jobs|tenant_id,id",
                    "installation_checklist_items|fk_installation_checklist_actor|tenant_id,completed_by|employees|tenant_id,username",
                    "installation_checklist_events|fk_installation_checklist_event_item|tenant_id,installation_id,item_key|installation_checklist_items|tenant_id,installation_id,item_key",
                    "installation_checklist_events|fk_installation_checklist_event_actor|tenant_id,actor_username|employees|tenant_id,username",
                    "cart_package_items|fk_cart_package_cart|tenant_id,cart_id|carts|tenant_id,id",
                    "cart_package_items|fk_cart_package_package|tenant_id,package_id|solar_packages|tenant_id,id",
                    "order_package_lines|fk_order_package_order|tenant_id,order_id|orders|tenant_id,id",
                    "order_package_lines|fk_order_package_catalogue|tenant_id,package_id|solar_packages|tenant_id,id",
                    "order_package_components|fk_order_package_component_line|tenant_id,order_id,package_id|order_package_lines|tenant_id,order_id,package_id",
                    "order_package_components|fk_order_package_component_product|tenant_id,product_id|products|tenant_id,id",
                    "marketplace_enquiry_status_events|fk_enquiry_status_event_owner|tenant_id,enquiry_id|marketplace_enquiries|tenant_id,id",
                    "marketplace_enquiries|fk_marketplace_enquiry_assignee|tenant_id,assigned_to|employees|tenant_id,username",
                    "marketplace_enquiries|fk_marketplace_enquiry_updated_by|tenant_id,updated_by|employees|tenant_id,username",
                    "shipment_serial_assets|fk_shipment_serial_asset_receipt_source|tenant_id,receipt_serial_asset_id,product_id|inventory_receipt_serial_assets|tenant_id,id,product_id"
            );
            assertThat(expectedCompositeTenantEdges)
                    .as("the consolidated V1 schema inventory remains a 225-edge acceptance baseline")
                    .hasSize(225);

            // V9 adds seven tenant-qualified POS document and credit-note relationships.
            // These remain outside the V1-only 225-edge evidence manifest, but the full
            // migrated schema must still expose exactly these additional ordered FK tuples.
            Set<String> expectedPostV1CompositeTenantEdges = Set.of(
                    "pos_document_records|fk_pos_document_order|tenant_id,branch_id,order_id|orders|tenant_id,branch_id,id",
                    "pos_document_records|fk_pos_document_actor|tenant_id,branch_id,issued_by|employees|tenant_id,branch_id,username",
                    "pos_document_records|fk_pos_document_original|tenant_id,original_document_id|pos_document_records|tenant_id,id",
                    "pos_credit_notes|fk_pos_credit_note_document|tenant_id,document_id|pos_document_records|tenant_id,id",
                    "pos_credit_notes|fk_pos_credit_note_order|tenant_id,branch_id,order_id|orders|tenant_id,branch_id,id",
                    "pos_credit_notes|fk_pos_credit_note_invoice|tenant_id,original_invoice_id|pos_document_records|tenant_id,id",
                    "pos_credit_notes|fk_pos_credit_note_actor|tenant_id,branch_id,issued_by|employees|tenant_id,branch_id,username");
            assertThat(expectedPostV1CompositeTenantEdges)
                    .as("V9 post-baseline POS document and credit-note tenant keys")
                    .hasSize(7);

            // V10 adds tenant-qualified supplier, purchase-order, and warehouse-receipt relationships.
            // These are asserted separately from the unchanged V1 DML evidence manifest.
            Set<String> expectedPostV10CompositeTenantEdges = Set.of(
                    "purchase_orders|fk_purchase_orders_supplier|tenant_id,supplier_id|suppliers|tenant_id,id",
                    "purchase_orders|fk_purchase_orders_ordered_by|tenant_id,ordered_by|employees|tenant_id,username",
                    "supplier_products|fk_supplier_products_updated_by|tenant_id,updated_by|employees|tenant_id,username",
                    "purchase_order_receipt_allocations|fk_po_receipt_allocations_actor|tenant_id,received_by|employees|tenant_id,username",
                    "suppliers|fk_suppliers_updated_by|tenant_id,updated_by|employees|tenant_id,username",
                    "supplier_products|fk_supplier_products_created_by|tenant_id,created_by|employees|tenant_id,username",
                    "purchase_order_items|fk_purchase_order_items_product|tenant_id,product_id|products|tenant_id,id",
                    "purchase_order_items|fk_purchase_order_items_order|tenant_id,purchase_order_id|purchase_orders|tenant_id,id",
                    "purchase_order_audit_events|fk_purchase_order_audit_order|tenant_id,purchase_order_id|purchase_orders|tenant_id,id",
                    "suppliers|fk_suppliers_created_by|tenant_id,created_by|employees|tenant_id,username",
                    "purchase_order_receipt_allocations|fk_po_receipt_allocations_item|tenant_id,purchase_order_id,purchase_order_item_id,product_id|purchase_order_items|tenant_id,purchase_order_id,id,product_id",
                    "purchase_order_receipt_allocations|fk_po_receipt_allocations_inventory_receipt|tenant_id,branch_id,inventory_receipt_id,product_id|inventory_receipts|tenant_id,branch_id,id,product_id",
                    "inventory_receipts|fk_inventory_receipts_warehouse|tenant_id,branch_id,warehouse_id|warehouses|tenant_id,branch_id,id",
                    "purchase_orders|fk_purchase_orders_submitted_by|tenant_id,submitted_by|employees|tenant_id,username",
                    "purchase_orders|fk_purchase_orders_warehouse|tenant_id,branch_id,warehouse_id|warehouses|tenant_id,branch_id,id",
                    "supplier_audit_events|fk_supplier_audit_supplier|tenant_id,supplier_id|suppliers|tenant_id,id",
                    "purchase_order_audit_events|fk_purchase_order_audit_actor|tenant_id,actor_username|employees|tenant_id,username",
                    "purchase_orders|fk_purchase_orders_cancelled_by|tenant_id,cancelled_by|employees|tenant_id,username",
                    "supplier_products|fk_supplier_products_product|tenant_id,product_id|products|tenant_id,id",
                    "supplier_products|fk_supplier_products_supplier|tenant_id,supplier_id|suppliers|tenant_id,id",
                    "supplier_audit_events|fk_supplier_audit_actor|tenant_id,actor_username|employees|tenant_id,username",
                    "purchase_orders|fk_purchase_orders_created_by|tenant_id,created_by|employees|tenant_id,username",
                    "purchase_orders|fk_purchase_orders_branch|tenant_id,branch_id|branches|tenant_id,id",
                    "purchase_order_receipt_allocations|fk_po_receipt_allocations_order|tenant_id,branch_id,purchase_order_id|purchase_orders|tenant_id,branch_id,id",
                    "purchase_orders|fk_purchase_orders_approved_by|tenant_id,approved_by|employees|tenant_id,username");
            assertThat(expectedPostV10CompositeTenantEdges)
                    .as("V10 supplier, purchase-order and receipt tenant keys")
                    .hasSize(25);

            Set<String> expectedFullMigrationCompositeTenantEdges = new HashSet<>(expectedCompositeTenantEdges);
            assertThat(expectedFullMigrationCompositeTenantEdges.addAll(expectedPostV1CompositeTenantEdges)).isTrue();
            assertThat(expectedFullMigrationCompositeTenantEdges.addAll(expectedPostV10CompositeTenantEdges)).isTrue();
            assertThat(expectedFullMigrationCompositeTenantEdges)
                    .as("V1 plus V9 and V10 full migration composite-FK inventory")
                    .hasSize(257);

            Set<String> discoveredCompositeTenantEdges = new HashSet<>(db.queryForList("""
                    SELECT CONCAT(k.table_name,'|',k.constraint_name,'|',
                                  GROUP_CONCAT(k.column_name ORDER BY k.ordinal_position SEPARATOR ','),
                                  '|',k.referenced_table_name,'|',
                                  GROUP_CONCAT(k.referenced_column_name
                                    ORDER BY k.position_in_unique_constraint SEPARATOR ','))
                      FROM information_schema.key_column_usage k
                     WHERE k.table_schema=? AND k.referenced_table_name IS NOT NULL
                       AND EXISTS (
                         SELECT 1 FROM information_schema.columns child
                          WHERE child.table_schema=k.table_schema
                            AND child.table_name=k.table_name
                            AND child.column_name='tenant_id'
                       )
                       AND EXISTS (
                         SELECT 1 FROM information_schema.columns parent
                          WHERE parent.table_schema=k.referenced_table_schema
                            AND parent.table_name=k.referenced_table_name
                            AND parent.column_name='tenant_id'
                       )
                     GROUP BY k.table_name,k.constraint_name,k.referenced_table_name
                    HAVING SUM(k.column_name='tenant_id')>0
                       AND SUM(k.referenced_column_name='tenant_id')>0
                    """, String.class, schema));
            assertThat(discoveredCompositeTenantEdges)
                    .as("all 225 V1, seven V9 and twenty-five V10 tenant-owned composite FK definitions and their ordered columns")
                    .containsExactlyInAnyOrderElementsOf(expectedFullMigrationCompositeTenantEdges);

            assertForeignKey(db, schema, "pos_document_records", "tenant_id,branch_id,order_id",
                    "orders", "tenant_id,branch_id,id");
            assertForeignKey(db, schema, "pos_document_records", "tenant_id,branch_id,issued_by",
                    "employees", "tenant_id,branch_id,username");
            assertForeignKey(db, schema, "pos_document_records", "tenant_id,original_document_id",
                    "pos_document_records", "tenant_id,id");
            assertForeignKey(db, schema, "pos_credit_notes", "tenant_id,document_id",
                    "pos_document_records", "tenant_id,id");
            assertForeignKey(db, schema, "pos_credit_notes", "tenant_id,branch_id,order_id",
                    "orders", "tenant_id,branch_id,id");
            assertForeignKey(db, schema, "pos_credit_notes", "tenant_id,original_invoice_id",
                    "pos_document_records", "tenant_id,id");
            assertForeignKey(db, schema, "pos_credit_notes", "tenant_id,branch_id,issued_by",
                    "employees", "tenant_id,branch_id,username");

            // Every discovered tenant-owned table must be represented by exactly
            // one ownership classification; all of its tenant-scoped foreign keys
            // are checked above against MySQL's actual ordered key metadata.
            assertThat(db.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.key_column_usage
                    WHERE table_schema=? AND referenced_table_name IS NOT NULL
                      AND column_name='tenant_id'
                    """, Integer.class, schema)).isGreaterThan(0);

            // Every parent key used by tenant-scoped relationships must include
            // tenant_id in the unique key, not merely in an unrelated index.
            assertUniqueKey(db, schema, "branches", "tenant_id,id");
            assertUniqueKey(db, schema, "employees", "tenant_id,branch_id,username");
            assertUniqueKey(db, schema, "registers", "tenant_id,branch_id,id");
            assertUniqueKey(db, schema, "pos_sessions", "tenant_id,branch_id,id");
            assertUniqueKey(db, schema, "products", "tenant_id,id");
            assertUniqueKey(db, schema, "inventory_receipts", "tenant_id,branch_id,id,product_id");
            assertUniqueKey(db, schema, "inventory_receipt_serial_assets", "tenant_id,id,product_id");
            assertUniqueKey(db, schema, "inventory_receipt_serial_assets", "tenant_id,serial_number");
            assertUniqueKey(db, schema, "orders", "tenant_id,id");
            assertUniqueKey(db, schema, "orders", "tenant_id,branch_id,session_id,id");
            assertUniqueKey(db, schema, "orders", "tenant_id,branch_id,cashier,session_id,id");
            assertUniqueKey(db, schema, "carts", "tenant_id,id");
            assertUniqueKey(db, schema, "solar_packages", "tenant_id,id");
            assertUniqueKey(db, schema, "order_package_lines", "tenant_id,order_id,package_id");
            assertUniqueKey(db, schema, "tenant_customers", "tenant_id,id");
            assertUniqueKey(db, schema, "pos_returns", "tenant_id,id");
            assertUniqueKey(db, schema, "pos_cash_refunds", "tenant_id,id");
            assertUniqueKey(db, schema, "tenant_subscriptions", "tenant_id,id");
            assertUniqueKey(db, schema, "subscription_invoices", "tenant_id,id");
            assertUniqueKey(db, schema, "vendor_roles", "tenant_id,id");
            assertUniqueKey(db, schema, "marketplace_enquiries", "tenant_id,id");
            assertUniqueKey(db, schema, "online_returns", "tenant_id,id");
            assertUniqueKey(db, schema, "online_return_items", "tenant_id,return_id,product_id");
            assertUniqueKey(db, schema, "site_surveys", "tenant_id,id");
            assertUniqueKey(db, schema, "quotations", "tenant_id,id");
            assertUniqueKey(db, schema, "vendor_payment_accounts", "tenant_id,id");
            assertUniqueKey(db, schema, "vendor_payment_accounts", "tenant_id,provider_key");
            assertUniqueKey(db, schema, "quotation_revisions", "tenant_id,id");
            assertUniqueKey(db, schema, "quotation_revisions", "tenant_id,quotation_id,revision_number");
            assertUniqueKey(db, schema, "quotation_lines", "tenant_id,quotation_revision_id,line_number");
            assertUniqueKey(db, schema, "service_visits", "tenant_id,id");
            assertUniqueKey(db, schema, "service_sla_policies", "tenant_id,case_type,priority");
            assertUniqueKey(db, schema, "service_case_sla", "tenant_id,id");
            assertUniqueKey(db, schema, "service_case_sla", "tenant_id,service_request_id");
            assertUniqueKey(db, schema, "service_case_sla", "tenant_id,warranty_claim_id");
            assertUniqueKey(db, schema, "warehouses", "tenant_id,id");
            assertUniqueKey(db, schema, "warehouses", "tenant_id,branch_id,id");
            assertUniqueKey(db, schema, "inventory_transfers", "tenant_id,id");
            assertUniqueKey(db, schema, "suppliers", "tenant_id,id");
            assertUniqueKey(db, schema, "supplier_products", "tenant_id,supplier_id,product_id");
            assertUniqueKey(db, schema, "purchase_orders", "tenant_id,id");
            assertUniqueKey(db, schema, "purchase_orders", "tenant_id,branch_id,id");
            assertUniqueKey(db, schema, "purchase_orders", "tenant_id,po_number");
            assertUniqueKey(db, schema, "purchase_order_items", "tenant_id,id");
            assertUniqueKey(db, schema, "purchase_order_items", "tenant_id,purchase_order_id,id,product_id");
            assertUniqueKey(db, schema, "purchase_order_receipt_allocations", "tenant_id,id");
            assertUniqueKey(db, schema, "purchase_order_receipt_allocations", "tenant_id,purchase_order_id,command_key");
            assertUniqueKey(db, schema, "purchase_order_receipt_allocations", "tenant_id,branch_id,inventory_receipt_id");
            assertForeignKey(db, schema, "suppliers", "tenant_id", "tenants", "id");
            assertForeignKey(db, schema, "suppliers", "tenant_id,created_by", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "suppliers", "tenant_id,updated_by", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "supplier_products", "tenant_id,supplier_id", "suppliers", "tenant_id,id");
            assertForeignKey(db, schema, "supplier_products", "tenant_id,product_id", "products", "tenant_id,id");
            assertForeignKey(db, schema, "supplier_products", "tenant_id,created_by", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "supplier_products", "tenant_id,updated_by", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "supplier_audit_events", "tenant_id,supplier_id", "suppliers", "tenant_id,id");
            assertForeignKey(db, schema, "supplier_audit_events", "tenant_id,actor_username", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "purchase_orders", "tenant_id,branch_id", "branches", "tenant_id,id");
            assertForeignKey(db, schema, "purchase_orders", "tenant_id,supplier_id", "suppliers", "tenant_id,id");
            assertForeignKey(db, schema, "purchase_orders", "tenant_id,branch_id,warehouse_id", "warehouses", "tenant_id,branch_id,id");
            assertForeignKey(db, schema, "purchase_orders", "tenant_id,created_by", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "purchase_orders", "tenant_id,submitted_by", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "purchase_orders", "tenant_id,approved_by", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "purchase_orders", "tenant_id,ordered_by", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "purchase_orders", "tenant_id,cancelled_by", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "purchase_order_items", "tenant_id,purchase_order_id", "purchase_orders", "tenant_id,id");
            assertForeignKey(db, schema, "purchase_order_items", "tenant_id,product_id", "products", "tenant_id,id");
            assertForeignKey(db, schema, "purchase_order_audit_events", "tenant_id,purchase_order_id", "purchase_orders", "tenant_id,id");
            assertForeignKey(db, schema, "purchase_order_audit_events", "tenant_id,actor_username", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "purchase_order_receipt_allocations", "tenant_id,branch_id,purchase_order_id", "purchase_orders", "tenant_id,branch_id,id");
            assertForeignKey(db, schema, "purchase_order_receipt_allocations", "tenant_id,purchase_order_id,purchase_order_item_id,product_id", "purchase_order_items", "tenant_id,purchase_order_id,id,product_id");
            assertForeignKey(db, schema, "purchase_order_receipt_allocations", "tenant_id,branch_id,inventory_receipt_id,product_id", "inventory_receipts", "tenant_id,branch_id,id,product_id");
            assertForeignKey(db, schema, "purchase_order_receipt_allocations", "tenant_id,received_by", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "inventory_receipt_serial_assets", "tenant_id,branch_id,receipt_id,product_id", "inventory_receipts", "tenant_id,branch_id,id,product_id");
            assertForeignKey(db, schema, "inventory_receipt_serial_assets", "tenant_id,product_id", "products", "tenant_id,id");
            assertForeignKey(db, schema, "inventory_receipt_serial_assets", "tenant_id,recorded_by", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "shipment_serial_assets", "tenant_id,receipt_serial_asset_id,product_id", "inventory_receipt_serial_assets", "tenant_id,id,product_id");
            assertForeignKey(db, schema, "marketplace_enquiries", "tenant_id,customer_id", "tenant_customers", "tenant_id,customer_id");
            assertForeignKey(db, schema, "marketplace_enquiries", "tenant_id,product_id", "products", "tenant_id,id");
            assertForeignKey(db, schema, "site_surveys", "tenant_id,enquiry_id", "marketplace_enquiries", "tenant_id,id");
            assertForeignKey(db, schema, "marketplace_enquiry_status_events", "tenant_id,enquiry_id", "marketplace_enquiries", "tenant_id,id");
            assertForeignKey(db, schema, "site_surveys", "tenant_id,assigned_to", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "site_surveys", "tenant_id,created_by", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "site_surveys", "tenant_id,updated_by", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "quotations", "tenant_id,enquiry_id", "marketplace_enquiries", "tenant_id,id");
            assertForeignKey(db, schema, "quotations", "tenant_id,customer_id", "tenant_customers", "tenant_id,customer_id");
            assertForeignKey(db, schema, "quotation_revisions", "tenant_id,quotation_id", "quotations", "tenant_id,id");
            assertForeignKey(db, schema, "quotation_lines", "tenant_id,quotation_id", "quotations", "tenant_id,id");
            assertForeignKey(db, schema, "quotation_lines", "tenant_id,quotation_revision_id", "quotation_revisions", "tenant_id,id");
            assertForeignKey(db, schema, "quotation_lines", "tenant_id,product_id", "products", "tenant_id,id");
            assertForeignKey(db, schema, "quotation_audit_events", "tenant_id,quotation_id", "quotations", "tenant_id,id");
            assertForeignKey(db, schema, "quotation_audit_events", "tenant_id,revision_id", "quotation_revisions", "tenant_id,id");
            assertForeignKey(db, schema, "vendor_payment_accounts", "tenant_id,submitted_by", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "vendor_payment_accounts", "tenant_id,updated_by", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "vendor_payment_account_events", "tenant_id,account_id", "vendor_payment_accounts", "tenant_id,id");
            assertForeignKey(db, schema, "vendor_payment_account_events", "tenant_id,actor_username", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "warehouses", "tenant_id,branch_id", "branches", "tenant_id,id");
            assertForeignKey(db, schema, "warehouses", "tenant_id,created_by", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "warehouses", "tenant_id,updated_by", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "warehouse_inventory", "tenant_id,warehouse_id", "warehouses", "tenant_id,id");
            assertForeignKey(db, schema, "warehouse_inventory", "tenant_id,product_id", "products", "tenant_id,id");
            assertForeignKey(db, schema, "inventory_transfers", "tenant_id,source_branch_id", "branches", "tenant_id,id");
            assertForeignKey(db, schema, "inventory_transfers", "tenant_id,destination_branch_id", "branches", "tenant_id,id");
            assertForeignKey(db, schema, "inventory_transfers", "tenant_id,source_branch_id,source_warehouse_id", "warehouses", "tenant_id,branch_id,id");
            assertForeignKey(db, schema, "inventory_transfers", "tenant_id,destination_branch_id,destination_warehouse_id", "warehouses", "tenant_id,branch_id,id");
            assertForeignKey(db, schema, "inventory_transfers", "tenant_id,product_id", "products", "tenant_id,id");
            assertForeignKey(db, schema, "inventory_transfers", "tenant_id,created_by", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "inventory_transfer_events", "tenant_id,transfer_id", "inventory_transfers", "tenant_id,id");
            assertForeignKey(db, schema, "inventory_transfer_events", "tenant_id,actor_username", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "inventory_transfer_movements", "tenant_id,transfer_id", "inventory_transfers", "tenant_id,id");
            assertForeignKey(db, schema, "inventory_transfer_movements", "tenant_id,branch_id", "branches", "tenant_id,id");
            assertForeignKey(db, schema, "inventory_transfer_movements", "tenant_id,branch_id,warehouse_id", "warehouses", "tenant_id,branch_id,id");
            assertForeignKey(db, schema, "inventory_transfer_movements", "tenant_id,product_id", "products", "tenant_id,id");
            assertForeignKey(db, schema, "inventory_transfer_movements", "tenant_id,actor_username", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "warehouse_audit_events", "tenant_id,warehouse_id", "warehouses", "tenant_id,id");
            assertForeignKey(db, schema, "warehouse_audit_events", "tenant_id,actor_username", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "service_visits", "tenant_id,warranty_claim_id", "warranty_claims", "tenant_id,id");
            assertForeignKey(db, schema, "service_visits", "tenant_id,service_request_id", "service_requests", "tenant_id,id");
            assertForeignKey(db, schema, "service_visits", "tenant_id,assigned_to", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "service_visits", "tenant_id,created_by", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "service_visits", "tenant_id,updated_by", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "service_visit_events", "tenant_id,service_visit_id", "service_visits", "tenant_id,id");
            assertForeignKey(db, schema, "service_visit_events", "tenant_id,actor_username", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "service_sla_policies", "tenant_id,updated_by", "employees", "tenant_id,username");
            assertForeignKey(db, schema, "service_case_sla", "tenant_id,service_request_id", "service_requests", "tenant_id,id");
            assertForeignKey(db, schema, "service_case_sla", "tenant_id,warranty_claim_id", "warranty_claims", "tenant_id,id");
            assertForeignKey(db, schema, "service_sla_events", "tenant_id,service_case_sla_id", "service_case_sla", "tenant_id,id");
            assertForeignKey(db, schema, "service_sla_policy_audit", "tenant_id,case_type,priority", "service_sla_policies", "tenant_id,case_type,priority");
            assertForeignKey(db, schema, "service_sla_policy_audit", "tenant_id,actor_username", "employees", "tenant_id,username");
            assertConstraint(db, schema, "site_surveys", "chk_site_survey_status", "CHECK");
            assertConstraint(db, schema, "vendor_payment_accounts", "chk_vendor_payment_account_status", "CHECK");
            assertConstraint(db, schema, "vendor_payment_accounts", "chk_vendor_payment_account_verification", "CHECK");
            assertConstraint(db, schema, "vendor_payment_account_events", "chk_vendor_payment_account_event_action", "CHECK");
            assertConstraint(db, schema, "marketplace_enquiries", "chk_marketplace_enquiry_status", "CHECK");
            assertConstraint(db, schema, "service_visits", "chk_service_visit_case", "CHECK");
            assertConstraint(db, schema, "service_visits", "chk_service_visit_status", "CHECK");
            assertConstraint(db, schema, "service_visits", "chk_service_visit_completion", "CHECK");
            assertConstraint(db, schema, "service_visit_events", "chk_service_visit_event_type", "CHECK");
            assertConstraint(db, schema, "service_visit_events", "chk_service_visit_event_status", "CHECK");
            assertConstraint(db, schema, "service_sla_policies", "chk_service_sla_policy_case", "CHECK");
            assertConstraint(db, schema, "service_sla_policies", "chk_service_sla_policy_targets", "CHECK");
            assertConstraint(db, schema, "service_case_sla", "chk_service_case_sla_parent", "CHECK");
            assertConstraint(db, schema, "service_case_sla", "chk_service_case_sla_targets", "CHECK");
            assertConstraint(db, schema, "service_sla_events", "chk_service_sla_event_type", "CHECK");
            assertConstraint(db, schema, "service_sla_policy_audit", "chk_service_sla_policy_audit_targets", "CHECK");

            // Derive every tenant-to-tenant FK edge from MySQL metadata and
            // assert that its referenced ordered column tuple is itself unique.
            // This covers parent keys beyond the hand-curated high-value list.
            for (String edge : db.queryForList("""
                    SELECT CONCAT(referenced_table_name,'|',
                                  GROUP_CONCAT(referenced_column_name
                                    ORDER BY position_in_unique_constraint SEPARATOR ','))
                    FROM information_schema.key_column_usage
                    WHERE table_schema=? AND referenced_table_name IS NOT NULL
                    GROUP BY constraint_name,table_name,referenced_table_name
                    HAVING SUM(column_name='tenant_id') > 0
                       AND SUM(referenced_column_name='tenant_id') > 0
                    """, String.class, schema)) {
                int separator=edge.indexOf('|');
                assertThat(separator).isGreaterThan(0);
                assertUniqueKey(db,schema,edge.substring(0,separator),edge.substring(separator+1));
            }
        });
    }

    @Test
    void namedTenantAndPlatformConstraintsExposeExpectedMetadata() throws Exception {
        withSchema((url, user, password, schema) -> {
            flyway(url, user, password, schema).migrate();
            JdbcTemplate db = jdbc(url, user, password);

            assertConstraint(db, schema, "tenants", "chk_tenant_lifecycle", "CHECK");
            assertConstraint(db, schema, "platform_audit_events", "chk_platform_audit_outcome", "CHECK");
            assertConstraint(db, schema, "platform_support_access", "chk_support_expiry", "CHECK");
            assertConstraint(db, schema, "platform_configuration", "chk_platform_config_secret", "CHECK");
            assertConstraint(db, schema, "subscription_plan_versions", "chk_plan_interval", "CHECK");
            assertConstraint(db, schema, "subscription_plan_versions", "chk_plan_limits", "CHECK");
            assertConstraint(db, schema, "tenant_subscriptions", "chk_subscription_status", "CHECK");
            assertConstraint(db, schema, "subscription_invoices", "chk_sub_invoice_status", "CHECK");
            assertConstraint(db, schema, "subscription_payments", "chk_sub_payment_status", "CHECK");
            assertConstraint(db, schema, "vendor_role_permissions",
                    "chk_vendor_role_permission_no_platform", "CHECK");
            assertConstraint(db, schema, "platform_user_permissions", "chk_platform_permissions_v47", "CHECK");

            // Complete named-constraint inventory retained in the consolidated baseline.
            // The earlier permission CHECK is represented by the final expanded
            // allow-list; the final metadata is verified directly from information_schema.
            Set<String> namedTenantAndPlatformConstraints = Set.of(
                    "chk_tenant_lifecycle", "fk_platform_audit_actor", "fk_platform_audit_tenant",
                    "chk_platform_audit_outcome", "fk_support_tenant", "fk_support_actor",
                    "fk_support_revoker", "chk_support_expiry", "fk_platform_config_actor",
                    "chk_platform_config_secret", "fk_plan_version_plan", "fk_plan_version_actor",
                    "chk_plan_interval", "chk_plan_limits", "fk_subscription_tenant",
                    "fk_subscription_plan_version", "chk_subscription_status", "fk_sub_invoice_tenant",
                    "fk_sub_invoice_subscription", "chk_sub_invoice_status", "fk_sub_payment_tenant",
                    "fk_sub_payment_invoice", "chk_sub_payment_status", "fk_sub_event_tenant",
                    "fk_sub_event_subscription", "fk_sub_event_actor", "fk_invitation_user",
                    "uk_tenant_subscription_tenant_id", "uk_tenant_effective_subscription",
                    "uk_sub_invoice_tenant_id", "fk_sub_invoice_subscription_owner",
                    "fk_sub_payment_invoice_owner", "fk_platform_mfa_token_user",
                    "uk_vendor_role_tenant_key", "uk_vendor_role_tenant_id", "fk_vendor_role_tenant",
                    "fk_vendor_role_created_by", "fk_vendor_role_updated_by",
                    "fk_vendor_role_permission_role", "fk_vendor_role_permission_actor",
                    "chk_vendor_role_permission_no_platform", "fk_employee_role_employee",
                    "fk_employee_role_role", "fk_employee_role_assigned_by",
                    "fk_employee_role_revoked_by", "fk_employee_register_employee",
                    "fk_employee_register_register", "fk_employee_register_assigned_by",
                    "fk_employee_register_revoked_by", "fk_vendor_access_audit_tenant",
                    "fk_vendor_access_audit_actor", "fk_vendor_access_audit_subject",
                    "chk_platform_permissions_v47");
            Set<String> installedConstraintNames = new HashSet<>(db.queryForList("""
                    SELECT constraint_name FROM information_schema.table_constraints
                    WHERE table_schema=?
                    """, String.class, schema));
            assertThat(installedConstraintNames).containsAll(namedTenantAndPlatformConstraints);
            assertThat(db.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.triggers
                    WHERE trigger_schema=? AND event_object_table='platform_audit_events'
                      AND trigger_name IN ('trg_platform_audit_no_update','trg_platform_audit_no_delete')
                    """, Integer.class, schema)).isEqualTo(2);
            assertThat(db.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.triggers
                    WHERE trigger_schema=? AND event_object_table='vendor_payment_account_events'
                      AND trigger_name IN ('trg_vendor_payment_account_events_no_update','trg_vendor_payment_account_events_no_delete')
                    """, Integer.class, schema)).isEqualTo(2);
            assertThat(db.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.triggers
                    WHERE trigger_schema=? AND event_object_table='service_request_events'
                      AND trigger_name IN ('trg_service_request_events_no_update','trg_service_request_events_no_delete')
                    """, Integer.class, schema)).isEqualTo(2);
            assertThat(db.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.triggers
                    WHERE trigger_schema=? AND event_object_table='warranty_records'
                      AND trigger_name IN ('trg_warranty_records_no_update','trg_warranty_records_no_delete')
                    """, Integer.class, schema)).isEqualTo(2);
            assertThat(db.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.triggers
                    WHERE trigger_schema=? AND event_object_table='warranty_events'
                      AND trigger_name IN ('trg_warranty_events_no_update','trg_warranty_events_no_delete')
                    """, Integer.class, schema)).isEqualTo(2);
            assertThat(db.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.triggers
                    WHERE trigger_schema=? AND event_object_table='warranty_claim_events'
                      AND trigger_name IN ('trg_warranty_claim_events_no_update','trg_warranty_claim_events_no_delete')
                    """, Integer.class, schema)).isEqualTo(2);
            assertThat(db.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.triggers
                    WHERE trigger_schema=? AND event_object_table='warranty_claim_evidence'
                      AND trigger_name IN ('trg_warranty_claim_evidence_no_update','trg_warranty_claim_evidence_no_delete')
                    """, Integer.class, schema)).isEqualTo(2);

            assertConstraint(db, schema, "tenant_subscriptions", "uk_tenant_subscription_tenant_id", "UNIQUE");
            assertConstraint(db, schema, "subscription_invoices", "uk_sub_invoice_tenant_id", "UNIQUE");
            assertConstraint(db, schema, "vendor_roles", "uk_vendor_role_tenant_id", "UNIQUE");
            assertConstraint(db, schema, "subscription_invoices",
                    "fk_sub_invoice_subscription_owner", "FOREIGN KEY");
            assertConstraint(db, schema, "subscription_payments",
                    "fk_sub_payment_invoice_owner", "FOREIGN KEY");
            assertConstraint(db, schema, "subscription_events",
                    "fk_sub_event_subscription_owner", "FOREIGN KEY");
            assertConstraint(db, schema, "vendor_role_permissions",
                    "fk_vendor_role_permission_role", "FOREIGN KEY");
            assertConstraint(db, schema, "employee_role_assignments",
                    "fk_employee_role_employee", "FOREIGN KEY");
            assertConstraint(db, schema, "employee_register_assignments",
                    "fk_employee_register_register", "FOREIGN KEY");

            assertForeignKey(db, schema, "subscription_invoices", "tenant_id,subscription_id",
                    "tenant_subscriptions", "tenant_id,id");
            assertForeignKey(db, schema, "subscription_payments", "tenant_id,subscription_invoice_id",
                    "subscription_invoices", "tenant_id,id");
            assertForeignKey(db, schema, "subscription_events", "tenant_id,subscription_id",
                    "tenant_subscriptions", "tenant_id,id");
            assertForeignKey(db, schema, "employees", "tenant_id,branch_id",
                    "branches", "tenant_id,id");
            assertForeignKey(db, schema, "registers", "tenant_id,branch_id",
                    "branches", "tenant_id,id");
            assertForeignKey(db, schema, "employee_role_assignments", "tenant_id,branch_id,username",
                    "employees", "tenant_id,branch_id,username");
            assertForeignKey(db, schema, "employee_register_assignments", "tenant_id,branch_id,username",
                    "employees", "tenant_id,branch_id,username");
            assertForeignKey(db, schema, "employee_register_assignments", "tenant_id,branch_id,register_id",
                    "registers", "tenant_id,branch_id,id");
            assertForeignKey(db, schema, "pos_drawer_tenders", "tenant_id,branch_id,session_id",
                    "pos_sessions", "tenant_id,branch_id,id");
            assertForeignKey(db, schema, "pos_drawer_tenders", "tenant_id,branch_id,session_id,order_reference",
                    "orders", "tenant_id,branch_id,session_id,id");
            assertForeignKey(db, schema, "pos_active_drafts", "tenant_id,branch_id,cashier,session_id,order_reference",
                    "orders", "tenant_id,branch_id,cashier,session_id,id");

            assertGeneratedColumn(db, schema, "pos_sessions", "active_register");
            assertGeneratedColumn(db, schema, "carts", "active_customer_id");
            assertGeneratedColumn(db, schema, "tenant_subscriptions", "active_tenant_id");
        });
    }

    @Test
    void generatedPosSessionColumnAndMysqlStockLocationCheckBehaveAsDeclared() throws Exception {
        withSchema((url, user, password, schema) -> {
            flyway(url, user, password, schema).migrate();
            JdbcTemplate db = jdbc(url, user, password);
            db.update("INSERT INTO tenants(id,name) VALUES(991001,'P2 generated-column tenant')");
            db.update("INSERT INTO branches(id,tenant_id,name) VALUES(991011,991001,'P2 generated-column branch')");
            db.update("""
                    INSERT INTO users(id,username,password_hash,enabled)
                    VALUES(991012,'p2-cashier','not-a-login-secret',TRUE)
                    """);
            db.update("""
                    INSERT INTO employees(username,tenant_id,branch_id,enabled)
                    VALUES('p2-cashier',991001,991011,TRUE)
                    """);
            db.update("""
                    INSERT INTO pos_stock_locations
                    (tenant_id,branch_id,stock_location_id,location_code,display_name,active)
                    VALUES(991001,991011,991011,'POS_DEFAULT','P2 POS stock',TRUE)
                    """);
            db.update("INSERT INTO registers(id,tenant_id,branch_id) VALUES(991011,991001,991011)");
            db.update("""
                    INSERT INTO pos_sessions
                    (id,tenant_id,branch_id,cashier,register_id,state,opening_float)
                    VALUES('p2-open-session',991001,991011,'p2-cashier',991011,'OPEN',0.00)
                    """);
            assertThat(db.queryForObject(
                    "SELECT active_register FROM pos_sessions WHERE id='p2-open-session'", Long.class))
                    .isEqualTo(991011L);
            db.update("UPDATE pos_sessions SET state='CLOSED' WHERE id='p2-open-session'");
            assertThat(db.queryForObject(
                    "SELECT active_register FROM pos_sessions WHERE id='p2-open-session'", Long.class))
                    .isNull();

            assertThatThrownBy(() -> db.update("""
                    INSERT INTO pos_stock_locations
                    (tenant_id,branch_id,stock_location_id,location_code,display_name,active)
                    VALUES(991001,991011,991012,'POS_DEFAULT','invalid branch stock',TRUE)
                    """)).hasMessageContaining("chk_pos_stock_location_branch_key");
        });
    }

    @Test
    void platformAuditIsAppendOnlyAndFinancialHistoryRejectsParentDeletion() throws Exception {
        withSchema((url, user, password, schema) -> {
            flyway(url, user, password, schema).migrate();
            JdbcTemplate db = jdbc(url, user, password);

            db.update("""
                    INSERT INTO users(id,username,password_hash,enabled)
                    VALUES(993001,'p2-audit-actor','not-a-login-secret',TRUE)
                    """);
            db.update("INSERT INTO tenants(id,name) VALUES(993011,'P2 financial tenant'),(993012,'P2 second financial tenant')");
            db.update("""
                    INSERT INTO platform_audit_events(actor_username,action,resource_type,tenant_id,outcome)
                    VALUES('p2-audit-actor','P2_IMMUTABILITY_TEST','TEST',993011,'SUCCESS')
                    """);
            Long auditId = db.queryForObject("""
                    SELECT MAX(id) FROM platform_audit_events
                    WHERE action='P2_IMMUTABILITY_TEST'
                    """, Long.class);
            assertThat(auditId).isNotNull();
            assertThatThrownBy(() -> db.update("""
                    UPDATE platform_audit_events SET reason='tampered' WHERE id=?
                    """, auditId)).hasMessageContaining("immutable");
            assertThatThrownBy(() -> db.update("""
                    UPDATE platform_audit_events SET tenant_id=993012 WHERE id=?
                    """, auditId)).hasMessageContaining("immutable");
            assertThat(db.queryForObject("""
                    SELECT tenant_id FROM platform_audit_events WHERE id=?
                    """, Long.class, auditId)).isEqualTo(993011L);
            assertThatThrownBy(() -> db.update("DELETE FROM platform_audit_events WHERE id=?", auditId))
                    .hasMessageContaining("cannot be deleted");
            assertThat(db.queryForObject("""
                    SELECT COUNT(*) FROM platform_audit_events WHERE id=?
                    """, Integer.class, auditId)).isEqualTo(1);

            db.update("""
                    INSERT INTO subscription_plans(id,plan_key,display_name,active,current_version)
                    VALUES(993021,'p2-test-plan','P2 Test Plan',TRUE,1)
                    """);
            db.update("""
                    INSERT INTO subscription_plan_versions
                    (plan_id,version,price,currency,billing_interval,max_users,max_storage_mb,max_branches,
                     max_warehouses,entitlements,grace_days,tax_metadata,invoice_description,created_by)
                    VALUES(993021,1,100.0000,'INR','MONTHLY',5,1000,2,0,'{}',7,'{}','P2 test plan','p2-audit-actor')
                    """);
            db.update("""
                    INSERT INTO tenant_subscriptions
                    (id,tenant_id,plan_id,plan_version,status,billing_period_start,billing_period_end,terms_snapshot)
                    VALUES(993031,993011,993021,1,'ACTIVE','2026-01-01','2026-02-01','{}'),
                          (993032,993012,993021,1,'ACTIVE','2026-01-01','2026-02-01','{}')
                    """);
            db.update("""
                    INSERT INTO subscription_invoices
                    (tenant_id,subscription_id,invoice_number,billing_period_start,billing_period_end,currency,
                     plan_snapshot,subtotal,tax_amount,total,status,due_at)
                    VALUES(993011,993031,'P2-INV-993031','2026-01-01','2026-02-01','INR','{}',
                           100.0000,0.0000,100.0000,'OPEN','2026-02-15 00:00:00'),
                          (993012,993032,'P2-INV-993032','2026-01-01','2026-02-01','INR','{}',
                           100.0000,0.0000,100.0000,'OPEN','2026-02-15 00:00:00')
                    """);
            Long invoiceId = db.queryForObject("""
                    SELECT id FROM subscription_invoices WHERE invoice_number='P2-INV-993031'
                    """, Long.class);
            Long foreignInvoiceId = db.queryForObject("""
                    SELECT id FROM subscription_invoices WHERE invoice_number='P2-INV-993032'
                    """, Long.class);
            db.update("""
                    INSERT INTO subscription_payments
                    (tenant_id,subscription_invoice_id,provider,platform_merchant_reference,idempotency_key,
                     amount,currency,status)
                    VALUES(993011,?,'TEST','P2-MERCHANT-993031','P2-IDEMPOTENCY-993031',
                           100.0000,'INR','SUCCEEDED'),
                          (993012,?,'TEST','P2-MERCHANT-993032','P2-IDEMPOTENCY-993032',
                           100.0000,'INR','SUCCEEDED')
                    """, invoiceId, foreignInvoiceId);
            db.update("""
                    INSERT INTO subscription_events(tenant_id,subscription_id,new_status,actor_username,reason)
                    VALUES(993011,993031,'ACTIVE','p2-audit-actor','P2 delete restriction test'),
                          (993012,993032,'ACTIVE','p2-audit-actor','P2 second tenant positive control')
                    """);
            Long subscriptionEventId = db.queryForObject("""
                    SELECT id FROM subscription_events
                    WHERE tenant_id=993011 AND subscription_id=993031
                    ORDER BY id DESC LIMIT 1
                    """, Long.class);
            Long subscriptionPaymentId = db.queryForObject("""
                    SELECT id FROM subscription_payments
                    WHERE tenant_id=993011 AND subscription_invoice_id=?
                    ORDER BY id DESC LIMIT 1
                    """, Long.class, invoiceId);

            // Positive same-tenant ownership is represented in both tenants.
            // Tenant substitution is not the only negative case: each child must
            // also reject a real parent ID owned by the other tenant while its
            // own tenant_id remains unchanged.
            assertForeignKeyRejected("subscription_invoices foreign subscription INSERT", () -> db.update("""
                    INSERT INTO subscription_invoices
                    (tenant_id,subscription_id,invoice_number,billing_period_start,billing_period_end,currency,
                     plan_snapshot,subtotal,tax_amount,total,status,due_at)
                    VALUES(993011,993032,'P2-FOREIGN-SUBSCRIPTION-INVOICE','2026-01-01','2026-02-01','INR','{}',
                           100.0000,0.0000,100.0000,'OPEN','2026-02-15 00:00:00')
                    """));
            assertForeignKeyRejected("subscription_invoices foreign subscription UPDATE",
                    () -> db.update("UPDATE subscription_invoices SET subscription_id=993032 WHERE id=?", invoiceId));
            assertForeignKeyRejected("subscription_payments foreign invoice INSERT", () -> db.update("""
                    INSERT INTO subscription_payments
                    (tenant_id,subscription_invoice_id,provider,platform_merchant_reference,idempotency_key,
                     amount,currency,status)
                    VALUES(993011,?,'TEST','P2-FOREIGN-MERCHANT','P2-FOREIGN-IDEMPOTENCY',
                           100.0000,'INR','SUCCEEDED')
                    """, foreignInvoiceId));
            assertForeignKeyRejected("subscription_payments foreign invoice UPDATE",
                    () -> db.update("UPDATE subscription_payments SET subscription_invoice_id=? WHERE id=?",
                            foreignInvoiceId, subscriptionPaymentId));
            assertForeignKeyRejected("subscription_events foreign subscription INSERT", () -> db.update("""
                    INSERT INTO subscription_events(tenant_id,subscription_id,new_status,actor_username,reason)
                    VALUES(993011,993032,'ACTIVE','p2-audit-actor','foreign subscription must fail')
                    """));
            assertForeignKeyRejected("subscription_events foreign subscription UPDATE",
                    () -> db.update("UPDATE subscription_events SET subscription_id=993032 WHERE id=?",
                            subscriptionEventId));
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO subscription_invoices
                    (tenant_id,subscription_id,invoice_number,billing_period_start,billing_period_end,currency,
                     plan_snapshot,subtotal,tax_amount,total,status,due_at)
                    VALUES(993012,993031,'P2-CROSS-TENANT-INVOICE','2026-01-01','2026-02-01','INR','{}',
                           100.0000,0.0000,100.0000,'OPEN','2026-02-15 00:00:00')
                    """)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThatThrownBy(() -> db.update("""
                    UPDATE subscription_invoices SET tenant_id=993012 WHERE id=?
                    """, invoiceId)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO subscription_payments
                    (tenant_id,subscription_invoice_id,provider,platform_merchant_reference,idempotency_key,
                     amount,currency,status)
                    VALUES(993012,?,'TEST','P2-CROSS-TENANT-MERCHANT','P2-CROSS-TENANT-IDEMPOTENCY',
                           100.0000,'INR','SUCCEEDED')
                    """, invoiceId)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThatThrownBy(() -> db.update("""
                    UPDATE subscription_payments SET tenant_id=993012
                    WHERE tenant_id=993011 AND subscription_invoice_id=?
                    """, invoiceId)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO subscription_events(tenant_id,subscription_id,new_status,actor_username,reason)
                    VALUES(993012,993031,'ACTIVE','p2-audit-actor','cross-tenant must fail')
                    """)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThatThrownBy(() -> db.update("""
                    UPDATE subscription_events SET tenant_id=993012
                    WHERE tenant_id=993011 AND subscription_id=993031
                    """)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);

            assertThatThrownBy(() -> db.update("DELETE FROM subscription_invoices WHERE id=?", invoiceId))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThatThrownBy(() -> db.update("DELETE FROM tenant_subscriptions WHERE id=993031"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThatThrownBy(() -> db.update(
                    "DELETE FROM subscription_plan_versions WHERE plan_id=993021 AND version=1"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThatThrownBy(() -> db.update("DELETE FROM subscription_plans WHERE id=993021"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM subscription_invoices WHERE id=?",
                    Integer.class, invoiceId)).isEqualTo(1);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM subscription_payments WHERE tenant_id=993011 AND subscription_invoice_id=?",
                    Integer.class, invoiceId)).isEqualTo(1);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM subscription_events WHERE tenant_id=993011 AND subscription_id=993031",
                    Integer.class)).isEqualTo(1);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM tenant_subscriptions WHERE id=993031",
                    Integer.class)).isEqualTo(1);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM subscription_plan_versions WHERE plan_id=993021 AND version=1",
                    Integer.class)).isEqualTo(1);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM subscription_plans WHERE id=993021",
                    Integer.class)).isEqualTo(1);

            for (String constraint : Set.of("fk_sub_payment_invoice_owner",
                    "fk_sub_invoice_subscription_owner", "fk_sub_event_subscription_owner")) {
                assertThat(db.queryForObject("""
                        SELECT COUNT(*) FROM information_schema.referential_constraints
                        WHERE constraint_schema=? AND constraint_name=? AND delete_rule IN ('RESTRICT','NO ACTION')
                        """, Integer.class, schema, constraint))
                        .as("%s must prevent financial-history parent deletion", constraint)
                        .isEqualTo(1);
            }

            // No FK may cascade-delete or null out referenced financial history.
            // This is a schema-wide guard over the implemented commercial and
            // financial parent tables, not just the subscription invoice fixture.
            assertThat(db.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.referential_constraints r
                    JOIN information_schema.key_column_usage k
                      ON k.constraint_schema=r.constraint_schema
                     AND k.constraint_name=r.constraint_name
                     AND k.table_name=r.table_name
                    WHERE r.constraint_schema=?
                      AND k.referenced_table_name IN (
                        'orders','vendor_invoices','subscription_invoices','subscription_payments',
                        'pos_returns','pos_cash_refunds','inventory_receipts','inventory_ledger',
                        'pos_drawer_tenders','pos_cash_movements','platform_audit_events',
                        'vendor_access_audit_events','receipt_document_audit','pos_audit'
                      )
                      AND r.delete_rule NOT IN ('RESTRICT','NO ACTION')
                    """, Integer.class, schema)).isZero();
        });
    }

    @Test
    void mysqlUtcTimestampRoundTripPreservesTheExactInstant() throws Exception {
        withSchema((url, user, password, schema) -> {
            flyway(url, user, password, schema).migrate();
            try (Connection connection = DriverManager.getConnection(url, user, password);
                 Statement statement = connection.createStatement()) {
                statement.execute("SET time_zone = '+00:00'");
                statement.execute("INSERT INTO tenants(id,name) VALUES(995001,'P2 UTC timestamp tenant')");
                java.time.Instant expected = java.time.Instant.parse("2026-11-22T07:08:09Z");
                try (var update = connection.prepareStatement(
                        "UPDATE tenants SET created_at=?,updated_at=? WHERE id=995001")) {
                    var utc = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
                    update.setTimestamp(1, java.sql.Timestamp.from(expected), utc);
                    update.setTimestamp(2, java.sql.Timestamp.from(expected), utc);
                    update.executeUpdate();
                }
                try (var select = connection.prepareStatement(
                        "SELECT created_at FROM tenants WHERE id=995001");
                     ResultSet rows = select.executeQuery()) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getTimestamp(1,
                            java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))).toInstant())
                            .isEqualTo(expected);
                    assertThat(rows.next()).isFalse();
                }
                try (ResultSet zone = statement.executeQuery("SELECT @@session.time_zone")) {
                    assertThat(zone.next()).isTrue();
                    assertThat(zone.getString(1)).isEqualTo("+00:00");
                }
            }
        });
    }

    @Test
    void versionColumnsSupportCompareAndSwapWithoutStaleOverwrite() throws Exception {
        withSchema((url, user, password, schema) -> {
            flyway(url, user, password, schema).migrate();
            JdbcTemplate db = jdbc(url, user, password);
            db.update("INSERT INTO tenants(id,name) VALUES(992001,'P2 optimistic tenant')");
            assertThat(db.update("""
                    UPDATE tenants SET name='winner',version=version+1 WHERE id=992001 AND version=0
                    """)).isEqualTo(1);
            assertThat(db.update("""
                    UPDATE tenants SET name='stale loser',version=version+1 WHERE id=992001 AND version=0
                    """)).isZero();
            assertThat(db.queryForObject("SELECT name FROM tenants WHERE id=992001", String.class))
                    .isEqualTo("winner");
            assertThat(db.queryForObject("SELECT version FROM tenants WHERE id=992001", Long.class))
                    .isEqualTo(1L);
        });
    }

    @Test
    void namedCheckConstraintsRejectInvalidTenantPlatformBillingAndRoleRowsOnMysql() throws Exception {
        withSchema((url, user, password, schema) -> {
            flyway(url, user, password, schema).migrate();
            JdbcTemplate db = jdbc(url, user, password);
            db.update("""
                    INSERT INTO users(id,username,password_hash,enabled)
                    VALUES(994001,'p2-check-actor','not-a-login-secret',TRUE)
                    """);
            db.update("INSERT INTO tenants(id,name) VALUES(994011,'P2 check tenant')");
            db.update("INSERT INTO customer_profiles(id,user_id) VALUES(994001,994001)");
            db.update("""
                    INSERT INTO carts(id,tenant_id,customer_id,state)
                    VALUES('p2-active-cart',994011,994001,'ACTIVE')
                    """);
            assertThat(db.queryForObject("SELECT active_customer_id FROM carts WHERE id='p2-active-cart'",Long.class))
                    .isEqualTo(994001L);
            db.update("UPDATE carts SET state='ARCHIVED' WHERE id='p2-active-cart'");
            assertThat(db.queryForObject("SELECT active_customer_id FROM carts WHERE id='p2-active-cart'",Long.class))
                    .isNull();
            db.update("INSERT INTO branches(id,tenant_id,name) VALUES(994021,994011,'P2 check branch')");
            db.update("""
                    INSERT INTO employees(username,tenant_id,branch_id,enabled)
                    VALUES('p2-check-actor',994011,994021,TRUE)
                    """);

            assertThatThrownBy(() -> db.update(
                    "UPDATE tenants SET lifecycle_status='NOT_A_LIFECYCLE' WHERE id=994011"))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO platform_audit_events(actor_username,action,resource_type,tenant_id,outcome)
                    VALUES('p2-check-actor','P2_BAD_OUTCOME','TEST',994011,'NOT_AN_OUTCOME')
                    """)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO platform_support_access(tenant_id,actor_username,purpose,ticket_reference,expires_at)
                    VALUES(994011,'p2-check-actor','P2 invalid expiry','P2-EXPIRY','2000-01-01 00:00:00')
                    """)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            db.update("""
                    INSERT INTO platform_support_access(tenant_id,actor_username,purpose,ticket_reference,granted_at,expires_at)
                    VALUES(994011,'p2-check-actor','P2 valid expiry','P2-VALID-EXPIRY','2026-01-01 00:00:00','2026-01-02 00:00:00')
                    """);
            Long supportId=db.queryForObject("SELECT MAX(id) FROM platform_support_access WHERE ticket_reference='P2-VALID-EXPIRY'",Long.class);
            assertThatThrownBy(() -> db.update("UPDATE platform_support_access SET expires_at='2025-12-31 00:00:00' WHERE id=?",supportId))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO platform_configuration(config_key,category,plain_value,secret_reference,is_sensitive,updated_by)
                    VALUES('p2-invalid-secret','SECURITY','plain-secret',NULL,TRUE,'p2-check-actor')
                    """)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            db.update("""
                    INSERT INTO platform_configuration(config_key,category,secret_reference,is_sensitive,updated_by)
                    VALUES('p2-valid-secret','SECURITY','vault://p2/test',TRUE,'p2-check-actor')
                    """);
            assertThatThrownBy(() -> db.update("UPDATE platform_configuration SET plain_value='leaked' WHERE config_key='p2-valid-secret'"))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
            db.update("""
                    INSERT INTO platform_configuration(config_key,category,plain_value,is_sensitive,updated_by)
                    VALUES('p2-valid-plain','GENERAL','safe value',FALSE,'p2-check-actor')
                    """);
            assertThatThrownBy(() -> db.update("UPDATE platform_configuration SET secret_reference='vault://unexpected' WHERE config_key='p2-valid-plain'"))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);

            db.update("""
                    INSERT INTO subscription_plans(id,plan_key,display_name,active,current_version)
                    VALUES(994031,'p2-check-plan','P2 Check Plan',TRUE,1)
                    """);
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO subscription_plan_versions
                    (plan_id,version,price,currency,billing_interval,max_users,max_storage_mb,max_branches,
                     max_warehouses,entitlements,grace_days,tax_metadata,invoice_description,created_by)
                    VALUES(994099,1,100.0000,'INR','MONTHLY',5,1000,2,0,'{}',7,'{}','missing parent plan','p2-check-actor')
                    """)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO subscription_plan_versions
                    (plan_id,version,price,currency,billing_interval,max_users,max_storage_mb,max_branches,
                     max_warehouses,entitlements,grace_days,tax_metadata,invoice_description,created_by)
                    VALUES(994031,1,100.0000,'INR','WEEKLY',5,1000,2,0,'{}',7,'{}','P2 invalid interval','p2-check-actor')
                    """)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO subscription_plan_versions
                    (plan_id,version,price,currency,billing_interval,max_users,max_storage_mb,max_branches,
                     max_warehouses,entitlements,grace_days,tax_metadata,invoice_description,created_by)
                    VALUES(994031,2,-1.0000,'INR','MONTHLY',5,1000,2,0,'{}',7,'{}','P2 invalid price','p2-check-actor')
                    """)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            db.update("""
                    INSERT INTO subscription_plan_versions
                    (plan_id,version,price,currency,billing_interval,max_users,max_storage_mb,max_branches,
                     max_warehouses,entitlements,grace_days,tax_metadata,invoice_description,created_by)
                    VALUES(994031,3,100.0000,'INR','MONTHLY',5,1000,2,0,'{}',7,'{}','P2 valid plan version','p2-check-actor')
                    """);
            assertThatThrownBy(() -> db.update("UPDATE subscription_plan_versions SET billing_interval='WEEKLY' WHERE plan_id=994031 AND version=3"))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(() -> db.update("UPDATE subscription_plan_versions SET max_users=0 WHERE plan_id=994031 AND version=3"))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO tenant_subscriptions
                    (id,tenant_id,plan_id,plan_version,status,billing_period_start,billing_period_end,terms_snapshot)
                    VALUES(994040,994011,994031,99,'PENDING','2026-01-01','2026-02-01','{}')
                    """)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO tenant_subscriptions
                    (id,tenant_id,plan_id,plan_version,status,billing_period_start,billing_period_end,terms_snapshot)
                    VALUES(994041,994011,994031,3,'NOT_A_STATUS','2026-01-01','2026-02-01','{}')
                    """)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            db.update("""
                    INSERT INTO tenant_subscriptions
                    (id,tenant_id,plan_id,plan_version,status,billing_period_start,billing_period_end,terms_snapshot)
                    VALUES(994042,994011,994031,3,'ACTIVE','2026-01-01','2026-02-01','{}')
                    """);
            assertThat(db.queryForObject("SELECT active_tenant_id FROM tenant_subscriptions WHERE id=994042",Long.class))
                    .isEqualTo(994011L);
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO tenant_subscriptions
                    (id,tenant_id,plan_id,plan_version,status,billing_period_start,billing_period_end,terms_snapshot)
                    VALUES(994043,994011,994031,3,'ACTIVE','2026-02-01','2026-03-01','{}')
                    """)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(() -> db.update("UPDATE tenant_subscriptions SET plan_version=99 WHERE id=994042"))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(() -> db.update("UPDATE tenant_subscriptions SET status='NOT_A_STATUS' WHERE id=994042"))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
            db.update("UPDATE tenant_subscriptions SET status='CANCELLED' WHERE id=994042");
            assertThat(db.queryForObject("SELECT active_tenant_id FROM tenant_subscriptions WHERE id=994042",Long.class))
                    .isNull();
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO subscription_invoices
                    (tenant_id,subscription_id,invoice_number,billing_period_start,billing_period_end,currency,
                     plan_snapshot,subtotal,tax_amount,total,status,due_at)
                    VALUES(994011,994042,'P2-BAD-INVOICE-STATUS','2026-01-01','2026-02-01','INR','{}',
                           100.0000,0.0000,100.0000,'NOT_A_STATUS','2026-02-15 00:00:00')
                    """)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            db.update("""
                    INSERT INTO subscription_invoices
                    (tenant_id,subscription_id,invoice_number,billing_period_start,billing_period_end,currency,
                     plan_snapshot,subtotal,tax_amount,total,status,due_at)
                    VALUES(994011,994042,'P2-GOOD-INVOICE','2026-01-01','2026-02-01','INR','{}',
                           100.0000,0.0000,100.0000,'OPEN','2026-02-15 00:00:00')
                    """);
            Long invoiceId=db.queryForObject("SELECT id FROM subscription_invoices WHERE invoice_number='P2-GOOD-INVOICE'",Long.class);
            assertThatThrownBy(() -> db.update("UPDATE subscription_invoices SET status='NOT_A_STATUS' WHERE id=?",invoiceId))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO subscription_payments
                    (tenant_id,subscription_invoice_id,provider,platform_merchant_reference,idempotency_key,
                     amount,currency,status)
                    VALUES(994011,?,'TEST','P2-BAD-PAYMENT','P2-BAD-PAYMENT','100.0000','INR','NOT_A_STATUS')
                    """,invoiceId)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            db.update("""
                    INSERT INTO subscription_payments
                    (tenant_id,subscription_invoice_id,provider,platform_merchant_reference,idempotency_key,
                     amount,currency,status)
                    VALUES(994011,?,'TEST','P2-GOOD-PAYMENT','P2-GOOD-PAYMENT','100.0000','INR','PENDING')
                    """,invoiceId);
            assertThatThrownBy(() -> db.update("""
                    UPDATE subscription_payments SET status='NOT_A_STATUS'
                    WHERE tenant_id=994011 AND platform_merchant_reference='P2-GOOD-PAYMENT'
                    """)).isInstanceOf(org.springframework.dao.DataAccessException.class);

            db.update("""
                    INSERT INTO vendor_roles(id,tenant_id,role_key,display_name,created_by,updated_by)
                    VALUES(994051,994011,'p2-check-role','P2 Check Role','p2-check-actor','p2-check-actor')
                    """);
            db.update("""
                    INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
                    VALUES(994011,994051,'INVENTORY_VIEW','p2-check-actor')
                    """);
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
                    VALUES(994011,994051,'PLATFORM_CONFIG_MANAGE','p2-check-actor')
                    """)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(() -> db.update("""
                    UPDATE vendor_role_permissions SET permission='PLATFORM_CONFIG_MANAGE'
                    WHERE tenant_id=994011 AND role_id=994051 AND permission='INVENTORY_VIEW'
                    """)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            db.update("INSERT INTO platform_user_permissions(username,permission) VALUES('p2-check-actor','PLATFORM_TENANT_VIEW')");
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO platform_user_permissions(username,permission)
                    VALUES('p2-check-actor','NOT_A_PLATFORM_PERMISSION')
                    """)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(() -> db.update("""
                    UPDATE platform_user_permissions SET permission='NOT_A_PLATFORM_PERMISSION'
                    WHERE username='p2-check-actor' AND permission='PLATFORM_TENANT_VIEW'
                    """)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        });
    }


    @Test
    void tenantRoleAndResourceCompositeForeignKeysRejectCrossTenantInsertAndUpdateOnMysql() throws Exception {
        withSchema((url, user, password, schema) -> {
            flyway(url, user, password, schema).migrate();
            JdbcTemplate db = jdbc(url, user, password);

            db.update("INSERT INTO tenants(id,name) VALUES(996001,'P2 composite tenant A'),(996002,'P2 composite tenant B')");
            db.update("""
                    INSERT INTO branches(id,tenant_id,name)
                    VALUES(996011,996001,'P2 composite branch A'),
                          (996012,996002,'P2 composite branch B'),
                          (996013,996001,'P2 composite branch A2'),
                          (996014,996001,'P2 composite branch A without POS stock'),
                          (996016,996002,'P2 composite branch B without POS stock')
                    """);
            db.update("""
                    INSERT INTO pos_stock_locations
                    (tenant_id,branch_id,stock_location_id,location_code,display_name,active)
                    VALUES(996001,996011,996011,'POS_DEFAULT','P2 composite stock A',TRUE),
                          (996002,996012,996012,'POS_DEFAULT','P2 composite stock B',TRUE),
                          (996001,996013,996013,'POS_DEFAULT','P2 composite stock A2',TRUE)
                    """);
            // The employee table references global user identities. Seed
            // those parents first so this fixture reaches the tenant/branch
            // composite relationships it is intended to exercise.
            db.update("""
                    INSERT INTO users(id,username,password_hash,enabled)
                    VALUES(996001,'p2-composite-a','not-a-login-secret',TRUE),
                          (996002,'p2-composite-b','not-a-login-secret',TRUE),
                          (996003,'p2-composite-branch','not-a-login-secret',TRUE),
                          (996005,'p2-composite-branch14','not-a-login-secret',TRUE),
                          (996006,'p2-composite-branch16','not-a-login-secret',TRUE)
                    """);
            db.update("""
                    INSERT INTO employees(username,tenant_id,branch_id,enabled)
                    VALUES('p2-composite-a',996001,996011,TRUE),
                          ('p2-composite-b',996002,996012,TRUE),
                          ('p2-composite-branch',996001,996013,TRUE),
                          ('p2-composite-branch14',996001,996014,TRUE),
                          ('p2-composite-branch16',996002,996016,TRUE)
                    """);
            // FK-PROOF: registers_ibfk_1 same-tenant positive INSERT
            // FK-PROOF: fk_registers_pos_stock_location same-tenant positive INSERT
            db.update("""
                    INSERT INTO registers(id,tenant_id,branch_id)
                    VALUES(996021,996001,996011),(996022,996002,996012),
                          (996023,996001,996011),(996024,996001,996011),
                          (996025,996001,996013)
                    """);
            db.update("""
                    INSERT INTO products(id,tenant_id,sku,name,price,tax_rate,published)
                    VALUES(996101,996001,'P2-COMPOSITE-A','P2 Composite Product A',100.00,0.00,TRUE),
                          (996102,996002,'P2-COMPOSITE-B','P2 Composite Product B',100.00,0.00,TRUE)
                    """);
            // FK-PROOF: inventory_ibfk_2 same-tenant positive INSERT
            // FK-PROOF: inventory_ibfk_1 same-tenant positive INSERT
            // FK-PROOF: fk_inventory_pos_stock_location same-tenant positive INSERT
            db.update("""
                    INSERT INTO inventory(tenant_id,branch_id,product_id,quantity,reserved)
                    VALUES(996001,996011,996101,10,0),(996002,996012,996102,10,0)
                    """);
            // FK-PROOF: catalog_stock_ibfk_1 same-tenant positive INSERT
            // FK-PROOF: catalog_stock_ibfk_2 same-tenant positive INSERT
            // FK-PROOF: fk_catalog_stock_pos_stock_location same-tenant positive INSERT
            db.update("""
                    INSERT INTO catalog_stock(tenant_id,branch_id,product_id,available)
                    VALUES(996001,996011,996101,10),(996002,996012,996102,10)
                    """);
            // Valid same-tenant POS parents support the later isolated FK UPDATE probes.
            db.update("""
                    INSERT INTO pos_sessions(id,tenant_id,branch_id,cashier,register_id,state,opening_float)
                    VALUES('p2-composite-session-a',996001,996011,'p2-composite-a',996021,'CLOSED',0.00)
                    """);
            db.update("""
                    INSERT INTO orders(id,tenant_id,branch_id,cashier,session_id,sales_channel,
                        idempotency_key,request_hash,total,tax_invoice,status,stock_branch_id)
                    VALUES('p2-composite-order-a',996001,996011,'p2-composite-a','p2-composite-session-a',
                        'IN_STORE','p2-composite-order-a-key',REPEAT('a',64),100.00,FALSE,'DRAFT',996011)
                    """);
            db.update("""
                    INSERT INTO inventory_receipts(id,tenant_id,branch_id,product_id,quantity,actor,reason,
                        command_key,available_after,created_at)
                    VALUES('p2-composite-receipt-a',996001,996011,996101,2,'p2-composite-a',
                        'same-tenant receipt','p2-composite-receipt-a',12,CURRENT_TIMESTAMP),
                          ('p2-composite-receipt-b',996002,996012,996102,2,'p2-composite-b',
                        'same-tenant receipt','p2-composite-receipt-b',12,CURRENT_TIMESTAMP)
                    """);
            // FK-PROOF: fk_vendor_role_created_by same-tenant positive INSERT
            // FK-PROOF: fk_vendor_role_updated_by same-tenant positive INSERT
            db.update("""
                    INSERT INTO vendor_roles(id,tenant_id,role_key,display_name,created_by,updated_by)
                    VALUES(996031,996001,'p2-role-a','P2 Role A','p2-composite-a','p2-composite-a'),
                          (996032,996002,'p2-role-b','P2 Role B','p2-composite-b','p2-composite-b'),
                          (996033,996001,'p2-role-a2','P2 Role A2','p2-composite-a','p2-composite-a')
                    """);
            // FK-PROOF: fk_vendor_role_permission_role same-tenant positive INSERT
            // FK-PROOF: fk_vendor_role_permission_actor same-tenant positive INSERT
            db.update("""
                    INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
                    VALUES(996001,996031,'INVENTORY_VIEW','p2-composite-a')
                    """);
            // FK-PROOF: fk_employee_role_employee same-tenant positive INSERT
            // FK-PROOF: fk_employee_role_role same-tenant positive INSERT
            // FK-PROOF: fk_employee_role_assigned_by same-tenant positive INSERT
            // FK-PROOF: fk_employee_role_revoked_by same-tenant positive INSERT
            // FK-PROOF: fk_employee_role_revoked_by nullable-reference accepted
            db.update("""
                    INSERT INTO employee_role_assignments
                    (tenant_id,branch_id,username,role_id,active,assigned_by)
                    VALUES(996001,996011,'p2-composite-a',996031,TRUE,'p2-composite-a'),
                          (996001,996013,'p2-composite-branch',996031,TRUE,'p2-composite-a')
                    """);
            // FK-PROOF: fk_employee_register_employee same-tenant positive INSERT
            // FK-PROOF: fk_employee_register_register same-tenant positive INSERT
            // FK-PROOF: fk_employee_register_assigned_by same-tenant positive INSERT
            // FK-PROOF: fk_employee_register_revoked_by same-tenant positive INSERT
            // FK-PROOF: fk_employee_register_revoked_by nullable-reference accepted
            db.update("""
                    INSERT INTO employee_register_assignments
                    (tenant_id,branch_id,username,register_id,active,assigned_by)
                    VALUES(996001,996011,'p2-composite-a',996021,TRUE,'p2-composite-a'),
                          (996001,996013,'p2-composite-branch',996025,TRUE,'p2-composite-a')
                    """);
            // FK-PROOF: fk_vendor_access_audit_actor same-tenant positive INSERT
            // FK-PROOF: fk_vendor_access_audit_subject same-tenant positive INSERT
            db.update("""
                    INSERT INTO vendor_access_audit_events
                    (tenant_id,actor_username,subject_username,resource_type,action,reason)
                    VALUES(996001,'p2-composite-a','p2-composite-a','ROLE','P2_COMPOSITE_FIXTURE','same-tenant positive control')
                    """);
            // The audit subject is optional. NULL must remain a valid value
            // for the tenant-qualified employee FK; a non-NULL foreign subject
            // is rejected independently below.
            // FK-PROOF: fk_vendor_access_audit_subject nullable-reference accepted
            db.update("""
                    INSERT INTO vendor_access_audit_events
                    (tenant_id,actor_username,subject_username,resource_type,action,reason)
                    VALUES(996001,'p2-composite-a',NULL,'ROLE','P2_NULLABLE_SUBJECT','optional subject')
                    """);
            Long nullableSubjectAuditId = db.queryForObject("""
                    SELECT MAX(id) FROM vendor_access_audit_events
                    WHERE action='P2_NULLABLE_SUBJECT'
                    """, Long.class);
            assertThat(db.queryForObject("""
                    SELECT subject_username FROM vendor_access_audit_events WHERE id=?
                    """, String.class, nullableSubjectAuditId)).isNull();

            // Online orders have no branch/cashier/session context. The
            // nullable stock-branch FK must also accept NULL, and a valid
            // same-tenant stock branch can be set and cleared again.
            db.update("""
                    INSERT INTO users(id,username,password_hash,enabled)
                    VALUES(996004,'p2-composite-customer','not-a-login-secret',TRUE)
                    """);
            db.update("INSERT INTO customer_profiles(id,user_id) VALUES(996004,996004)");
            db.update("""
                    INSERT INTO orders
                    (id,tenant_id,customer_id,sales_channel,idempotency_key,request_hash,total,tax_invoice,stock_branch_id)
                    VALUES('p2-nullable-online-order',996001,996004,'ONLINE',
                           'p2-nullable-online-order-key',REPEAT('f',64),100.00,FALSE,NULL)
                    """);
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO orders
                    (id,tenant_id,customer_id,sales_channel,idempotency_key,request_hash,total,tax_invoice,stock_branch_id)
                    VALUES('p2-orphan-online-order',996999,996004,'ONLINE',
                           'p2-orphan-online-order-key',REPEAT('f',64),100.00,FALSE,NULL)
                    """)).hasMessageContaining("fk_orders_tenant");
            assertThat(db.queryForList("""
                    SELECT branch_id,cashier,session_id,stock_branch_id
                    FROM orders WHERE id='p2-nullable-online-order'
                    """).getFirst().values()).containsOnlyNulls();
            assertThat(db.update("""
                    UPDATE orders SET stock_branch_id=996013 WHERE id='p2-nullable-online-order'
                    """)).isEqualTo(1);
            assertThat(db.queryForObject("""
                    SELECT stock_branch_id FROM orders WHERE id='p2-nullable-online-order'
                    """, Long.class)).isEqualTo(996013L);
            assertThat(db.update("""
                    UPDATE orders SET stock_branch_id=NULL WHERE id='p2-nullable-online-order'
                    """)).isEqualTo(1);
            assertThat(db.queryForObject("""
                    SELECT stock_branch_id FROM orders WHERE id='p2-nullable-online-order'
                    """, Long.class)).isNull();
            // The order column participates in two distinct composite FKs.
            // Disable only the sibling edge in this disposable schema for each
            // probe so an error from one cannot masquerade as evidence for the other.
            db.update("ALTER TABLE orders DROP FOREIGN KEY fk_orders_inventory_stock_location");
            assertForeignKeyRejected("orders -> branches stock-branch foreign-parent UPDATE",
                    () -> db.update("""
                            UPDATE orders SET stock_branch_id=996012
                            WHERE id='p2-nullable-online-order'
                            """));
            db.update("""
                    ALTER TABLE orders
                    ADD CONSTRAINT fk_orders_inventory_stock_location
                    FOREIGN KEY (tenant_id,stock_branch_id)
                    REFERENCES pos_stock_locations(tenant_id,branch_id)
                    """);
            db.update("ALTER TABLE orders DROP FOREIGN KEY fk_order_stock_branch");
            try {
                assertForeignKeyRejected("orders -> pos_stock_locations stock-branch foreign-parent UPDATE",
                        () -> db.update("""
                                UPDATE orders SET stock_branch_id=996012
                                WHERE id='p2-nullable-online-order'
                                """));
            } finally {
                db.update("""
                        ALTER TABLE orders
                        ADD CONSTRAINT fk_order_stock_branch
                        FOREIGN KEY (tenant_id,stock_branch_id)
                        REFERENCES branches(tenant_id,id)
                        """);
            }

            // The same branch tuple participates in two independent foreign
            // keys on these child tables. Temporarily remove only the sibling FK
            // in this disposable schema so each 1452 failure is attributable to
            // the edge named in the probe rather than to an overlapping edge.
            db.update("""
                    UPDATE registers SET branch_id=996013 WHERE tenant_id=996001 AND id=996023
                    """);
            db.update("""
                    UPDATE registers SET branch_id=996011 WHERE tenant_id=996001 AND id=996023
                    """);
            // FK-PROOF: registers_ibfk_1 foreign-parent INSERT
            // FK-PROOF: registers_ibfk_1 foreign-parent UPDATE
            // FK-PROOF: registers_ibfk_1 tenant-substitution UPDATE
            assertIsolatedBranchForeignKeyRejects(db, "registers", "fk_registers_pos_stock_location",
                    "ALTER TABLE registers ADD CONSTRAINT fk_registers_pos_stock_location "
                    + "FOREIGN KEY (tenant_id,branch_id) REFERENCES pos_stock_locations(tenant_id,branch_id)",
                    "registers -> branches",
                    () -> db.update("INSERT INTO registers(id,tenant_id,branch_id) VALUES(996051,996001,996012)"),
                    () -> db.update("UPDATE registers SET branch_id=996012 WHERE tenant_id=996001 AND id=996023"),
                    () -> db.update("UPDATE registers SET tenant_id=996002 WHERE tenant_id=996001 AND id=996023"));
            // FK-PROOF: fk_registers_pos_stock_location foreign-parent INSERT
            // FK-PROOF: fk_registers_pos_stock_location foreign-parent UPDATE
            // FK-PROOF: fk_registers_pos_stock_location tenant-substitution UPDATE
            assertIsolatedBranchForeignKeyRejects(db, "registers", "registers_ibfk_1",
                    "ALTER TABLE registers ADD CONSTRAINT registers_ibfk_1 "
                    + "FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id)",
                    "registers -> pos_stock_locations",
                    () -> db.update("INSERT INTO registers(id,tenant_id,branch_id) VALUES(996052,996001,996012)"),
                    () -> db.update("UPDATE registers SET branch_id=996012 WHERE tenant_id=996001 AND id=996023"),
                    () -> db.update("UPDATE registers SET tenant_id=996002 WHERE tenant_id=996001 AND id=996023"));

            db.update("""
                    UPDATE inventory SET branch_id=996013
                    WHERE tenant_id=996001 AND branch_id=996011 AND product_id=996101
                    """);
            db.update("""
                    UPDATE inventory SET branch_id=996011
                    WHERE tenant_id=996001 AND branch_id=996013 AND product_id=996101
                    """);
            // FK-PROOF: inventory_ibfk_1 foreign-parent INSERT
            // FK-PROOF: inventory_ibfk_1 foreign-parent UPDATE
            // FK-PROOF: inventory_ibfk_1 tenant-substitution UPDATE
            assertIsolatedBranchForeignKeyRejects(db, "inventory", "fk_inventory_pos_stock_location",
                    "ALTER TABLE inventory ADD CONSTRAINT fk_inventory_pos_stock_location "
                    + "FOREIGN KEY (tenant_id,branch_id) REFERENCES pos_stock_locations(tenant_id,branch_id)",
                    "inventory -> branches",
                    () -> db.update("INSERT INTO inventory(tenant_id,branch_id,product_id,quantity,reserved) VALUES(996001,996012,996101,1,0)"),
                    () -> db.update("UPDATE inventory SET branch_id=996012 WHERE tenant_id=996001 AND branch_id=996011 AND product_id=996101"),
                    () -> db.update("UPDATE inventory SET tenant_id=996002,product_id=996102 WHERE tenant_id=996001 AND branch_id=996011 AND product_id=996101"));
            // FK-PROOF: fk_inventory_pos_stock_location foreign-parent INSERT
            // FK-PROOF: fk_inventory_pos_stock_location foreign-parent UPDATE
            // FK-PROOF: fk_inventory_pos_stock_location tenant-substitution UPDATE
            assertIsolatedBranchForeignKeyRejects(db, "inventory", "inventory_ibfk_1",
                    "ALTER TABLE inventory ADD CONSTRAINT inventory_ibfk_1 "
                    + "FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id)",
                    "inventory -> pos_stock_locations",
                    () -> db.update("INSERT INTO inventory(tenant_id,branch_id,product_id,quantity,reserved) VALUES(996001,996012,996101,1,0)"),
                    () -> db.update("UPDATE inventory SET branch_id=996012 WHERE tenant_id=996001 AND branch_id=996011 AND product_id=996101"),
                    () -> db.update("UPDATE inventory SET tenant_id=996002,product_id=996102 WHERE tenant_id=996001 AND branch_id=996011 AND product_id=996101"));

            // The two non-branch inventory relationships are independently
            // probed while the branch/location tuple remains a valid parent.
            // FK-PROOF: inventory_ibfk_2 foreign-parent INSERT
            assertForeignKeyRejected("inventory_ibfk_2 foreign-parent INSERT", () -> db.update(
                    "INSERT INTO inventory(tenant_id,branch_id,product_id,quantity,reserved) VALUES(996001,996011,996102,1,0)"));
            // FK-PROOF: inventory_ibfk_2 foreign-parent UPDATE
            assertForeignKeyRejected("inventory_ibfk_2 foreign-parent UPDATE", () -> db.update(
                    "UPDATE inventory SET product_id=996102 WHERE tenant_id=996001 AND branch_id=996011 AND product_id=996101"));
            // FK-PROOF: inventory_ibfk_2 tenant-substitution UPDATE
            assertForeignKeyRejected("inventory_ibfk_2 tenant-substitution UPDATE", () -> db.update(
                    "UPDATE inventory SET tenant_id=996002,branch_id=996012 WHERE tenant_id=996001 AND branch_id=996011 AND product_id=996101"));

            db.update("""
                    UPDATE catalog_stock SET branch_id=996013
                    WHERE tenant_id=996001 AND branch_id=996011 AND product_id=996101
                    """);
            db.update("""
                    UPDATE catalog_stock SET branch_id=996011
                    WHERE tenant_id=996001 AND branch_id=996013 AND product_id=996101
                    """);
            // FK-PROOF: catalog_stock_ibfk_2 foreign-parent INSERT
            // FK-PROOF: catalog_stock_ibfk_2 foreign-parent UPDATE
            // FK-PROOF: catalog_stock_ibfk_2 tenant-substitution UPDATE
            assertIsolatedBranchForeignKeyRejects(db, "catalog_stock", "fk_catalog_stock_pos_stock_location",
                    "ALTER TABLE catalog_stock ADD CONSTRAINT fk_catalog_stock_pos_stock_location "
                    + "FOREIGN KEY (tenant_id,branch_id) REFERENCES pos_stock_locations(tenant_id,branch_id)",
                    "catalog_stock -> branches",
                    () -> db.update("INSERT INTO catalog_stock(tenant_id,branch_id,product_id,available) VALUES(996001,996012,996101,1)"),
                    () -> db.update("UPDATE catalog_stock SET branch_id=996012 WHERE tenant_id=996001 AND branch_id=996011 AND product_id=996101"),
                    () -> db.update("UPDATE catalog_stock SET tenant_id=996002,product_id=996102 WHERE tenant_id=996001 AND branch_id=996011 AND product_id=996101"));
            // FK-PROOF: fk_catalog_stock_pos_stock_location foreign-parent INSERT
            // FK-PROOF: fk_catalog_stock_pos_stock_location foreign-parent UPDATE
            // FK-PROOF: fk_catalog_stock_pos_stock_location tenant-substitution UPDATE
            assertIsolatedBranchForeignKeyRejects(db, "catalog_stock", "catalog_stock_ibfk_2",
                    "ALTER TABLE catalog_stock ADD CONSTRAINT catalog_stock_ibfk_2 "
                    + "FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id)",
                    "catalog_stock -> pos_stock_locations",
                    () -> db.update("INSERT INTO catalog_stock(tenant_id,branch_id,product_id,available) VALUES(996001,996012,996101,1)"),
                    () -> db.update("UPDATE catalog_stock SET branch_id=996012 WHERE tenant_id=996001 AND branch_id=996011 AND product_id=996101"),
                    () -> db.update("UPDATE catalog_stock SET tenant_id=996002,product_id=996102 WHERE tenant_id=996001 AND branch_id=996011 AND product_id=996101"));

            // Isolate the product edge with an in-scope branch/stock location.
            // FK-PROOF: catalog_stock_ibfk_1 foreign-parent INSERT
            assertForeignKeyRejected("catalog_stock_ibfk_1 foreign-parent INSERT", () -> db.update(
                    "INSERT INTO catalog_stock(tenant_id,branch_id,product_id,available) VALUES(996001,996011,996102,1)"));
            // FK-PROOF: catalog_stock_ibfk_1 foreign-parent UPDATE
            assertForeignKeyRejected("catalog_stock_ibfk_1 foreign-parent UPDATE", () -> db.update(
                    "UPDATE catalog_stock SET product_id=996102 WHERE tenant_id=996001 AND branch_id=996011 AND product_id=996101"));
            // FK-PROOF: catalog_stock_ibfk_1 tenant-substitution UPDATE
            assertForeignKeyRejected("catalog_stock_ibfk_1 tenant-substitution UPDATE", () -> db.update(
                    "UPDATE catalog_stock SET tenant_id=996002,branch_id=996012 WHERE tenant_id=996001 AND branch_id=996011 AND product_id=996101"));

            db.update("""
                    UPDATE inventory_receipts SET branch_id=996013
                    WHERE tenant_id=996001 AND id='p2-composite-receipt-a'
                    """);
            db.update("""
                    UPDATE inventory_receipts SET branch_id=996011
                    WHERE tenant_id=996001 AND id='p2-composite-receipt-a'
                    """);
            assertIsolatedBranchForeignKeyRejects(db, "inventory_receipts", "fk_inventory_receipts_pos_stock_location",
                    "ALTER TABLE inventory_receipts ADD CONSTRAINT fk_inventory_receipts_pos_stock_location "
                    + "FOREIGN KEY (tenant_id,branch_id) REFERENCES pos_stock_locations(tenant_id,branch_id)",
                    "inventory_receipts -> branches",
                    () -> db.update("""
                            INSERT INTO inventory_receipts(id,tenant_id,branch_id,product_id,quantity,actor,reason,
                                command_key,available_after,created_at)
                            VALUES('p2-composite-receipt-x1',996001,996012,996101,1,'p2-composite-a',
                                'foreign branch insert','p2-composite-receipt-x1',11,CURRENT_TIMESTAMP)
                            """),
                    () -> db.update("UPDATE inventory_receipts SET branch_id=996012 WHERE tenant_id=996001 AND id='p2-composite-receipt-a'"),
                    () -> db.update("UPDATE inventory_receipts SET tenant_id=996002,product_id=996102 WHERE tenant_id=996001 AND id='p2-composite-receipt-a'"));
            assertIsolatedBranchForeignKeyRejects(db, "inventory_receipts", "inventory_receipts_ibfk_1",
                    "ALTER TABLE inventory_receipts ADD CONSTRAINT inventory_receipts_ibfk_1 "
                    + "FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id)",
                    "inventory_receipts -> pos_stock_locations",
                    () -> db.update("""
                            INSERT INTO inventory_receipts(id,tenant_id,branch_id,product_id,quantity,actor,reason,
                                command_key,available_after,created_at)
                            VALUES('p2-composite-receipt-x2',996001,996012,996101,1,'p2-composite-a',
                                'foreign branch insert','p2-composite-receipt-x2',11,CURRENT_TIMESTAMP)
                            """),
                    () -> db.update("UPDATE inventory_receipts SET branch_id=996012 WHERE tenant_id=996001 AND id='p2-composite-receipt-a'"),
                    () -> db.update("UPDATE inventory_receipts SET tenant_id=996002,product_id=996102 WHERE tenant_id=996001 AND id='p2-composite-receipt-a'"));

            // The stock-location table itself has a single tenant-qualified
            // branch parent. Keep the generated/check columns internally
            // consistent so only its FK is the expected rejection.
            db.update("INSERT INTO branches(id,tenant_id,name) VALUES(996015,996002,'P2 composite foreign branch') ");
            assertForeignKeyRejected("pos_stock_locations foreign-parent INSERT", () -> db.update("""
                    INSERT INTO pos_stock_locations
                    (tenant_id,branch_id,stock_location_id,location_code,display_name,active)
                    VALUES(996001,996015,996015,'POS_DEFAULT','foreign branch stock',TRUE)
                    """));
            assertForeignKeyRejected("pos_stock_locations foreign-parent UPDATE", () -> db.update("""
                    UPDATE pos_stock_locations SET branch_id=996015,stock_location_id=996015
                    WHERE tenant_id=996001 AND branch_id=996013
                    """));
            assertForeignKeyRejected("pos_stock_locations tenant-substitution UPDATE", () -> db.update("""
                    UPDATE pos_stock_locations SET tenant_id=996002
                    WHERE tenant_id=996001 AND branch_id=996013
                    """));

            // Branches 14/16 deliberately have no POS stock-location row.
            // Seed their register parents with only the register->stock-location
            // sibling FK suspended, then remove those temporary registers before
            // restoring the sibling constraint. This lets the POS-session probe
            // isolate its own stock-location FK while its employee/register
            // parents remain valid.
            db.update("ALTER TABLE registers DROP FOREIGN KEY fk_registers_pos_stock_location");
            db.update("""
                    INSERT INTO registers(id,tenant_id,branch_id)
                    VALUES(996026,996001,996014),(996027,996002,996016)
                    """);
            // Isolate the POS-session -> stock-location edge. The cashier and
            // register parents are valid in branch 14/16, so the stock-location
            // FK is the only relationship that can reject these operations.
            assertForeignKeyRejected("pos_sessions stock-location foreign-parent INSERT", () -> db.update("""
                    INSERT INTO pos_sessions(id,tenant_id,branch_id,cashier,register_id,state,opening_float)
                    VALUES('p2-session-no-stock-insert',996001,996014,'p2-composite-branch14',996026,'CLOSED',0.00)
                    """));
            assertForeignKeyRejected("pos_sessions stock-location foreign-parent UPDATE", () -> db.update("""
                    UPDATE pos_sessions SET branch_id=996014,cashier='p2-composite-branch14',register_id=996026
                    WHERE tenant_id=996001 AND id='p2-composite-session-a'
                    """));
            assertForeignKeyRejected("pos_sessions stock-location tenant-substitution UPDATE", () -> db.update("""
                    UPDATE pos_sessions SET tenant_id=996002,branch_id=996016,
                        cashier='p2-composite-branch16',register_id=996027
                    WHERE tenant_id=996001 AND id='p2-composite-session-a'
                    """));
            db.update("DELETE FROM registers WHERE id IN (996026,996027)");
            db.update("""
                    ALTER TABLE registers
                    ADD CONSTRAINT fk_registers_pos_stock_location
                    FOREIGN KEY (tenant_id,branch_id)
                    REFERENCES pos_stock_locations(tenant_id,branch_id)
                    """);

            // orders has a second branch stock-location edge in addition to
            // stock_branch_id. Temporarily remove the three sibling constraints
            // (session tuple and stock_branch parents) so the branch_id edge is
            // independently responsible for each 1452 rejection.
            db.update("ALTER TABLE orders DROP FOREIGN KEY orders_ibfk_1");
            db.update("ALTER TABLE orders DROP FOREIGN KEY fk_order_stock_branch");
            db.update("ALTER TABLE orders DROP FOREIGN KEY fk_orders_inventory_stock_location");
            try {
                assertForeignKeyRejected("orders branch stock-location foreign-parent INSERT", () -> db.update("""
                        INSERT INTO orders(id,tenant_id,branch_id,cashier,session_id,sales_channel,idempotency_key,
                            request_hash,total,tax_invoice,status,stock_branch_id)
                        VALUES('p2-order-branch-no-stock-insert',996001,996014,'p2-composite-a',
                            'p2-composite-session-a','IN_STORE','p2-order-branch-no-stock-key',
                            REPEAT('b',64),100.00,FALSE,'DRAFT',996014)
                        """));
                assertForeignKeyRejected("orders branch stock-location foreign-parent UPDATE", () -> db.update("""
                        UPDATE orders SET branch_id=996014,stock_branch_id=996014
                        WHERE tenant_id=996001 AND id='p2-composite-order-a'
                        """));
                assertForeignKeyRejected("orders branch stock-location tenant-substitution UPDATE", () -> db.update("""
                        UPDATE orders SET tenant_id=996002,branch_id=996014,stock_branch_id=996014
                        WHERE tenant_id=996001 AND id='p2-composite-order-a'
                        """));
            } finally {
                db.update("""
                        ALTER TABLE orders
                        ADD CONSTRAINT fk_orders_inventory_stock_location
                        FOREIGN KEY (tenant_id,stock_branch_id)
                        REFERENCES pos_stock_locations(tenant_id,branch_id)
                        """);
                db.update("""
                        ALTER TABLE orders
                        ADD CONSTRAINT fk_order_stock_branch
                        FOREIGN KEY (tenant_id,stock_branch_id)
                        REFERENCES branches(tenant_id,id)
                        """);
                db.update("""
                        ALTER TABLE orders
                        ADD CONSTRAINT orders_ibfk_1
                        FOREIGN KEY (tenant_id,branch_id,cashier,session_id)
                        REFERENCES pos_sessions(tenant_id,branch_id,cashier,id)
                        """);
            }

            // Positive controls above prove each child relationship accepts a
            // complete, same-tenant tuple before the negative probes are run.
            assertThat(db.queryForObject("SELECT COUNT(*) FROM vendor_roles WHERE tenant_id=996001", Integer.class))
                    .isEqualTo(2);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM vendor_role_permissions WHERE tenant_id=996001", Integer.class))
                    .isEqualTo(1);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM employee_role_assignments WHERE tenant_id=996001", Integer.class))
                    .isEqualTo(2);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM employee_register_assignments WHERE tenant_id=996001", Integer.class))
                    .isEqualTo(2);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM vendor_access_audit_events WHERE tenant_id=996001", Integer.class))
                    .isEqualTo(2);

            // vendor_roles -> employees(tenant_id, username); keep the other
            // actor FK valid for each edge-specific operation.
            // FK-PROOF: fk_vendor_role_created_by foreign-parent INSERT
            assertForeignKeyRejected("vendor_roles.created_by INSERT", () -> db.update("""
                    INSERT INTO vendor_roles(id,tenant_id,role_key,display_name,created_by,updated_by)
                    VALUES(996041,996001,'p2-bad-created','Bad creator','p2-composite-b','p2-composite-a')
                    """));
            // FK-PROOF: fk_vendor_role_updated_by foreign-parent INSERT
            assertForeignKeyRejected("vendor_roles.updated_by INSERT", () -> db.update("""
                    INSERT INTO vendor_roles(id,tenant_id,role_key,display_name,created_by,updated_by)
                    VALUES(996042,996001,'p2-bad-updated','Bad updater','p2-composite-a','p2-composite-b')
                    """));
            // FK-PROOF: fk_vendor_role_created_by foreign-parent UPDATE
            assertForeignKeyRejected("vendor_roles.created_by UPDATE",
                    () -> db.update("UPDATE vendor_roles SET created_by='p2-composite-b' WHERE id=996031"));
            // FK-PROOF: fk_vendor_role_updated_by foreign-parent UPDATE
            assertForeignKeyRejected("vendor_roles.updated_by UPDATE",
                    () -> db.update("UPDATE vendor_roles SET updated_by='p2-composite-b' WHERE id=996031"));
            // FK-PROOF: fk_vendor_role_created_by tenant-substitution UPDATE
            assertForeignKeyRejected("vendor_roles.created_by tenant-substitution UPDATE",
                    () -> db.update("UPDATE vendor_roles SET tenant_id=996002,updated_by='p2-composite-b' WHERE id=996031"));
            // FK-PROOF: fk_vendor_role_updated_by tenant-substitution UPDATE
            assertForeignKeyRejected("vendor_roles.updated_by tenant-substitution UPDATE",
                    () -> db.update("UPDATE vendor_roles SET tenant_id=996002,created_by='p2-composite-b' WHERE id=996031"));

            // vendor_role_permissions -> tenant-owned role and tenant-owned actor.
            // Keep the other FK's tuple valid on each probe.
            // FK-PROOF: fk_vendor_role_permission_role foreign-parent INSERT
            assertForeignKeyRejected("vendor_role_permissions.role INSERT", () -> db.update("""
                    INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
                    VALUES(996001,996032,'POS_VIEW','p2-composite-a')
                    """));
            // FK-PROOF: fk_vendor_role_permission_actor foreign-parent INSERT
            assertForeignKeyRejected("vendor_role_permissions.actor INSERT", () -> db.update("""
                    INSERT INTO vendor_role_permissions(tenant_id,role_id,permission,created_by)
                    VALUES(996001,996031,'CATALOG_PROMOTION_MANAGE','p2-composite-b')
                    """));
            // FK-PROOF: fk_vendor_role_permission_role foreign-parent UPDATE
            assertForeignKeyRejected("vendor_role_permissions.role UPDATE",
                    () -> db.update("UPDATE vendor_role_permissions SET role_id=996032 WHERE tenant_id=996001 AND permission='INVENTORY_VIEW'"));
            // FK-PROOF: fk_vendor_role_permission_actor foreign-parent UPDATE
            assertForeignKeyRejected("vendor_role_permissions.actor UPDATE",
                    () -> db.update("UPDATE vendor_role_permissions SET created_by='p2-composite-b' WHERE tenant_id=996001 AND permission='INVENTORY_VIEW'"));

            // Change tenant while keeping the sibling FK valid, so the failing
            // relationship is individually attributable to the named edge.
            // FK-PROOF: fk_vendor_role_permission_role tenant-substitution UPDATE
            assertForeignKeyRejected("vendor_role_permissions.role tenant-substitution UPDATE",
                    () -> db.update("UPDATE vendor_role_permissions SET tenant_id=996002,created_by='p2-composite-b' WHERE tenant_id=996001 AND permission='INVENTORY_VIEW'"));
            // FK-PROOF: fk_vendor_role_permission_actor tenant-substitution UPDATE
            assertForeignKeyRejected("vendor_role_permissions.actor tenant-substitution UPDATE",
                    () -> db.update("UPDATE vendor_role_permissions SET tenant_id=996002,role_id=996032 WHERE tenant_id=996001 AND permission='INVENTORY_VIEW'"));

            // Employee-role assignment covers employee, role, assigned_by and
            // nullable revoked_by as independent composite ownership edges.
            // FK-PROOF: fk_employee_role_employee foreign-parent INSERT
            assertForeignKeyRejected("employee_role_assignments.employee INSERT", () -> db.update("""
                    INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
                    VALUES(996001,996011,'p2-composite-b',996031,TRUE,'p2-composite-a')
                    """));
            // FK-PROOF: fk_employee_role_role foreign-parent INSERT
            assertForeignKeyRejected("employee_role_assignments.role INSERT", () -> db.update("""
                    INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
                    VALUES(996001,996011,'p2-composite-a',996032,TRUE,'p2-composite-a')
                    """));
            // FK-PROOF: fk_employee_role_assigned_by foreign-parent INSERT
            assertForeignKeyRejected("employee_role_assignments.assigned_by INSERT", () -> db.update("""
                    INSERT INTO employee_role_assignments(tenant_id,branch_id,username,role_id,active,assigned_by)
                    VALUES(996001,996011,'p2-composite-a',996033,TRUE,'p2-composite-b')
                    """));
            // FK-PROOF: fk_employee_role_revoked_by foreign-parent INSERT
            assertForeignKeyRejected("employee_role_assignments.revoked_by INSERT", () -> db.update("""
                    INSERT INTO employee_role_assignments
                    (tenant_id,branch_id,username,role_id,active,assigned_by,revoked_by,revoked_at)
                    VALUES(996001,996011,'p2-composite-a',996033,FALSE,'p2-composite-a','p2-composite-b',CURRENT_TIMESTAMP)
                    """));
            // FK-PROOF: fk_employee_role_employee foreign-parent UPDATE
            assertForeignKeyRejected("employee_role_assignments.employee UPDATE",
                    () -> db.update("UPDATE employee_role_assignments SET username='p2-composite-b' WHERE tenant_id=996001 AND role_id=996031"));
            // FK-PROOF: fk_employee_role_role foreign-parent UPDATE
            assertForeignKeyRejected("employee_role_assignments.role UPDATE",
                    () -> db.update("UPDATE employee_role_assignments SET role_id=996032 WHERE tenant_id=996001 AND username='p2-composite-a'"));
            // FK-PROOF: fk_employee_role_assigned_by foreign-parent UPDATE
            assertForeignKeyRejected("employee_role_assignments.assigned_by UPDATE",
                    () -> db.update("UPDATE employee_role_assignments SET assigned_by='p2-composite-b' WHERE tenant_id=996001 AND role_id=996031"));
            // FK-PROOF: fk_employee_role_revoked_by foreign-parent UPDATE
            assertForeignKeyRejected("employee_role_assignments.revoked_by UPDATE",
                    () -> db.update("UPDATE employee_role_assignments SET revoked_by='p2-composite-b',revoked_at=CURRENT_TIMESTAMP WHERE tenant_id=996001 AND role_id=996031"));

            // Tenant substitution cases change every sibling reference to a
            // valid tenant-B tuple and leave only the named FK pointed at A.
            // FK-PROOF: fk_employee_role_employee tenant-substitution UPDATE
            assertForeignKeyRejected("employee_role_assignments.employee tenant-substitution UPDATE",
                    () -> db.update("UPDATE employee_role_assignments SET tenant_id=996002,branch_id=996012,role_id=996032,assigned_by='p2-composite-b' WHERE tenant_id=996001 AND username='p2-composite-a' AND role_id=996031"));
            // FK-PROOF: fk_employee_role_role tenant-substitution UPDATE
            assertForeignKeyRejected("employee_role_assignments.role tenant-substitution UPDATE",
                    () -> db.update("UPDATE employee_role_assignments SET tenant_id=996002,branch_id=996012,username='p2-composite-b',assigned_by='p2-composite-b' WHERE tenant_id=996001 AND username='p2-composite-a' AND role_id=996031"));
            // FK-PROOF: fk_employee_role_assigned_by tenant-substitution UPDATE
            assertForeignKeyRejected("employee_role_assignments.assigned_by tenant-substitution UPDATE",
                    () -> db.update("UPDATE employee_role_assignments SET tenant_id=996002,branch_id=996012,username='p2-composite-b',role_id=996032 WHERE tenant_id=996001 AND username='p2-composite-a' AND role_id=996031"));
            // FK-PROOF: fk_employee_role_revoked_by tenant-substitution UPDATE
            assertForeignKeyRejected("employee_role_assignments.revoked_by tenant-substitution UPDATE",
                    () -> db.update("UPDATE employee_role_assignments SET tenant_id=996002,branch_id=996012,username='p2-composite-b',role_id=996032,assigned_by='p2-composite-b',active=FALSE,revoked_by='p2-composite-a',revoked_at=CURRENT_TIMESTAMP WHERE tenant_id=996001 AND username='p2-composite-a' AND role_id=996031"));
            // Branch is part of the persisted resource tuple, even when both
            // branches belong to the same tenant. Tenant-only joins would
            // incorrectly accept these employee-to-role substitutions.
            assertForeignKeyRejected("employee_role_assignments same-tenant foreign branch INSERT", () -> db.update("""
                    INSERT INTO employee_role_assignments
                    (tenant_id,branch_id,username,role_id,active,assigned_by)
                    VALUES(996001,996011,'p2-composite-branch14',996031,TRUE,'p2-composite-a')
                    """));
            assertForeignKeyRejected("employee_role_assignments same-tenant branch UPDATE",
                    () -> db.update("UPDATE employee_role_assignments SET branch_id=996011 WHERE tenant_id=996001 AND username='p2-composite-branch' AND role_id=996031"));
            assertForeignKeyRejected("employee_role_assignments tenant substitution UPDATE",
                    () -> db.update("UPDATE employee_role_assignments SET tenant_id=996002 WHERE tenant_id=996001 AND username='p2-composite-branch' AND role_id=996031"));

            // Employee-register assignment covers employee, register,
            // assigned_by and revoked_by ownership independently.
            // FK-PROOF: fk_employee_register_employee foreign-parent INSERT
            assertForeignKeyRejected("employee_register_assignments.employee INSERT", () -> db.update("""
                    INSERT INTO employee_register_assignments(tenant_id,branch_id,username,register_id,active,assigned_by)
                    VALUES(996001,996011,'p2-composite-b',996021,TRUE,'p2-composite-a')
                    """));
            // FK-PROOF: fk_employee_register_register foreign-parent INSERT
            assertForeignKeyRejected("employee_register_assignments.register INSERT", () -> db.update("""
                    INSERT INTO employee_register_assignments(tenant_id,branch_id,username,register_id,active,assigned_by)
                    VALUES(996001,996011,'p2-composite-a',996022,TRUE,'p2-composite-a')
                    """));
            // FK-PROOF: fk_employee_register_assigned_by foreign-parent INSERT
            assertForeignKeyRejected("employee_register_assignments.assigned_by INSERT", () -> db.update("""
                    INSERT INTO employee_register_assignments(tenant_id,branch_id,username,register_id,active,assigned_by)
                    VALUES(996001,996011,'p2-composite-a',996023,TRUE,'p2-composite-b')
                    """));
            // FK-PROOF: fk_employee_register_revoked_by foreign-parent INSERT
            assertForeignKeyRejected("employee_register_assignments.revoked_by INSERT", () -> db.update("""
                    INSERT INTO employee_register_assignments
                    (tenant_id,branch_id,username,register_id,active,assigned_by,revoked_by,revoked_at)
                    VALUES(996001,996011,'p2-composite-a',996024,FALSE,'p2-composite-a','p2-composite-b',CURRENT_TIMESTAMP)
                    """));
            // FK-PROOF: fk_employee_register_employee foreign-parent UPDATE
            assertForeignKeyRejected("employee_register_assignments.employee UPDATE",
                    () -> db.update("UPDATE employee_register_assignments SET username='p2-composite-b' WHERE tenant_id=996001 AND register_id=996021"));
            // FK-PROOF: fk_employee_register_register foreign-parent UPDATE
            assertForeignKeyRejected("employee_register_assignments.register UPDATE",
                    () -> db.update("UPDATE employee_register_assignments SET register_id=996022 WHERE tenant_id=996001 AND username='p2-composite-a'"));
            // FK-PROOF: fk_employee_register_assigned_by foreign-parent UPDATE
            assertForeignKeyRejected("employee_register_assignments.assigned_by UPDATE",
                    () -> db.update("UPDATE employee_register_assignments SET assigned_by='p2-composite-b' WHERE tenant_id=996001 AND register_id=996021"));
            // FK-PROOF: fk_employee_register_revoked_by foreign-parent UPDATE
            assertForeignKeyRejected("employee_register_assignments.revoked_by UPDATE",
                    () -> db.update("UPDATE employee_register_assignments SET revoked_by='p2-composite-b',revoked_at=CURRENT_TIMESTAMP WHERE tenant_id=996001 AND register_id=996021"));

            // Tenant substitutions preserve the three sibling references and
            // leave only the named employee-register FK pointing at tenant A.
            // FK-PROOF: fk_employee_register_employee tenant-substitution UPDATE
            assertForeignKeyRejected("employee_register_assignments.employee tenant-substitution UPDATE",
                    () -> db.update("UPDATE employee_register_assignments SET tenant_id=996002,branch_id=996012,register_id=996022,assigned_by='p2-composite-b' WHERE tenant_id=996001 AND username='p2-composite-a' AND register_id=996021"));
            // FK-PROOF: fk_employee_register_register tenant-substitution UPDATE
            assertForeignKeyRejected("employee_register_assignments.register tenant-substitution UPDATE",
                    () -> db.update("UPDATE employee_register_assignments SET tenant_id=996002,branch_id=996012,username='p2-composite-b',assigned_by='p2-composite-b' WHERE tenant_id=996001 AND username='p2-composite-a' AND register_id=996021"));
            // FK-PROOF: fk_employee_register_assigned_by tenant-substitution UPDATE
            assertForeignKeyRejected("employee_register_assignments.assigned_by tenant-substitution UPDATE",
                    () -> db.update("UPDATE employee_register_assignments SET tenant_id=996002,branch_id=996012,username='p2-composite-b',register_id=996022 WHERE tenant_id=996001 AND username='p2-composite-a' AND register_id=996021"));
            // FK-PROOF: fk_employee_register_revoked_by tenant-substitution UPDATE
            assertForeignKeyRejected("employee_register_assignments.revoked_by tenant-substitution UPDATE",
                    () -> db.update("UPDATE employee_register_assignments SET tenant_id=996002,branch_id=996012,username='p2-composite-b',register_id=996022,assigned_by='p2-composite-b',active=FALSE,revoked_by='p2-composite-a',revoked_at=CURRENT_TIMESTAMP WHERE tenant_id=996001 AND username='p2-composite-a' AND register_id=996021"));
            // A same-tenant register in another branch is still a foreign
            // resource for both the employee and the assignment tuple.
            assertForeignKeyRejected("employee_register_assignments same-tenant foreign register INSERT", () -> db.update("""
                    INSERT INTO employee_register_assignments
                    (tenant_id,branch_id,username,register_id,active,assigned_by)
                    VALUES(996001,996011,'p2-composite-a',996025,TRUE,'p2-composite-a')
                    """));
            assertForeignKeyRejected("employee_register_assignments same-tenant foreign branch INSERT", () -> db.update("""
                    INSERT INTO employee_register_assignments
                    (tenant_id,branch_id,username,register_id,active,assigned_by)
                    VALUES(996001,996013,'p2-composite-branch',996021,TRUE,'p2-composite-a')
                    """));
            assertForeignKeyRejected("employee_register_assignments same-tenant foreign register UPDATE",
                    () -> db.update("UPDATE employee_register_assignments SET register_id=996021 WHERE tenant_id=996001 AND username='p2-composite-branch' AND register_id=996025"));
            assertForeignKeyRejected("employee_register_assignments same-tenant branch UPDATE",
                    () -> db.update("UPDATE employee_register_assignments SET branch_id=996011 WHERE tenant_id=996001 AND username='p2-composite-branch' AND register_id=996025"));
            assertForeignKeyRejected("employee_register_assignments tenant substitution UPDATE",
                    () -> db.update("UPDATE employee_register_assignments SET tenant_id=996002 WHERE tenant_id=996001 AND username='p2-composite-branch' AND register_id=996025"));

            // Vendor-access audit actors and subjects cannot be borrowed from
            // another tenant, on either INSERT or UPDATE.
            // vendor_access_audit_events has independent tenant-qualified actor
            // and optional subject relationships.
            // FK-PROOF: fk_vendor_access_audit_actor foreign-parent INSERT
            assertForeignKeyRejected("vendor_access_audit_events.actor INSERT", () -> db.update("""
                    INSERT INTO vendor_access_audit_events
                    (tenant_id,actor_username,subject_username,resource_type,action,reason)
                    VALUES(996001,'p2-composite-b','p2-composite-a','ROLE','P2_BAD_ACTOR','must reject')
                    """));
            // FK-PROOF: fk_vendor_access_audit_subject foreign-parent INSERT
            assertForeignKeyRejected("vendor_access_audit_events.subject INSERT", () -> db.update("""
                    INSERT INTO vendor_access_audit_events
                    (tenant_id,actor_username,subject_username,resource_type,action,reason)
                    VALUES(996001,'p2-composite-a','p2-composite-b','ROLE','P2_BAD_SUBJECT','must reject')
                    """));
            Long auditId = db.queryForObject("""
                    SELECT MAX(id) FROM vendor_access_audit_events WHERE action='P2_COMPOSITE_FIXTURE'
                    """, Long.class);
            // FK-PROOF: fk_vendor_access_audit_actor foreign-parent UPDATE
            assertForeignKeyRejected("vendor_access_audit_events.actor UPDATE",
                    () -> db.update("UPDATE vendor_access_audit_events SET actor_username='p2-composite-b' WHERE id=?", auditId));
            // FK-PROOF: fk_vendor_access_audit_subject foreign-parent UPDATE
            assertForeignKeyRejected("vendor_access_audit_events.subject UPDATE",
                    () -> db.update("UPDATE vendor_access_audit_events SET subject_username='p2-composite-b' WHERE id=?", auditId));
            // Tenant substitution while keeping the sibling actor reference
            // valid isolates the actor edge.
            // FK-PROOF: fk_vendor_access_audit_actor tenant-substitution UPDATE
            assertForeignKeyRejected("vendor_access_audit_events.actor tenant-substitution UPDATE",
                    () -> db.update("UPDATE vendor_access_audit_events SET tenant_id=996002,subject_username='p2-composite-b' WHERE id=?", auditId));
            // FK-PROOF: fk_vendor_access_audit_subject tenant-substitution UPDATE
            assertForeignKeyRejected("vendor_access_audit_events.subject tenant-substitution UPDATE",
                    () -> db.update("UPDATE vendor_access_audit_events SET tenant_id=996002,actor_username='p2-composite-b' WHERE id=?", auditId));

            // Every failed UPDATE is statement-atomic; verify the original
            // same-tenant rows are still intact after all negative probes.
            assertThat(db.queryForObject("SELECT created_by FROM vendor_roles WHERE id=996031", String.class))
                    .isEqualTo("p2-composite-a");
            assertThat(db.queryForObject("SELECT updated_by FROM vendor_roles WHERE id=996031", String.class))
                    .isEqualTo("p2-composite-a");
            assertThat(db.queryForObject("SELECT role_id FROM vendor_role_permissions WHERE tenant_id=996001 AND permission='INVENTORY_VIEW'", Long.class))
                    .isEqualTo(996031L);
            assertThat(db.queryForObject("SELECT created_by FROM vendor_role_permissions WHERE tenant_id=996001 AND permission='INVENTORY_VIEW'", String.class))
                    .isEqualTo("p2-composite-a");
            assertThat(db.queryForObject("SELECT username FROM employee_role_assignments WHERE tenant_id=996001 AND branch_id=996011 AND role_id=996031", String.class))
                    .isEqualTo("p2-composite-a");
            assertThat(db.queryForObject("SELECT assigned_by FROM employee_role_assignments WHERE tenant_id=996001 AND branch_id=996011 AND role_id=996031", String.class))
                    .isEqualTo("p2-composite-a");
            assertThat(db.queryForObject("SELECT register_id FROM employee_register_assignments WHERE tenant_id=996001 AND username='p2-composite-a'", Long.class))
                    .isEqualTo(996021L);
            assertThat(db.queryForObject("SELECT actor_username FROM vendor_access_audit_events WHERE id=?", String.class, auditId))
                    .isEqualTo("p2-composite-a");
            assertThat(db.queryForObject("SELECT subject_username FROM vendor_access_audit_events WHERE id=?", String.class, auditId))
                    .isEqualTo("p2-composite-a");
        });
    }

    @Test
    void planLimitsCheckRejectsEveryInvalidLimitOnMysql() throws Exception {
        withSchema((url, user, password, schema) -> {
            flyway(url, user, password, schema).migrate();
            JdbcTemplate db = jdbc(url, user, password);
            db.update("""
                    INSERT INTO users(id,username,password_hash,enabled)
                    VALUES(997001,'p2-plan-limits-actor','not-a-login-secret',TRUE)
                    """);
            db.update("""
                    INSERT INTO subscription_plans(id,plan_key,display_name,active,current_version)
                    VALUES(997011,'p2-plan-limits','P2 Plan Limits',TRUE,1)
                    """);

            String validPrefix = """
                    INSERT INTO subscription_plan_versions
                    (plan_id,version,price,currency,billing_interval,max_users,max_storage_mb,max_branches,
                     max_warehouses,entitlements,grace_days,tax_metadata,invoice_description,created_by)
                    VALUES(997011,?,100.0000,'INR','MONTHLY',5,1000,2,0,'{}',7,'{}',?, 'p2-plan-limits-actor')
                    """;
            assertThat(db.update(validPrefix, 1, "P2 positive plan limit control")).isEqualTo(1);

            assertThatThrownBy(() -> db.update("""
                    INSERT INTO subscription_plan_versions
                    (plan_id,version,price,currency,billing_interval,max_users,max_storage_mb,max_branches,
                     max_warehouses,entitlements,grace_days,tax_metadata,invoice_description,created_by)
                    VALUES(997011,2,-1.0000,'INR','MONTHLY',5,1000,2,0,'{}',7,'{}','negative price','p2-plan-limits-actor')
                    """)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO subscription_plan_versions
                    (plan_id,version,price,currency,billing_interval,max_users,max_storage_mb,max_branches,
                     max_warehouses,entitlements,grace_days,tax_metadata,invoice_description,created_by)
                    VALUES(997011,3,100.0000,'INR','MONTHLY',0,1000,2,0,'{}',7,'{}','zero users','p2-plan-limits-actor')
                    """)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO subscription_plan_versions
                    (plan_id,version,price,currency,billing_interval,max_users,max_storage_mb,max_branches,
                     max_warehouses,entitlements,grace_days,tax_metadata,invoice_description,created_by)
                    VALUES(997011,4,100.0000,'INR','MONTHLY',5,-1,2,0,'{}',7,'{}','negative storage','p2-plan-limits-actor')
                    """)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO subscription_plan_versions
                    (plan_id,version,price,currency,billing_interval,max_users,max_storage_mb,max_branches,
                     max_warehouses,entitlements,grace_days,tax_metadata,invoice_description,created_by)
                    VALUES(997011,5,100.0000,'INR','MONTHLY',5,1000,0,0,'{}',7,'{}','zero branches','p2-plan-limits-actor')
                    """)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO subscription_plan_versions
                    (plan_id,version,price,currency,billing_interval,max_users,max_storage_mb,max_branches,
                     max_warehouses,entitlements,grace_days,tax_metadata,invoice_description,created_by)
                    VALUES(997011,6,100.0000,'INR','MONTHLY',5,1000,2,-1,'{}',7,'{}','negative warehouses','p2-plan-limits-actor')
                    """)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(() -> db.update("""
                    INSERT INTO subscription_plan_versions
                    (plan_id,version,price,currency,billing_interval,max_users,max_storage_mb,max_branches,
                     max_warehouses,entitlements,grace_days,tax_metadata,invoice_description,created_by)
                    VALUES(997011,7,100.0000,'INR','MONTHLY',5,1000,2,0,'{}',-1,'{}','negative grace','p2-plan-limits-actor')
                    """)).isInstanceOf(org.springframework.dao.DataAccessException.class);

            assertThat(db.queryForObject("SELECT COUNT(*) FROM subscription_plan_versions WHERE plan_id=997011", Integer.class))
                    .isEqualTo(1);
        });
    }

    private static void assertIsolatedBranchForeignKeyRejects(JdbcTemplate db, String table,
            String siblingConstraint, String restoreSiblingSql, String relationship,
            Runnable foreignParentInsert, Runnable foreignParentUpdate, Runnable tenantSubstitutionUpdate) {
        db.update("ALTER TABLE " + table + " DROP FOREIGN KEY " + siblingConstraint);
        try {
            assertForeignKeyRejected(relationship + " foreign-parent INSERT", foreignParentInsert);
            assertForeignKeyRejected(relationship + " foreign-parent UPDATE", foreignParentUpdate);
            assertForeignKeyRejected(relationship + " tenant-substitution UPDATE", tenantSubstitutionUpdate);
        } finally {
            db.update(restoreSiblingSql);
        }
    }

    private static void assertForeignKeyRejected(String relationship, Runnable operation) {
        assertThatThrownBy(operation::run)
                .as("%s must be rejected by a MySQL foreign-key constraint, not an unrelated check or trigger", relationship)
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class)
                .satisfies(error -> {
                    java.sql.SQLException sql = null;
                    Throwable cause = error.getCause();
                    while (cause != null) {
                        if (cause instanceof java.sql.SQLException found) {
                            sql = found;
                            break;
                        }
                        cause = cause.getCause();
                    }
                    assertThat((Object) sql)
                            .as("the JDBC driver must expose the database FK violation for %s", relationship)
                            .isNotNull();
                    assertThat(sql.getErrorCode())
                            .as("MySQL must report an FK rejection (1451 parent row is referenced or 1452 child row has no parent) for %s",
                                    relationship)
                            .isIn(1451, 1452);
                    assertThat(sql.getSQLState()).isEqualTo("23000");
                });
    }

    private static void assertConstraint(JdbcTemplate db, String schema, String table,
                                         String name, String type) {
        assertThat(constraintCount(db, schema, table, name))
                .as("%s.%s must exist as %s", table, name, type)
                .isEqualTo(1);
    }

    private static void assertGeneratedColumn(JdbcTemplate db, String schema, String table, String column) {
        assertThat(db.queryForObject("""
                SELECT extra FROM information_schema.columns
                WHERE table_schema=? AND table_name=? AND column_name=?
                """, String.class, schema, table, column).toUpperCase())
                .as("%s.%s must be generated", table, column)
                .contains("GENERATED");
    }

    private static void assertUniqueKey(JdbcTemplate db, String schema, String table, String columns) {
        assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM (
                    SELECT index_name, GROUP_CONCAT(column_name ORDER BY seq_in_index SEPARATOR ',') AS key_columns
                    FROM information_schema.statistics
                    WHERE table_schema=? AND table_name=? AND non_unique=0
                    GROUP BY index_name
                ) keys_found WHERE key_columns=?
                """, Integer.class, schema, table, columns))
                .as("%s must have a UNIQUE key (%s)", table, columns)
                .isGreaterThan(0);
    }

    private static void assertForeignKey(JdbcTemplate db, String schema, String childTable,
                                         String childColumns, String parentTable, String parentColumns) {
        assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM (
                    SELECT constraint_name,
                           GROUP_CONCAT(column_name ORDER BY ordinal_position SEPARATOR ',') AS child_columns,
                           MIN(referenced_table_name) AS parent_table,
                           GROUP_CONCAT(referenced_column_name ORDER BY ordinal_position SEPARATOR ',') AS parent_columns
                    FROM information_schema.key_column_usage
                    WHERE table_schema=? AND table_name=? AND referenced_table_name IS NOT NULL
                    GROUP BY constraint_name
                ) fk
                WHERE child_columns=? AND parent_table=? AND parent_columns=?
                """, Integer.class, schema, childTable, childColumns, parentTable, parentColumns))
                .as("%s(%s) must reference %s(%s)", childTable, childColumns, parentTable, parentColumns)
                .isGreaterThan(0);
    }


    private static long constraintCount(JdbcTemplate db, String schema, String table, String name) {
        return db.queryForObject("""
                SELECT COUNT(*) FROM information_schema.table_constraints
                WHERE table_schema=? AND table_name=? AND constraint_name=?
                """, Long.class, schema, table, name);
    }

    private static boolean indexHasLeadingTenant(JdbcTemplate db, String schema, String table, String column) {
        return db.queryForObject("""
                SELECT COUNT(*) FROM information_schema.statistics
                WHERE table_schema=? AND table_name=? AND seq_in_index=1 AND column_name=?
                """, Integer.class, schema, table, column) > 0;
    }

    private static Flyway flyway(String url, String user, String password, String schema) {
        var configuration = Flyway.configure()
                .dataSource(url, user, password)
                .locations("classpath:db/migration")
                .schemas(schema)
                .defaultSchema(schema)
                .createSchemas(false)
                .cleanDisabled(true);
        return configuration.load();
    }

    private static JdbcTemplate jdbc(String url, String user, String password) {
        return new JdbcTemplate(new DriverManagerDataSource(url, user, password));
    }

    private static void withSchema(SchemaWork work) throws Exception {
        String baseUrl = System.getenv("TEST_DB_URL");
        String user = System.getenv("TEST_DB_USER");
        String password = System.getenv("TEST_DB_PASSWORD");
        assumeTrue(baseUrl != null && baseUrl.startsWith("jdbc:mysql://"),
                "P2-02 is a MySQL 8.4-only integration suite; run it in the MySQL CI lane");
        String schema = "solar_p202_" + UUID.randomUUID().toString().replace("-", "");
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
