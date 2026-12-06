# INV-DB-005 — Tenant persistence isolation matrix

Date: 6 December 2026  
Repository: https://github.com/rambrij/solar-energy-platform  
Working branch: `feature/phase1-implementation-gap-analysis`  
Baseline branch: `develop` (unchanged)

## Status

**Expanded implementation — CI verification for the current branch head is pending.** The branch now contains a two-vendor database-backed DML matrix spanning the critical commerce, inventory, POS, returns/refunds, shipping/serial, installation, service, SLA and warranty families. The tests reuse `TenantIsolationFixture` and the existing Flyway schema. No production migration or application-data behavior was changed.

The acceptance criterion remains more exacting than “the tested examples passed”: every tenant-owned relationship discovered by the MySQL schema inventory still needs an explicit fixture/positive-control/negative-DML disposition. The status must not be set to PASS until that reconciliation is complete and the latest H2 + MySQL 8.4 workflow is green.

## DML coverage added

The following tests run in the normal backend H2 and MySQL 8.4 suites.

| Resource family | Test | Positive controls | Negative DML evidence |
|---|---|---|---|
| Product SKU, carts, cart items, order items, warehouse inventory | `P004TenantIsolationTest` | Same-tenant and second-vendor records | Same-tenant duplicate SKU; foreign cart/product/order/warehouse; orphan, null-tenant and duplicate child rows |
| Stock reservations | `P005OperationalTenantDmlIsolationTest` | One valid reservation per vendor | Foreign order/product/branch; orphan order; null tenant; duplicate composite key; cross-tenant tenant-id update |
| Inventory receipts and receipt serial identities | `P005OperationalTenantDmlIsolationTest` | Vendor-owned receipt and serialized asset per tenant | Foreign product/branch/receipt/actor; orphan parent; null tenant; duplicate command/serial |
| POS active-draft and drawer-tender projections | `P005OperationalTenantDmlIsolationTest` | Each vendor's own session and order | Foreign order/session; orphan order; null tenant; duplicate key/ID |
| POS returns, return items/events, cash refunds and refund items | `P005OperationalTenantDmlIsolationTest` | Same-vendor paid order, return and refund graph for both tenants | Foreign order/return/product/session; orphan parents; null tenant; duplicate scoped key; selected tenant-substitution update |
| Shipments and shipment serial assets/events | `P005OperationalTenantDmlIsolationTest`, `P006AdvancedTenantDmlIsolationTest` | Each tenant's shipment and order-line serial | Foreign shipment/order/product/actor; orphan shipment; foreign event parent/actor |
| Inventory transfers, transfer events and transfer movements | `P006AdvancedTenantDmlIsolationTest` | Branch-to-branch transfer graph for both vendors | Foreign transfer/branch/product/actor relationships |
| Receipt serial assets, serial positions, transfer serial assets and serial movements | `P006AdvancedTenantDmlIsolationTest` | Same-tenant receipt serial linked to same-tenant position and transfer | Foreign serial/transfer/product/branch/actor; null tenant; duplicate serial; selected cross-tenant position update |
| Online returns, return items and return events | `P006AdvancedTenantDmlIsolationTest` | Each vendor's order, return and item/event rows | Foreign order/return/product; orphan parent; null tenant; duplicate idempotency; tenant-substitution updates |
| Installations, lifecycle/checklist events and service-serial links | `P005OperationalTenantDmlIsolationTest`, `P006AdvancedTenantDmlIsolationTest` | Vendor-owned installation and shipment serial linkage | Foreign installation/order/shipped asset/actor; orphan parent; null tenant |
| Service requests, service events, SLA records/events and service visits/events | `P005OperationalTenantDmlIsolationTest` | Same-tenant service case and SLA graph for each vendor | Foreign request/installation/visit/SLA parent; orphan parent and actor substitution |
| Warranty records, claims, claim events and evidence | `P005OperationalTenantDmlIsolationTest` | Vendor-owned order-line warranty and claim graph | Foreign order/product/claim/actor; orphan parent; invalid tenant linkage; immutable registered warranty update rejected by schema trigger |
| Role, employee, register assignment and subscription ownership | `P202MysqlPersistenceIntegrationTest` | Valid composite tenant/branch/employee/role/resource relationships | Foreign role, employee, branch, register, actor, plan, invoice/payment and tenant substitution on INSERT/UPDATE |

The new tests deliberately include same-tenant positive controls before negative probes. A failed statement is checked as a database integrity rejection; post-probe row counts and original tenant-owned values are checked where applicable so the test does not mistake a partial side effect for success.

## Existing schema and runtime checks retained

- `P202MysqlPersistenceIntegrationTest` discovers tenant-owned tables and checks their tenant-column classification, `tenant_id NOT NULL`, composite foreign-key edges and referenced unique-key tuples on MySQL 8.4.
- `P004TenantIsolationTest` continues to exercise application-level vendor and customer isolation, global customer identity ownership, tenant customer relationships, inventory cross-tenant probes and same-tenant wrong-branch denial.
- Payment/order/invoice and subscription payment ownership probes remain separate. Vendor purchase records are not mixed with platform subscription payment records.
- `P005OperationalTenantDmlIsolationTest` and `P006AdvancedTenantDmlIsolationTest` do not add or modify production schema constraints; they prove behavior against the existing schema and existing triggers.

## Remaining acceptance work

This matrix substantially expands the families called out by the initial review; it is not yet an exhaustive per-relationship proof for every tenant-owned table in the schema census. The remaining work is to reconcile each classified tenant-owned table and each composite FK edge against a concrete DML fixture, including resource families outside the targeted commercial/operational cases above (for example, the remaining CRM/enquiry/quotation and document/audit/projection child relationships). For every edge, record one of:

1. a valid same-tenant positive insert/update and a foreign-tenant/orphan/null/invalid-parent negative probe where applicable;
2. an explicit reason the relationship is intentionally global, optional or not writable through this database boundary, with source/constraint evidence; or
3. a reproducible schema defect, followed by a requirements-backed minimal migration and regression test.

Do not invent tenant composite constraints for global customer identities, platform-owned subscription data or optional actor-context rows. Do not edit the applied production `V1` migration. Add a new migration only for a proven ownership defect, preserving existing data and approved business semantics.

## Acceptance evidence

The final disposition must cite the successful H2, MySQL 8.4 and full workflow run for the exact branch head containing both `P005OperationalTenantDmlIsolationTest` and `P006AdvancedTenantDmlIsolationTest`. H2 is supplemental; MySQL 8.4 remains mandatory for MySQL-specific composite-FK, trigger and check behavior. A green test run alone does not close any still-unreconciled schema relationship.
