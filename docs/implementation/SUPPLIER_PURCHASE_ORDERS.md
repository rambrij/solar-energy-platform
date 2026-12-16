# Supplier and Purchase Order Management

## Scope and architecture

This Vendor Workspace feature adds a tenant-owned supplier directory and purchase-order lifecycle to the existing modular monolith. It reuses the catalogue, authenticated vendor membership, persisted employee permission system, POS branch lock, warehouse inventory, stock-receiving service, receipt records and serial-asset tracking. It does not create a parallel inventory ledger, supplier payout flow, accounting posting, tax engine, external supplier portal or live supplier integration.

The authoritative SRS/HLD already declares the supplier and purchase-order permission family. It does not define the complete supplier/PO persistence model and lifecycle described here; the feature-specific acceptance criteria and implementation evidence are tracked in this document and the canonical role/permission acceptance matrix. No permission family beyond the already approved SRS/HLD catalogue is introduced.

## Data model and tenant ownership

- `suppliers`: tenant-owned master data, contact/address, approved tax identifier type/value pair, payment terms, internal notes, active/inactive state, optimistic version and actor metadata.
- `supplier_products`: tenant-qualified supplier-to-existing-product map, supplier SKU, preferred and active flags.
- `supplier_audit_events`: append-only supplier create/update/status/mapping history.
- `purchase_orders`: tenant + branch-owned procurement intent; references a tenant-owned supplier and optional active same-branch warehouse; records lifecycle actors/times, version and cancellation reason.
- `purchase_order_items`: tenant-owned product snapshots, unit price, ordered quantity, received quantity and outstanding quantity.
- `purchase_order_audit_events`: append-only lifecycle and receipt history.
- `purchase_order_receipt_allocations`: immutable receipt-to-PO-line allocation with idempotency command hash/key and reference to the existing inventory receipt.

Tenant-prefixed composite foreign keys and indexes constrain supplier, product, employee, branch, warehouse, PO and receipt relationships. Actor, tenant and branch identity are never accepted from client-supplied identity fields.

## Lifecycle and business rules

`DRAFT → SUBMITTED → APPROVED → ORDERED → PARTIALLY_RECEIVED → CLOSED`.

- Only Draft purchase orders may be edited; edits require an expected version and active supplier/product mapping.
- Submit is allowed only from Draft. Approve is allowed only from Submitted and rejects the creator and submitter. Mark Ordered is allowed only from Approved.
- Cancellation is allowed only from Draft, Submitted or Approved, before ordering, with a recorded reason.
- Receiving is allowed only from Ordered or Partially Received. A line quantity cannot exceed its locked outstanding quantity. The PO becomes Closed only when every line is fully received.
- PO create, edit, submit, approve, order and cancel do not mutate stock. Only an accepted receipt calls the current inventory receiving service.

## Receiving behavior

Branch receipt acquires the existing POS inventory-outlet lock and invokes the existing branch receiving service. Warehouse receipt invokes the Inventory-owned adapter on `WarehouseInventoryService` through `StockReceivingService.receiveAtWarehouse`, updating the existing warehouse balance and existing receipt/serial-position model. Receipt acceptance, serial records, PO allocation, line quantity and PO state share one transaction. Identical command-key/hash replays return the accepted state without a duplicate movement; mismatched key reuse and over-receipt are rejected.

The approved SRS/HLD inventory requirements define aggregate stock balances and serial traceability; they do not require batch/lot tracking for the Commercial MVP. This feature therefore reuses the existing optional serial policy and receiving service and deliberately does not introduce a parallel batch/lot model. Batch/lot tracking is outside the approved MVP acceptance scope unless the source-of-truth requirements are formally amended.

## Persisted permissions and standard role grants

| Role | Supplier permissions | Purchase-order permissions |
|---|---|---|
| Vendor Admin | View, manage | View, create, update, submit, approve, order, receive, cancel; cannot self-approve |
| Inventory Manager | View, manage | View, create, update, submit, receive, cancel; cannot approve |
| Operations Manager | View | View, approve, order, cancel |
| Other standard roles | No new grants | No new grants |

Each controller action has persisted `@PreAuthorize` checks. ProcurementService repeats vendor-membership, tenant, branch, actor and operation-permission checks before collaborator or SQL access. Frontend navigation/action visibility is not an authorization boundary.

## API surface

See `POS_API.md` under “Supplier and purchase-order management”. Supplier search is status-filterable and paginated; PO search is lifecycle-filterable and paginated. Detail views expose ordered, received and outstanding quantities plus audit history.

## Acceptance traceability

| Acceptance area | Implementation evidence |
|---|---|
| Supplier directory, status, tenant scope and SKU mapping | V10 migration; ProcurementController; ProcurementService; SupplierManagement.tsx |
| Persisted supplier permissions and standard role grants | backend authorization policy registry; StandardRoleTemplates; V10 permission/role inserts; frontend authorization action registry |
| PO create/edit/submit/approve/order/cancel and maker-checker | ProcurementServiceLifecycleTest; ProcurementServiceAuthorizationBoundaryTest |
| Optimistic locking and immutable audit | version columns, locked reads, version predicates and append-only audit tables/triggers |
| Partial receipts, replay and over-receipt rejection | ProcurementServiceLifecycleTest; receipt allocation unique keys and command hash |
| Branch/warehouse integration and serial tracking | Branch receiving continues through the existing POS lock and receiving service. `ProcurementServiceMysqlIntegrationTest#mysqlWarehousePurchaseOrderReceiptUsesRealInventoryReceivingAndPostsStockOnlyOnce` exercises the actual `StockReceivingService` and `WarehouseInventoryService` for warehouse stock posting; serial policy remains covered by the existing receiving/serial tests. |
| No stock movement for PO intent transitions | ProcurementServiceLifecycleTest verifies the receipt collaborator is untouched until receive |
| Accessible forms and permission-gated controls | `ProcurementManagement.test.tsx` verifies supplier and PO form opening, initial focus on the relevant controls, receipt-line focus, and that receipt actions require both persisted `PURCHASE_ORDER_RECEIVE` and `INVENTORY_RECEIVE`. Forms remain hidden until requested; semantic tables, labels, status messages and responsive overflow containers are retained. Manual keyboard/screen-reader review remains open. |

## Verification status

Implemented incrementally on `feature/commercial-mvp-pos-implementation`. H2 lifecycle tests include a two-transaction same-version receipt race. The MySQL 8.4 migration test asserts V10 tenant-owned tables, unique keys and composite ownership foreign keys. `ProcurementServiceMysqlIntegrationTest` covers the migrated MySQL schema, supplier/PO persistence, maker-checker, supplier-deactivation guard, concurrent receipt serialization, receipt-allocation foreign keys, idempotency and final closure. The warehouse-receipt integration case wires the actual `StockReceivingService` and `WarehouseInventoryService`: it verifies that DRAFT/SUBMITTED/APPROVED/ORDERED do not move stock, a partial receipt credits the warehouse balance, an identical idempotent replay does not credit it again, over-receipt is rejected, and the final receipt closes the PO. For this test, a JDBC-backed test adapter behind `StockReceiptRepository` persists the `inventory_receipts` row; this is not represented as a test of the production receipt-repository implementation. The existing MySQL lifecycle test retains its contract-mocked receiving boundary, while the inventory receiving and serial-policy suites separately cover branch receiving and serial behavior. Batch/lot tracking is outside the approved Commercial MVP requirements, as documented above. Exact-head CI is green on commit `563ff0712a99ad776176b035c434e2f3cce17109` (run [#49813078776](https://github.com/rambrij/solar-energy-platform/actions/runs/49813078776)): H2 and MySQL 8.4 each ran 1,485 tests with zero failures/errors (15 H2 skips, no MySQL skips); frontend passed 92 test files and the production build. Browser E2E was skipped under the opt-in policy and has not been executed for this feature. Acceptance remains **OPEN / NOT COMPLETE** pending GAP-01 closure, browser E2E, and manual accessibility review.
