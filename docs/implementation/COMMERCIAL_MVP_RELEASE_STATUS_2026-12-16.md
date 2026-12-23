# Commercial MVP Releases A–D — implementation and acceptance status

**Snapshot date:** 2026-12-16  
**Repository:** `rambrij/solar-energy-platform`  
**Delivery branch:** `feature/commercial-mvp-pos-implementation`  
**Base:** `develop` at `a9f2118fb15695ef6cd9910270aa7cf7f7e7353f`  
**Overall disposition:** **IN PROGRESS — Commercial MVP and Releases A–D are NOT certified complete.**

## 1. Verification rules

The business authority is [Product Requirements v2.0](../../saumya-solar-energy-solution-requirements.md); the technical authority is [SRS/HLD v2.0](../../saumya-solar-production-ready-srs-hld.md). A requirement is complete only when its implementation, authorization, persistence, integration behavior and applicable acceptance tests have been verified on the candidate commit. The presence of a screen, API, service or test definition is not sufficient.

Status vocabulary:
- **PASS** — exact-candidate evidence executed and passed.
- **PARTIAL** — some implementation/evidence exists; required evidence or approval remains.
- **OPEN** — mandatory acceptance work remains.
- **BLOCKED** — deliberately unavailable under an explicit restriction or unresolved prerequisite.
- **PENDING / NOT EXECUTED** — the required test or review has not run for this candidate.
- **NOT IN MVP** — explicitly outside the approved scope.

## 2. Repository and implementation assessment

The repository is already a substantial Java 21 / Spring Boot modular monolith with React 19 / TypeScript, MySQL 8.4 and Flyway. Existing modules cover identity and actor context, platform tenant configuration, selected marketplace seller, customer identity/CRM, catalog and solar packages, cart/checkout, shared order/inventory, POS registers and cashier sessions, tender verification, receipts, returns, refunds, subscription billing, operations and reporting.

Targeted source review confirms these important controls are present:
- Platform marketplace seller configuration accepts only the canonical selected-seller setting and validates that the selected tenant is ACTIVE; public catalog reads resolve the selected seller and reject a different slug.
- Cashier POS and online flows use tenant-owned order/catalog/inventory services rather than a separate platform-owned commerce ledger.
- Mock payment is disabled by default. The payment policy rejects enabled mocks unless the active profiles are exclusively `local` or `test`; no live-provider connector means online payment fails closed rather than falling back to simulated success.
- Mock messaging requires an explicit flag and local/test-only profile; the mock result is labelled `SIMULATED`.
- Split-tender refund execution remains blocked by existing policy/tests. This delivery does not implement or enable split refunds.

No duplicate commercial domain, platform-owned customer purchase inventory/order/payment ledger, customer-facing seller picker or multi-vendor cart is introduced.

## 3. Releases A–D coverage disposition

| Release / area | Existing implementation observed | Delivery disposition |
|---|---|---|
| **A — Foundation** | Spring Security/JWT actor contexts, persisted vendor membership and permissions, tenant ownership constraints, Flyway baseline and versioned POS migrations, audit and shared-domain API. | **PARTIAL** — exact-head H2/MySQL 8.4 and frontend CI passed on `563ff0712a99ad776176b035c434e2f3cce17109`; GAP-01 method-level and persisted actor/resource cross-product evidence remains OPEN. |
| **B — Vendor marketplace and customer identity** | Platform-selected active seller, public seller/catalog server checks, global customer identity and portal, tenant-private customer relationships/CRM, vendor-owned products and solar packages. | **PARTIAL** — implementation is present and exact-head backend/frontend CI passed on `563ff0712a99ad776176b035c434e2f3cce17109`; wider Release B acceptance remains governed by the documented evidence and approval gates. Seller selection is not client-controlled. |
| **C — Commercial transactions and POS** | One-vendor cart and checkout, vendor-owned orders/payments, connected-mode walk-in POS, register/cashier sessions, SKU/barcode search, price/tax snapshots, draft reservations, idempotency, cash/external-tender state controls, receipts, POS returns/refunds and shared stock concurrency. | **PARTIAL** — exact-head backend H2/MySQL 8.4 and frontend CI passed; Browser E2E remains PENDING / NOT EXECUTED. Tax/credit-note issuance, paid-sale reversal policy and provider production support remain approval-gated. Split-tender refunds are BLOCKED. |
| **D — SaaS billing and operations** | Separate platform subscription billing records, plan/entitlement and grace/suspension lifecycle, inventory/fulfilment, shipment, installation, warranty/service, reporting, notifications and audit modules. | **PARTIAL** — exact-head H2/MySQL 8.4 and frontend regression lanes passed, but complete Release D acceptance is not certified; operational production SLO/DR and repository governance remain open. |

This assessment is not a claim that every public service method, selector or lifecycle combination has been manually audited. The documented authorization inventories define the remaining proof required.

## 4. Browser E2E / CI policy

**Browser E2E status: PENDING / NOT EXECUTED.**

**Current CI override (2026-12-23):** Browser E2E is intentionally disabled on all refs at the user's request (`if: ${{ false }}`) to reduce CI runtime. The backend H2/MySQL 8.4 and frontend lanes remain enabled. This supersedes the historical opt-in policy described below. The workflow run on commit `98f7545b392837e4f89722373fc1539436d20085` contains no Browser E2E job; this means **NOT EXECUTED**, not PASS. Re-enable and pass the suite before release certification.

**Historical policy at the 2026-12-16 snapshot (superseded):**

The `browser-e2e` job in [pos-tests.yml](../../.github/workflows/pos-tests.yml) now has an explicit opt-in condition:

```yaml
if: ${{ vars.RUN_BROWSER_E2E == 'true' }}
```

- Backend H2 and MySQL 8.4 jobs remain enabled.
- Frontend tests, authorization-registry checks and production build remain enabled.
- Existing Playwright specs, configuration, dependencies, disposable MySQL 8.4 Compose stack, browser installation, reports, artifacts and teardown steps remain in the repository and workflow.
- Re-enable by setting the repository Actions variable `RUN_BROWSER_E2E` to the string `true`. When unset or any other value, GitHub Actions skips this job.
- A skipped job is not a pass. POS/browser-dependent acceptance remains unverified until the job runs and passes on the exact candidate SHA.
- Latest exact-head CI run [#49813078776](https://github.com/rambrij/solar-energy-platform/actions/runs/49813078776) passed on `563ff0712a99ad776176b035c434e2f3cce17109`: H2 1,485 tests (15 skips), MySQL 8.4 1,485 tests (no skips), frontend 92 test files plus production build, MySQL backup/restore verification and P0-06/P0-07 runtime evidence. Browser E2E was skipped and remains **PENDING / NOT EXECUTED**.

## 5. GAP and approval register

| ID | Status | Remaining requirement / evidence |
|---|---|---|
| GAP-01 / INV-SVC-007 / INV-SVC-008 | **OPEN** | Complete persisted actor × role × tenant × branch × assigned-resource × selector × operation × lifecycle cross-product; remaining service-method denial/no-side-effect or reviewed trusted-caller proof. Existing route matrices and prior runtime counts are not a substitute for full evidence. |
| GAP-02 | **PASS on recorded prior evidence; revalidate on schema changes** | Prior MySQL ownership evidence recorded 225 composite-FK edges / 97 child tables / 850 source-linked DML references. No schema change is made in this delivery. |
| GAP-03 / GAP-04 | **BLOCKED — external/provider approval / Release E** | No live vendor-direct PSP or live platform subscription processor. Require written merchant/provider and target-market approval, provider docs/credentials, signed webhook/replay controls, refund and reconciliation proof. |
| GAP-05 | **BLOCKED — external approval / Release E** | Messaging/WhatsApp remains mock-only; real provider activation needs approved provider, consent and template policy. |
| GAP-06 | **OPEN — repository administration** | Current repository API reports branch protection disabled. Enabling rulesets/required checks is an administrator action outside source commits. |
| GAP-07 | **PARTIAL** | Automated axe WCAG 2.2 A/AA, responsive route scans and keyboard POS journeys exist. Manual keyboard-only and screen-reader review, Product/QA route inventory approval and named reviewer sign-off remain OPEN. |
| GAP-08 | **PARTIAL** | MySQL 8.4 backup/restore smoke was previously verified (132 tables); load/capacity, production availability, RPO/RTO and recovery rehearsal are unverified. |
| GAP-09 | **BLOCKED — Product Owner policy** | Paid-sale void/reversal and above-cap discount exception semantics remain fail-closed pending approved stock/tender/document/audit policy. Split-tender refunds remain deliberately BLOCKED and are not to be implemented. |
| GAP-10 | **BLOCKED — legal/tax/privacy/provider approval** | Tax invoice and credit-note triggers, buyer-data collection/retention, KYC, refund windows and vendor-direct settlement eligibility require qualified approval and must not be inferred by code. |

The repository protection observation is taken from branch metadata at review time; a repository administrator must verify and configure rulesets in GitHub.

## 6. Additional enterprise review

Existing enterprise controls to preserve: server-derived tenant/branch/cashier/session scope; same-tenant persistence constraints; price/tax snapshots; idempotent sale drafts and payment attempts; inventory reservation/issue concurrency; payment timeout/unknown reconciliation; append-only audit and reprint evidence; immutable cashier close with supervisor review; and tenant-scoped reports.

No further business rules were silently invented. Items that may be commercially necessary but require explicit decisions are:
1. Jurisdiction-specific GST invoice/credit-note and statutory retention policy.
2. Paid-sale void/reversal and above-cap discount approval matrix.
3. Vendor-direct provider capability, terminal integration and original-tender refund availability.
4. POS outage and business-continuity procedure; application-level offline sale completion remains outside MVP.
5. Production capacity, availability, backup retention, recovery objectives and incident ownership.
6. GitHub branch protection and mandatory check policy.

These are recorded as approval or operational gates, not COMPLETE features.

## 7. Tests and exact-head evidence

**Exact candidate:** `563ff0712a99ad776176b035c434e2f3cce17109`  
**GitHub Actions:** [run #49813078776](https://github.com/rambrij/solar-energy-platform/actions/runs/49813078776) — **PASS** for backend H2, backend MySQL 8.4 and frontend.

- Backend H2: 1,485 tests, 0 failures, 0 errors, 15 skipped.
- Backend MySQL 8.4: 1,485 tests, 0 failures, 0 errors, 0 skipped.
- Procurement suite on MySQL: authorization boundary 3/3, lifecycle 5/5, MySQL integration 2/2.
- Frontend: 92 test files passed; `ProcurementManagement.test.tsx` passed all 5 tests; `npm run build` passed.
- P0-06 Platform Support grant/revoke acceptance passed on H2 and MySQL 8.4. MySQL 8.4 backup/restore verification also passed.
- Runtime authorization report: 220/220 actor scenarios, 282 anonymous-route checks, 281 missing-permission HTTP checks, 146 persisted-actor endpoint checks and 18/18 P0-07 actor-context cases passed; zero protected routes were reported without persisted-actor authorization evidence.
- Browser E2E: **PENDING / NOT EXECUTED**. Playwright was skipped because `RUN_BROWSER_E2E` was not set to `true`. A skipped job is not a pass.
- The H2 suite's 15 skips include database-specific cases guarded for MySQL; the MySQL suite ran without skips.
- Evidence above is from hosted GitHub Actions and applies only to the exact candidate SHA stated above. The run verifies the automated backend/frontend lanes, not every release acceptance gate.

This green CI run verifies the latest branch-head regression lanes, including the procurement UI and MySQL warehouse-receipt integration coverage. It does **not** complete GAP-01's exhaustive direct-service and persisted selector cross-product, Browser E2E acceptance, manual accessibility review, production load/DR, legal/tax/provider approvals or business-policy decisions.

## 8. Decision and scope record

- Preserve the Platform Super Admin-selected single active online vendor. Every unselected vendor remains POS-only.
- Preserve direct vendor ownership of customer purchase funds. No platform custody, pooled balance, settlement split, commission or payout ledger.
- Keep mock payment and messaging explicitly local/test only and off by default outside those profiles.
- Do not implement split-tender refunds.
- Do not implement offline POS completion, multi-vendor cart, platform-owned commercial inventory/orders, or new vendor/marketplace models without approval.
- Retain historical financial and audit records; do not edit applied migrations or weaken tenant keys/security to simplify this implementation.
- This document is the consolidated current snapshot, not a substitute for exact-head CI artifacts or required Product, QA, Finance, Tax, Legal, Provider and repository-administrator approvals.


## 9.1 Code-addressable POS workflow correction — 2026-12-16

**Implemented; exact-head CI pending at commit creation.**

- The existing multi-register permission already allowed the same cashier to hold two OPEN sessions on two assigned registers. The POS catalogue read incorrectly rejected that valid state by requiring exactly one OPEN session.
- Updated the branch-level catalogue guard to require at least one assigned OPEN session, keeping the existing tenant/branch/cashier and active-register assignment predicates.
- Added focused service-boundary regressions for two assignment-qualified OPEN sessions and for the zero-session denial. Existing persisted POS tests continue to verify that opening an additional register is denied when `POS_SESSION_OPEN_MULTIPLE` is revoked.
- The change does not relax sale/tender/cash-drawer/session-specific ownership checks, grant permissions, alter business policy or require a migration.
- This implementation does not close GAP-01, GAP-07, GAP-08 or Browser E2E acceptance.


## 9.2 Live paged catalogue multi-register guard — 2026-12-16

- Source review found the primary paged POS catalogue uses `PosCatalogService` and its inventory facade `InventoryService.requirePosStockScope`; that guard also required exactly one OPEN session and therefore still denied multi-register cashiers.
- The branch-level catalogue and stock-scope guard now requires at least one active assigned OPEN session in both legacy and paged catalogue paths. The designated stock-location check, tenant/branch derivation, POS_VIEW grant, register assignment and exact session checks for actual order/tender/drawer commands remain in place.
- Added direct boundary tests for two OPEN sessions and zero-session denial to `InventoryServiceAuthorizationBoundaryTest`.
- This is a targeted POS availability fix, not a closure of GAP-01 or E2E-dependent acceptance. Exact-head CI will be reported separately; Browser E2E remains **PENDING / NOT EXECUTED**.


## 9.3 CI assertion correction and exact-head verification — 2026-12-16

- The first workflow run on the live paged POS catalogue fix failed in H2 and MySQL on one test-only expectation: `InventoryServiceAuthorizationBoundaryTest#posCatalogueStockScopeAllowsMultipleAssignedOpenRegisterSessions` expected two designated stock-location lookups, while the two guarded service calls correctly performed three.
- Corrected only the Mockito invocation count from two to three. No production code, authorization predicate, tenant/branch/register scope, permission, API, schema or financial rule changed in this repair.
- The follow-up exact-head run [#49639342358](https://github.com/rambrij/solar-energy-platform/actions/runs/49639342358) on `23a1daa9e9f35a37ab3fd5e5a55996b1e58289ba` passed H2 (1,472 tests; 13 skipped), MySQL 8.4 (1,472 tests; no skips), frontend (575 tests / 91 files and production build), both dedicated P0-06 grant/revoke acceptance steps, and MySQL backup/restore (132 tables).
- Browser E2E was skipped under the explicit opt-in and remains **PENDING / NOT EXECUTED**. GAP-01 and other external/manual acceptance gates remain open.


## 9.4 Persisted POS multi-register grant and catalogue acceptance — 2026-12-16

- Added persisted-actor coverage for the second-register lifecycle: 403 with no session/audit side effects when `POS_SESSION_OPEN_MULTIPLE` is absent; 200 only after that distinct persisted grant is added.
- Verified two assignment-qualified OPEN tills retain live paged catalogue access for the authenticated branch quantity while forged headers are ignored; an unassigned same-role peer remains denied.
- Updated the runtime authorization matrix with two actor profiles and four scenarios, and linked the test to GAP-01, POS status and acceptance traceability. No production authorization, permission, tenant, register/session ownership or financial policy changed.
- Exact-head CI for commit `420be25d713873c5a2c528140f661d17bc1644f8` passed in [run #49644293574](https://github.com/rambrij/solar-energy-platform/actions/runs/49644293574): H2 1,472 tests (0 failures, 13 skipped), MySQL 8.4 1,472 tests (0 failures, 0 skipped), frontend 91 test files and production build, both dedicated Platform Support acceptance steps, and 132-table MySQL backup/restore. The runtime report recorded 220/220 actor scenarios, 265 anonymous-route checks, 264 missing-permission checks, 144 persisted-actor endpoint checks, and 18 P0-07 actor-context cases with zero failures or unexecuted scenarios.
- GAP-01 remains IN PROGRESS; Browser E2E remains **PENDING / NOT EXECUTED**.

- The immediately preceding candidate run #49643399824 exposed a documentation-only selector row-number regression; the existing row 54/55 contract was restored before the green #49644293574 run. No production permissions or policy were changed.


## 9.5 Supplier and purchase-order management verification — 2026-12-16

- The supplier and purchase-order workflows reuse the existing tenant-owned supplier/product catalogue, persisted permission model, maker-checker lifecycle, audit trail and stock-receiving services. No new permission family, migration, API contract or parallel stock ledger was introduced in this increment.
- The warehouse-receipt MySQL acceptance test invokes the actual `StockReceivingService` and `WarehouseInventoryService`. It asserts no stock movement during PO intent transitions; a partial receipt posts the warehouse balance; idempotent replay does not double-post; over-receipt is rejected; and the final receipt closes the PO. A JDBC-backed test adapter behind `StockReceiptRepository` supplies the `inventory_receipts` persistence for this test, so the evidence is not overstated as production-repository coverage.
- The procurement UI now moves initial keyboard focus into the supplier form, purchase-order form and receipt line selector when those forms open. Tests confirm that receipt controls require both `PURCHASE_ORDER_RECEIVE` and `INVENTORY_RECEIVE`; this does not replace the remaining manual keyboard and screen-reader review.
- Exact-head CI passed in run [#49813078776](https://github.com/rambrij/solar-energy-platform/actions/runs/49813078776) on `563ff0712a99ad776176b035c434e2f3cce17109`. Browser E2E remains **PENDING / NOT EXECUTED** and GAP-01 remains **OPEN**.
