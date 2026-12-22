package com.saumya.pos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Guards the modular-monolith persistence boundary.
 *
 * A tenant predicate protects row scope; it does not transfer ownership of a table
 * to the querying module. Known pre-existing module/table crossings are listed as
 * migration debt. Any new crossing fails this test, even when tenant-scoped.
 */
class ModuleTableOwnershipTest {
    private static final Pattern PACKAGE = Pattern.compile(
        "(?m)^package\\s+com\\.saumya\\.pos(?:\\.([a-z][a-z0-9_]*))?(?:\\.[a-z][a-z0-9_]*)*\\s*;");
    private static final Pattern TABLE_ANNOTATION = Pattern.compile(
        "@Table\\s*\\(\\s*name\\s*=\\s*\"([a-z][a-z0-9_]*)\"");
    private static final Pattern SQL_LITERAL = Pattern.compile(
        "(?s)\\\"\\\"\\\"(.*?)\\\"\\\"\\\"|\\\"((?:\\\\\\\\.|[^\\\"\\\\\\\\])*)\\\"");
    private static final Pattern TABLE_REFERENCE = Pattern.compile(
        "(?i)\\b(?:FROM|JOIN|UPDATE|INTO)\\s+(?:[a-z][a-z0-9_]*\\.)?([a-z][a-z0-9_]*)");

    /** Tables not represented by a JPA entity with an explicit @Table declaration. */
    private static final Map<String, String> EXPLICIT_TABLE_OWNERS = Map.ofEntries(
        Map.entry("employee_role_assignments", "membership"),
        Map.entry("vendor_role_permissions", "membership"),
        Map.entry("vendor_roles", "membership"),
        Map.entry("warehouses", "inventory"),
        Map.entry("warranty_claims", "warranty"),
        Map.entry("warranty_records", "warranty"),
        Map.entry("order_items", "checkout"),
        Map.entry("service_sla_policies", "service"),
        Map.entry("service_sla_policy_audit", "service"),
        Map.entry("service_requests", "service"),
        Map.entry("service_case_sla", "service"),
        Map.entry("service_sla_events", "service"),
        Map.entry("service_sla_escalation_policies", "service"),
        Map.entry("service_sla_escalation_policy_audit", "service"),
        Map.entry("service_sla_escalations", "service"),
        Map.entry("service_sla_escalation_events", "service"),
        Map.entry("pos_returns", "returns"),
        Map.entry("orders", "checkout"),
        Map.entry("pos_stock_locations", "retail"),
        Map.entry("shipment_events", "fulfillment"),
        Map.entry("shipments", "fulfillment"),
        Map.entry("shipment_serial_assets", "fulfillment"),
        Map.entry("shipment_serial_asset_events", "fulfillment"),
        Map.entry("installation_serial_asset_links", "installation"),
        Map.entry("inventory_receipt_serial_assets", "inventory"),
        Map.entry("inventory_serial_asset_positions", "inventory"),
        Map.entry("inventory_transfer_serial_assets", "inventory"),
        Map.entry("inventory_serial_asset_movements", "inventory"),
        Map.entry("installation_jobs", "installation"),
        Map.entry("suppliers", "procurement"),
        Map.entry("supplier_products", "procurement"),
        Map.entry("supplier_audit_events", "procurement"),
        Map.entry("purchase_orders", "procurement"),
        Map.entry("purchase_order_items", "procurement"),
        Map.entry("purchase_order_audit_events", "procurement"),
        Map.entry("purchase_order_receipt_allocations", "procurement")
    );

    private static final Set<String> SQL_KEYWORDS = Set.of(
        "and", "or", "not", "null", "true", "false", "case", "when", "then", "else",
        "end", "as", "on", "where", "set", "values", "select", "distinct", "exists",
        "in", "is", "like", "by", "group", "order", "limit", "offset", "for", "union",
        "all", "having", "asc", "desc", "key", "duplicate"
    );

    /** Exact foreign-module entity projections allowed to read tables owned elsewhere. */
    private static final Map<String, String> READ_ONLY_ENTITY_PROJECTIONS = Map.of(
        "pos_returns", "inventory.InventoryApprovedReturn",
        "orders", "inventory.InventoryOrder"
    );

    /**
     * Transitional class/table pairs observed at the baseline. These are not
     * architecture endorsements; they are explicit debt that can be removed
     * incrementally. The key includes the caller class, not just its module.
     */
    private static final Set<String> REVIEWED_CROSS_MODULE_ACCESS = Set.of(
        "membership.TenantEntitlementPolicy|tenant_subscriptions",
        "membership.TenantEntitlementPolicy|subscription_plan_versions",
        // Current-plan authorization follows the global parent of the tenant-scoped subscription.
        "membership.TenantEntitlementPolicy|subscription_plans",
        "shared.SubscriptionCapacity|tenant_subscriptions",
        "shared.SubscriptionCapacity|subscription_plan_versions",
        "shared.SubscriptionCapacity|subscription_plans",
        "shared.SubscriptionCapacity|employees",
        "shared.SubscriptionCapacity|warehouses",
        "shared.SubscriptionCapacity|tenants",
        "membership.StandardRoleTemplates|tenants",
        "fulfillment.ShipmentService|order_items",
        "fulfillment.ShipmentService|orders",
        "fulfillment.ShipmentService|products",
        "fulfillment.ShipmentService|installation_jobs",
        "fulfillment.ShipmentService|installation_serial_asset_links",
        "fulfillment.ShipmentService|inventory_receipt_serial_assets",
        "fulfillment.ShipmentService|inventory_serial_asset_positions",
        "fulfillment.ShipmentService|inventory_serial_asset_movements",
        "installation.InstallationService|employees",
        "installation.InstallationService|employee_role_assignments",
        "installation.InstallationService|vendor_roles",
        "installation.InstallationService|vendor_role_permissions",
        "installation.InstallationService|orders",
        "installation.InstallationService|products",
        "installation.InstallationService|shipment_serial_assets",
        "installation.InstallationService|shipment_serial_asset_events",
        "service.ServiceRequestService|employees",
        "service.ServiceRequestService|employee_role_assignments",
        "service.ServiceRequestService|vendor_roles",
        "service.ServiceRequestService|vendor_role_permissions",
        "service.ServiceVisitService|employees",
        "service.ServiceVisitService|employee_role_assignments",
        "service.ServiceVisitService|vendor_roles",
        "service.ServiceVisitService|vendor_role_permissions",
        "service.ServiceVisitService|warranty_claims",
        "service.ServiceVisitService|warranty_records",
        "service.ServiceSlaService|warranty_claims",
        "service.ServiceSlaService|warranty_records",
        "service.ServiceSlaEscalationService|employees",
        "service.ServiceSlaEscalationService|users",
        "service.ServiceSlaEscalationService|employee_role_assignments",
        "service.ServiceSlaEscalationService|vendor_roles",
        "service.ServiceSlaEscalationService|tenants",
        "warranty.WarrantyService|order_items",
        "warranty.WarrantyClaimService|order_items",
        "warranty.WarrantyClaimService|employees",
        "warranty.WarrantyClaimService|employee_role_assignments",
        "warranty.WarrantyClaimService|vendor_roles",
        "warranty.WarrantyClaimService|vendor_role_permissions",
        "marketplace.MarketplaceEnquiryService|employees",
        "marketplace.MarketplaceEnquiryService|employee_role_assignments",
        "marketplace.MarketplaceEnquiryService|vendor_roles",
        "marketplace.MarketplaceEnquiryService|vendor_role_permissions",
        "inventory.WarehouseInventoryService|tenants",
        "inventory.WarehouseInventoryService|pos_stock_locations",
        "procurement.ProcurementService|branches",
        "procurement.ProcurementService|warehouses",
        "inventory.InventoryApprovedReturnRepository|pos_returns",
        "inventory.InventoryApprovedReturnRepository|pos_return_items",
        "returns.OnlineOrderService|order_items",
        "returns.OnlineOrderService|shipment_events",
        "returns.OnlineOrderService|shipments",
        "returns.OnlineOrderService|tenants",

        // Baseline dependencies found by scanning every production Java source file.
        // Keep these exact class/table pairs explicit until each caller is moved to
        // the owning module's public service or integration event.
        "catalog.CatalogSearchRepository|tenants",
        "catalog.PosCatalogRepository|tenants",
        "checkout.PaymentAttemptRepository|employee_register_assignments",
        "checkout.PaymentAttemptRepository|pos_sessions",
        "checkout.PosOrderHistoryAccess|employee_register_assignments",
        "checkout.PosOrderHistoryAccess|pos_sessions",
        "checkout.PaymentAttemptRepository|pos_stock_locations",
        "checkout.PaymentAttemptRepository|registers",
        "fulfillment.ShipmentService|vendor_access_audit_events",
        "inventory.InventoryRepository|employee_register_assignments",
        "inventory.InventoryRepository|pos_sessions",
        "inventory.InventoryRepository|pos_stock_locations",
        "inventory.InventoryRepository|registers",
        "inventory.WarehouseInventoryService|branches",
        "inventory.WarehouseInventoryService|products",
        "membership.MembershipService|vendor_access_audit_events",
        "membership.StandardRoleTemplates|vendor_access_audit_events",
        "membership.VendorRoleService|branches",
        "membership.VendorRoleService|employee_register_assignments",
        "membership.VendorRoleService|registers",
        "membership.VendorRoleService|pos_stock_locations",
        "membership.VendorRoleService|vendor_access_audit_events",
        "retail.PosService|orders",
        "retail.PosService|pos_cash_refunds",
        "retail.PosService|vendor_access_audit_events",
        "returns.OnlineOrderService|orders",
        "service.ServiceRequestService|installation_jobs",
        "service.ServiceRequestService|orders",
        "warranty.WarrantyService|installation_jobs",
        "warranty.WarrantyService|orders"
    );

    @Test
    void productionSqlCannotIntroduceNewCrossModuleTableAccess() throws IOException {
        Path sourceRoot = productionSourceRoot();
        Map<String, String> owners = discoverTableOwners(sourceRoot);
        assertThat(owners).containsEntry("tenant_subscriptions", "subscription")
            .containsEntry("subscription_plan_versions", "subscription")
            .containsEntry("employees", "membership")
            .containsEntry("users", "identity")
            .containsEntry("tenants", "tenant")
            .containsEntry("vendor_access_audit_events", "customer")
            .containsEntry("employee_register_assignments", "retail")
            .containsEntry("pos_sessions", "retail")
            .containsEntry("registers", "retail")
            .containsEntry("branches", "retail")
            .containsEntry("products", "catalog")
            .containsEntry("pos_cash_refunds", "returns");

        Set<String> unreviewed = new TreeSet<>();
        try (Stream<Path> files = Files.walk(sourceRoot)) {
            for (Path file : files.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".java"))
                    .sorted().toList()) {
                String source = Files.readString(file);
                String module = moduleOf(sourceRoot.relativize(file), source);
                String simpleClass = file.getFileName().toString().replaceFirst("\\.java$", "");
                String caller = module + "." + simpleClass;

                for (String sql : extractSqlStatements(source)) {
                    for (String table : referencedTables(sql)) {
                        String owner = owners.get(table);
                        if (owner == null) {
                            unreviewed.add(caller + " references " + table + " with no declared owner");
                            continue;
                        }
                        if (owner.equals(module) || owner.equals("shared")) continue;
                        String key = caller + "|" + table;
                        if (!REVIEWED_CROSS_MODULE_ACCESS.contains(key)) {
                            unreviewed.add(caller + " references " + table
                                + " owned by module " + owner + " (tenant predicates do not change table ownership)");
                        }
                    }
                }
            }
        }

        assertThat(unreviewed)
            .as("new cross-module SQL must use the owning module's public service or a domain event; "
                + "known baseline crossings remain explicitly enumerated for incremental removal")
            .isEmpty();

        assertForeignEntityProjectionsAreReadOnly(sourceRoot);

        for (String reviewed : REVIEWED_CROSS_MODULE_ACCESS) {
            String[] parts = reviewed.split("\\|", 2);
            String caller = parts[0];
            String table = parts[1];
            String owner = owners.get(table);
            assertThat(owner)
                .as("reviewed table must have a declared owner: %s", reviewed)
                .isNotNull()
                .isNotEqualTo(caller.substring(0, caller.indexOf('.')));
        }
    }

    @Test
    void unownedTablesWithMultipleModuleConsumersFailClosed() {
        Map<String, String> owners = new LinkedHashMap<>();
        assertThatThrownBy(() -> resolveUnmappedOwner(
            "new_shared_table", Set.of("catalog", "service"), owners))
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("new_shared_table")
            .hasMessageContaining("explicit owner");
        resolveUnmappedOwner("catalog_private_table", Set.of("catalog"), owners);
        assertThat(owners).containsEntry("catalog_private_table", "catalog");
    }

    @Test
    void reservedSqlKeywordsAreNotTreatedAsTableNames() {
        assertThat(referencedTables("INSERT INTO orders (id, tenant_id) VALUES (?, ?) ON DUPLICATE KEY UPDATE status = status AND tenant_id = ?"))
            .containsExactly("orders");
        assertThat(referencedTables("UPDATE orders SET status = ? WHERE tenant_id = ? AND id = ?"))
            .containsExactly("orders");
    }

    @Test
    void jpqlEntityNamesAreNotTreatedAsPhysicalTables() {
        assertThat(referencedTables(
            "select t from Tenant t where exists (select i.id from SubscriptionInvoiceRecord i where i.tenantId=t.id)"))
            .isEmpty();
        assertThat(referencedTables(
            "SELECT * FROM tenants t JOIN tenant_subscriptions s ON s.tenant_id=t.id"))
            .containsExactly("tenant_subscriptions", "tenants");
        assertThat(referencedTables(
            "SELECT * FROM TENANTS t JOIN TENANT_SUBSCRIPTIONS s ON s.tenant_id=t.id"))
            .containsExactly("tenant_subscriptions", "tenants");
    }

    @Test
    void tenantScopedSqlStillFailsWhenItReadsAnotherModulesTable() throws IOException {
        Map<String, String> owners = discoverTableOwners(productionSourceRoot());
        String tenantScopedSql = "SELECT id FROM warranty_claims WHERE tenant_id=? AND id=?";
        Set<String> referenced = referencedTables(tenantScopedSql);

        assertThat(referenced).contains("warranty_claims");
        assertThatThrownBy(() -> assertCallerOwnsEveryTable("catalog", referenced, owners))
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("warranty_claims")
            .hasMessageContaining("warranty");
        assertThatThrownBy(() -> assertCallerOwnsEveryTable("marketplace",
            Set.of("tenant_subscriptions"), owners))
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("subscription");
    }

    private static void assertCallerOwnsEveryTable(
            String callerModule, Set<String> tables, Map<String, String> owners) {
        for (String table : tables) {
            String owner = owners.get(table);
            if (owner == null) {
                throw new AssertionError("Table has no declared module owner: " + table);
            }
            if (!owner.equals(callerModule) && !owner.equals("shared")) {
                throw new AssertionError("Module " + callerModule + " cannot query table "
                    + table + " owned by module " + owner);
            }
        }
    }

    private static Map<String, String> discoverTableOwners(Path sourceRoot) throws IOException {
        Map<String, Set<String>> entityOwners = new LinkedHashMap<>();
        try (Stream<Path> files = Files.walk(sourceRoot)) {
            for (Path file : files.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".java")).toList()) {
                String source = Files.readString(file);
                Matcher packageMatcher = PACKAGE.matcher(source);
                if (!packageMatcher.find() || packageMatcher.group(1) == null) continue;
                String module = packageMatcher.group(1);
                Matcher tableMatcher = TABLE_ANNOTATION.matcher(source);
                while (tableMatcher.find()) {
                    entityOwners.computeIfAbsent(tableMatcher.group(1), ignored -> new TreeSet<>())
                        .add(module + "." + file.getFileName().toString().replaceFirst("\\.java$", ""));
                }
            }
        }

        Map<String, String> owners = new LinkedHashMap<>(EXPLICIT_TABLE_OWNERS);
        entityOwners.forEach((table, entities) -> {
            String explicitOwner = owners.get(table);
            if (explicitOwner == null) {
                Set<String> entityModules = entities.stream()
                    .map(name -> name.substring(0, name.indexOf('.')))
                    .collect(java.util.stream.Collectors.toCollection(TreeSet::new));
                if (entityModules.size() != 1) {
                    throw new AssertionError("Table " + table + " is mapped by entities in modules "
                        + entityModules + " but has no explicit owner");
                }
                owners.put(table, entityModules.iterator().next());
                return;
            }

            for (String entity : entities) {
                String entityModule = entity.substring(0, entity.indexOf('.'));
                if (entityModule.equals(explicitOwner)) continue;
                String approvedProjection = READ_ONLY_ENTITY_PROJECTIONS.get(table);
                if (entity.equals(approvedProjection)) continue;
                throw new AssertionError("Table " + table + " is owned by " + explicitOwner
                    + " but is also mapped by unapproved entity " + entity);
            }
        });

        // A SQL-only table with exactly one production-module consumer is owned by
        // that module. If multiple modules consume it, it must be declared explicitly;
        // otherwise a new cross-module dependency could hide behind a missing owner.
        Map<String, Set<String>> consumers = discoverSqlTableConsumers(sourceRoot);
        consumers.forEach((table, modules) -> {
            if (!owners.containsKey(table)) resolveUnmappedOwner(table, modules, owners);
        });
        return Map.copyOf(owners);
    }

    private static void assertForeignEntityProjectionsAreReadOnly(Path sourceRoot) throws IOException {
        String returnsEntity = Files.readString(
            sourceRoot.resolve("inventory/internal/InventoryApprovedReturn.java"));
        String returnsRepository = Files.readString(
            sourceRoot.resolve("inventory/internal/InventoryApprovedReturnRepository.java"));
        assertThat(returnsEntity)
            .as("the inventory-side pos_returns mapping is a read-only projection")
            .contains("@Table(name = \"pos_returns\")", "Read-only projection")
            .doesNotContain("public void set", "public void save", "public void update");
        assertThat(returnsRepository)
            .as("the inventory-side pos_returns repository must remain query-only")
            .contains("extends Repository<InventoryApprovedReturn, String>", "existsByTenantIdAndBranchIdAndIdAndState")
            .doesNotContain("JpaRepository", "CrudRepository", "save(", "delete(", "@Modifying", "INSERT ", "UPDATE ", "DELETE ");

        String orderEntity = Files.readString(sourceRoot.resolve("inventory/internal/InventoryOrder.java"));
        String orderRepository = Files.readString(
            sourceRoot.resolve("inventory/internal/InventoryOrderRepository.java"));
        assertThat(orderEntity)
            .as("the inventory-side orders mapping is a read-only projection")
            .contains("@Table(name = \"orders\")", "Read-only inventory projection")
            .doesNotContain("public void set", "public void save", "public void update");
        assertThat(orderRepository)
            .as("the inventory-side orders repository must remain query-only")
            .contains("extends Repository<InventoryOrder, String>", "findByTenantIdAndId")
            .doesNotContain("JpaRepository", "CrudRepository", "save(", "delete(", "@Modifying", "INSERT ", "UPDATE ", "DELETE ");
    }

    private static Map<String, Set<String>> discoverSqlTableConsumers(Path sourceRoot) throws IOException {
        Map<String, Set<String>> consumers = new LinkedHashMap<>();
        try (Stream<Path> files = Files.walk(sourceRoot)) {
            for (Path file : files.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".java"))
                    .sorted().toList()) {
                String source = Files.readString(file);
                String module = moduleOf(sourceRoot.relativize(file), source);
                for (String sql : extractSqlStatements(source)) {
                    for (String table : referencedTables(sql)) {
                        consumers.computeIfAbsent(table, ignored -> new TreeSet<>()).add(module);
                    }
                }
            }
        }
        return consumers;
    }

    private static void resolveUnmappedOwner(
            String table, Set<String> consumingModules, Map<String, String> owners) {
        if (consumingModules.size() != 1) {
            throw new AssertionError("Table " + table + " has consumers in modules "
                + consumingModules + " but no explicit owner; declare its module owner");
        }
        owners.putIfAbsent(table, consumingModules.iterator().next());
    }

    private static void registerOwner(
            Map<String, String> owners, String table, String owner, String source) {
        String existing = owners.putIfAbsent(table, owner);
        if (existing != null && !existing.equals(owner)) {
            throw new AssertionError("Table " + table + " has conflicting owners "
                + existing + " and " + owner + " (" + source + ")");
        }
    }

    private static String moduleOf(Path relativeFile, String source) {
        Matcher matcher = PACKAGE.matcher(source);
        if (matcher.find() && matcher.group(1) != null) return matcher.group(1);
        return relativeFile.getNameCount() > 1 ? relativeFile.getName(0).toString() : "root";
    }

    private static List<String> extractSqlStatements(String source) {
        Matcher matcher = SQL_LITERAL.matcher(source);
        List<String> statements = new ArrayList<>();
        while (matcher.find()) {
            String candidate = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
            if (candidate == null) continue;
            String sql = candidate.strip();
            if (sql.matches("(?is)^(SELECT|INSERT|UPDATE|DELETE)\\b[\\s\\S]*")) {
                statements.add(sql);
            }
        }
        return statements;
    }

    private static Set<String> referencedTables(String sql) {
        Matcher matcher = TABLE_REFERENCE.matcher(sql);
        Set<String> tables = new TreeSet<>();
        while (matcher.find()) {
            String identifier = matcher.group(1);
            // Physical table names follow snake_case. JPQL entity names are
            // UpperCamelCase (for example, Tenant or SubscriptionInvoiceRecord).
            // Skip only those entity identifiers; uppercase snake-case SQL remains
            // detectable and is normalized to the schema's lowercase owner key.
            boolean jpqlEntityName = Character.isUpperCase(identifier.charAt(0))
                && identifier.indexOf('_') < 0
                && identifier.chars().skip(1).anyMatch(Character::isLowerCase);
            if (jpqlEntityName) continue;
            String table = identifier.toLowerCase(java.util.Locale.ROOT);
            if (SQL_KEYWORDS.contains(table)) continue;

            // MySQL's INSERT ... ON DUPLICATE KEY UPDATE clause is an assignment
            // list, not a second UPDATE statement with a table after the keyword.
            if (matcher.group().stripLeading().regionMatches(true, 0, "UPDATE", 0, 6)) {
                String precedingSql = sql.substring(0, matcher.start()).stripTrailing();
                if (precedingSql.toUpperCase(java.util.Locale.ROOT).endsWith("ON DUPLICATE KEY")) {
                    continue;
                }
            }
            tables.add(table);
        }
        return tables;
    }

    private static Path productionSourceRoot() {
        Path repositoryRoot = Path.of("backend/src/main/java/com/saumya/pos");
        if (Files.isDirectory(repositoryRoot)) return repositoryRoot;
        Path backendRoot = Path.of("src/main/java/com/saumya/pos");
        if (Files.isDirectory(backendRoot)) return backendRoot;
        throw new AssertionError("Cannot resolve backend production source root");
    }
}
