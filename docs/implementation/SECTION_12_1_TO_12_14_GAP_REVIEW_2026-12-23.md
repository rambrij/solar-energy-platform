# SRS/HLD §12.1–§12.14 — Functional Gap Review

**Review date:** 2026-12-23  
**Repository:** `rambrij/solar-energy-platform`  
**Branch:** `feature/commercial-mvp-pos-implementation`  
**Reviewed baseline:** `f42d23969432c626139ea42b103b55e5d33a98f3` (functional review baseline; CI-only follow-up is documented below)  
**Review authority:** Product Requirements v2.0 and SRS/HLD v2.0 from this branch  
**Disposition:** **PARTIAL — NOT RELEASE-ACCEPTANCE COMPLETE**

## 1. Decision and method

The two source-of-truth documents were read from the requested branch. The repository tree at the reviewed baseline contains 1,216 tracked paths, a Spring Boot/Java backend, React/TypeScript frontend, 13 production Flyway migrations (V1–V13), backend tests and frontend tests. The codebase already implements most of the domain workflows; this is not a greenfield implementation.

A requirement is not marked PASS merely because a screen, endpoint, class, migration or test reference exists. This review distinguishes:

- **Implemented / evidence present:** relevant production module and focused automated tests are present in the branch.
- **Partial / acceptance open:** implementation exists, but complete requirement-by-requirement authorization, persistence, integration or user-journey evidence is not established.
- **Blocked by approved restriction or external decision:** code must remain fail-closed until the explicit constraint or approval is resolved.

This is a source-and-test-inventory review plus hosted-CI evidence review. No local checkout or local test execution was possible in this environment; exact-candidate GitHub Actions evidence is recorded below.

## 2. Requirement-wise status

| SRS/HLD section | Requirement coverage observed in the branch | Status and remaining gap |
|---|---|---|
| **12.1 Identity and session (IAM-001–008)** | Global identity, registration and email verification, Spring Security, JWT, refresh-session persistence/rotation, actor-context resolution, password change, Platform MFA/TOTP, membership revalidation and identity security events are implemented in the identity/security modules. Relevant evidence includes `identity/AuthenticationController`, `AuthenticationService`, `JwtService`, `CustomerEmailVerificationService`, `PlatformMfaService`, and tests `AuthenticationServiceTest`, `AuthenticationActorContextTest`, `JwtServiceTest`, `PlatformMfaTest`, `CustomerEmailVerificationServiceTest` and `AuthenticationPasswordChangeTest`. | **Implemented / acceptance evidence partial.** P0-07 actor separation exists, but full service-method/actor/resource selector proof remains part of GAP-01. `AuthenticationSessionCookieTest#httpsSessionCookiesRequireRealCsrfTokensForRefreshAndLogout` exercises the actual CSRF cookie/header exchange, Secure/HttpOnly/SameSite refresh cookies, rotation, rejection of missing or incorrect CSRF headers, logout and session invalidation through the HTTP security chain. Existing API and service tests cover refresh reuse and revocation, actor context, and email verification. Optional mobile verification policy/availability and browser execution remain open. |
| **12.2 Platform and vendor lifecycle (TEN-001–007)** | Platform tenant provisioning, Vendor Admin invitation/membership, tenant profile and lifecycle services, active/suspended/closed state handling, marketplace selection and platform/vendor audit modules exist. Evidence includes `platform/PlatformAdminService`, `tenant/TenantLifecycleService`, `tenant/VendorTenantProfileService`, `platform/PlatformMarketplaceSelection`, `membership/MembershipService` and associated lifecycle/authorization tests. | **Authenticated API evidence.** `PosTest#platformTenantLifecyclePreservesPaidRecordsAndAuditsOnlyActualTransitions` checks create-only provisioning, the initial Vendor Admin invitation, profile and state transitions, live vendor isolation, selected storefront availability, paid-record retention, duplicate slug and closed-tenant rejection, and one audit event per actual state change. Existing selected-storefront and actor-separation tests cover public routing and platform commercial denial. |
| **12.3 Subscription plans and entitlements (SUB-001–011)** | Versioned plan and plan-version records, monthly/quarterly/yearly intervals, entitlement limits, subscription snapshots/history, lifecycle transitions, grace and expiry jobs, separate subscription invoices/payments and entitlement checks exist. Evidence includes `SubscriptionPlanServiceImpl`, `TenantSubscriptionServiceImpl`, `TenantEntitlementPolicy`, `MockSubscriptionBillingJob`, subscription repositories and focused subscription tests. | **Partial.** The authenticated API tests exercise plan-manager reads, monthly/quarterly/yearly versions, immutable assigned terms, subscription cancellation history, and validation of correlation IDs before creation or status changes so invalid audit metadata leaves both subscription and history intact. Dedicated tests exercise mock billing and entitlement policy. Warehouse quota denial is verified as RFC 9457 with the upgrade message and without cross-tenant allocation. Broader capacity/UI evidence and subscription refunds under an approved refund policy remain open. Billing collection is intentionally **mock-only** under this task's restriction; do not activate a live subscription processor. |
| **12.4 Global customer and vendor CRM (CUS-001–007)** | Global customer identity/profile, customer-owned order history across sellers, vendor-private relationship/CRM notes and scoped customer association/query services exist. Evidence includes `identity/CustomerProfileService`, `customer/VendorCustomerService`, `VendorCustomerCrmService`, `VendorAccessAuditService`, `OrderHistoryService` and customer/CRM/tenant selector tests. | **Partial.** `PosTest#globalCustomerCrmKeepsVendorRecordsPrivateAcrossStorefrontChanges` exercises repeat consented enquiries, vendor-private relationship lists, CRM notes and purchase history, disabled-account denial, and buyer-only access to the historical mock-paid receipt after switching the storefront. Existing GAP-01 scope includes exhaustive actor and resource coverage. |
| **12.5 Vendor catalogue and pricing (CAT-001–006)** | Tenant-owned categories, products, solar packages, publication state, images/object storage, promotion/discount policy, stock projections and catalog change/audit events exist. Evidence includes `catalog/CatalogService`, `ProductAdminService`, `SolarPackageService`, `ProductImageService`, `DiscountPolicyService`, `PromotionService`, `MinioObjectStorage` and catalogue authorization/selected-seller tests. | **Implemented / acceptance partial.** Authenticated API tests cover tenant-local SKU uniqueness, price and tax audit snapshots, and saved tenant discount limits. The image HTTP test uses the real catalogue and security filters with a mocked storage adapter to verify tenant-scoped upload and retrieval, publication gating, and cache headers. Existing package, promotion, public storefront and service boundary tests supply complementary evidence. Deployed object-storage verification and the wider audit inventory remain open. |
| **12.6 Enquiry, lead and quotation (CRM-001–006)** | Selected-seller enquiry intake, tenant-owned lead/assignment, quotation revisions/lines, customer acceptance, quotation-to-order conversion, quotation documents and audit history exist. Evidence includes `MarketplaceEnquiryService`, `QuotationService`, `VendorSiteSurveyService`, `QuotationDocumentService` and their authorization/lifecycle tests. | **Implemented / acceptance partial.** Authenticated API coverage verifies assigned-lead and quotation isolation, rejection and revision, concurrent acceptance returning the same draft and saved lines, one reservation and conversion audit event, and immutable price and tax at conversion. Mock payment keeps its existing catalogue revalidation gate. Existing selected-storefront routing tests cover public enquiry ownership. Broader GAP-01 selector coverage remains open. |
| **12.7 Cart and checkout (MKT-001–010)** | Customer-bound single-tenant product/package cart, selected-seller validation, archive/history/restore eligibility, server-side checkout revalidation, order snapshots, idempotency and stock reservation/release are implemented. Evidence includes `cart/CartService`, `checkout/CheckoutService`, `DraftRecoveryService`, `DraftExpiryJob`, composite ownership migrations and cart/checkout/tenant isolation tests. | **Implemented / acceptance partial.** Authenticated checkout tests verify concurrent retries return the same complete draft, changed delivery data conflicts, a competing customer cannot reserve the last unit, and cancellation releases stock exactly once before the next customer can reserve it. Existing selector and persistence tests cover mixed-tenant cart rejection, storefront changes, and scoped archived-cart restoration. Broader persisted selector combinations remain in GAP-01. |
| **12.8 Vendor-direct order payment (PAY-001–011)** | Vendor-owned payment account and payment attempt records, provider adapter boundary, merchant-context validation, mock adapter and a fail-closed live adapter selector exist. `PaymentPolicy` rejects enabled simulation unless all active profiles are explicitly local/test; `MockVendorPaymentAdapter` is disabled unless explicitly configured. `LiveVendorPaymentAdapter` returns service unavailable when no matching live connector is configured. | **Blocked for real collection; mock-only implementation present.** No verified live PSP connector/webhook approval is evidenced. Do not add platform custody, payout, commission, pooled funds or split settlement. Any eventual live provider requires written jurisdiction/account/product approval, signed webhook/replay, merchant identity, refund and reconciliation evidence. |
| **12.9 Subscription payment (SUBPAY-001–005)** | Subscription-specific invoice/payment entities, repositories, mock billing job and reminder path are separate from vendor order/payment records. Mock billing is explicitly opt-in and its constructor fails closed outside local/test profiles. | **Blocked for real collection; mock-only implementation present.** Keep subscription payment configuration, IDs, invoices and reconciliation separate from customer orders. A live platform processor is not implemented or authorized by this task. |
| **12.10 Order, invoice, fulfilment and returns (ORD/FIN/SHP/RET)** | Shared vendor-owned orders, invoice snapshots/register, shipment/tracking, return/refund lifecycle, customer/vendor history and receipt/document services exist. Evidence includes checkout/order history, `VendorInvoiceRegisterService`, `ShipmentService`, return/refund services, document renderers and tenant ownership migrations/tests. | **Partial.** Retain immutable financial history and original-payment/tenant ownership. Legal tax-invoice/credit-note triggers, retention and paid-sale reversal policy require approved legal/tax/product decisions; they must not be guessed. POS basic returns remain POS-originated only and split refunds remain blocked. |
| **12.11 Inventory, branches and warehouses (INV-001–006)** | Tenant-owned inventory balances, immutable movement/reservation/issue/receipt operations, warehouse transfers, serialized assets and shared online/POS stock services exist. Evidence includes `InventoryService`, `WarehouseInventoryService`, `StockReceivingService`, serial tracking services, V1–V13 migrations and tenant DML/metadata tests. | **Implemented / acceptance partial.** Branch/resource selectors and many concurrency cases are tested. The recorded GAP-02 composite-FK evidence is historical and must be revalidated whenever the schema changes; exhaustive negative DML coverage for every tenant table remains distinct from metadata coverage. |
| **12.12 Installation, warranty and service (OPS-001–006)** | Installation, assignment/checklist, warranty coverage/claims, service request/visit/SLA and customer-owned cross-vendor views exist. Evidence includes `InstallationService`, `WarrantyService`, `WarrantyClaimService`, `ServiceRequestService`, `ServiceVisitService`, SLA jobs and authorization/lifecycle tests. | **Implemented / acceptance partial.** Server-side assigned-engineer and customer ownership guards remain in place. New persisted evidence covers same-role service-request/visit assignment transfer plus same-bearer SERVICE_VIEW role-assignment revocation and exact restoration across list/detail selectors. The full actor × tenant × branch × operation × assignment × lifecycle matrix remains open in GAP-01. |
| **12.13 Notifications, documents and CMS (NTF/DOC/CMS)** | Spring Mail notification paths, Mailpit/local configuration, a mock SMS/WhatsApp provider, OpenPDF document renderers, object-storage port/MinIO adapter and tenant-owned storefront/content paths exist. `MessagingConfiguration` permits mock messaging only when the active profile is local/test and excludes production; mock output is explicitly `SIMULATED`. | **Partial; real SMS/WhatsApp intentionally blocked.** Keep mocks disabled in production. Verify every document key/metadata authorization and customer proof path. Production S3 configuration, operational mail delivery and content publishing require deployment-level validation. |
| **12.14 Reporting and audit (RPT-001–003, AUD-001–004)** | Vendor/customer/platform report services, export audit, identity security events, platform audit, vendor access audit, return/receipt/quotation/payment event trails and subscription event records exist. New AUD-004 evidence adds before/after snapshots for plan creation, plan-price revisions, plan activation changes, tenant-subscription creation/status changes, and system-generated billing/grace transitions. | **Partial.** AUD-004 snapshot persistence is implemented by additive migration V13 and focused tests. RPT-001–003 aggregate privacy, tenant isolation and export acceptance still need the remaining authorization matrix and runtime evidence. Platform audit and vendor audit access remain separate. |

**Interpretation:** Every section above has relevant implementation in the codebase; none is certified as fully acceptance-complete by this review. The highest cross-cutting blocker is GAP-01, not a lack of broad domain modules.

## 3. Cross-cutting gaps and approved boundaries

### 3.1 GAP-01 — open authorization acceptance

`docs/security/GAP-01_AUTHORIZATION_MATRIX.md` currently records 92 managed component rows and 416 public business-method entries, with 585 distinct linked test-method references. The document explicitly says link resolution is traceability, not proof of assertion quality.

- INV-SVC-007 remains **IN PROGRESS**: persisted actor × role × tenant × branch × assigned-resource × selector × operation × lifecycle coverage is a set of partial slices, not a complete cross-product.
- INV-SVC-008 remains **IN PROGRESS**: exact direct-denial/no-side-effect or reviewed trusted-caller evidence is not complete for every public service method.
- The 60 actor profiles, 327 runtime scenarios, 304 controller operation policies and 18 actor-context scenarios provide valuable coverage, but do not establish all of the service/resource-level acceptance conditions.
- Do not close GAP-01 by weakening guards, adding broad permissions, relying only on controller tests, or treating evidence links as positive verification.

### 3.2 Required financial and integration invariants

Verified source checks on this branch establish the following existing controls:

1. Vendor order-payment mock is disabled by default and fails closed unless the active profiles are exclusively local/test and the mock feature is explicitly enabled.
2. SMS/WhatsApp mock is opt-in, emits `SIMULATED`, and fails application configuration when enabled outside local/test or with a production profile.
3. Subscription billing mock is a distinct opt-in local/test path using subscription invoice/payment records; it is not customer-order payment.
4. No matching live vendor PSP connector means the live adapter fails closed; it does not fall back to simulated success.
5. Customer purchase payments settle vendor-direct; platform custody, pooling, split transfers, commission and payout ledger remain prohibited.
6. Split refunds remain blocked. No change in this delivery enables split refunds.
7. The platform-selected active online vendor remains server-derived; unselected tenants remain POS-only.

These are preservation constraints, not claims of live-provider production readiness.

### 3.3 Remaining approval and operational blockers

- **GAP-03/04:** live vendor-direct PSP and live platform subscription processor require provider/jurisdiction/account approvals, signed integration evidence, credentials and reconciliation tests. Production activation is not part of this mock-only task.
- **GAP-05:** real SMS/WhatsApp requires provider, consent/template and compliance approval; do not turn on a live integration here.
- **GAP-06:** GitHub branch protection was disabled in branch metadata at review time (`protected=false`). Repository-admin rulesets/required-check enforcement are required; a source commit cannot establish that governance control.
- **GAP-07:** automated accessibility checks exist, but manual keyboard-only/screen-reader review and named Product/QA sign-off are unverified.
- **GAP-08:** CI MySQL backup/restore smoke does not certify production load, capacity, 99.9% availability, 15-minute RPO, 4-hour RTO or quarterly disaster-recovery rehearsal.
- **GAP-09/GAP-10:** paid-sale void/reversal, above-cap discount exceptions, tax invoice/credit-note conditions, buyer-data retention and refund/legal conditions require Product Owner, Finance, Tax, Legal and privacy decisions. Do not infer policy in code.
- Browser E2E (Playwright / MySQL 8.4) is intentionally disabled on all refs at the user's request to reduce hosted CI runtime (`if: ${{ false }}`). Backend H2, backend MySQL 8.4, MySQL backup/restore and frontend tests/build remain enabled. The browser suite is classified as **NOT EXECUTED / SKIPPED**, never as passing; it must be re-enabled and pass on an exact candidate before browser-dependent acceptance is certified.

## 4. Changes made in this review

### AUD-004 — append-only plan and subscription snapshots

The existing audit records captured actor, action, resource, tenant, reason, correlation and time but did not retain before/after state. This slice extends the current platform audit and tenant-linked subscription event stores without creating a parallel ledger.

- Additive migration `V13__append_only_subscription_audit_snapshots.sql` adds before/after snapshots to platform audit events, and snapshots plus correlation IDs to subscription events.
- Plan creation, price-version changes and plan activation/deactivation capture the full versioned plan state in `SubscriptionPlanServiceImpl`.
- Tenant subscription creation and administrative status transitions capture the full before/after subscription state in `TenantSubscriptionServiceImpl`.
- Mock billing and grace-expiry jobs record before/after state, explicit system actor, and deterministic correlation ID.
- Platform audit search and the protected subscription event response expose the new fields under their existing platform permission checks.
- Duplicate controller-level metadata-only audit writes were removed; mutation services own the authoritative events.

### CI browser-E2E gate history (superseded by the user-requested disable below)

File changed: `.github/workflows/pos-tests.yml`

The prior workflow contained `if: ${{ false }}` for `browser-e2e`, which prevented the documented repository variable from enabling the browser suite. It now uses:

```yaml
if: ${{ vars.RUN_BROWSER_E2E == 'true' || github.ref == 'refs/heads/feature/commercial-mvp-pos-implementation' }}
```

The existing Playwright/MySQL 8.4 steps, setup, browser installation, tests, artifact upload and teardown were retained. The ordinary backend H2, backend MySQL 8.4 and frontend jobs remain unconditional. Browser E2E now runs automatically on `feature/commercial-mvp-pos-implementation`; other branches and pull-request refs can run it by setting the GitHub Actions repository variable `RUN_BROWSER_E2E` to the string `true`.

No production payment, WhatsApp, authorization, POS, schema or financial business rule was changed in this fix.

### User-requested Browser E2E runtime reduction — 2026-12-23

The preceding branch-head run [#4323](https://github.com/rambrij/solar-energy-platform/actions/runs/51262105296), on `f42d23969432c626139ea42b103b55e5d33a98f3`, completed backend H2, backend MySQL 8.4 (including the MySQL backup/restore smoke), and frontend tests/build successfully. Its Browser E2E (Playwright / MySQL 8.4) job failed specifically during **Run browser authorization journeys**; environment setup and seeded application readiness had succeeded. This is an observed failure, not a pass, and is not represented as fixed by disabling the job.

The workflow now uses `if: ${{ false }}` for the complete `browser-e2e` job. This prevents the Playwright browser installation, disposable MySQL 8.4 stack and browser journeys from running. The Playwright tests and configuration remain in the repository. Backend H2/MySQL 8.4 suites, the MySQL backup/restore smoke and frontend tests/build remain enabled. The disable is a runtime policy only: Browser E2E and dependent POS §12.15 browser acceptance are **NOT EXECUTED** until explicitly re-enabled and passed on an exact candidate.



## 5. Exact-candidate CI evidence

### Previous exact branch head

At `3da842a140d82dc9798305113ba9a70ba1d4ac32`, hosted run [#4307](https://github.com/rambrij/solar-energy-platform/actions/runs/51146369164) completed successfully:

- Backend H2: success.
- Backend MySQL 8.4: success.
- Frontend: 93 test files passed; authorization registry verified (53 frontend routes, 70 backend controllers, 98 permission identifiers); TypeScript check and production Vite build passed.
- MySQL 8.4 backup/restore step: success.
- Browser E2E: skipped.

This run verifies the predecessor commit only, not the workflow correction commit.

### Workflow correction candidate

Commit: `b00d6149126180782a13eb3c11271c2d3954c5e2`  
Workflow run: [#4308](https://github.com/rambrij/solar-energy-platform/actions/runs/51148986209)

The run was cancelled by the subsequent review-document push under the workflow's `cancel-in-progress` concurrency policy. The frontend job completed successfully; backend suites were interrupted and the runtime report generator correctly rejected incomplete evidence. This run is not counted as a pass or a product-test failure.

### Review/documentation candidate

Commit: `fc335e927c3162bec0a46267175a9a97ec0099e6`  
Workflow run: [#4310](https://github.com/rambrij/solar-energy-platform/actions/runs/51149392150)

At the time the feature-branch browser trigger was prepared, frontend tests and production build had passed, and the complete H2 lane had passed. MySQL 8.4 had passed the focused P0-06 acceptance step but its full suite remained in progress; its final result is not claimed here. A subsequent branch commit will supersede that in-progress run, so the final candidate must be judged from its own run.

No local Maven/npm execution is claimed. No Browser E2E pass is claimed until the final feature-branch run completes that job successfully.

## 6. POS Section 12.15 regression boundary

The workflow-only change does not alter POS services or the production application. POS remains on the same shared order, inventory, pricing/tax, payment-attempt, receipt, refund and reporting services. The codebase has dedicated POS authorization, cashier/session, tender, cash-drawer, receipt, return/refund, inventory and reporting tests, plus Playwright journeys. Section 12.15 acceptance remains **PARTIAL**: Browser E2E is intentionally skipped and browser journeys are **NOT EXECUTED**; unresolved tax/reversal/provider approvals also remain open. Split refunds stay blocked.

## 7. Files and evidence reviewed

Authoritative sources:
- `saumya-solar-energy-solution-requirements.md`
- `saumya-solar-production-ready-srs-hld.md`

Core implementation and test evidence:
- `backend/src/main/java/com/saumya/pos/identity/`
- `backend/src/main/java/com/saumya/pos/tenant/`
- `backend/src/main/java/com/saumya/pos/platform/`
- `backend/src/main/java/com/saumya/pos/membership/`
- `backend/src/main/java/com/saumya/pos/subscription/`
- `backend/src/main/java/com/saumya/pos/customer/`
- `backend/src/main/java/com/saumya/pos/catalog/`
- `backend/src/main/java/com/saumya/pos/cart/`
- `backend/src/main/java/com/saumya/pos/checkout/`
- `backend/src/main/java/com/saumya/pos/inventory/`
- `backend/src/main/java/com/saumya/pos/marketplace/`
- `backend/src/main/java/com/saumya/pos/installation/`
- `backend/src/main/java/com/saumya/pos/service/`
- `backend/src/main/java/com/saumya/pos/warranty/`
- `backend/src/main/java/com/saumya/pos/notification/`
- `backend/src/main/java/com/saumya/pos/documents/`
- `backend/src/main/java/com/saumya/pos/reporting/`
- `backend/src/main/resources/db/migration/V1__base_schema.sql` through `V13__append_only_subscription_audit_snapshots.sql`
- `backend/src/test/java/com/saumya/pos/` and module-specific tests
- `frontend/src/` and `frontend/e2e/`
- `docs/security/GAP-01_AUTHORIZATION_MATRIX.md`
- `docs/security/SERVICE_BOUNDARY_AUTHORIZATION_INVENTORY.md`
- `docs/security/P2-01_BROWSER_E2E_COVERAGE.md`
- `docs/implementation/COMMERCIAL_MVP_RELEASE_STATUS_2026-12-16.md`
- `docs/implementation/P0_07_ACTOR_CONTEXT_SEPARATION.md`
- `docs/operations/PERFORMANCE_AND_RECOVERY_ACCEPTANCE.md`

## 8. Final disposition

**Do not certify Sections 12.1–12.14 as complete yet.** The existing codebase is substantial and implements the principal functional verticals, but the repository's own acceptance inventories correctly retain GAP-01 and external/operational blockers. This review records the existing implementation and acceptance evidence, includes the latest persisted same-role service-assignment revocation/restoration coverage, and documents the requested CI-only Browser E2E disable without weakening any security, tenant, payment or POS boundary.

AUD-004 before/after snapshots are now implemented in the existing append-only audit stores. The next engineering acceptance target remains INV-SVC-007 and INV-SVC-008 method/resource evidence without changing authorization semantics, followed by remaining RPT aggregate-privacy, manual accessibility and operational approval evidence.
