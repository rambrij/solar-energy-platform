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
| Service requests, service events, SLA records/events and service visits/events | `P005OperationalTenantDmlIsolationTest`, `P008SupplementalTenantDmlIsolationTest` | Same-tenant service case and SLA graph for each vendor | Foreign request/installation/visit/SLA/escalation parent; orphan parent and actor substitution |
| Warranty records, claims, claim events and evidence | `P005OperationalTenantDmlIsolationTest` | Vendor-owned order-line warranty and claim graph | Foreign order/product/claim/actor; orphan parent; invalid tenant linkage; immutable registered warranty update rejected by schema trigger |
| CRM links/notes, marketplace enquiries/status, surveys, quotations/revisions/lines/audits, payment accounts/events, image metadata and report/document/tenant/catalog/SLA audit rows | `P007CrmQuotationAndAuditTenantDmlIsolationTest` | Vendor-owned customer relationship, lead, quotation, provider reference, product/image and audit graphs for both vendors | Foreign customer relationship, enquiry, product/category, quotation/revision, payment account, actor/branch or parent; orphan parents; null/invalid tenant and tenant-substitution updates where applicable |
| Catalog categories/products/stock/discounts/promotions; solar packages/components; cart/order package snapshots | `P008SupplementalTenantDmlIsolationTest` | Separate package/category/cart/order/component graph for each vendor | Foreign product/category/package/cart/order/component/branch parents; orphan parents; invalid tenant |
| POS cash movements/shift review, inventory ledger, buyer snapshots, customer challenges, return dispositions, warehouse audit and online-return policies | `P008SupplementalTenantDmlIsolationTest` | Two-vendor POS session, order, return, inventory, warehouse and customer snapshot fixtures | Foreign session/cashier/reviewer/order/branch/return/product/warehouse/employee parent; orphan parent; duplicate idempotency |
| Service-SLA escalation policies/records/events and integration inbox/outbox envelopes | `P008SupplementalTenantDmlIsolationTest` | Separate vendor-owned service/SLA escalation graphs plus valid tenant-scoped and global platform event envelopes | Foreign policy/SLA/escalation/actor parent and invalid tenant rejected; null tenant accepted only for deliberately global platform event envelopes |
| Role, employee, register assignment and subscription ownership | `P202MysqlPersistenceIntegrationTest` | Valid composite tenant/branch/employee/role/resource relationships | Foreign role, employee, branch, register, actor, plan, invoice/payment and tenant substitution on INSERT/UPDATE |

The new tests deliberately include same-tenant positive controls before negative probes. A failed statement is checked as a database integrity rejection; post-probe row counts and original tenant-owned values are checked where applicable so the test does not mistake a partial side effect for success.

## Existing schema and runtime checks retained

- `P202MysqlPersistenceIntegrationTest` discovers tenant-owned tables and checks their tenant-column classification, `tenant_id NOT NULL`, composite foreign-key edges and referenced unique-key tuples on MySQL 8.4.
- `P004TenantIsolationTest` continues to exercise application-level vendor and customer isolation, global customer identity ownership, tenant customer relationships, inventory cross-tenant probes and same-tenant wrong-branch denial.
- Payment/order/invoice and subscription payment ownership probes remain separate. Vendor purchase records are not mixed with platform subscription payment records.
- `P005OperationalTenantDmlIsolationTest`, `P006AdvancedTenantDmlIsolationTest`, `P007CrmQuotationAndAuditTenantDmlIsolationTest` and `P008SupplementalTenantDmlIsolationTest` do not add or modify production schema constraints; they prove behavior against the existing schema and existing triggers.
- A DML table-name census across the two-vendor fixture, P004–P008 and P202 tests found DML against 111 of 112 V1 tables containing a `tenant_id` column. The sole excluded table is `identity_refresh_tokens`: its `tenant_id` and `membership_id` columns are nullable actor-context attributes on a globally keyed refresh-session row; the row is owned by the global `users.username` identity, not by a vendor tenant. `AuthenticationServiceTest.refreshSessionStoresExactlyOneActorAndTheServerResolvedMembershipKey` covers the persisted actor/membership distinction. Do not add a tenant-owned composite FK to this table.

## Remaining acceptance work

This matrix now has positive/negative DML coverage across the main commerce, POS, inventory/serial, returns/refunds, CRM/enquiry/quotation, document/audit, solar-package, service/SLA and integration-envelope families. The schema-to-fixture census found DML statements against 111 of 112 tables with a `tenant_id` column; `identity_refresh_tokens` is explicitly classified as global identity/session state, not a tenant-owned resource. This table-name census is not an exhaustive per-relationship proof: the remaining acceptance work is to reconcile every classified tenant-owned composite FK edge against a concrete positive and negative DML case, including any edge not directly exercised by P004–P008/P202. For every edge, record one of:

1. a valid same-tenant positive insert/update and a foreign-tenant/orphan/null/invalid-parent negative probe where applicable;
2. an explicit reason the relationship is intentionally global, optional or not writable through this database boundary, with source/constraint evidence; or
3. a reproducible schema defect, followed by a requirements-backed minimal migration and regression test.

Do not invent tenant composite constraints for global customer identities, platform-owned subscription data or optional actor-context rows. Do not edit the applied production `V1` migration. Add a new migration only for a proven ownership defect, preserving existing data and approved business semantics.

## Acceptance evidence

The final disposition must cite the successful H2, MySQL 8.4 and full workflow run for the exact branch head containing P005, P006, P007 and P008. H2 is supplemental; MySQL 8.4 remains mandatory for MySQL-specific composite-FK, trigger and check behavior. A green test run alone does not close any still-unreconciled schema relationship. GAP-02 stays IN PROGRESS until the edge-level DML reconciliation is complete and the exact final documentation commit passes the full workflow.
