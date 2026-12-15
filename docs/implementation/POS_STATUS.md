# Physical Store POS — current implementation status

**Status: implementation is substantial; Commercial MVP acceptance is not yet certified.**

The authoritative requirement baseline remains unchanged: PRD §9.2 and §13, and SRS/HLD §12.15 and §25.8. The criterion-by-criterion implementation and test ledger is [POS_ACCEPTANCE_TRACEABILITY.md](POS_ACCEPTANCE_TRACEABILITY.md). Do not infer acceptance from this summary, a screen existing, or an earlier CI run.

## Current implementation map

| Area | Current implementation evidence | Acceptance boundary |
|---|---|---|
| Walk-in and registered-customer sales (POS-001–004) | Guest IN_STORE orders, nullable customer identity, optional buyer snapshots, verified customer association, consent challenges, receipt recovery and privacy/ownership tests. | Statutory buyer-data requirements and retention periods need approved tax/privacy policy. |
| Catalogue, bill and durable checkout (POS-005–011) | Name/SKU/barcode search, manual selection, quantity and pricing/tax snapshots, durable drafts, stock reservations, expiry/cancel recovery, idempotent completion, and connectivity/retry browser journeys. | Offline POS completion remains out of scope. Final acceptance requires exact-head browser and MySQL checks. |
| Tender and payment controls (POS-012–018) | Cash tenders, vendor UPI/card-terminal configuration, split-tender amounts, durable attempts, pending/unknown reconciliation, independent supervisor evidence review, no credential storage, and channel/tender reporting. | Live provider integrations are not enabled. Payment/WhatsApp remain mock-only. Typed terminal references alone do not confirm payment. |
| Cashier, registers and shifts (POS-019–025) | Named employees, assigned registers, open/resume/reopen, cash-in/out/safe-drop, drawer formula, close counts, discrepancy freezes, independent supervisor review and immutable history. | Paid-sale void/reversal and discount-over-cap exception semantics need approved business policy before implementation is certified. |
| Receipts, returns, refunds and stock (POS-026–032) | Sequential receipt identity, conditional invoice scaffolding, copy/reprint audit, POS return intake/inspection, exchanges, cash refunds, original-tender mock simulation, inventory disposition, shared stock locks and separate refund reporting. | Tax invoice triggers, statutory credit notes, original-provider refunds and split-tender refund allocation require approved vendor/tax/provider policy. Split-tender refund settlement remains blocked. |
| Authorization, audit and privacy (POS-033–040) | Service/controller guards, server-derived tenant/branch/cashier/session scope, composite database constraints, permission-specific operations, audit history, scoped exports and buyer-field exclusions. | GAP-01 remains open for the exhaustive persisted actor × role × tenant × branch × assigned-resource × selector × operation × lifecycle matrix and remaining method-by-method proof. |
| End-to-end release scenarios (POS-041–046) | Playwright journeys cover guest, shared catalogue, durable checkout, terminal evidence, register/shift close, returns/exchanges and connectivity recovery. | Each criterion is accepted only from its own traceable assertion plus exact-head H2, MySQL 8.4, frontend/build and browser E2E evidence. |

## Current acceptance blockers and approval gates

1. **Authorization evidence — GAP-01 / INV-SVC-007 / INV-SVC-008:** the method inventory is maintained and evidence references are source-checked, but the complete persisted selector cross-product and all remaining per-method denial/no-side-effect or source-backed trusted/public caller reviews are not acceptance-complete.
2. **Tax and privacy:** invoice issuance triggers, tax-document templates, statutory credit notes, buyer-data collection and retention require qualified tax/privacy approval for the operating jurisdiction and approved vendor configuration. The application must not guess these rules.
3. **Payment and refunds:** live vendor-direct payment-provider support, provider verification/webhooks, original-provider refunds and production terminal integration require provider approval and Release E controls. Mock online payments do not simulate terminal payment.
4. **Paid-sale reversal and exceptional discounting:** paid void/reversal treatment and per-sale discounts above the approved cap need explicit Product Owner policy for stock, tender, invoice and audit reversals. Existing controls remain fail-closed.
5. **Accessibility and operational readiness:** GAP-07 still requires an approved route/state inventory and manual keyboard/screen-reader review. GAP-08 still requires measured load/performance plus production backup/recovery, RPO/RTO and availability evidence; a CI backup/restore smoke test is not production certification.
6. **Repository governance:** GAP-06 requires administrator-enabled branch protection/ruleset configuration. This is a repository administration action, not a source-code change.
7. **Production integrations:** live payment and messaging/WhatsApp adapters are explicitly approval-gated and remain disabled/mock-only. These belong to Release E, not the Commercial MVP code path.

## Test and change evidence

- The active CI lanes are H2 backend, MySQL 8.4 backend, frontend tests/build, MySQL backup/restore verification and authorization evidence. Browser E2E is retained in [the POS CI workflow](../../.github/workflows/pos-tests.yml) but is temporarily opt-in through repository variable `RUN_BROWSER_E2E=true`; while not enabled, Browser E2E is **PENDING / NOT EXECUTED**.
- A CI result applies only to the exact commit SHA attached to that run. A cancelled, pending, failed or older run is not acceptance evidence for a later branch head.
- The latest verified implementation detail for each POS criterion is in [POS_ACCEPTANCE_TRACEABILITY.md](POS_ACCEPTANCE_TRACEABILITY.md). Related implementation contracts include [POS catalogue](POS_CATALOGUE.md), [terminal tender verification](TERMINAL_TENDER_VERIFICATION.md), [cash refunds](CASH_REFUNDS.md), [cash refund reports](CASH_REFUND_REPORTS.md), [report exports](REPORT_EXPORTS.md) and [return audit timeline](RETURN_AUDIT_TIMELINE.md).
- The previous baseline status narrative is preserved at [archive/POS_STATUS_2026-11_HISTORICAL.md](archive/POS_STATUS_2026-11_HISTORICAL.md); it is historical evidence only and must not be used as the current feature-status statement.

No PRD or SRS/HLD source-of-truth requirement has been changed by this status refresh.


## 2026-12-15 — POS refund and transactional accessibility regression hardening

- Split-tender original refunds remain blocked. The POS regression now attempts both preview and execution for split cash+UPI and split cash+card sales, including a fabricated quote hash; it expects a non-disclosing denial, no refund record, no order-state change and no drawer-cash change.
- Original-terminal refund preview/execution continue to require the distinct `POS_TENDER_MANUAL_VERIFY` grant in addition to base refund permissions; the service-boundary test verifies denial before repository/audit collaborators.
- The cashier browser journey now runs WCAG 2.2 AA axe scans and horizontal-overflow assertions on both the POS current-sale page and the issued receipt at 390/768/1280 px.
- Payments and WhatsApp remain mock-only. No live provider, terminal integration, split-refund allocation, business permission grant or database migration was added.
- Commercial MVP acceptance remains **not certified** until the full exact-head H2, MySQL 8.4, frontend/build and Playwright workflow passes, and the documented tax/provider/hardware/manual-accessibility gates are accepted.


## 2026-12-15 — Tablet POS layout and persisted refund-permission evidence

- The tablet POS checkout grid now collapses to one column through 800 px, preventing the desktop 380 px second-column minimum from squeezing current-sale content and cash-shortcut targets.
- The receipt eyebrow uses the existing `--muted` token within `.sale-receipt`; this fixes the 4.14:1 contrast finding without changing global hero or marketing eyebrow styling.
- Added `PosTest#persistedSupervisorNeedsSeparateManualVerificationGrantForOriginalTenderRefund` for CARD and UPI. The persisted supervisor role keeps base refund grants but loses `POS_TENDER_MANUAL_VERIFY`; original-tender preview and execution must return 403 with no refund rows/events, no change to PAID order state, and no drawer-cash change.
- Split-tender refunds remain blocked. Payments and WhatsApp remain mock-only. No schema, migration, provider adapter or permission grant changed.


## Exact-head automated validation — 2026-12-15

The hardening branch head `f514f14577ef58276f879f421eaee32026573c52` was validated by GitHub Actions run [#49552957904](https://github.com/rambrij/solar-energy-platform/actions/runs/49552957904). All four workflow jobs completed successfully:

- Backend H2: 1,467 tests, 0 failures, 0 errors, 13 skipped.
- Backend MySQL 8.4: 1,467 tests, 0 failures, 0 errors, 0 skipped.
- Frontend: all 91 test files passed; TypeScript/Vite production build passed.
- Browser E2E: 184 Playwright executions passed across Chromium, Firefox, WebKit and mobile Chromium.
- MySQL backup/restore smoke: PASS; 132 tables restored and verified.

The runtime authorization report recorded 216/216 actor scenarios, 265 anonymous-route checks, 264 missing-permission checks and 144 persisted-actor endpoint checks passing; it reported zero protected routes without persisted-actor authorization evidence. This is meaningful regression evidence, not completion of the broader INV-SVC-007 / INV-SVC-008 exhaustive cross-product and per-method review.

The Commercial MVP remains **not certified**. This exact-head CI result does not approve jurisdiction-specific invoice/credit-note policy, physical scanner/terminal/printer hardware, paid-sale reversal or exceptional discount policy, manual keyboard/screen-reader review, production load/DR targets, or external provider/legal approvals. Payment and WhatsApp integrations remain mock-only; split-tender refunds remain blocked.


## 2026-12-16 — Commercial MVP implementation branch and Browser E2E gate

- The delivery branch `feature/commercial-mvp-pos-implementation` was created from `develop` at `a9f2118fb15695ef6cd9910270aa7cf7f7e7353f`; `develop` was not modified.
- The Browser E2E job is skipped unless repository Actions variable `RUN_BROWSER_E2E` equals the string `true`. The Playwright tests, dependencies, E2E configuration, disposable MySQL 8.4 stack and reporting/cleanup steps are preserved.
- Browser E2E for this delivery branch is **PENDING / NOT EXECUTED** until the opt-in variable is enabled and the exact branch-head job passes. POS criteria that depend on browser evidence are not accepted by this change.
- Backend H2/MySQL and frontend CI jobs remain enabled. The prior exact-head run on `f514f14577ef58276f879f421eaee32026573c52` is historical evidence for that SHA only and must not be attributed to this delivery branch.
- GAP-01 remains OPEN; GAP-07 remains PARTIAL pending human keyboard/screen-reader review; GAP-08 remains PARTIAL pending measured production performance and recovery evidence. Tax/provider, refund-policy and repository-protection decisions remain approval/admin gates.


## 2026-12-16 — Authorized multi-register catalogue read correction

- Fixed a functional conflict between `POS_SESSION_OPEN_MULTIPLE` and both branch-level catalogue guards: the legacy `PosService` product read and the live paged catalogue's `InventoryService` stock-scope read previously required exactly one assigned OPEN session, which denied a cashier after opening a second authorized register.
- Both catalogue paths now require at least one assigned OPEN session while preserving the authenticated tenant/branch/cashier and active register-assignment joins. Session-specific sale, drawer, close, tender, refund and recovery commands continue to validate the exact session owner and OPEN lifecycle independently.
- Added `PosServiceBoundaryTest#branchCatalogueReadAcceptsMoreThanOneAssignedOpenRegister` / `#branchCatalogueReadStillRequiresAtLeastOneAssignedOpenRegister` and `InventoryServiceAuthorizationBoundaryTest#posCatalogueStockScopeAllowsMultipleAssignedOpenRegisterSessions` / `#posCatalogueStockScopeStillRejectsWhenNoAssignedOpenSessionExists`. They prove both catalogue service paths accept two assigned OPEN sessions and still deny zero sessions. Persisted `PosTest#concurrentDifferentRegisterOpensRequireTheMultiRegisterGrant` retains database-backed grant/denial coverage.
- No permission is broadened, no tenant/branch boundary is relaxed, no session mutation rule changes, and no database migration is needed.
- This is one bounded regression fix; GAP-01 remains OPEN and Browser E2E remains PENDING / NOT EXECUTED.


## 2026-12-16 — Live paged POS catalogue multi-register guard correction

- Follow-up tracing found the same exact-one predicate in `InventoryService.requireCurrentOpenSession`, which is called by `requirePosStockScope` and `atBranchForPos` for the live `/api/v1/vendor/pos/catalogue` path. The earlier fix covered only the retained `/vendor/pos/products` path.
- Updated this shared branch-level catalogue guard to require at least one assignment-qualified OPEN session. It continues to require the designated POS stock location, authenticated tenant/branch, POS_VIEW and active register assignment.
- Added `InventoryServiceAuthorizationBoundaryTest#posCatalogueStockScopeAllowsMultipleAssignedOpenRegisterSessions` and `#posCatalogueStockScopeStillRejectsWhenNoAssignedOpenSessionExists` to verify the live catalogue stock scope permits multiple assigned sessions and denies when none remain.
- Session-specific order/tender/return/drawer commands continue to use the exact owner/session validation; `requireOwnerOpenSession` remains bound to the requested session ID and register assignment. No permission, schema, migration or financial policy changed.
- Exact-head H2/MySQL/frontend verification is pending for this follow-up commit; Browser E2E remains PENDING / NOT EXECUTED by configuration.


## 2026-12-16 — Persisted POS second-register authorization acceptance

- Added a database-backed actor/resource lifecycle to `RuntimeAuthorizationPersistedRoleTest#persistedRoleIsBoundToSameTenantBranchAndAssignedRegisterResources`: a cashier with `POS_SESSION_OPEN` but no `POS_SESSION_OPEN_MULTIPLE` receives 403 when opening a second assigned register, with session and audit counts unchanged.
- Granting the distinct `POS_SESSION_OPEN_MULTIPLE` permission permits the second register through the existing authenticated POST route. Both OPEN sessions must join the actor's active register assignments.
- The same persisted cashier can still read the live paged POS catalogue at the authenticated branch quantity despite forged tenant/branch headers; a same-role peer without a register assignment receives 403.
- The runtime matrix adds two actor profiles and four explicit scenarios. This is one GAP-01 selector/lifecycle slice, not full GAP-01 closure. Exact-head CI passed in [run #49644293574](https://github.com/rambrij/solar-energy-platform/actions/runs/49644293574) on commit `420be25d713873c5a2c528140f661d17bc1644f8` (H2 and MySQL 8.4 full suites plus frontend); Browser E2E remains **PENDING / NOT EXECUTED**.
