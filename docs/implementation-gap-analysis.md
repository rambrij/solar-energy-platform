# Implementation Gap Analysis — Saumya Solar Energy Platform

**Review date:** 2026-12-09  
**Repository:** https://github.com/rambrij/solar-energy-platform  
**Base branch:** develop  
**Reviewed base commit:** e1b68521baef29d4f8d8fb5907e77ff9fcb141b3  
**Feature branch:** feature/phase1-implementation-gap-analysis  
**Business authority:** saumya-solar-energy-solution-requirements.md — Version 2.0  
**Technical authority:** saumya-solar-production-ready-srs-hld.md — Version 2.0  
**Phase 1:** COMPLETE — source review and gap analysis prepared  
**Phase 2:** COMPLETE — database-backed mock payment and persisted customer/vendor/platform transaction visibility implemented  
**Phase 2 verification:** GitHub Actions run [#47674299497](https://github.com/rambrij/solar-energy-platform/actions/runs/47674299497) SUCCESS on `b41e94883be2ba78849809496892568699a37380`  
**Implementation branch:** feature/phase1-implementation-gap-analysis  
**Production baseline:** develop remains unchanged

---

## 1. Executive summary

The current develop branch contains a substantial implementation of the Version 2.0 solar marketplace and vendor POS platform. This is not a greenfield application. The repository is a Spring Boot modular monolith with a React 19 / TypeScript / Vite frontend, a consolidated MySQL 8.4 Flyway schema, and established automated coverage across backend, frontend and browser journeys.

The inspected source tree contains 963 tracked files, including 426 backend production Java files, 184 backend Java test files, 207 frontend TypeScript/TSX files, 91 frontend unit/component test files, and two Playwright E2E support/spec files. The consolidated V1 schema defines 129 tables. The code is organized into existing domain areas for identity, platform, tenant, membership, catalog, cart, checkout, inventory, retail/POS, returns, subscriptions, marketplace, installation, service, warranty, reporting, documents and integration events.

**The principal finding is that the product's core commercial and operational vertical slices are already represented in code.** The repository already contains explicit Customer/Vendor/Platform actor contexts, vendor role assignments, subscription entitlement filtering, platform-selected seller resolution, single-vendor carts, individual product and solar package purchasing, cashier/register/shift flows, POS tenders and reconciliation, stock reservation, CRM/quotations, shipping, installation, service and warranty workflows. The customer product/package flow already includes Add to Cart and Buy Now interactions. The report therefore does not recommend replacing these capabilities or duplicating their business logic.

The principal outstanding items are assurance and production-readiness gates rather than evidence that the entire application is missing:

1. The maintained security inventory still classifies the exhaustive service-boundary direct-denial/no-side-effect and role × tenant × branch × resource matrices as incomplete. This increment adds targeted direct-denial tests and two service-level permission guards, but a passing controller/runtime authorization suite is not the same as complete method-by-method and resource-by-resource proof.
2. Tenant-owned composite ownership evidence is reconciled for all 225 composite-FK edges across 97 tenant-owned child tables. The 850 source-linked DML references, nullable/immutable cases and structural non-applicability rationales pass the exact-head H2/MySQL 8.4, frontend and browser workflow; GAP-02 / INV-DB-005 is accepted for the recorded consolidated V1 schema.
3. Live vendor-direct payment is not ready for production: the repository has an adapter interface/SPI but no concrete live PSP connector, no implemented provider-backed merchant-account verification path, and no inbound provider webhook controller. The system mock adapter now persists simulated customer-purchase/order/invoice state. It is disabled by default; local/test use requires the mock switch, and any other or mixed active-profile set additionally requires the separate explicit non-test simulation opt-in. It never contacts a payment network or collects real funds.
4. Live platform subscription payment and real SMS/WhatsApp delivery are also not implemented as production integrations. The current mock subscription billing and mock messaging paths are not production substitutes.
5. The develop branch is currently unprotected in GitHub (protected=false), so successful checks are not enforced as required branch-protection checks.
6. Full WCAG 2.2 AA evidence is limited to the automated workspace-navigation scan; the SRS target applies to core transactional screens as well.
7. The specified load, latency, availability and recovery targets have not been demonstrated by an automated load/restore test suite in the current workflow.

No confirmed cross-tenant exploit was established by this review. The security findings below are framed as incomplete assurance evidence and release risks, not as proven vulnerabilities. Since the initial baseline review, the feature branch has received bounded service-authorization and acceptance-test increments. The current increment preserves existing permission grants, routes, tenant/branch resolution, lifecycle rules, schema and API contracts while moving POS tender operation grants ahead of order reads and adding direct-denial and persisted branch/register selector evidence. GAP-01 remains an open acceptance gate; see the maintained security inventory and authorization matrix.

## 2. Repository and branch baseline

### 2.1 Branch setup

The feature branch was created from the exact develop head:

| Item | Value |
|---|---|
| Base branch | develop |
| Base commit | e1b68521baef29d4f8d8fb5907e77ff9fcb141b3 |
| Feature branch | feature/phase1-implementation-gap-analysis |
| Initial comparison | Identical to develop; 0 commits ahead and 0 behind |
| Application code changes | None |

The repository default branch is main, but the requested baseline is develop. The branch was explicitly based on develop, not on the repository default branch.

### 2.2 Source tree inventory

| Area | Observed inventory |
|---|---:|
| Tracked Git files | 963 |
| Backend production Java files | 426 |
| Backend Java test files | 184 |
| Frontend TypeScript/TSX files | 207 |
| Frontend unit/component test files | 91 |
| Playwright E2E/spec support files | 2 |
| Production Flyway migrations | 1 consolidated migration |
| Tables in consolidated V1 schema | 129 |
| GitHub Actions workflows | 1 |

The root workflow is .github/workflows/pos-tests.yml. The backend is rooted at com.saumya.pos and follows an existing modular monolith structure. The frontend uses existing workspaces, route/navigation configuration, shared session/permission state, API clients and CSS design tokens.

### 2.3 Technology baseline

| Layer | Existing implementation observed | Version 2.0 baseline |
|---|---|---|
| Backend | Java / Spring Boot / Spring Security / JDBC / JPA | Java 21, Spring Boot 3.5 |
| Frontend | React / TypeScript / Vite | React 19, TypeScript, Vite |
| Persistence | MySQL, JPA/JDBC, Flyway | MySQL 8.4, shared database/schema, Flyway |
| API | REST controllers and request validation | REST, OpenAPI 3 conventions, RFC 9457 Problem Details |
| Local services | Docker Compose, MySQL, Redis, S3-compatible object storage, Mailpit | Docker Compose local stack |
| Test stack | JUnit 5, H2, MySQL integration, Vitest, Playwright | JUnit 5, Testcontainers/MySQL 8.4, Vitest, Playwright |
| Observability | Actuator, Micrometer/Prometheus configuration | Actuator, Micrometer, Prometheus |

The existing technology stack is consistent with the documents. No microservice decomposition or replacement technology is recommended.

## 3. Source-of-truth review and requirement interpretation

Both Version 2.0 documents were retrieved from develop and reviewed in full.

- Product Requirements SHA: 65aaa1ef3a6a2c8ea5de88e33879d38966db472d
- SRS/HLD SHA: c8c6556748edf0799e5547c090af0e1675ba8db9

The source documents state that the Product Requirements document is the business authority for actors, business rules and MVP scope. The SRS/HLD is the technical authority for ownership constraints, API contracts, security controls, persistence and workflows. Both must be updated together if a foundational product decision changes.

### 3.1 Binding marketplace policy

The Platform Super Admin explicitly selects one ACTIVE vendor tenant as the single online seller. Other vendors remain POS-only. The customer must not select or switch the online seller. Public catalogue, enquiry, cart, checkout and online quotation conversion must be restricted to the selected seller. When seller selection changes, old carts are preserved as historical records but cannot be restored or checked out for the previous seller.

This approved policy takes precedence over earlier examples that describe multiple public storefronts or customer-side vendor switching. The reviewed implementation uses PlatformMarketplaceSelection, server-side selected-vendor configuration, selected-seller catalogue resolution and cart eligibility checks. CartService.history filters to eligible carts, and restore validates that the archived cart remains eligible for online sales. The customer-facing archived-cart action therefore does not establish a customer-controlled seller switch.

### 3.2 Binding identity and tenant policy

The product uses one global customer identity, vendor-owned customer relationships, one shared MySQL schema and tenant_id ownership on tenant-owned records. Vendor A must not access Vendor B's CRM, pricing, catalogue, inventory, orders, payments or operational records. Customer access is by the authenticated global customer identity and may include that customer's historical transactions across vendors.

RC-01 defines one active actor context per request/session: PLATFORM, VENDOR or CUSTOMER. A dual Customer/Vendor identity must explicitly select the desired context. Platform identity remains separate from commercial identity. Tenant, membership, branch and permission authority must be resolved from persisted server-side state.

### 3.3 Cross-document clarification items

No foundational Version 2.0 business rule was found to justify a redesign or silent assumption. Two wording/scope items should nevertheless be clarified before future expansion:

- SRS/HLD §§7.2 and 10.1 describe a general membership model that can link a user to one or more vendor tenants. The RC-01 implementation note states that the current employees table is keyed by username and supports one vendor membership per username; multiple concurrent vendor memberships require a separate persisted membership model and are not part of RC-01. This is a current implementation boundary, not a reason to add an unapproved membership model during Phase 1.
- SRS/HLD §23 uses the phrase “cart-switch confirmation”, while the binding seller policy prohibits customer-side vendor switching and makes former-seller carts ineligible. The term should be clarified as restoring/replacing an eligible cart for the currently selected seller, or removed if that is not intended. The current code checks seller eligibility on history and restore.

## 4. Existing implementation — validated coverage

The following is evidence that functionality exists in the current tree. Presence of a controller or screen alone is not considered proof of completion; end-to-end acceptance still depends on service, persistence, authorization and tests.

### 4.1 Identity, authentication and sessions

Observed implementation includes AuthenticationService, JwtService, identity controllers, global user/customer profile persistence, refresh-session persistence, platform grants, MFA enrollment/TOTP support, email verification and invitation workflows.

AuthenticationService supports PLATFORM, VENDOR and CUSTOMER actor resolution. AuthorizationContext requires exactly one recognized actor marker. Customer authority is restricted to CUSTOMER only; Platform context is restricted to PLATFORM_* authorities; Vendor context is checked against the server-resolved active membership and current permissions. Actor session details are checked against the persisted actor, tenant and membership scope.

Authentication documentation and code indicate short-lived access JWTs, rotated refresh credentials, hashed refresh-token storage, HttpOnly cookie handling and CSRF support. The existing actor-context tests cover dual Customer/Vendor selection, context switching, refresh preservation, revoked membership and Platform separation.

### 4.2 RBAC, permissions and subscription entitlements

Observed implementation includes:

- A canonical backend permission catalogue and a frontend authorization action registry.
- Tenant-owned role definitions, permission assignments and standard role templates.
- Vendor membership resolution from enabled employee membership and active tenant.
- Service/controller permission guards and platform-only permission guards.
- Resource and branch assignment checks in POS, inventory and vendor operations.
- TenantEntitlementPolicy, which filters the effective vendor permissions using the current subscription state, plan features and allowed-permission ceiling.
- Frontend session and permission state used to filter navigation and actions; backend enforcement remains authoritative.

The source includes tests for permission registry parity, permission catalogue database/SRS parity, authorization policy matrices, service boundary inventories, role lifecycle, actor separation and subscription entitlement filtering.

### 4.3 Marketplace, catalog and solar packages

Observed backend and frontend areas include product/category administration, catalog search/detail, publication state, product images, pricing, discount policies/promotions, solar packages and package components. Public marketplace routes resolve the selected seller and query published records for that tenant.

The customer marketplace already displays individual products and solar packages. Product cards and product details provide Add to Cart and Buy Now actions. MarketplaceVendorActions supplies package purchase actions. The customer cart renders both product and package lines, quantity controls, current price/tax totals, saved-cart history and checkout progression.

The Playwright suite includes selected seller/public catalogue checks, product details Add to Cart and Buy Now, and On-Grid and Off-Grid package purchase through details, cart and reserved checkout.

### 4.4 Cart, checkout, orders and customer portal

CartService checks the authenticated customer identity, selected seller, tenant eligibility and subscription entitlements. It owns product/package cart mutations, cart history and eligible archived-cart restore. CheckoutService includes online and POS draft flows, idempotency-key handling, price/tax snapshots, stock reservation, draft expiry/recovery and cash finalization paths.

PaymentCheckoutService owns payment attempts, provider result correlation, tender validation, finalization and reconciliation operations. Order history and receipt services distinguish customer-owned and POS-owned records. Customer portal components exist for order history, receipts, quotations, installations, online returns, service, warranty and profile.

### 4.5 Physical store POS and retail operations

The repository includes POS catalogue/search, cashier sales, register directory, branch settings/provisioning, POS sessions, shift history, cash drawer projections, tender review, cash movement, shift close/variance approval, receipt issuance/reprint and return/refund flows.

Observed controls include individually authenticated cashiers, assigned branch/register checks, an active session requirement, idempotent sale drafts, stock reservations, cash tender accounting, external tender verification states, different-supervisor manual evidence review, drawer reconciliation and POS-originated return/refund flows. The POS uses the existing order/inventory domain rather than a separate POS order ledger.

### 4.6 Inventory, CRM, quotations and operations

Observed modules include branch stock, stock receiving, inventory reservations/issues, warehouses and warehouse transfers, serialized assets, CRM enquiries/leads/customer relationships/private notes, site surveys, quotations/revisions, shipments/serial tracking, installation/checklists, warranty/claims/evidence, service requests/visits and service SLA/escalation.

The current source therefore contains substantial Operations functionality. It should not be classified as missing merely because some later-stage operational functions appear in the SRS Release D rollout.

### 4.7 Subscription and platform administration

Observed implementation includes vendor onboarding/lifecycle, Platform Super Admin APIs, Platform configuration and audit, platform support grants, subscription plans and versioned terms, tenant subscriptions, invoices/payment records/events, grace expiry and entitlement checks.

Subscription state transitions and feature/permission gating are represented. The production payment-provider activation and subscription collection gates remain separate from plan management and entitlement enforcement.

### 4.8 Integrations, configuration and observability

Observed integration boundaries include Spring Mail, Mailpit local configuration, MockMessagingProvider, MockVendorPaymentAdapter, MinIOObjectStorage through ObjectStoragePort, Redis configuration, integration inbox/outbox services, Actuator and Prometheus metrics.

Mock payment and messaging are feature/profile guarded. The general application configuration defaults both payment simulators off. Marketplace and subscription mock billing can run with the normal local/test profile allowance; any non-test or mixed active-profile set requires a separate explicit opt-in (`MOCK_PAYMENT_ALLOW_NON_TEST_PROFILES` or `SUBSCRIPTIONS_MOCK_ALLOW_NON_TEST_PROFILES`). An empty active-profile set never qualifies. These flags still select simulation, not a live provider or real funds movement.

## 5. Prioritized implementation gap register

Priority definitions:
- **Critical:** demonstrated authorization bypass, tenant data disclosure or financial integrity failure. No such exploit was confirmed by this review.
- **High:** release-blocking security/persistence assurance gap or production integration prerequisite.
- **Medium:** material quality, operational readiness or scope-clarification gap.
- **Low:** maintainability or documentation refinement with limited immediate business impact.

| ID | Requirement reference | Expected vs. existing functionality | Gap / conflict description | Priority | Impacted components | Recommended approach | Dependencies / regression risks |
|---|---|---|---|---|---|---|---|
| GAP-01 | PRD §11, SRS §§5, 8, 11, 20, 24, 25, 26; P0-02 / INV-SVC-007 / INV-SVC-008 | Expected: every public application-service method has a source-backed trust classification and a direct authorization/ownership check before business reads, writes or adapter side effects. Existing: the exact method inventory reconciles 412 public methods across 91 managed service, worker and projection components; targeted direct-denial/no-side-effect suites cover many high-risk entry points, and persisted role/endpoint checks cover anonymous, missing-permission, tenant, branch and assigned-resource slices. | Remains IN PROGRESS. A persisted POS provider-reconciliation regression now proves that a cashier who loses the original session-register assignment receives a non-disclosing 404 even while another same-branch register remains assigned; the pending tender, draft, evidence fields and audit stay unchanged. Latest additions include source-backed trusted-worker caller inventories for draft expiry, subscription grace expiry and mock subscription billing: the draft-expiry test pins the scheduled/batch entry points, bounded due-draft selector, sole production CheckoutService.expire caller and active-tenant-before-draft-lock ordering; the subscription test pins its single scheduled transactional entry point, due-subscription selection and in-transaction state/event update; the mock-billing test pins its opt-in scheduled entry point, no-work-when-disabled guard, bounded ACTIVE subscription selection and active-tenant-before-processing check; source-backed InventoryService boolean-availability projection caller checks and POS stock-location tenant/branch and customer-actor denial-before-repository checks; InventoryService now also has method-specific missing-grant denials for INVENTORY_VIEW, POS_VIEW, INVENTORY_ADJUST, INVENTORY_RECEIVE and POS_RETURN_INSPECT before stock/assignment/session/return collaborators, and explicit persisted branch A/B receipt-list, warehouse-stock and POS-settings read/write scenarios; PosService also has direct service-boundary cases for reopening, exact assigned-session grants and authenticated customer-identity checks before order/receipt access; plus StockReceivingService direct deny-before-collaborator checks for customer actors, forged tenant/branch selectors and actor mismatch, complementing persisted branch-scoped receipt list evidence; PromotionService approval tenant/actor denials and caller-boundary regression, plus persisted same-role lead, installation and service-visit assignment tests proving that inbox/list, direct ID and optional `request` selectors expose only authenticated assigned resources; installation and service-visit status commands also check transition-specific grants before resource reads. `CustomerAssociationService.preview` and `approve` now have explicit direct-denial evidence for an authenticated customer username mismatch, proving both reject before `CustomerAccess`, challenge/order repositories, relationship writer or catalogue access. `OnlineReceiptService.read` and `copy` also now have direct-denial evidence for a mismatched authenticated customer username, proving rejection before identity resolution or receipt repositories. `CustomerProfileService.read` and `update` also now have direct-denial evidence for a mismatched authenticated customer username, proving 403 before profile repository access. `RefundReportService.report`, `RefundHistoryService.history`, `ReturnAuditService.history` and `ReturnQueueService.queue` now have direct-denial/no-query evidence for missing active register assignment after their operation-specific grants. `RegisterDirectoryService.directory` now also has a direct 403/no-repository assertion when the assigned-register guard denies. `CashRefundService.get`, `byReturn`, `list` and `copy` also now have direct assigned-register-denial/no-collaborator evidence before refund persistence or copy audit. `ShiftHistoryService.history` now also has a direct 403/no-closed-shift-query assertion when assigned-register verification denies. A new persisted global-customer order-history test now logs in two distinct customer identities over three paid orders in two vendor tenants: list/page/reference selectors remain owner-scoped across vendors despite forged tenant headers, own cross-vendor detail is available, and cross-customer detail IDs return non-disclosing 404. This adds a bounded persisted selector slice; the full INV-SVC-007 cross-product and INV-SVC-008 review of all 412 inventoried public method entries remain open. The persisted runtime matrix checks the POS cash-refund report, refund-history and return-queue routes: an assigned same-role cashier receives 200 while an otherwise identical same-tenant/branch peer without an active register assignment receives 403. For return audit, the assigned actor reaches a deliberately absent return ID and gets 404, while the same-role unassigned peer gets 403 before the case lookup. The persisted POS session-history selector now also proves that the assigned view-only actor receives 200 while a same-role peer without an active register assignment receives 403. The cashier-sales analytics selector now has the same persisted assigned-versus-unassigned proof for the additional `POS_CASHIER_REPORT_VIEW` grant. The POS tender summary selector now also has persisted Branch A/B positive reads, cross-branch 404s, and same-role unassigned-register 403 evidence with branch-specific merchant references excluded from the other branch. The vendor product-image selector family now also has persisted Vendor A/B positive metadata reads, forged-tenant-header resistance, cross-tenant product/image-ID 404s, and direct service evidence that a foreign image ID is rejected before object storage access. Vendor-only image methods also now reject a customer actor carrying forged PRODUCT_VIEW/PRODUCT_UPDATE grants before repositories, storage or audit-event access. The Service SLA dashboard now also has persisted SERVICE_VIEW-only assignment selectors for both service requests and warranty claims: two same-tenant peers and a second tenant see only their own assigned cases, unassigned cases remain hidden from view-only employees, forged headers do not switch tenant scope, and SERVICE_ASSIGN grants tenant-wide visibility—including unassigned cases—only within the authenticated tenant. The SLA policy update now also has a persisted SERVICE_VIEW-only 403/no-audit case and a persisted SERVICE_ASSIGN positive update that remains tenant A-scoped despite forged tenant B headers; tenant B's policy and audit stay unchanged. Vendor payment-account submit now also has a persisted view-only 403/no-state-change case and a persisted TENANT_PROFILE_UPDATE-only positive resubmission that updates only the authenticated tenant's account and event while returning a masked reference. The runtime authorization scenario manifest now defines an explicit actor profile for every scenario and a structural test enforces that completeness. `PaymentCheckoutService.tender`, `finalizeTenders` and `unknown` now enforce their exact existing POS operation grants before order/attempt access, with direct 403/no-interaction tests. These additions are bounded only: the full INV-SVC-007 role × tenant × branch × assigned-resource matrix and INV-SVC-008 review of all 412 public methods remain IN PROGRESS. The service-SLA policy selector now also has persisted two-tenant `SERVICE_VIEW`-only evidence: forged tenant headers do not change either tenant's policy projection, and a view-only policy update is denied without policy/audit mutation. The escalation-policy and joined-queue selectors now have persisted two-tenant evidence as well: each actor sees only its own queue/policy, view-only escalation mutations are denied without writes, and update permission does not permit acknowledging a peer tenant's escalation. INV-SVC-007 remains open for the exhaustive persisted role × tenant × branch × assigned-resource cross-product across all protected resource families/selectors. INV-SVC-008 remains open until every one of the 409 public methods has direct denial/no-side-effect evidence or an explicit source-backed public/trusted caller classification. | High | Backend service methods, authorization context, membership, POS, checkout, CRM/leads, inventory, installation, service requests/visits, warranty claims, returns/refunds, platform and scheduled/event entry points; service inventory and persisted runtime matrix | Continue method-by-method evidence reconciliation and persisted actor/resource testing. Preserve public marketplace projections and trusted worker/provider caller contracts. | Requires stable persisted actor/resource fixtures and source-call-graph evidence. Regression risk: blanket guards can break public reads, trusted jobs, customer ownership flows or cashier/supervisor separation. |
| GAP-02 | PRD §§1, 11, 12; SRS §§8, 14, 19, 20.3, 25.7, 26; INV-DB-005 | Expected: every tenant-owned child relationship is protected by tenant-qualified keys/constraints, with representative invalid INSERT/UPDATE attempts proven against MySQL 8.4. Evidence: P202 pins the complete 225-edge composite-FK manifest across 97 tenant-owned child tables; P004–P008 and the source-linked manifest contain 850 unique DML evidence references. | **ACCEPTED** on exact-head run [#47865954731](https://github.com/rambrij/solar-energy-platform/actions/runs/47865954731), commit `b4e37a272f53df521069d7b283d6b01bd29b85a4`. Same-tenant positive INSERT: 225 PROVEN; foreign-parent INSERT rejection: 211 PROVEN / 14 structurally NOT_APPLICABLE; foreign-parent UPDATE rejection: 163 PROVEN / 62 structurally NOT_APPLICABLE; tenant-substitution UPDATE rejection: 163 PROVEN / 62 structurally NOT_APPLICABLE; nullable-reference acceptance: 35 PROVEN; immutable audit/event UPDATE/DELETE rejection: 53 PROVEN. Every NOT_APPLICABLE case has a structural rationale, and all proof markers are unique and source-verified. | Accepted for the consolidated V1 schema at the manifest's recorded schema blob SHA. Any schema/FK change requires regenerating the manifest and rerunning H2/MySQL acceptance. | High | Flyway V1 schema, JDBC/JPA repositories and all tenant-owned commerce/POS/CRM/fulfilment/service/audit families | Preserve the accepted evidence ledger and re-run the acceptance checks after every schema or FK change. | MySQL 8.4 is authoritative for composite-FK, check and trigger behavior; H2 is supplemental. Regression risk: false positives can reject legitimate global customer identities, optional references, platform subscription records or polymorphic events. |
| GAP-03 | PRD §7; SRS PAY-001–PAY-011, §§16, 18, 26, Release E | Expected: vendor payment accounts become verified through an approved provider workflow; live payment intent, status, merchant identity, amount/currency, refund and reconciliation operations are provider-backed and verified. Existing: VendorPaymentAccountService accepts a provider key/reference and creates a PENDING_VERIFICATION account; a provider-neutral VendorPaymentAdapter and LiveVendorPaymentGateway SPI exist; LiveVendorPaymentAdapter fails closed when no matching connector is available. MockVendorPaymentAdapter is selected only by the explicit mock-payment flag. Its normal allowance is local/test; non-test or mixed profiles additionally require `MOCK_PAYMENT_ALLOW_NON_TEST_PROFILES`. It remains a simulation and never establishes real payment. | No concrete LiveVendorPaymentGateway implementation or provider callback/webhook controller was found. VendorPaymentAccountController currently exposes list and submit operations only. VendorPaymentAccount.providerVerified/providerRejected are reserved state transitions, not a callable provider verification workflow. Live checkout therefore cannot be treated as production-ready; the code correctly remains unavailable without a verified merchant account and connector. | High — production activation gate | VendorPaymentAccountService/controller/entity, LiveVendorPaymentAdapter/Gateway, PaymentCheckoutService, payment configuration and reconciliation | Keep live payments disabled. First obtain written provider/commercial/legal approval for the vendor-direct model in the target market. Then implement a specific connector, provider-backed onboarding/verification and authenticated signed event/status processing, including replay protection, idempotency, amount/currency/merchant/order matching, refund and reconciliation evidence. | Depends on PSP selection, merchant account capabilities, target-country approval, credentials/secret management and refund/chargeback/tax policy. Regression risk: never route purchase funds through a platform account or mix vendor payments with subscription payments. Never allow mocks to simulate production evidence. |
| GAP-04 | PRD §§4.2–4.3; SRS SUBPAY-001–SUBPAY-005, §§16–17, 26, Release E | Expected: vendor subscription invoices are collected through a separate platform-owned merchant account and separate provider configuration, payment records, webhook/idempotency namespace and reconciliation path. Existing: versioned plans, tenant subscriptions, invoices, payment records/events, grace expiry and a MockSubscriptionBillingJob exist with a separate platform-owned subscription invoice/payment/event path and an explicit local/test or non-test opt-in guard. | No concrete live platform subscription payment adapter/provider was found. The existing billing job is explicitly a mock simulator and only runs when enabled under local/test profiles. Subscription plan/lifecycle management exists, but this alone does not establish live subscription collection. | High — production activation gate | Subscription module, subscription invoice/payment records, platform payment configuration, scheduler and finance reporting | Keep mock subscription billing disabled by default. It can be enabled for local/test or, with a separate explicit opt-in, for deployed simulation; it always remains mock and must never be represented as actual funds collection. After finance/product approval, add a distinct platform billing adapter, merchant configuration, verified webhook/status handling and reconciliation using separate credentials, records and idempotency scope from customer purchases. | Depends on subscription PSP, renewal/retry/grace policy, tax invoice/legal approval and secret management. Regression risk: do not reuse vendor order payments, merchant IDs, credentials, invoice tables or provider event namespaces. |
| GAP-05 | SRS NTF-001–NTF-003, §22 and Release E | Expected: approved real messaging provider adapters for SMS/WhatsApp, with mock adapters restricted to local/test. Existing: Spring Mail/Mailpit and a feature-flagged MockMessagingProvider are present. | No concrete production SMS or WhatsApp provider implementation was found. This is consistent with the documented future-provider approach, but those delivery channels are not production capabilities today. | Medium — production integration gate | Notification configuration, MessagingProvider adapter and notification workflows | Keep the mock adapter explicitly non-production. Select an approved provider, define delivery/status/error semantics and implement a provider adapter only after product/privacy approval. | Provider contract, consent, template approval, data protection and cost policy. Regression risk: never display simulated delivery as a real sent/received message. |
| GAP-06 | PRD §14; SRS §§26, 28 | Expected: protected integration branch should require successful backend H2, backend MySQL 8.4, frontend and browser E2E checks before merge. Existing: one workflow runs all four gates and the reviewed base commit passed them. | The GitHub branch endpoint reports develop as protected=false. Required-check enforcement is therefore not enabled on the reviewed base branch. A passing Actions run is not a guarantee that future changes cannot be merged without checks. | High — repository governance | GitHub repository settings, develop and feature-branch merge policy | Repository administrator should enable branch protection or a ruleset requiring the appropriate four check jobs, prevent direct pushes where intended, and review bypass permissions. Keep the feature-branch review/approval workflow explicit. | Requires repository administrator action. Regression risk: set required check names to the actual workflow job names and ensure legitimate maintainers/emergency procedures are defined. |
| GAP-07 | SRS §§21.4, 26 | Expected: core transactional screens meet WCAG 2.2 AA and responsive desktop/tablet/mobile behavior. Existing: customer, vendor, POS and Platform Administration route/state scans use axe-core WCAG 2.2 A/AA plus no-overflow checks at 390/768/1280 px; keyboard regressions cover product/employee forms and a POS session-to-receipt flow, including mobile workspace drawer focus trapping and Escape focus restoration. The manual review protocol is documented at docs/accessibility/GAP-07_MANUAL_REVIEW.md. | Partial: browser automation cannot replace human keyboard and NVDA/VoiceOver review, Product/QA approval of the complete core-screen inventory, or a signed evidence record for representative error, modal, document and transactional states. | Medium | Frontend Playwright accessibility suite, customer marketplace, vendor workspace, POS and Platform Administration | Keep route/state automation in CI, add newly approved core routes/states, and complete the manual keyboard/screen-reader review with Product/QA. | Requires an approved screen inventory, representative seeded data and named human reviewers. Regression risk: accessible labels, focus order, live announcements and responsive layouts must be retained as screens evolve. |
| GAP-08 | SRS §§21.1–21.3, 26 | Expected: demonstrate p95 normal read/write latency, initial capacity, availability, RPO/RTO, backup and restore expectations. This increment adds a repeatable token-based API load harness (safe reads by default, explicit idempotent mutation opt-in, percentile/error/concurrency reporting) and a disposable MySQL 8.4 dump/restore CI smoke that checks restored table names, row counts and key schema-object counts. | Partial: the harness and CI restore smoke are capabilities, not evidence that the 100-tenant/1,000-session/100-rps target or p95 targets have been achieved. No production 99.9% availability, RPO 15 minutes, RTO 4 hours, scheduled backup retention or quarterly restore rehearsal is established by a disposable CI schema. | Medium — before production scale/release | API performance harness, MySQL 8.4 CI, operational runbooks, monitoring and production infrastructure | Run the harness against an agreed staging dataset with at least 1,000 distinct short-lived actor tokens and the target workload; capture p50/p95/p99, errors, DB-pool and cache metrics. Separately approve production backup schedules, retention, encryption, monitoring, failover and recurring restore rehearsals; record measured RPO/RTO. | Requires a representative staging environment, test identities/data, production topology, backup destination and operations ownership. Regression risk: do not run high-concurrency or mutating tests against production or reuse customer/provider credentials. |
| GAP-09 | SRS §§7.2, 10.1 and approved RC-01 clarification | Expected: define whether one employee identity may have several simultaneous vendor memberships. Existing: current employees table is keyed by username and the membership resolver returns one tenant/branch membership for a username; RC-01 explicitly documents that multi-vendor membership is not included in the present implementation. | The general identity design discusses users linked to one or more tenants, but the RC-01 implementation note sets a narrower current model. This is a scope clarification for future multi-vendor employee identity, not an unapproved defect in the current RC-01 baseline. | Medium — clarification / future architecture | Global user, employees membership schema, MembershipService, AuthenticationService and context selection | Confirm whether multi-vendor employee membership is intentionally deferred. If approved later, design a persisted membership identifier and explicit tenant selection/context token model before modifying authentication or data ownership. | Product owner decision required. Regression risk: do not weaken one-context-per-request, cross-tenant isolation or Platform identity separation to support multiple memberships. |
| GAP-10 | PRD §§7, 9, 14; SRS §§16.3, 21, 29 | Expected: provider-direct settlement, KYC, subscription billing, tax treatment, refund windows, data retention and support access follow explicit approved commercial/legal policy. Existing: the documents identify these as approval gates; adapters/configuration boundaries are present and fail closed. | These decisions cannot be inferred from application code. The current repository does not constitute legal/provider approval for a vendor-direct provider, statutory invoice triggers, retention/erasure policy, tax settings or platform break-glass support policy. | High — external approval gate | Payment configuration, subscription policy, invoices/receipts, vendor onboarding, support access, privacy and operations | Obtain documented Product/Finance/Legal decisions for the target jurisdictions and convert them into configuration, adapter contracts and acceptance tests before enabling production. | Requires provider and qualified legal/tax/accounting review. Regression risk: no implementation should invent fee, tax, settlement, refund, retention or access policy. |

## 6. Additional observations and non-gaps

The following were specifically checked to avoid unnecessary refactoring or reimplementation:

1. **Single online seller:** selected-vendor configuration and server-side checks already exist. Do not reintroduce a public vendor directory, customer-side seller picker or multi-vendor checkout.
2. **Single-vendor cart:** product and package cart lines share the customer's active cart and server-selected seller. Old seller carts are not eligible for current online restore/checkout.
3. **Product and package purchasing:** both product and solar package browse/details/cart/reserved checkout flows exist, with browser tests for Add to Cart, Buy Now, On-Grid and Off-Grid packages.
4. **POS is not a separate order domain:** cashier sales use shared order/inventory services and POS-specific branch/cashier/session context.
5. **Tenant isolation is layered:** application authorization, scoped repositories/queries, composite database keys, schema tests and cross-tenant tests are present. The open item is full coverage evidence, not proof that no controls exist.
6. **Mock integrations are not live integrations:** current payment/messaging mock paths are explicitly non-production. Preserve their startup/profile guards.
7. **Existing responsive navigation is implemented:** do not replace Shell/navigation/usePermissions or discard existing route identifiers without a separately approved reason.
8. **Historical security inventories are not current source manifests:** several docs under docs/security are explicitly marked historical snapshots after the consolidated migration cleanup. Use current source and schema-derived tests for new assertions.

## 7. Remaining roadmap — beyond the completed Phase 2 scope

Phase 1 was analysis-only. The user subsequently authorized Phase 2 mock-payment implementation on 2026-12-06, which is recorded in §11 and has passed its complete CI workflow. The remaining priorities below are follow-on production/business decisions and implementation work; Phase 2 does not authorize or enable a live PSP connector, production subscription billing, real messaging provider or unrelated feature expansion.

### Priority 1 — Close security and tenant-persistence acceptance

1. Refresh the public service-method and trusted-caller inventory on the approved implementation base.
2. Complete GAP-01 direct-denial/no-side-effect and actor/resource matrix evidence.
3. Complete GAP-02 tenant-owned child-family DML probes on MySQL 8.4 and keep the schema-derived inventory in sync.
4. Run the full H2/MySQL, authorization-registry, service inventory, MySQL persistence and Playwright gates on the exact resulting commit.
5. Resolve each confirmed finding with the smallest existing service/repository/migration extension. Do not create duplicate authorization frameworks or duplicate domain logic.

### Priority 2 — Establish production provider decisions and integrations

1. Obtain approval for a vendor-direct PSP and target-market merchant-account arrangement.
2. Implement provider-backed vendor merchant verification and concrete live payment connector only after provider documentation and credentials are available.
3. Keep customer purchase and platform subscription payment adapters, credentials, webhooks, idempotency scopes and records separate.
4. Select and approve production subscription billing and real messaging providers.
5. Add provider signature/replay/amount/merchant/ownership/refund/reconciliation tests before enabling a live mode.

### Priority 3 — Repository governance and production quality evidence

1. Enable required CI checks on develop and define merge/bypass policy.
2. Add a repeatable performance/capacity test plan aligned with the Version 2.0 NFR targets.
3. Document and test production backup/restore, availability, monitoring, incident and recovery procedures.

### Priority 4 — Accessibility and responsive quality expansion

1. Agree the core transactional screen inventory with Product/QA.
2. Extend axe and keyboard/focus tests beyond the existing navigation region.
3. Test role-specific screens, modal/drawer forms and key purchase/POS flows at mobile, tablet and desktop widths.
4. Preserve the existing solar design tokens, route structure, permissions and working workflows; consolidate only where duplicated behavior is demonstrated.

### Clarification before any related implementation

Obtain Product Owner confirmation on future multi-vendor employee memberships and the intended meaning of “cart-switch confirmation”. Keep existing RC-01 behavior unchanged until that decision exists.

## 8. Regression and implementation constraints

Any approved follow-up must retain these invariants:

- Do not modify develop directly.
- Do not weaken AuthenticationService, Spring Security method security, AuthorizationContext, actor markers, role permission ceilings, branch/resource assignments or tenant-owned query scoping.
- Never accept client tenant_id, actor type, role, permission, cashier, branch, warehouse or session as proof of authority.
- Keep Platform, Vendor and Customer contexts disjoint.
- Keep subscription entitlements additive restrictions only; they cannot grant RBAC permissions or expand tenant scope.
- Keep exactly one platform-selected online seller and reject unselected vendor online cart/checkout paths.
- Keep vendor customer purchase funds direct to the vendor merchant account; never introduce platform custody, pooling, split settlement or payouts.
- Keep subscription billing separate from vendor purchase records and accounts.
- Keep mock processors disabled by default. Local/test profiles use the normal simulation allowance; any other or mixed profile set requires the separate explicit non-test opt-in. A mock transaction must always be labelled simulated and must never be treated as bank settlement, real merchant funds, payout, provider evidence or a real refund.
- Keep POS and online sales on the shared order/inventory domain, with atomicity/idempotency/reconciliation preserved.
- Do not edit an applied production migration or reset shared/staging/production data. The current repository has one consolidated V1 schema; local database cleanup is documented as destructive and only valid for disposable local Compose volumes.
- Reuse existing modules, controllers, services, repositories, permissions, API contracts and frontend components. No unnecessary dependencies or architecture replacement.
- Every approved change must add/update tests and documentation and must be verified on its exact commit through the full workflow.

## 9. Validation evidence on reviewed base commit

The feature branch initially pointed to develop commit e1b68521baef29d4f8d8fb5907e77ff9fcb141b3. GitHub Actions run **#47662876372** (POS tests, push event, 2026-12-06) completed successfully on that exact commit.

| Gate | Exact result |
|---|---|
| Backend H2 | PASS — 1,044 tests; 0 failures; 0 errors; 12 skipped (MySQL/local-only tests) |
| Backend MySQL 8.4 | PASS — 1,044 tests; 0 failures; 0 errors; 0 skipped |
| Frontend tests / authorization registry | PASS — 91 test files |
| TypeScript and Vite production build | PASS |
| Browser E2E / Playwright on MySQL 8.4 | PASS — 33/33 browser journeys |
| Overall workflow | SUCCESS — all four jobs completed |

The E2E run includes selected storefront routing, role/actor boundaries, customer orders/cart, product details Add to Cart/Buy Now, solar package browsing and On-Grid/Off-Grid package purchase, POS cashier sale/receipt, permission revocation, responsive layouts and an axe scan for workspace navigation.

These results validate the reviewed base commit. They do not certify external provider activation, legal/tax approval, production SLOs, production disaster recovery or the open exhaustive service/persistence acceptance items.

GitHub branch metadata at review time reported develop as **unprotected**. The existence of a successful workflow run must not be treated as evidence that branch protection requires those checks.

## 10. Review limitations and next-scope decisions

This report is based on complete retrieval of both Version 2.0 source documents; recursive repository-tree inventory; inspection of the current Flyway schema and MySQL persistence contract tests; focused source review across authentication, actor context, role/entitlement resolution, platform seller selection, subscription handling, payment adapters, checkout/cart, inventory, POS, operations, frontend navigation/session/permissions, marketplace product/package flows, configuration and CI; and verification of the exact-base GitHub Actions results.

It is **not represented as a line-by-line manual semantic audit of every one of the 426 backend production Java files and every frontend component**. The source tree and current tests are broad, but the explicit outstanding inventories in GAP-01 and GAP-02 identify where exhaustive evidence is not yet complete. Those limits are intentionally visible rather than converted into unsupported claims.

### Current implementation boundary

The scoped Phase 2 work is complete and verified. The implementation reuses existing checkout, subscription, tenant, CRM, order, invoice and payment-attempt ownership; it does not introduce platform custody of vendor purchase money, a new ledger, a live PSP connector, merchant payouts, or automatic CRM relationship creation. `develop` remains unchanged.

The source review limitations in §10 remain: this was not a line-by-line semantic audit of every production file. The existing product/finance/legal decisions and production activation gates in GAP-03/GAP-04 remain open. Any future live-provider, production subscription collection, real refund, support-access, multi-vendor membership or unrelated application work should have its own approved scope.


## 11. Phase 2 implementation log — stateful mock payment behavior

The user explicitly requested a database-backed mock payment flow instead of activating a live payment connector. The design uses existing payment and order services rather than creating a second general ledger.

### 11.1 Money and record ownership

- Customer marketplace purchases use vendor-owned `vendor_payment_attempts`, `orders` and `vendor_invoices`, together with the existing receipt, inventory and cart lifecycle. Customer order history is keyed to the authenticated global customer and the order's owning tenant.
- Platform tenant subscriptions use the separate `subscription_invoices`, `subscription_payments` and `subscription_events` records. These are not vendor customer-purchase payments. Platform Super Admin subscription billing history is their management view.
- POS cash/terminal tenders and return/refund records keep their existing collection, supervisor evidence, reconciliation and refund ownership rules. Marketplace mock payment does not bypass POS controls or create a cash refund.

### 11.2 Mock semantics

Mock adapter results follow the same provider-adapter validation and existing checkout state transition path. A confirmed mock outcome updates application order/payment/invoice/receipt/stock/cart state. The data remains explicitly labelled MOCK/simulation. It is not real payment, bank settlement, merchant payout or tax certification. A simulator success never proves actual collection of funds.

### 11.3 Deployed-profile safety

Both simulators remain disabled by default. Local/test behavior remains available under the existing flags. Enabling a simulator outside local/test additionally requires a separate explicit non-test opt-in (`MOCK_PAYMENT_ALLOW_NON_TEST_PROFILES` or `SUBSCRIPTIONS_MOCK_ALLOW_NON_TEST_PROFILES`). This still selects a simulator, not the live connector.

### 11.4 Customer and vendor visibility

- Customer order detail and receipt expose tenant/order-qualified payment attempt facts, without merchant credentials or API secrets.
- Vendor CRM purchase history is only for an existing consented customer relationship owned by that vendor and requires both `CUSTOMER_RELATION_VIEW` and `POS_REPORT_VIEW`. The server query uses the active tenant plus that relationship's linked customer ID; no client tenant parameter is accepted.
- Vendor tender reporting groups by payment mode (`MOCK`, `LIVE`, `CASH`, `TERMINAL`) rather than the legacy `ONLINE_MOCK` origin label.
- Platform subscription history remains a separate source; mock subscription invoice/payment rows are labelled simulated.

### 11.6 Phase 2 closeout

- **Customer purchase:** customer-facing order/payment status is for ONLINE orders only and omits merchant-account, cashier, supervisor-review and evidence fields. Payment attempts expose provider reference/mode/status/amount/timestamps; MOCK is visibly labelled as simulation in checkout, order detail, receipt and vendor CRM/reporting.
- **Vendor record:** the selected vendor's own payment attempt, order, invoice/receipt and inventory state are updated by the existing checkout transaction. Existing consented CRM relationships can show only the linked customer's orders under that vendor tenant, protected by both customer-relationship and reporting permissions.
- **Platform subscription:** mock billing persists distinct platform subscription invoices, payment attempts and lifecycle events and is visible in the Platform Super Admin subscription history. It does not create vendor orders or use vendor purchase payment rows.
- **Isolation:** the MySQL test suite adds positive/negative two-vendor DML probes for payment-attempt/order and invoice/order association. Vendor CRM history uses a CRM-owned tenant/customer resolver and explicit tenant/order invoice reads.
- **Profile guard:** both mock processors are disabled by default. All active profiles must be local/test for the normal simulation allowance; any deployment or mixed profile requires a separate explicit opt-in, and an empty profile set always fails closed.
- **Browser tests:** checkout retry setup clears existing unpaid reservations; the test asserts the simulation disclosure rather than asserting its absence.

### 11.5 Verification and CI evidence

The complete Phase 2 workflow passed on the implementation head `b41e94883be2ba78849809496892568699a37380` in [GitHub Actions run #47674299497](https://github.com/rambrij/solar-energy-platform/actions/runs/47674299497). All four jobs succeeded: backend H2, backend MySQL 8.4, frontend tests/authorization registry/TypeScript+Vite build, and Browser E2E (Playwright/MySQL 8.4). The E2E checkout retry first exposed a stale-reservation fixture issue and an obsolete assertion against the simulation disclosure; the test was corrected to cancel prior unpaid reservations and assert the required no-real-funds disclosure. The corrected full run passed.

No production/live payment connector is introduced.


## 12. GAP-01 / GAP-02 implementation update — 2026-12-06

Working branch: `feature/phase1-implementation-gap-analysis`. All changes are confined to this feature branch; `develop` and production schema migrations are unchanged.

### GAP-01 changes

- Added application-service guard to `PlatformIdentityQueryService.list`: platform actor plus `PLATFORM_IDENTITY_MANAGE` is required before reading platform users/grants. The existing `PlatformIdentityController` check remains.
- Added vendor membership and `LEAD_VIEW` check to `QuotationService.vendorCatalogue` before delegation to the catalogue service.
- Added direct no-side-effect authorization tests for `ProductImageService`, `SolarPackageService`, `CategoryAdminService`, `ProductAdminService`, `PlatformIdentityQueryService`, `QuotationService.vendorCatalogue`, every public `VendorAccessAuditService` operation, `VendorPaymentAccountService`, `VendorTenantProfileService` and `ServiceSlaEscalationService`.
- Added or retained deny-before-repository/JDBC/object-storage/audit/outbox assertions, including wrong-permission, foreign-tenant and forged customer-role scenarios where applicable.
- Retained existing POS, checkout, cart, inventory, return/refund, customer, platform, branch and subscription authorization checks and the source-scanned service-method inventory.

### GAP-02 changes

- Added `P005OperationalTenantDmlIsolationTest` for two-vendor positive controls and foreign-parent/orphan/null-tenant/duplicate/update probes covering stock reservations, receipts/serials, POS projections, returns/refunds, shipments, installations/checklists, service requests/visits/SLAs, warranties/claims/evidence and event children.
- Added `P006AdvancedTenantDmlIsolationTest` for online returns/items/events, inventory transfer aggregates/events/movements, serial positions, transfer serial identities/movements, shipment serial events and installation-to-shipment serial links.
- Added `P007CrmQuotationAndAuditTenantDmlIsolationTest` for CRM relationships/notes, marketplace enquiries/status, site surveys, quotations/revisions/lines/audit, vendor payment accounts/events, product image metadata, report/receipt document audit and tenant/branch/catalog/SLA audit rows.
- Added `P008SupplementalTenantDmlIsolationTest` for catalog/category/discount/promotion, solar package/component, cart/order package snapshots, POS cash/shift, inventory ledger, buyer snapshots, customer challenges, return dispositions, warehouse audit, online-return policies, SLA escalation policies/records/events and integration inbox/outbox envelopes.
- Existing P004 and MySQL P202 tests continue to cover product/cart/order/warehouse inventory, global customer/vendor relationships, payment/invoice/subscription ownership, role/resource composite relationships and schema metadata. A name-based DML census found test DML against 111/112 tenant_id-bearing table names; `identity_refresh_tokens` is intentionally classified as global identity-session state with nullable actor-context fields, not a tenant-owned business table.
- No production migration was added because this increment found testable relationships already enforced by the existing schema; a migration requires a reproduced schema defect and requirements-backed semantics.

### Acceptance disposition

The implementation materially expands both evidence sets. Neither item is labelled acceptance-complete: GAP-01 remains open until INV-SVC-007's persisted role × tenant × branch × assigned-resource matrix and INV-SVC-008's direct-denial or explicit source-backed public/trusted caller evidence are complete for every inventoried public service method. GAP-02 remains open until every tenant-owned composite FK relationship is reconciled against its fixture and invalid DML probes on MySQL 8.4; the 111/112 table-name census is supporting coverage evidence, not a substitute for edge-level proof. The final documentation commit must pass H2, MySQL 8.4, frontend build/tests and browser E2E; record that exact run and its result before claiming acceptance.


## 13. GAP-01 / GAP-02 implementation increment — same-tenant branch boundary

The current increment adds a concrete missing branch/resource dimension to both the persisted runtime matrix and the MySQL DML contract:

- PosTest#p006CashierHttpChecksSameBranchUnassignedRegisterAndForeignSession now provisions a second branch inside the same vendor tenant, creates a persisted cashier membership and assigned register for that branch, then verifies that a cashier from branch A cannot open branch B's register and a branch B cashier cannot read branch A's session. Both attempts must return non-disclosing 404 responses and leave the session count unchanged; each cashier can still open a session on their own assigned register.
- runtime-authorization-matrix.json now records these same-tenant/different-branch scenarios as explicit negative persisted-actor cases.
- P202MysqlPersistenceIntegrationTest#tenantRoleAndResourceCompositeForeignKeysRejectCrossTenantInsertAndUpdateOnMysql now seeds a second branch within tenant A and positive employee-role/register assignments for that branch. It adds negative INSERT and UPDATE probes for a same-tenant foreign branch, wrong-branch register, and tenant substitution, plus explicit MySQL metadata assertions for the branch-qualified employee and register foreign keys.
- No production authorization policy, repository scope, business rule or migration was changed.

**Acceptance remains open.** This closes only the newly identified same-tenant cross-branch POS register/session slice. It does not constitute the full persisted role × tenant × branch × assigned-resource cross-product for every protected family, nor does it reconcile all tenant-owned FK edges against direct positive/negative DML fixtures. INV-SVC-008's remaining public service-method denial/caller evidence also remains outstanding. These changes must be executed by the exact-commit H2/MySQL 8.4 and full CI workflow before relying on their runtime result.


MySQL follow-up for commit a23d7e9: the first full MySQL suite run exposed two scalar snapshot assertions that became non-unique after the new valid branch-B assignment was added. Both snapshot queries are now scoped to the original tenant-A / branch-A / role tuple. This is a fixture assertion correction only; it does not relax or change any FK or authorization constraint.


## 14. GAP-01 service-method denial increment — WarehouseInventoryService

WarehouseInventoryService direct-denial coverage now calls every public service method signature with an authenticated vendor context that lacks the corresponding operation grant. This includes all four read methods and all nine mutation signatures, counting both createTransfer overloads and both receive overloads. Each call must return 403 before JDBC or event-publisher interaction. A separate authorized-actor branch-scope test verifies the tenant + active-branch predicate and 404 for a warehouse outside the active branch.

This closes this service's method-level slice only. The corrected §9 public-method inventory contains 398 methods across 88 managed service/worker/projection components (the package-private InboxService.consume hook is excluded); INV-SVC-008 remains open until every remaining method has direct-denial or source-backed trusted/public caller evidence.

## 15. GAP-02 composite-FK metadata reconciliation increment

The metadata audit scans every ordered key-column row for tenant-owned parent/child tables and detects composite relationships that omit tenant_id on either side. The initial 107-edge/52-child-table manifest was incomplete because its source parser omitted multiline declarations and constraints introduced through ALTER TABLE. Section 20 supersedes those preliminary counts with the complete manifest: **225 tenant-owned composite FK definitions across 97 distinct child tables**, extracted from both CREATE TABLE and ALTER TABLE statements in V1. The live MySQL information_schema inventory is required to match all ordered child/parent column tuples. The three historic single-column subscription relationships remain separately classified as compatibility exceptions.

P004–P008 now add further foreign-parent and tenant-substitution DML attempts, including role/register assignments, subscription events/invoices/payments, stock reservations, POS active drafts/drawer tenders, refund items, online-return reviewer, CRM/SLA actor updates and overlapping POS branch/stock-location/session tuples. This is still not proof that every one of the 225 FK edges has an individually linked positive exact-parent fixture and negative foreign-parent/orphan/null/tenant-substitution INSERT and UPDATE probe. That per-edge reconciliation remains an explicit GAP-02 acceptance item.

## 16. Persisted same-tenant branch-owned warehouse selector

The P006 persisted-actor scenario provisions warehouses in two branches of the same tenant and an employee in branch B with persisted INVENTORY_VIEW. That actor receives 200 for its own warehouse-stock selector and non-disclosing 404 for the branch-A warehouse selector; warehouse ownership row count is unchanged. The runtime authorization matrix now records the scenario under SAME_TENANT_OTHER_BRANCH, alongside same-tenant cross-branch POS register/session cases.

## 17. Validation checkpoint

Commit 9b81bbfd3fc6bba11d1a3ba3f2a87ad7f4ec11cd passed the complete POS CI workflow: H2, MySQL 8.4, frontend tests/build and Browser E2E (Playwright / MySQL 8.4). This validates that commit only; the additional tests and metadata contract in the next increment require their own exact-commit run.


## 19. Persisted branch fixture cleanup

The P006 shared PosTest fixture now deletes warehouse-owned children and transfer/serial/audit rows before deleting warehouses, and deletes warehouses before employee principals. This preserves the composite employee and branch foreign keys while ensuring the new two-branch visibility fixture does not leak rows into later PosTest methods. The previous CI H2 failure was fixture cleanup order; no application authorization or database constraint was weakened.


## 20. Complete composite-FK manifest correction

The first generated manifest matched only 107 single-line declarations because the source parser did not include multiline declarations or constraints added through ALTER TABLE. The MySQL metadata output exposed 225 tenant-owned composite FK definitions. The manifest is corrected to include the complete 225-edge inventory extracted from both CREATE TABLE and ALTER TABLE statements in V1, including exact child and referenced column order. The MySQL acceptance assertion now expects 225 definitions. The previous 52-child-table count was based on that incomplete 107-edge subset and is superseded; the corrected distinct child-table count is 97. The per-edge positive/negative DML evidence is still not complete and remains open.


## 21. GAP-01 / GAP-02 continuation — 2026-12-07

The predecessor validation snapshot is commit `b214b09e94a6c15bda92536299ea4aa63234fc57`, GitHub Actions run [#47697855081](https://github.com/rambrij/solar-energy-platform/actions/runs/47697855081). All four jobs passed on that exact code snapshot: backend H2, backend MySQL 8.4, frontend tests/production build and Browser E2E (Playwright / MySQL 8.4). This validates the predecessor commit only; the subsequent grouped test/documentation commit requires its own exact-head CI run.

The grouped continuation adds direct service-denial/no-side-effect tests for VendorSiteSurveyService.create/update without LEAD_UPDATE and CustomerProfileService.read/update under a vendor actor. It also adds POS session/order foreign-tenant branch, stock-location, cashier, register and session tuple substitutions with valid tenant-A and tenant-B session/order controls.

The changes add tests and evidence documentation only. They do not alter the production schema, authorization policy, tenant membership resolution, role grants or business rules. GAP-01 / INV-SVC-007 / INV-SVC-008 and GAP-02 / INV-DB-005 remain IN PROGRESS pending the exhaustive public-method and 225-edge evidence reconciliation and a successful CI run on the final grouped commit.


## 22. GAP-01 serial-tracking policy direct-denial increment — 2026-12-07

Added `CatalogProductSerialTrackingPolicyAuthorizationBoundaryTest` for the public catalogue-owned `ProductSerialTrackingPolicy.serialTrackingRequired` method. Direct service invocations now prove denial before the tenant-owned product lock for five invalid contexts: missing `INVENTORY_RECEIVE`, foreign tenant, foreign branch, mismatched actor, and customer/non-vendor context with a forged receive grant. Each denial must be HTTP 403 and leave the product repository untouched.

This closes only one public-method evidence slice. GAP-01 remains IN PROGRESS: the persisted role × tenant × branch × assigned-resource matrix and direct-denial or explicit source-backed public/trusted caller evidence still need exhaustive reconciliation across the complete public service-method inventory. No production authorization, repository, schema or business rule was changed.



## 23. GAP-01 trusted cleanup-facade evidence — 2026-12-07

Added `ReservationCleanupTest` to verify the public compatibility `ReservationCleanup.sweep` method delegates exactly once to `DraftExpiryJob.scheduledCleanup`. It performs no independent cleanup or system-identity installation; the scheduled worker remains the sole trusted boundary that installs `SYSTEM_DRAFT_EXPIRY` around the authorized expiry operation.

This supplies explicit trusted-caller evidence for the facade only. It does not close GAP-01's exhaustive method inventory, persisted role × tenant × branch × assigned-resource matrix, or remaining direct-denial evidence. No production source, permission, schema or business rule changed.



## 24. GAP-01 same-role assigned-resource denial increment — 2026-12-07

Extended `RuntimeAuthorizationPersistedRoleTest` to create a second persisted employee in the same tenant and branch, with the same view role and permission grants as the assigned employee but without a register assignment. The assigned employee reads the assigned register session (200); the same-role peer receives 404 for that same session. The existing assigned-versus-unassigned-register checks remain in place.

This closes only the same-role / same-tenant / same-branch register-assignment evidence slice. The full role × tenant × branch × assigned-resource matrix remains open across all branch-bound resource families and selectors. No permission, tenant boundary, repository scope, or production business rule was changed.



## 25. GAP-01 / GAP-02 source-linked reconciliation increment — 2026-12-07

### GAP-01 — inventory and persisted resource assignment

- The §9 public-method inventory contains **409 public methods across 90 managed service, worker and projection components**. InboxService.consume is package-private and excluded from that public-method total.
- ServiceBoundaryMethodInventoryTest scans managed Spring components for every §9 row and compares the exact declared public method names. It separately asserts that every Spring @Service class with public methods is represented in §9. This catches stale rows as well as omitted services while retaining scheduled workers and event projections as explicitly classified component entries.
- The persisted role matrix adds a same-tenant/same-branch peer with the same persisted view role and permission grants but no register assignment. The assigned actor receives 200 for the assigned session; the peer receives a non-disclosing 404 for that same session.
- GAP-01 remains **IN PROGRESS**: the complete persisted role × tenant × branch × assigned-resource cross-product and direct-denial/no-side-effect or source-backed public/trusted classification for all 409 methods have not been completed. Inventory completeness is not equivalent to authorization acceptance.

### GAP-02 — executable FK evidence ledger

- The schema-derived manifest contains **225 composite-FK edges across 97 tenant-owned child tables**. All 225 edges now carry source-linked DML evidence references; the ledger must not be read as an acceptance declaration.
- The current manifest records 850 DML evidence references: same-tenant positive INSERT (225 PROVEN); foreign-parent INSERT rejection (211 PROVEN, 14 structurally NOT_APPLICABLE); foreign-parent UPDATE rejection (163 PROVEN, 62 structurally NOT_APPLICABLE); tenant-substitution UPDATE rejection (163 PROVEN, 62 structurally NOT_APPLICABLE); nullable-reference acceptance (35 PROVEN); and immutable audit/event UPDATE/DELETE rejection (53 PROVEN). NOT_APPLICABLE entries require their structural rationale in the manifest.
- The refund graph is source-linked for all six relationships across `pos_cash_refunds` and `pos_cash_refund_items`, including all three `pos_cash_refund_items` parent edges. The prior concern that these three refund-item edges were absent is no longer current; their references point to P005's two-vendor DML test method.
- TenantCompositeFkEvidenceTraceabilityTest validates every PROVEN claim against exactly one marker in the referenced test method, requires the full 225-edge / 97-child-table census, and deliberately asserts that every edge remains `NOT_ACCEPTED` until the broader acceptance gate is satisfied. The current exact-head POS tests workflow passed H2, MySQL 8.4, frontend tests/build, and browser authorization E2E on `e80ec625fb49f4b69fad2efefa9e0e6b1bfb263a`.
- GAP-02's 225-edge manifest is promoted to **ACCEPTED** in the acceptance candidate commit only because all 225 edges have source-linked evidence, all 850 proof markers are unique, and the exact-head H2/MySQL 8.4 suites plus frontend and browser E2E passed on the immediately preceding code-equivalent commit. The acceptance candidate's own exact-head workflow must also pass before this status is treated as final.

No production authorization policy, tenant boundary, migration, FK definition or business rule was changed in this increment.


## 26. GAP-01 assigned-register report denial increment — 2026-12-07

- Added direct service tests for `CashierSalesService.report` and `SalesReportService.report`.
- For both methods, the test denies missing operation permission before report queries and independently denies a permission-bearing actor who lacks the active assigned register before aggregate repository access.
- GAP-01 remains IN PROGRESS: these targeted cases do not complete the persisted role × tenant × branch × assigned-resource cross-product for all protected selectors, nor do they provide direct denial or source-backed public/trusted caller classification for every other inventoried public method.


## 27. GAP-01 persisted same-role accountant assignment increment — 2026-12-07

- The persisted runtime acceptance test now creates a peer employee in the same tenant and branch and assigns the exact same database role ID as the accountant who is permitted to read the sales report.
- The assigned accountant remains authorized (HTTP 200); the same-role peer, with no active register assignment, receives HTTP 403 for the same report selector.
- The runtime matrix records the actor, operation permission, branch scope, register-assignment boundary, expected result and source test. This is an additional persisted resource-assignment slice, not completion of INV-SVC-007's full cross-product.


## 28. GAP-01 POS receipt service-boundary increment — 2026-12-07

- Added direct denial/no-side-effect tests for `CheckoutReceiptService.receipt` and `CheckoutReceiptService.reprint`.
- Missing receipt permissions and missing active register assignment are rejected before order, line, invoice, tender and buyer lookups. Reprint denial occurs before receipt read or audit append.
- GAP-01 remains IN PROGRESS; this targeted increment does not close the exhaustive direct-denial/trusted-caller classification or persisted resource-selector matrix.


## 29. GAP-01 DraftRecoveryService direct-denial increment — 2026-12-07

- Extended `DraftRecoveryServiceTest` with direct denial cases for both public recovery entry points: POS recovery and customer recovery.
- A denied POS actor receives 403 before the draft repository is queried. A denied customer actor receives 403 before customer identity resolution or draft repository access.
- Existing positive-path tests retain evidence that POS draft recovery uses the server-resolved tenant, branch and cashier scope, while customer recovery resolves the authenticated customer identity.
- This is a focused service-method increment, not GAP-01 acceptance. The complete persisted role × tenant × branch × assigned-resource matrix and the per-method direct-denial or explicit source-backed public/trusted caller classification remain outstanding.

No production authorization, tenant boundary, repository query, schema, API or business rule was changed in this increment.


## 30. GAP-01 CashRefundService direct-denial increment — 2026-12-07

- Added `CashRefundServiceAuthorizationBoundaryTest` for all six public cash-refund operations: `quote`, `pay`, `get`, `byReturn`, `list` and `copy`.
- Each method is invoked directly using an authenticated vendor actor with only `POS_VIEW`. Refund-specific permission checks reject the call with 403 before any refund, return, return-item, amount, event, sale-access or refund-allocation collaborator is accessed.
- Existing controller-level authorization coverage remains unchanged. This increment verifies the service guard even when a caller bypasses the HTTP controller.
- GAP-01 remains IN PROGRESS: the full persisted role × tenant × branch × assigned-resource matrix and the direct-denial or explicit source-backed public/trusted caller classification for all inventoried public methods are still outstanding.

No production authorization policy, tenant boundary, permission grant, repository query, schema, API or business rule was changed in this increment.


## 31. GAP-01 refund and return read-service denial increment — 2026-12-07

- Extended `RefundHistoryServiceTest`, `RefundReportServiceTest`, `ReturnAuditServiceTest` and `ReturnQueueServiceTest` with direct missing-permission denial cases.
- Each denied call retains a valid vendor tenant/branch actor scope, returns 403 from the service authorization boundary, and proves that no refund aggregate, return case or return event repository is read.
- The existing positive-path and input-validation checks remain unchanged. Controller-level authorization, tenant/branch scoping and assigned-register requirements are preserved.
- GAP-01 remains IN PROGRESS: these four service methods add targeted direct-denial evidence but do not complete the full persisted role × tenant × branch × assigned-resource selector matrix or the remaining 409-method evidence classification.

No production authorization policy, permission grant, tenant boundary, query, schema, API or business rule was changed in this increment.


## 32. GAP-01 return lifecycle and stock-receipt denial increment — 2026-12-07

- Added direct service-denial coverage for all five `ReturnService` public methods: `eligibility`, `create`, `review`, `inspect` and `get`. Each call with a valid vendor actor missing the return-specific grants is rejected with 403 before return, item, event, sale-access or inventory persistence collaborators are called.
- Extended `StockReceivingServiceTest` to verify that `list` denies an actor without `INVENTORY_VIEW` before querying the receipt repository. The existing direct `receive` denial before receipt/inventory access remains.
- GAP-01 remains IN PROGRESS. The new checks close only these named method slices; they do not complete INV-SVC-007's full persisted role × tenant × branch × assigned-resource selector matrix or INV-SVC-008's remaining method-level caller/denial reconciliation.

No production authorization, tenant boundary, permission grant, schema, API or business workflow was changed in this increment.


## 33. GAP-01 persisted-actor warranty registration increment — 2026-12-07

- Added a real HTTP integration path in `PosTest#p006VendorWarrantyRegistrationIsTenantScopedOverPersistedHttpActor`. The fixture creates and pays an online customer order through the existing mock-payment flow, then calls the warranty registration route with JWTs issued from persisted vendor accounts.
- Vendor A's persisted administrator registers the paid order item successfully (201), with one tenant-owned warranty record and one REGISTERED event. Vendor A's accountant without `SERVICE_CREATE` is rejected with 403 and cannot append an event. Vendor B's persisted administrator, despite having `SERVICE_CREATE`, receives 404 when attempting to register Vendor A's order; no Vendor B warranty or event is created.
- Updated `P006-VENDOR-WARRANTY-TENANT-REGISTER` in the runtime authorization matrix to reference this integration test and describe its positive, missing-permission and cross-tenant outcomes.
- GAP-01 remains IN PROGRESS. This closes one explicit persisted-actor route gap, not the full 409-method source classification or the persisted role × tenant × branch × assigned-resource selector matrix.

No production authorization policy, tenant boundary, permission grant, schema, API or warranty business rule was changed in this increment.


## 34. GAP-01 customer order-history denial and GAP-02 FK acceptance-candidate increment — 2026-12-07

### GAP-01 — customer/POS order-history service boundary

- Extended `OrderHistoryServiceTest` with direct 403/no-read checks for all four customer service entry points: `customer`, `customerPaidOnlineOrderReferences`, `customerOrderTenant` and `customerDetail`. The denied actor is rejected before customer identity resolution, order repository access, line access or vendor lookup.
- Extended the POS denial case to cover both `pos` and `posDetail`, verifying that the persisted employee scope rejection precedes repository access.
- GAP-01 remains **IN PROGRESS**: the complete persisted role × tenant × branch × assigned-resource cross-product across every protected resource family, and direct-denial or explicit source-backed public/trusted caller classification for every inventoried public method, are not yet complete.

### GAP-02 — acceptance candidate

- The manifest retains the full **225 composite-FK edges / 97 tenant-owned child tables** from the consolidated V1 schema.
- All **850 DML evidence references** are source-linked to a unique marker in a named test method. The ledger records same-tenant positive INSERT (225 PROVEN); foreign-parent INSERT rejection (211 PROVEN, 14 structurally NOT_APPLICABLE); foreign-parent UPDATE rejection (163 PROVEN, 62 structurally NOT_APPLICABLE); tenant-substitution UPDATE rejection (163 PROVEN, 62 structurally NOT_APPLICABLE); nullable-reference acceptance (35 PROVEN); and immutable audit/event UPDATE/DELETE rejection (53 PROVEN).
- Every manifest edge is set to `ACCEPTED` in this candidate, and `TenantCompositeFkEvidenceTraceabilityTest` now requires all 225 accepted statuses, the 97-table census, exactly 850 proof claims and 850 unique marker identities. It retains the per-claim PROVEN/NOT_APPLICABLE rationale and exact-one-marker checks.
- This commit is an acceptance candidate until its own exact-head H2, MySQL 8.4, frontend and browser E2E workflow passes. No production migration, FK definition, authorization policy or business rule was changed.


## 35. GAP-01 PromotionService approval denial increment and GAP-02 acceptance confirmation — 2026-12-07

### GAP-01 — promotion approval service boundary

- Extended `CatalogPromotionAuthorizationBoundaryTest` so `PromotionService.approve` is invoked with both required promotion permissions while the tenant selector is changed to another tenant. The service returns 403 before product, promotion, pricing or audit collaborators are accessed.
- The same test invokes the service using the active tenant but a substituted actor username; it also returns 403 before any domain collaborator is accessed.
- The existing no-grant test remains, so the method now has direct evidence for missing permission, tenant substitution and actor substitution.
- GAP-01 remains **IN PROGRESS**: this closes only additional cases for `PromotionService.approve`. The complete persisted role × tenant × branch × assigned-resource cross-product and the direct-denial or explicit source-backed public/trusted caller classification for all 409 public methods are not yet complete.

### GAP-02 — accepted composite-FK evidence

- The manifest records all 225 edges across 97 tenant-owned child tables as `ACCEPTED`, with 850 globally unique source-linked DML evidence references.
- The traceability test enforces the accepted disposition, exact-one-marker source references, full edge/table census, valid `NOT_APPLICABLE` rationale, nullable reference behavior and immutable audit/event behavior.
- Run [#47865954731](https://github.com/rambrij/solar-energy-platform/actions/runs/47865954731) passed all four jobs on exact commit `b4e37a272f53df521069d7b283d6b01bd29b85a4`: H2 backend, MySQL 8.4 backend, frontend tests/build and Browser E2E.
- GAP-02 / INV-DB-005 is **ACCEPTED** for the current consolidated V1 schema. Future schema/FK changes must regenerate the manifest and repeat the full acceptance suite.


## 36. GAP-01 promotion pricing projection caller-boundary increment — 2026-12-07

- Added `PromotionServiceProjectionCallerInventoryTest`. It scans all Spring-managed components to prove that only `CatalogService` and `PromotionController` inject `PromotionService`; it then scans production Java source to prove the only `promotions.price(...)` call is inside `CatalogService` and the only `promotions.approve(...)` call is inside `PromotionController`.
- The `PromotionService` inventory row now distinguishes the guarded `approve` command and protected controller route from the read-only `price` projection and records its selected-seller, customer-cart, quotation and POS/checkout caller boundaries.
- Together with the direct missing-permission, tenant-substitution and actor-substitution tests for `approve`, both public methods on `PromotionService` now have explicit evidence: direct denial/no-side-effect for the mutating operation and source-backed trusted-caller classification for the projection.
- GAP-01 remains **IN PROGRESS**. This closes only the two PromotionService method classifications; it does not complete the remaining method-by-method service matrix or the persisted role × tenant × branch × assigned-resource cross-product.

No production authorization rule, pricing behavior, tenant boundary, API, schema or business workflow was changed.


## 37. GAP-01 persisted lead-assignment selector evidence — 2026-12-07

- Added `RuntimeAuthorizationPersistedRoleTest#persistedLeadAndSiteSurveyAssignmentRestrictSameRolePeersOnSelectors`. The test creates a second authenticated employee in tenant 91001 / branch 91001 and assigns the same persisted `runtime-matrix-viewer` role as the primary actor. The role grants `LEAD_VIEW` but not `LEAD_ASSIGN`.
- The test inserts separate leads assigned to the primary actor, the peer actor and no employee. Through real JWT login and MockMvc, each actor sees only their own assigned lead in the inbox endpoint.
- The optional `request` ID selector returns the lead to its assigned actor and an empty result to the other employee; an unassigned lead is also non-disclosing. The test runs transactionally so its extra identity and CRM fixtures roll back.
- This closes one additional persisted role × tenant × branch × assigned-resource combination and verifies the selector path, not only the list query.
- GAP-01 remains **IN PROGRESS**: the full resource-family/selector cross-product and source-backed denial or public/trusted caller classification for all 409 public methods are still outstanding.

No production authorization policy, role grant, tenant boundary, lead workflow, API contract or business rule was changed.


## 38. GAP-01 persisted installation-assignment selector evidence — 2026-12-07

- Added `RuntimeAuthorizationPersistedRoleTest#persistedInstallationAssignmentRestrictsSameRolePeersOnListAndIdSelectors`. The test authenticates two persisted employees in tenant 91001 / branch 91001 through JWT login and assigns the exact same persisted `runtime-matrix-viewer` role to both.
- The role grants `INSTALLATION_VIEW` but not `INSTALLATION_ASSIGN`. Two valid tenant-owned PAID ONLINE order parents and installation jobs are created, each assigned to one employee.
- The vendor installation list returns only the current employee's assigned job. The direct ID selector returns 200 for the employee's own job and a non-disclosing 404 for the peer's job, verified in both directions.
- Fixtures run in a transaction and roll back. No production policy, role permission, tenant boundary, installation assignment, business workflow, API or schema changed.
- GAP-01 remains **IN PROGRESS**: this adds one persisted installation resource/selector slice only. The complete role × tenant × branch × assigned-resource cross-product and direct-denial/no-side-effect or explicit source-backed public/trusted-caller classification for all 409 methods are outstanding.
- GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema and the previously recorded 225-edge / 97-table / 850-marker evidence. This increment changes no migration or FK definition; the normal exact-head workflow must still complete before the new GAP-01 evidence is considered verified.

No production authorization rule, tenant boundary, role grant, database schema, API contract or business rule was changed.


## 39. GAP-01 persisted service-visit assignment selector evidence — 2026-12-07

- Added `RuntimeAuthorizationPersistedRoleTest#persistedServiceVisitAssignmentRestrictsSameRolePeersOnListAndIdSelectors`. The test authenticates two persisted employees in tenant 91001 / branch 91001 through JWT login and assigns both the exact same persisted `runtime-matrix-viewer` role.
- The role grants `SERVICE_VIEW` but not `SERVICE_ASSIGN`. Two valid tenant-owned PAID ONLINE order parents, two customer-originated service requests and two tenant-owned service visits are created, each visit assigned to a different employee.
- The vendor service-visit list returns only the current employee's assigned visit. The direct ID selector returns 200 for the employee's own visit and a non-disclosing 404 for the peer's visit, verified in both directions.
- Fixtures run in a transaction and roll back. No production policy, role permission, tenant boundary, assignment, case lifecycle, API contract or schema changed.
- GAP-01 remains **IN PROGRESS**: this adds one persisted service-visit resource/selector slice only. The complete role × tenant × branch × assigned-resource cross-product and direct-denial/no-side-effect or explicit source-backed public/trusted-caller classification for all 409 methods remain outstanding.
- GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema and its previously recorded 225-edge / 97-table / 850-marker evidence. This increment changes no migration or FK definition; exact-head workflow verification is still required for the new test and documentation snapshot.

No production authorization rule, tenant boundary, role grant, database schema, API contract or business rule was changed.


## 40. GAP-01 service-visit transition deny-before-read increment — 2026-12-07

- Hardened `ServiceVisitService.updateStatus` so the existing permission corresponding to the requested transition is checked before the tenant-qualified visit row lock/read: `IN_PROGRESS` requires `SERVICE_UPDATE`, `COMPLETED` requires `SERVICE_RESOLVE`, and `CANCELLED` requires `SERVICE_ASSIGN`.
- Added direct service tests proving a VIEW-only vendor receives 403 for each of those three operations before any visit repository, order history, event outbox or SLA collaborator is touched.
- Added no-read tests for missing permission on `eligibleAssignees`, `vendorGet` and `recordNote`, and for a mismatched customer actor on both customer selectors.
- Existing permission sets, tenant/assignment checks, valid state transitions, optimistic locking, audit events and outbox behavior remain unchanged; only authorization ordering was tightened.
- GAP-01 remains **IN PROGRESS**: the increment closes additional ServiceVisitService denial-before-read cases, but the remaining public-method classifications and exhaustive persisted actor/resource cross-product remain outstanding.
- GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema. No migration or FK definition was changed.

No new permission grant, role change, tenant-boundary change, database schema change or business workflow was introduced.


## 41. GAP-01 installation transition deny-before-read increment — 2026-12-07

- Hardened `InstallationService.updateStatus` so the existing additional transition grants are checked before the tenant-qualified job lock/read. Every status change still requires `INSTALLATION_UPDATE`; `COMPLETED` additionally requires `INSTALLATION_COMMISSION`, and `CANCELLED` additionally requires `INSTALLATION_ASSIGN`.
- Added direct service tests proving that an actor with `INSTALLATION_VIEW` and `INSTALLATION_UPDATE` but without the additional grant receives 403 for commission and cancellation before any job repository, order-history or event-outbox collaborator is touched.
- The valid lifecycle, tenant/assignment scope, checklist completeness, optimistic concurrency, immutable history and outbox behavior are unchanged for authorized actors; no permission grant was added.
- GAP-01 remains **IN PROGRESS** because this closes only two more direct-denial paths. The full 409-method direct-denial/trusted-caller classification and exhaustive persisted resource matrix remain outstanding.
- GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema; no migration or FK was modified.


## 42. GAP-01 unsupported service-visit status no-read guard — 2026-12-07

- Added pre-read validation for the three supported service-visit transitions. An unsupported status now returns the established conflict class before looking up the supplied visit ID, preventing ID-existence differences from being exposed by an invalid direct service call.
- Added a direct test proving a vendor actor without service permissions receives 409 for an unsupported status with no JDBC, order-history, event-outbox or SLA calls.
- Supported transition permissions and lifecycle behavior are unchanged. GAP-01 remains **IN PROGRESS**; GAP-02 remains **ACCEPTED** for the unchanged schema.


## 44. GAP-01 service-request and warranty-claim direct-denial increment — 2026-12-07

- Hardened `ServiceRequestService.updateStatus` to reject unsupported target states and check the exact existing `SERVICE_UPDATE` or `SERVICE_RESOLVE` grant before the tenant-qualified request lock/read. The current-state transition validator, assignment scope, optimistic version checks and event/SLA/outbox behavior remain intact.
- Extended the persisted same-role/same-tenant/same-branch acceptance test so employees with `SERVICE_VIEW` but without `SERVICE_ASSIGN` can read only their own service requests and service visits through both list and ID selectors.
- Added warranty-claim direct-denial tests for vendor claim detail, inspection, decision, resolution, evidence upload and evidence download, proving missing operation permissions prevent JDBC/object-storage/outbox calls. Mismatched customer identities are rejected for claim list/detail, submission and evidence operations before ownership lookup.
- No role grants, tenant boundary, database schema, API route, claim lifecycle or service-request state-machine behavior for authorized callers changed.
- GAP-01 remains **IN PROGRESS**: these are incremental method/resource slices, not the full 409-method authorization classification or exhaustive persisted actor/resource cross-product. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 45. GAP-01 persisted site-survey assignment selector evidence — 2026-12-08

- Extended `RuntimeAuthorizationPersistedRoleTest#persistedLeadAndSiteSurveyAssignmentRestrictSameRolePeersOnSelectors` to create two employees with the same persisted role in tenant 91001 / branch 91001. Both have `LEAD_VIEW` and neither has `LEAD_ASSIGN`.
- Inserted a tenant-owned lead and site survey assigned to each employee, then authenticated both employees through login/JWT and queried the actual `GET /api/v1/vendor/site-surveys` endpoint.
- Each employee receives exactly their own survey. This proves the service's list selector does not widen assigned-resource visibility when a user has LEAD_VIEW without LEAD_ASSIGN.
- The fixture is transactional and rolls back. No production code, grant, tenant boundary, API contract, survey workflow or schema changed.
- GAP-01 remains **IN PROGRESS**; this adds one persisted resource-family evidence slice but does not complete the exhaustive role × tenant × branch × assigned-resource matrix or the 409-method INV-SVC-008 classification. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 46. GAP-01 warranty customer-selector identity denial — 2026-12-08

- Added a direct boundary test for `WarrantyService.customerList` and `WarrantyService.customerGet` where the supplied username is not the authenticated customer identity.
- The guarded `OrderHistoryService.customerPaidOnlineOrderReferences` ownership port returns 403, and WarrantyService propagates the denial without touching its database or event outbox. Existing positive behavior remains limited to returned customer-owned tenant/order references.
- No production authorization rule, customer identity policy, API contract, schema or warranty workflow changed.
- GAP-01 remains **IN PROGRESS**; this closes two delegated-denial method slices only and does not complete the 409-method INV-SVC-008 classification or exhaustive persisted role/resource matrix. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 47. GAP-01 customer return-history identity mismatch denial — 2026-12-08

- Added a regression for `CustomerReturnHistoryService.history` with a customer username different from the authenticated identity.
- The delegated owned-order boundary returns 403 and the service does not access return, return-item or cash-refund repositories.
- Existing positive behavior remains limited to a customer's own PAID IN_STORE order and returns a restricted projection. No policy, workflow, API or schema changed.
- GAP-01 remains **IN PROGRESS** because this addresses one delegated denial path only; INV-SVC-008 still requires complete 409-method classification/evidence and INV-SVC-007 still requires the exhaustive persisted actor/resource matrix. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 48. GAP-01 sale-discount permission-before-policy-read evidence — 2026-12-08

- Added a direct regression for `SaleDiscountService.calculate` using an applied line discount without `POS_DISCOUNT_APPLY`. The service now additionally requires authenticated vendor membership, the existing POS_DISCOUNT_APPLY grant and an exact tenant match before policy reads; direct tests cover forged customer grants and cross-tenant calls, while the zero-discount customer checkout path remains unchanged and the sole production caller is source-pinned to POS-authorized CheckoutService.
- The method returns the existing permission denial and does not invoke `DiscountPolicyService.maximum`, proving the tenant discount-policy read is behind the required permission check.
- Zero-discount calculations and authorized discount pricing are unchanged. No grant, business rule, endpoint or schema changed.
- GAP-01 remains **IN PROGRESS**; this closes one public-method denial-order slice only. The complete 409-method INV-SVC-008 classification and exhaustive INV-SVC-007 persisted actor/resource matrix remain outstanding. GAP-02 remains **ACCEPTED** for the unchanged schema.


## 49. GAP-01 service SLA trusted-caller classification — 2026-12-08

- Added `ServiceSlaTrustedCallerInventoryTest` to assert the exact component injection set for `ServiceSlaService` and the exact production call sites for its methods.
- Public SLA ports that accept tenant or actor context are constrained to their intended callers: case clock creation from authorized case creation services, first-response/closure from service-domain collaborators, and breach processing from the scheduled worker using active tenant summaries. HTTP policies/dashboard operations remain behind the permission-protected controller.
- No production code, grant, tenant policy, API contract or schema changed.
- GAP-01 remains **IN PROGRESS**; the source-backed caller classification for the SLA family is an increment, not the complete 409-method INV-SVC-008 census or full INV-SVC-007 persisted matrix. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 50. GAP-01 persisted warehouse-list branch selector evidence — 2026-12-08

- Extended `RuntimeAuthorizationPersistedRoleTest#persistedRoleIsBoundToSameTenantBranchAndAssignedRegisterResources` with persisted Branch A and Branch B warehouse records in the same tenant and real `INVENTORY_VIEW` actors authenticated through login/JWT.
- The actual `GET /api/v1/vendor/inventory/warehouses` selector returns exactly the authenticated actor's branch warehouse in each direction; assertions verify the peer branch's warehouse ID and name are absent. The existing direct warehouse-stock ID selector also retains the expected owning-branch 200 and peer-branch 404 checks.
- Fixed fixture cleanup removes branch-A warehouse stock and its warehouse before rebuilding the tenant. No production authorization code, permission grant, tenant/branch boundary, API contract, schema or business workflow changed.
- This closes one additional persisted same-tenant × branch × warehouse-list selector slice for INV-SVC-007. GAP-01 remains **IN PROGRESS** because the complete resource-family/selector matrix and the 409-method INV-SVC-008 denial/no-side-effect or public/trusted-caller reconciliation are still outstanding. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 51. GAP-01 public catalogue projection caller classification — 2026-12-08

- Added `PublicCatalogProjectionCallerInventoryTest` to pin the Spring consumer set and production call sites for `CatalogSearchService.search` and `ProductDetailService.detail`.
- Catalogue search is injected only into `CatalogSearchController` and invoked only by its GET route; product detail is injected only into `ProductDetailController` and invoked only by its GET route. The test also asserts both routes retain their explicit `@PreAuthorize("permitAll()")` declarations.
- Existing `CatalogSearchServiceTest` and `ProductDetailServiceTest` continue to cover selected seller, active tenant and published-product restrictions. The new source scan prevents unrelated controllers/services from gaining an unreviewed caller path.
- This adds explicit source-backed public-projection classification for two of the 409 inventoried public methods under INV-SVC-008. GAP-01 remains **IN PROGRESS**; the remainder of INV-SVC-008 and the exhaustive INV-SVC-007 persisted role × tenant × branch × resource matrix remain outstanding. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 52. GAP-01 MembershipService trusted-caller and provisioning-denial evidence — 2026-12-08

- Added `MembershipServiceTrustedCallerInventoryTest` to pin the concrete Spring-scanned MembershipService consumer set to `VendorRoleService` and `PlatformAdminService`, and the resolver-interface consumer set to `AuthenticationService`, `PlatformMfaService` and `AuthorizationContext`. A separate reflection assertion verifies that package-private `LocalCustomerRequestMail` is `@Component`-registered only under its local profile, injects the concrete MembershipService and receives its notice through a `REQUIRES_NEW` transactional event listener.
- Source scans pin production call sites for `resolve`, `access`, `hasMembership` and `provisionInitialVendorAdmin`, including the `PlatformMfaService` identity-separation check and the local-profile `LocalCustomerRequestMail` event consumer; a separate reflection check pins that adapter to its local profile and after-commit transaction boundary. The source scan also asserts that the public `require` method currently has no production call site. Resolver-interface consumer scanning counts interface-typed dependencies only; concrete implementation injection is tracked separately.
- A direct service invocation using a Vendor actor attempts `provisionInitialVendorAdmin`; the existing platform-only guard returns 403 before membership, tenant, entitlement or JDBC collaborators are touched.
- The increment adds source-backed caller classification for the five public MembershipService methods and direct-denial/no-side-effect evidence for initial provisioning. No production authorization code, grants, tenant boundaries, APIs, schema or business workflows changed.
- GAP-01 remains **IN PROGRESS**: the complete 409-method INV-SVC-008 census and exhaustive INV-SVC-007 persisted role × tenant × branch × resource selector matrix remain outstanding. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 53. GAP-01 transactional event projection trusted-caller evidence — 2026-12-08

- Added `DomainEventProjectionTrustedCallerInventoryTest` for `CatalogAvailabilityService.changed`, `CashDrawerProjection.record` and `DraftSessionProjection.changed`.
- The source scan pins the complete production publisher set: `StockAvailabilityChanged` is constructed by `InventoryService` and `WarehouseInventoryService`; `CashTenderRecorded` is constructed by `CheckoutService` and `PaymentCheckoutService`; and `PosDraftStateChanged` is constructed by `CheckoutService` and `PaymentCheckoutService`. Each projection is verified as a Spring-managed `@EventListener` with `@Transactional(propagation = MANDATORY)`.
- These checks bind each projection write to the source-domain service's existing authorization/ownership checks and transaction; they do not add a new public route or permit the listener to start an independent transaction.
- No production authorization code, event contract, permission grant, tenant/branch boundary, API, database schema or business workflow changed.
- This adds explicit source-backed caller/transaction classification for three inventoried event-projection methods under INV-SVC-008. GAP-01 remains **IN PROGRESS** because the remaining public-method evidence and exhaustive persisted INV-SVC-007 role × tenant × branch × resource matrix are still outstanding. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 54. GAP-01 event projection publisher inventory correction — 2026-12-08

- The first projection-caller scan exposed additional existing publishers beyond the initial one-publisher assumption. The inventory and regression now explicitly include both approved inventory publishers (`InventoryService`, `WarehouseInventoryService`) for stock-availability facts and both approved checkout/payment publishers (`CheckoutService`, `PaymentCheckoutService`) for cash-tender and POS draft-state facts.
- The cash event scan also accepts the fully qualified event type used by both checkout implementations. No publisher was added or removed by this correction.
- This is test/evidence alignment only: no production authorization code, service logic, event schema, permission grant, tenant/branch boundary, API or database schema changed. GAP-01 remains **IN PROGRESS** pending the remaining 409-method INV-SVC-008 evidence and exhaustive INV-SVC-007 persisted role × tenant × branch × resource matrix. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 55. GAP-01 tenant lifecycle projection trusted-caller evidence — 2026-12-08

- Added `TenantLifecycleTrustedCallerInventoryTest` to source-scan direct production callsites for `TenantLifecycleService.isActive`, `get`, `lockActive`, `selectedOnlineVendor`, `activeVendor`, `allowsOnline` and `onlineBranch`.
- The test pins `isActive` to `MembershipService` and the package-private `InboxService.consume` integration hook; `get` to `MembershipService`, `PlatformAdminService`, `CatalogService`, `LocalCustomerRequestMail`, `MarketplaceEnquiryService`, `PlatformSupportServiceImpl`, `VendorWorkspaceDisplayService`, `TenantSubscriptionServiceImpl` and `MockSubscriptionBillingJob`; `lockActive` to `MarketplaceEnquiryService.submit` after selected-seller slug resolution/consent, `PlatformConfigurationServiceImpl.put` after `PLATFORM_CONFIG_MANAGE`, and the scheduled `MockSubscriptionBillingJob`; and public seller/online-branch projections to `CatalogService` only.
- Existing tests continue to prove selected-seller-only public shopping and ACTIVE-only worker enumeration; this increment protects their caller boundaries against unreviewed new service/controller consumers.
- No production authorization code, permission grant, tenant/branch policy, public route, API, schema or business workflow changed.
- This adds source-backed caller classification for seven more inventoried tenant-service methods under INV-SVC-008. GAP-01 remains **IN PROGRESS** because the rest of the 409-method method-by-method evidence and exhaustive INV-SVC-007 persisted role × tenant × branch × assigned-resource matrix remain outstanding. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 56. GAP-01 tenant lifecycle caller inventory correction — 2026-12-08

- The H2 source-scan run exposed previously unlisted production consumers. The exact `get` inventory now includes `MarketplaceEnquiryService.customerRequests` (reads vendor names only for authenticated-customer-owned requests), `PlatformSupportServiceImpl.grant` (after `PLATFORM_SUPPORT_ACCESS` authorization), and `MockSubscriptionBillingJob` (inside the scheduled tenant billing flow), in addition to the six already reviewed adapters.
- `InboxService` also uses `isActive` inside its package-private inbound-event consume hook. `lockActive` is called by `MarketplaceEnquiryService.submit` after public selected-seller slug resolution and consent validation, by `PlatformConfigurationServiceImpl.put` only after `PLATFORM_CONFIG_MANAGE`, and by `MockSubscriptionBillingJob` before active-subscription processing. The test now pins these source paths rather than treating the scheduled worker as the only caller.
- These corrections describe existing code paths and do not introduce any new caller, route, provider callback, permission or production behavior. The normal background-entrypoint inventory continues to assert that no webhook/callback route has been exposed.
- GAP-01 remains **IN PROGRESS** pending the remaining full 409-method INV-SVC-008 evidence and exhaustive INV-SVC-007 persisted role × tenant × branch × assigned-resource matrix. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 57. GAP-01 tenant directory and platform lookup caller evidence — 2026-12-08

- Extended `TenantLifecycleTrustedCallerInventoryTest` to pin `TenantService.findBySlug` exclusively to `PlatformConfigurationServiceImpl.put`, after `PLATFORM_CONFIG_MANAGE` is checked.
- The same test pins `TenantService.search` to `PlatformAdminService.tenants` after `PLATFORM_TENANT_VIEW`, and `TenantService.statusCounts` to `PlatformAdminService.dashboard` after `PLATFORM_ANALYTICS_VIEW`; source-order assertions ensure each permission check remains before the read.
- Existing `TenantServiceDirectoryValidationTest` directly rejects vendor actors on `search` and `statusCounts` before tenant repository access. Existing `ServiceSlaTrustedCallerInventoryTest` continues to pin `activeVendors` to the scheduled SLA worker and its active/nonblank selector.
- No production code, role grant, authorization rule, API, tenant boundary, database schema or business workflow changed.
- This classifies three additional public tenant-service methods under INV-SVC-008. GAP-01 remains **IN PROGRESS** pending the remainder of the 409-method evidence and the exhaustive INV-SVC-007 persisted role × tenant × branch × assigned-resource matrix. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 58. GAP-01 persisted customer warranty ownership selectors — 2026-12-08

- Added `RuntimeAuthorizationPersistedRoleTest#persistedCustomerWarrantySelectorsStayInsideOwnedOrders` with two persisted global customer identities, separate paid ONLINE orders and separate warranty records in the same tenant.
- The actual customer warranty list endpoint returns exactly the warranty for the authenticated customer's own paid order. The detail endpoint returns 200 for the customer's own warranty and a non-disclosing 404 when the other customer's warranty ID is supplied, in both directions.
- This exercises the persisted identity, order-ownership and tenant-qualified warranty path rather than mocked authorization collaborators. The test is transactional and rolls back its fixtures.
- No production code, authorization grant, tenant policy, API, database schema or warranty business workflow changed.
- This closes one additional persisted same-tenant × customer-identity × warranty list/detail slice for INV-SVC-007. GAP-01 remains **IN PROGRESS** because the exhaustive protected resource-family/selector cross-product and complete 409-method INV-SVC-008 evidence are still outstanding. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 59. GAP-01 stock-receiving direct-denial and branch-selector increment — 2026-12-08

- Added `StockReceivingServiceAuthorizationBoundaryTest` for both public application-service methods. Direct `receive` calls reject customer actors, forged tenant IDs, forged branch IDs and an actor name that differs from the authenticated membership before receipt, inventory, serial-tracking, serial-asset or JDBC collaborators are touched.
- Direct `list` calls reject customer actors, forged tenant/branch selectors and callers lacking `INVENTORY_VIEW` before receipt or serial-asset repository reads.
- The existing persisted `RuntimeAuthorizationPersistedRoleTest#persistedRoleIsBoundToSameTenantBranchAndAssignedRegisterResources` test exercises the actual authenticated API with persisted same-tenant actors in separate branches and proves the receipt-list selector returns only the caller's branch records.
- Updated the method inventory to link the direct denial and persisted selector evidence to `StockReceivingService`. No production authorization code, route, permission, tenant/branch policy, schema, or business workflow changed.
- This closes a focused direct-denial and persisted selector slice under INV-SVC-007/008 only. GAP-01 remains **IN PROGRESS** until the exhaustive protected resource-family/selector matrix and direct-denial/no-side-effect or source-backed public/trusted caller classification for all 409 inventoried public methods are complete. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 60. GAP-01 POS stock-location scope denial increment — 2026-12-08

- Extended `InventoryServiceAuthorizationBoundaryTest` to directly invoke `requirePosStockLocation` with a forged tenant ID, a forged branch ID and an authenticated customer actor.
- Each call is rejected with 403 before `InventoryRepository.activePosStockLocations` or any other inventory repository interaction. This verifies the existing vendor-membership and exact tenant/branch checks at the service boundary without introducing a new permission requirement.
- The public POS catalogue remains subject to the existing `CatalogService`/POS scope path; the existing public boolean availability projections continue to expose no exact stock quantity.
- Updated the source-backed InventoryService method inventory with the direct-denial evidence. No production code, permission grant, route, tenant/branch policy, schema or business behavior changed.
- This closes one additional direct-denial/no-side-effect slice under INV-SVC-008. GAP-01 remains **IN PROGRESS** until the exhaustive persisted resource-family/selector matrix and complete method-by-method direct-denial or public/trusted caller classification for all 409 inventoried public methods are satisfied. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 61. GAP-01 inventory availability projection caller-boundary increment — 2026-12-08

- Extended `PublicCatalogProjectionCallerInventoryTest` to source-scan production Java call sites and require `InventoryService.publicInStock` and `publicAvailableAtLeast` to remain called only through `CatalogService`.
- The test pins `CartService` as the only current consumer of `CatalogService.onlineAvailableAtLeast` and verifies that the catalog facade checks tenant ACTIVE state, selected-seller eligibility and the configured online branch before reading availability.
- The test also verifies that the cart view revalidates the persisted cart's authenticated customer owner before requesting the online availability projection. The exposed projection remains boolean-only and does not return exact stock quantities.
- Updated the InventoryService source method inventory and INV-SVC-002 caller graph. No production code, permission grant, route, schema, or business workflow changed.
- This adds source-backed caller evidence for two of the 409 inventoried InventoryService methods under INV-SVC-008. GAP-01 remains **IN PROGRESS** pending the rest of the complete 409-method evidence and exhaustive INV-SVC-007 persisted role × tenant × branch × assigned-resource selector matrix. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.

## 62. GAP-01 draft-expiry trusted-worker caller boundary increment — 2026-12-08

- Added `DraftExpiryTrustedCallerInventoryTest` to pin `DraftExpiryJob` as the sole due-row selector and system-identity elevation owner, with exactly two public entry points: scheduled `scheduledCleanup` and its bounded `runBatch` operation. The only additional typed production consumer is the retained unscheduled `ReservationCleanup` compatibility facade, whose only call to the worker is its delegation to `scheduledCleanup`.
- The source scan requires the first-100 due-`DRAFT` repository selector and the only production `CheckoutService.expire` invocation to remain inside `DraftExpiryJob`; it pins the compatibility facade's single production delegation to `scheduledCleanup`. It also preserves the scheduler enablement check and catches an unrelated production caller or new public worker method.
- The expiry source-order assertion requires the dedicated `system:draft-expiry` principal name and `SYSTEM_DRAFT_EXPIRY` authority to be validated, then the tenant to be locked as ACTIVE, before the tenant-qualified draft row is locked. Existing `DraftExpiryAuthorizationTest` covers spoofed-principal denial, worker identity installation and SecurityContext restoration/clearing; `BackgroundEntryPointInventoryTest` pins the single scheduled worker entry point.
- Updated the service-boundary inventory and GAP-01 register. No production code, permission grant, HTTP route, configuration default, order lifecycle, reservation behavior, tenant boundary or schema changed.
- This strengthens source-backed trusted-caller classification for the checkout expiry worker and its delegated expiry method only. GAP-01 remains **IN PROGRESS** pending the complete 409-method INV-SVC-008 evidence and exhaustive INV-SVC-007 persisted role × tenant × branch × assigned-resource selector matrix. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.

## 63. GAP-01 subscription grace-expiry trusted-worker caller boundary increment — 2026-12-08

- Added `SubscriptionGraceExpiryTrustedCallerInventoryTest` to pin the package-private subscription grace-expiry component as a single-purpose scheduled worker. The test permits exactly one public method (`expireGrace`), verifies both `@Scheduled` and `@Transactional`, and source-scans production Java to require the worker's type declaration to remain isolated with no direct method invocations from other production components.
- The source-order checks require the transactional scheduled method to select at most 100 persisted GRACE_PERIOD subscriptions due at the server clock, apply the model's state transition, and persist the attributed `system:subscription-grace-expiry` event in that transaction.
- Existing `SubscriptionGraceExpiryJobTest` and `SubscriptionGraceExpiryPersistenceTest` continue to cover idempotent suspension, due-versus-future selection and persisted event attribution. No production code, billing behavior, subscription state machine, permissions, API, tenant boundary or schema changed.
- This adds explicit trusted-scheduler caller classification for the grace-expiry worker under INV-SVC-008. GAP-01 remains **IN PROGRESS** pending all remaining 409-method classifications and exhaustive INV-SVC-007 persisted role × tenant × branch × assigned-resource selector coverage. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.

## 64. GAP-01 mock subscription billing trusted-worker caller boundary increment — 2026-12-08

- Added `MockSubscriptionBillingTrustedCallerInventoryTest` to pin the package-private mock billing component as a single-purpose scheduled worker. It permits exactly one public method (`runDueBilling`), verifies `@Scheduled` and `@Transactional`, and source-scans production code to require no direct invocation of the worker method from another component.
- The test pins the opt-in configuration contract, the immediate return before repository work when disabled, the bounded selection of at most 50 ACTIVE subscription candidates, and the ACTIVE tenant lock before any per-subscription billing processing.
- Existing `MockSubscriptionBillingJobPolicyTest` continues to cover local/test-only activation and explicit non-test opt-in; `TenantLifecycleTrustedCallerInventoryTest` pins the worker's existing tenant-lock and tenant-summary call sites. No production code, payment integration, invoice behavior, subscription lifecycle, permissions, API, tenant boundary or schema changed.
- This adds explicit trusted-scheduler caller classification for the mock billing worker under INV-SVC-008. GAP-01 remains **IN PROGRESS** pending all remaining 409-method classifications and exhaustive INV-SVC-007 persisted role × tenant × branch × assigned-resource selector coverage. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.

## 65. GAP-01 integration outbox trusted caller boundary increment — 2026-12-08

- Added `IntegrationOutboxTrustedCallerInventoryTest` to pin the integration dispatcher and the domain-side outbox port. It verifies the two dispatcher methods remain scheduler-owned in production, the package-private transactional `claimForTypes`, `published` and `failed` methods have no caller outside the dispatcher, the legacy unfiltered `claim` helper has no production call site, and the public transactional `EventOutbox.append` port has the exact reviewed consumer and call-site set.
- The seven source-domain `EventOutbox` callers are InstallationService, ServiceRequestService, ServiceSlaEscalationService, ServiceSlaService, ServiceVisitService, WarrantyClaimService and WarrantyService. Existing focused authorization-boundary tests verify denied installation, service-request, SLA/escalation, service-visit and warranty operations leave the outbox untouched; positive installation, SLA and warranty tests assert tenant/actor/event identity on emitted facts.
- Existing `IntegrationOutboxWorkerTest` continues to verify registered-handler dispatch, acknowledgement only after all handlers return, retry without acknowledgement after handler failure, and no claim when no handler is registered. Every future `IntegrationEventHandler` implementation remains responsible for enforcing its own tenant, actor and ownership policy before business reads/writes or adapter effects.
- Updated INV-SVC-006's documented scheduled-entry inventory to match `BackgroundEntryPointInventoryTest`: five scheduled methods and three event listeners. No production code, business behavior, API, permission, tenant boundary, database schema or migration changed.
- This adds source-backed trusted-scheduler and source-domain outbox caller evidence to INV-SVC-008. GAP-01 remains **IN PROGRESS** pending all remaining 409-method classifications and exhaustive INV-SVC-007 persisted role × tenant × branch × assigned-resource selector coverage. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 66. GAP-01 POS draft recovery exact-register authorization-before-read increment — 2026-12-08

- `DraftRecoveryService.pos` retains its existing authenticated cashier `POS_VIEW` actor/tenant/branch binding, then calls `PosService.requireAssignedRegisterScope` before invoking the draft repository. Missing vendor permission, tenant/branch scope, POS stock-location scope or active register assignment denies before the business draft lookup.
- `DraftRepository.recoverPosSession` first obtains only the tenant/branch/cashier-qualified session ID from the checkout-owned order. `PosService.requireAssignedSession` checks that exact retail-owned session's register assignment before checkout loads the full draft through JPQL, additionally constrained by the authorized session ID. The PESSIMISTIC_READ lock and post-load exact-session recheck remain.
- Extended `DraftRecoveryServiceTest` to assert actor/permission denial stops before assignment and draft lookups; missing active assignment produces 403 before the session-reference lookup; a missing exact-session assignment is denied before the full draft read; and both checkout-only JPQL selectors and the PESSIMISTIC_READ lock remain pinned.
- Extended `RuntimeAuthorizationPersistedRoleTest#persistedRoleIsBoundToSameTenantBranchAndAssignedRegisterResources` with a real login and persisted POS_VIEW actor: an in-store draft attached to the employee's assigned register remains readable, while a draft attached to a same-tenant/same-branch/same-cashier session on an unassigned register returns a non-disclosing 404. The existing locked session recheck is exercised on the allowed path. The same test runs in H2 and MySQL suites.
- Customer recovery continues to authorize and resolve the authenticated customer before loading an owned online draft. No role, permission ID, route, response shape, checkout workflow, database schema or migration changed; the repository query adds an authorization predicate using existing session and register-assignment tables.
- This closes one POS resource lookup ordering gap under INV-SVC-008 and one persisted assigned-register selector slice under INV-SVC-007; it does not complete the remaining 409-method direct-denial/trusted-caller inventory or exhaustive role × tenant × branch × assigned-resource selector matrix. GAP-01 remains **IN PROGRESS** and GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.

## 67. GAP-01 customer-association authenticated-username binding denial increment — 2026-12-08

- Extended `CustomerAssociationServiceTest` with a real `AuthorizationContext` customer actor named `verified-buyer`, then invoked both `preview` and `approve` using the mismatched supplied username `attacker` and a syntactically valid challenge token.
- Both operations must return HTTP 403 at `PosService.authorizeCustomer` before customer-ID resolution, challenge repository lookup/lock, order repository lookup/lock, vendor/customer relationship association or catalogue reads. The regression asserts no interactions with those collaborators.
- Existing guards remain unchanged: `preview` still validates bearer-token format before customer authorization; `approve` still requires explicit consent before token/customer processing, and successful approval continues through the existing one-time challenge, active vendor, exact POS-session and dedicated trusted relationship boundary.
- No production code, role, permission ID, API, database schema or migration changed. This is direct-denial evidence only.
- This closes two more INV-SVC-008 public-method denial slices for `CustomerAssociationService`; GAP-01 remains **IN PROGRESS** pending all remaining 409-method classifications and exhaustive INV-SVC-007 persisted role × tenant × branch × assigned-resource selector coverage. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.

## 68. GAP-01 online receipt authenticated-customer binding denial increment — 2026-12-08

- Extended `OnlineReceiptServiceAuthorizationBoundaryTest` with an authenticated CUSTOMER context for `verified-buyer`, then invoked both `read` and `copy` using the mismatched supplied username `attacker` and a valid-looking paid-order reference.
- Both methods must return HTTP 403 at the service's `PosService.authorizeCustomer` boundary before `CustomerAccess.resolve`, DraftRepository, DraftLineRepository or InvoiceSnapshotRepository access. The test verifies no interactions with those collaborators.
- Existing positive tests continue to verify receipts are rendered from saved order/payment snapshots, `read` creates no audit, and `copy` alone creates the customer-scoped receipt-copy audit event. Existing vendor-actor denial coverage remains unchanged.
- No production code, role, permission ID, route, schema or migration changed. This is direct-denial/no-side-effect evidence for the two public customer receipt methods.
- GAP-01 remains **IN PROGRESS** pending all remaining 409-method classifications and the exhaustive INV-SVC-007 persisted role × tenant × branch × assigned-resource selector matrix. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.

## 69. GAP-01 customer profile service username-binding denial increment — 2026-12-08

- Added `CustomerProfileServiceAuthorizationBoundaryTest` using an authenticated CUSTOMER context named `verified-buyer`, then called both public service methods with supplied username `attacker`.
- `read` and `update` both return 403 from `CustomerAccess.resolve` before `CustomerRepository` access; the test asserts zero repository interactions for both calls.
- `CustomerProfileService` production code is unchanged. The existing exact-customer identity adapter remains the shared guard, and update continues to acquire the customer profile lock after successful identity resolution before saving.
- This adds direct-denial/no-side-effect proof for both `CustomerProfileService` public methods under INV-SVC-008. GAP-01 remains **IN PROGRESS** pending all remaining 409-method classifications and exhaustive INV-SVC-007 persisted role × tenant × branch × assigned-resource selector coverage. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.## 70. GAP-01 POS refund and return report assigned-register denial-before-query increment — 2026-12-08

- Strengthened `RefundReportServiceTest`, `RefundHistoryServiceTest`, `ReturnAuditServiceTest` and `ReturnQueueServiceTest` so their fixtures no longer bypass `PosService.requireAssignedRegisterScope` with a no-op override.
- The four tests pin the exact service-specific permission (`POS_REFUND_VIEW`, `POS_REFUND_VIEW`, `POS_RETURN_AUDIT_VIEW` and `POS_RETURN_VIEW`) and the authenticated tenant/branch/cashier scope passed to the assigned-register guard. Missing active assignment denies with 403 before the refund aggregate queries, refund history query, return-case/audit queries or return queue query, respectively. Missing operation grants are separately verified to stop before the assigned-register check and data reads. The persisted runtime test additionally proves assigned same-role access to the cash-refund report, refund history and return queue succeeds while a same-tenant/branch peer with the identical persisted view role but no register assignment receives 403; on return audit, the assigned actor reaches the not-found case lookup and receives 404 while the unassigned peer is denied first with 403.
- Updated the public-method inventory to record these direct denial boundaries and cite the related existing test evidence for customer receipt, payment checkout, platform configuration, support access, MFA, audit and identity-query methods.
- No production behavior, role/permission ID, API, database schema or migration changed.
- This closes four additional direct-denial/no-side-effect cases under INV-SVC-008 and one persisted same-role assigned-register selector slice under INV-SVC-007. GAP-01 remains **IN PROGRESS** pending complete evidence for all 409 public methods and exhaustive INV-SVC-007 persisted role × tenant × branch × assigned-resource selector coverage. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.

## 70. GAP-01 POS refund and return report assigned-register denial-before-query increment — 2026-12-08

- Strengthened `RefundReportServiceTest`, `RefundHistoryServiceTest`, `ReturnAuditServiceTest` and `ReturnQueueServiceTest` so their fixtures no longer bypass `PosService.requireAssignedRegisterScope` with a no-op override.
- The four tests pin the exact service-specific permission (`POS_REFUND_VIEW`, `POS_REFUND_VIEW`, `POS_RETURN_AUDIT_VIEW` and `POS_RETURN_VIEW`) and the authenticated tenant/branch/cashier scope passed to the assigned-register guard. Missing active assignment denies with 403 before the refund aggregate queries, refund history query, return-case/audit queries or return queue query, respectively. Missing operation grants are separately verified to stop before the assigned-register check and data reads. The persisted runtime test additionally proves assigned same-role access to the cash-refund report succeeds while a same-tenant/branch peer with the identical persisted view role but no register assignment receives 403.
- Updated the public-method inventory to record these direct denial boundaries and cite the related existing test evidence for customer receipt, payment checkout, platform configuration, support access, MFA, audit and identity-query methods.
- No production behavior, role/permission ID, API, database schema or migration changed.
- This closes four additional direct-denial/no-side-effect cases under INV-SVC-008 and one persisted same-role assigned-register selector slice under INV-SVC-007. GAP-01 remains **IN PROGRESS** pending complete evidence for all 409 public methods and exhaustive INV-SVC-007 persisted role × tenant × branch × assigned-resource selector coverage. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.

## 71. GAP-01 POS register-directory assigned-register denial-before-query increment — 2026-12-08

- Strengthened `RegisterDirectoryServiceTest` so it no longer replaces `PosService.requireAssignedRegisterScope` with a no-op. The test pins the authenticated tenant/branch/cashier scope and `POS_VIEW` permission passed to the guard.
- Added a direct denial assertion: when the active register assignment is missing, the directory method returns 403 before `RegisterDirectoryRepository.directory` is called. The positive path proves the guard executes once before the existing tenant/branch/cashier directory query, while malformed pagination exits before the guard and repository.
- Updated the service inventory to record the independent service-layer `POS_VIEW` + assigned-register requirement; the HTTP controller continues to require its existing `POS_SESSION_OPEN` authority as well. No production behavior, route, permission ID, schema or migration changed.
- This adds one direct denial/no-side-effect case under INV-SVC-008. GAP-01 remains **IN PROGRESS** pending complete evidence for all 409 public methods and exhaustive INV-SVC-007 persisted role × tenant × branch × assigned-resource selector coverage. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.

## 72. GAP-01 cash-refund read and copy assigned-register denial increment — 2026-12-08

- Extended `CashRefundServiceAuthorizationBoundaryTest` to exercise `get`, `byReturn`, `list` and `copy` with an authenticated scoped vendor actor and an assigned-register guard that denies. All four methods return 403 before refund/return/item/event repositories, `ReturnSaleAccess`, allocation or rule collaborators are touched.
- The test verifies the service passes the authenticated tenant, branch and cashier to the guard and uses `POS_REFUND_VIEW` for reads and `POS_REFUND_PRINT` for copy. The existing test still denies all six public entry points when operation permission is missing. Quote/pay retain their separate assigned-open-session guard and are unchanged.
- Updated the service inventory with operation-specific permission and trusted scope details. No production code, permission ID, API, schema or migration changed.
- This adds direct denial/no-side-effect proof for four public cash-refund read/copy methods under INV-SVC-008. GAP-01 remains **IN PROGRESS** pending complete evidence for all 409 public methods and exhaustive INV-SVC-007 persisted role × tenant × branch × assigned-resource selector coverage. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.

## 73. GAP-01 shift-history assigned-register denial-before-query increment — 2026-12-08

- Strengthened `ShiftHistoryServiceTest` so it no longer treats `PosService.requireAssignedRegisterScope` as a successful no-op only. The guard fixture pins the authenticated tenant, branch, cashier and `POS_VIEW` permission.
- Added a denial case proving a missing active register assignment returns 403 before `ClosedShiftRepository.history` is called; the successful path still proves the guard runs once before the existing tenant/branch/cashier/date-filtered query, and invalid filters stop before assignment or repository access.
- Updated the method inventory to record the direct denial and no-query assertion. No production behavior, route, role/permission ID, schema or migration changed.
- This adds one direct denial/no-side-effect case under INV-SVC-008. GAP-01 remains **IN PROGRESS** pending complete evidence for all 409 public methods and exhaustive INV-SVC-007 persisted role × tenant × branch × assigned-resource selector coverage. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.

## 74. GAP-01 persisted shift-history register-assignment selector increment — 2026-12-08

- Extended `RuntimeAuthorizationPersistedRoleTest#persistedRoleIsBoundToSameTenantBranchAndAssignedRegisterResources` to exercise the real `GET /api/v1/vendor/pos/sessions/history` route after login and persisted role resolution.
- The assigned view-only actor receives 200. A second persisted employee in the same tenant and branch with the identical role but without an active `employee_register_assignments` row receives 403. This proves the register guard is enforced through the actual JWT, membership, permission and MVC path rather than only through a mocked service unit test.
- Added both outcomes to `runtime-authorization-matrix.json` and updated the service-boundary inventory to link the runtime evidence to `ShiftHistoryService.history`.
- No production behavior, role/permission ID, API route, database schema or migration changed. The addition is test and evidence coverage only.
- This closes one additional persisted same-role assigned-register selector slice under INV-SVC-007. GAP-01 remains **IN PROGRESS** pending the full role × tenant × branch × assigned-resource matrix and direct-denial/no-side-effect or explicit public/trusted caller classification for every one of the 409 inventoried public methods. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 75. GAP-01 persisted cashier-sales report register-assignment selector increment — 2026-12-08

- Extended `RuntimeAuthorizationPersistedRoleTest#persistedRoleIsBoundToSameTenantBranchAndAssignedRegisterResources` with the real `GET /api/v1/vendor/pos/reports/cashier-sales` route using the same persisted view-only role fixture.
- The assigned actor receives 200 after the route's three report grants and service-level assigned-register guard pass. A same-tenant, same-branch peer with the identical role but no active register assignment receives 403.
- Added both outcomes to `runtime-authorization-matrix.json` and linked the runtime case from the `CashierSalesService.report` inventory row.
- No production behavior, report policy, role/permission ID, API route, database schema or migration changed. The addition is persisted authorization evidence only.
- This closes one additional persisted same-role assigned-register selector slice under INV-SVC-007. GAP-01 remains **IN PROGRESS** pending the complete role × tenant × branch × assigned-resource matrix and direct-denial/no-side-effect or explicit public/trusted caller classification for every one of the 409 inventoried public methods. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 76. GAP-01 POS order-history register-assignment direct-denial increment — 2026-12-08

- Extended `OrderHistoryServiceTest` with a focused direct-service denial case covering both `OrderHistoryService.pos` and `posDetail`.
- The fixture exercises a valid authenticated vendor tenant/branch/cashier context and confirms that the `POS_VIEW` assigned-register guard is reached for each method. When that guard rejects an employee without an active register assignment, both operations return 403 before any order, line-item, payment-attempt or catalogue access.
- Existing customer identity-denial and unavailable-membership tests remain unchanged. The public-method inventory now records the customer ownership checks and the POS register-assignment boundary with the exact test evidence.
- No production code, permission, route, API behavior, database schema or migration changed.
- This closes two additional method-level deny-before-read slices under INV-SVC-008. GAP-01 remains **IN PROGRESS** pending all remaining public-method direct-denial/no-side-effect or source-backed public/trusted caller classifications and the exhaustive INV-SVC-007 persisted role × tenant × branch × assigned-resource selector matrix. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 77. GAP-01 initial-branch provisioning missing-platform-grant denial increment — 2026-12-08

- Extended `BranchProvisioningServiceTest` to invoke `BranchProvisioningServiceImpl.createInitialBranch` directly with an authenticated Platform context that has `PLATFORM_TENANT_VIEW` but not `PLATFORM_TENANT_CREATE`.
- The method returns 403 before retail branch-sequence allocation, branch persistence or POS stock-location JDBC writes. The existing direct vendor-context denial remains in place, so both the actor-domain and specific-grant boundaries are covered independently.
- Updated the method inventory with the precise permission and no-side-effect evidence. No production authorization code, permission catalogue, API, schema or migration changed.
- This closes one additional direct-denial/no-side-effect method slice under INV-SVC-008. GAP-01 remains **IN PROGRESS** pending all remaining public-method direct-denial/no-side-effect or source-backed public/trusted caller classifications and the exhaustive INV-SVC-007 persisted role × tenant × branch × assigned-resource selector matrix. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 78. GAP-01 subscription-plan platform grant denial increment — 2026-12-08

- Added `SubscriptionPlanServiceTest#platformActorWithoutPlanManagementOrSubscriptionViewCannotCreateReviseActivateOrList`.
- A platform actor carrying only `PLATFORM_AUDIT_VIEW` is independently denied by `create`, `revise`, `setActive` and `list`; all four return 403 before the plan or plan-version repositories are accessed. Existing vendor-context denial remains in place.
- Updated the public-method inventory with the exact per-method platform grant contract and direct test evidence. No production code, grant, plan lifecycle rule, API or schema changed.
- This closes four additional direct-denial/no-side-effect method slices under INV-SVC-008. GAP-01 remains **IN PROGRESS** pending the remaining public-method evidence and the exhaustive INV-SVC-007 persisted actor/resource matrix. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.

## 79. GAP-01 tenant-subscription platform grant denial increment — 2026-12-08

- Added direct service-boundary denials for all seven tenant-subscription command/read methods that require specific platform grants.
- A platform actor with `PLATFORM_SUBSCRIPTION_VIEW` but not `PLATFORM_SUBSCRIPTION_ADJUST` cannot call `create` or `transition`; a platform actor with only `PLATFORM_SUBSCRIPTION_ADJUST` cannot call `forTenant`, `all`, `events`, `billingHistory` or `mockInvoice`. Each denial returns 403 before any subscription, plan/version, event, invoice, payment or tenant collaborator is touched. Existing vendor-context denials and the distinct missing-`PLATFORM_ANALYTICS_VIEW` metrics test remain.
- Updated the service-boundary inventory to enumerate the method-specific grant requirements and the new evidence references. No production authorization policy, subscription lifecycle, payment behavior, API or schema changed.
- This closes seven additional direct-denial/no-side-effect method slices under INV-SVC-008. GAP-01 remains **IN PROGRESS** pending the remaining public-method evidence and the exhaustive INV-SVC-007 persisted actor/resource matrix. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 80. GAP-01 platform tenant directory and target-specific lifecycle grant denial increment — 2026-12-08

- Extended `PlatformAdminServiceAuthorizationTest` with three direct service-boundary denial cases: a platform actor with only `PLATFORM_AUDIT_VIEW` cannot list tenants without `PLATFORM_TENANT_VIEW`; an actor with `PLATFORM_TENANT_UPDATE` cannot close a tenant without `PLATFORM_TENANT_CLOSE`; and the same update-only actor cannot reactivate a tenant without `PLATFORM_TENANT_REACTIVATE`.
- Each denial asserts HTTP 403 with the exact missing grant and verifies zero interactions with `TenantLifecycleService`, proving rejection occurs before tenant search, lookup or lifecycle writes. Existing onboarding, update actor-binding, suspension and analytics denial cases remain in place.
- Updated the public-method inventory with the method-specific policy and test evidence. No production authorization code, role, permission ID, route, business rule, database schema or migration changed.
- This closes three additional direct-denial/no-side-effect method slices under INV-SVC-008. GAP-01 remains **IN PROGRESS** pending evidence for all remaining inventoried public methods and the exhaustive INV-SVC-007 persisted role × tenant × branch × assigned-resource selector matrix. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 81. GAP-01 branch-policy method-specific grant denial increment — 2026-12-08

- Strengthened `BranchPolicyServiceAuthorizationBoundaryTest#allBranchPolicyEntryPointsDenyBeforeRepositoryEventOrSequenceAccess` so the mocked authorization boundary denies each exact permission set rather than accepting any permission list.
- The test now pins `find`, `lock` and `current` to `POS_VIEW`; `update` to `POS_SETTINGS_MANAGE`; and `createRegister` to the combined `POS_VIEW` + `POS_SETTINGS_MANAGE` grant set. All five calls are rejected before branch repository access, settings-event persistence or register-sequence allocation.
- The inventory now records the method-specific policy and links the direct denial/no-side-effect test. No production behavior, permission ID, route, schema or migration changed.
- This strengthens direct denial evidence for five public service methods under INV-SVC-008. GAP-01 remains **IN PROGRESS** pending evidence for all remaining inventoried public methods and the exhaustive INV-SVC-007 persisted role × tenant × branch × assigned-resource selector matrix. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 82. GAP-01 vendor CRM compound-permission denial increment — 2026-12-08

- Extended `VendorCustomerCrmServiceAuthorizationBoundaryTest` with the inverse missing-grant case for `purchaseHistoryOwner`: a vendor actor holding `POS_REPORT_VIEW` but lacking `CUSTOMER_RELATION_VIEW` is denied before relationship lookup or CRM persistence access.
- The existing complementary test already proves that `CUSTOMER_RELATION_VIEW` without `POS_REPORT_VIEW` is insufficient. Together they prove both elements of the compound permission are independently mandatory.
- Updated the service inventory to link all public CRM method denial evidence and the two independent compound-grant denials. No production code, permission ID, API, schema or migration changed.
- This adds one more direct denial/no-side-effect slice under INV-SVC-008. GAP-01 remains **IN PROGRESS** pending evidence for all remaining inventoried public methods and the exhaustive INV-SVC-007 persisted actor/resource matrix. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 83. GAP-01 platform tenant update missing-grant denial increment — 2026-12-08

- Added `PlatformAdminServiceAuthorizationTest#tenantUpdateRequiresTenantUpdatePermissionBeforeTenantReadsOrWrites`. A platform actor holding only `PLATFORM_AUDIT_VIEW` is denied without `PLATFORM_TENANT_UPDATE`; the method returns 403 before invoking `TenantLifecycleService`.
- The existing update actor-binding mismatch case remains, so permission absence and actor-name mismatch are independently covered.
- Updated the service inventory to record the missing-update-grant denial evidence. No production authorization code, permission, route, business rule, schema or migration changed.
- This closes one more direct denial/no-side-effect method slice under INV-SVC-008. GAP-01 remains **IN PROGRESS** pending evidence for all remaining inventoried public methods and the exhaustive INV-SVC-007 persisted role × tenant × branch × assigned-resource selector matrix. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 84. GAP-01 persisted branch-bound POS settings selector and mutation denial increment — 2026-12-08

- Extended `RuntimeAuthorizationPersistedRoleTest#persistedRoleIsBoundToSameTenantBranchAndAssignedRegisterResources` to give the second persisted branch actor `INVENTORY_VIEW` and `POS_VIEW` in the same tenant, then exercise the real `GET /api/v1/vendor/pos/settings` route for branch-A and branch-B actors. Each response must identify only the caller's persisted membership branch.
- The same branch-B actor has no `POS_SETTINGS_MANAGE` grant. A real authenticated `POST /api/v1/vendor/pos/settings` therefore returns 403; the test verifies the branch settings version and branch-scoped `branch_settings_events` count are unchanged.
- Added both runtime outcomes to `runtime-authorization-matrix.json` and updated the BranchPolicyService inventory evidence. This extends the persisted role × same-tenant × branch matrix to the POS settings read/write boundary; no production code or permission catalogue changed.
- GAP-01 remains **IN PROGRESS** pending exhaustive resource-family/selector coverage under INV-SVC-007 and direct denial/no-side-effect or source-backed caller classification for every remaining public service method under INV-SVC-008. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 85. GAP-01 receipt-document compound-grant denial increment — 2026-12-08

- Extended `ReceiptDocumentServiceTest` to test all three required grants independently: POS_VIEW, POS_RECEIPT_VIEW and POS_RECEIPT_REPRINT. Each case removes one grant while retaining the other two, expects HTTP 403, and verifies the checkout-receipt adapter, PDF renderer and document-audit repository are untouched.
- Updated the service-boundary inventory with exact compound-grant test evidence. The existing invalid reference/reason and unavailable-receipt checks remain unchanged.
- No production authorization code, permission catalogue, route, business rule, schema or migration changed.
- This closes one additional direct denial/no-adapter method slice under INV-SVC-008. GAP-01 remains **IN PROGRESS** pending exhaustive INV-SVC-007 persisted resource/selector coverage and direct denial/no-side-effect or source-backed public/trusted-caller classification for every remaining public service method under INV-SVC-008. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 86. GAP-01 return and vendor-invoice method evidence classification increment — 2026-12-08

- Expanded the service-boundary inventory evidence for `VendorInvoiceRegisterService.list` to link the direct customer denial, missing-INVOICE_VIEW denial, tenant-derived positive projection and invalid-range/page no-repository checks in `VendorInvoiceRegisterServiceAuthorizationBoundaryTest`.
- Expanded `ReturnService` method inventory with the specific grant and register/session scope required for `eligibility`, `create`, `review`, `inspect` and `get`, and linked `ReturnServiceAuthorizationBoundaryTest#everyPublicReturnEntryPointDeniesBeforeRepositoryAndInventoryAccess`, which proves all five direct service denials before return repositories, ReturnSaleAccess or InventoryService.
- This is a source-backed evidence classification update to existing test coverage; no production behavior or permission catalogue changed.
- GAP-01 remains **IN PROGRESS** pending exhaustive INV-SVC-007 persisted resource/selector coverage and direct denial/no-side-effect or source-backed public/trusted-caller classification for every remaining public service method under INV-SVC-008. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 87. GAP-01 identity-provisioning method-specific grant denial increment — 2026-12-08

- Added direct service-boundary tests for IdentityProvisioningServiceImpl.ensureVendorEligible and issueInvitation: a platform actor with only PLATFORM_TENANT_VIEW cannot perform vendor eligibility validation or create a platform-origin invitation without PLATFORM_TENANT_CREATE; a vendor actor with only PRODUCT_VIEW cannot issue an employee invitation without USER_CREATE.
- Each case asserts HTTP 403 and zero interactions with global-user, identity-sequence, invitation, platform-grant or customer repositories. Existing token lifecycle and no-actor tests are preserved.
- Updated inventory evidence to link the three exact missing-grant tests and the VendorRoleService invitation-status caller gate. No production authorization logic or permission catalogue changed.
- This closes three more direct deny-before-collaborator method slices under INV-SVC-008. GAP-01 remains **IN PROGRESS** pending exhaustive INV-SVC-007 persisted resource/selector coverage and direct denial/no-side-effect or source-backed public/trusted-caller classification for every remaining public service method under INV-SVC-008. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 89. GAP-01 customer-association overload and return data-plane evidence increment — 2026-12-08

- Extended `VendorCustomerServiceTest#associationWriteRejectsUntrustedCallersBeforeRepositoryAccess` to exercise both public `associate` overloads, including the marketplace-enquiry provenance variant, for both an authenticated Customer actor and a forged internal principal lacking the required system authority. The repository invocation count remains zero for all four denial calls.
- Expanded the `ReturnSaleAccess` inventory row to link the direct tests for read/lock/cash-sale operation grants, caller-supplied tenant/branch mismatch, and rejection of Customer and Platform actors before repository/policy access.
- No production code, permissions, API routes, business rules or schema changed.
- This improves method-level deny-before-access evidence under INV-SVC-008. GAP-01 remains **IN PROGRESS** pending exhaustive INV-SVC-007 persisted role × tenant × branch × resource-selector coverage and direct denial/no-side-effect or source-backed public/trusted-caller classification for every remaining public service method under INV-SVC-008. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 90. GAP-01 JWT actor-scope infrastructure caller and claim evidence increment — 2026-12-08

- Expanded the inventory classification for JwtService's two public infrastructure methods. The production call-site audit identifies Security.chain as the sole decoder consumer and AuthenticationService.session as the sole token issuer caller.
- Linked the existing JwtService tests for vendor tenant/membership claim binding, customer/platform no-tenant claims, contradictory actor-scope rejection, token tamper detection and production signing-key strength. Linked AuthenticationService's dual-identity test that requires explicit actor selection and never combines Customer/Vendor permissions.
- No production token format, actor model, signing behavior, authorization policy, endpoint or schema changed.
- This closes the source-backed caller classification and security-test evidence row for JwtService under INV-SVC-008. GAP-01 remains **IN PROGRESS** pending exhaustive INV-SVC-007 persisted resource/selector coverage and equivalent direct evidence or trusted-caller classification for the remaining inventoried service methods under INV-SVC-008. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 91. GAP-01 internal event-projection caller and scope evidence increment — 2026-12-08

- Expanded the inventory for CatalogAvailabilityService.changed and DraftSessionProjection.changed to link their direct projection behavior tests and the source-scanning trusted-caller test.
- Catalog stock projection now explicitly records its tenant/branch/product composite key and nonnegative availability checks; only InventoryService and WarehouseInventoryService publish StockAvailabilityChanged, and the listener is pinned to the mandatory caller transaction.
- POS draft projection now explicitly records the full tenant/branch/cashier/session/order scope for insert/delete updates; only CheckoutService and PaymentCheckoutService publish PosDraftStateChanged, and malformed/unknown event facts are rejected before persistence.
- These are internal event projection adapters rather than external request-facing service entry points; no production event, grant, route, transaction or schema behavior changed.
- This closes the source-backed trusted-caller and scoped-effect classification for two inventoried methods under INV-SVC-008. GAP-01 remains **IN PROGRESS** pending exhaustive INV-SVC-007 resource/selector coverage and equivalent evidence for the remaining public service methods under INV-SVC-008. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 92. GAP-01 POS and inventory internal method boundary evidence increment — 2026-12-08

- Expanded the PosService inventory row to link the direct deny-before-JDBC tests for trusted lock/receipt/audit primitives, manual-verification supervisor paths, session operations, variance review, cash movement and reconciliation.
- Linked each InventoryService data-plane method family to its direct missing-grant-before-collaborator test. Added explicit location/tenant/branch selector evidence, and retained the documented production publisher/caller for receive, reserve, release, consume and inspectReturn paths.
- Cross-linked the warehouse mutation/read tests and persisted order/register/session ownership evidence where method security depends on persisted resource state rather than only a direct permission.
- No production implementation, permission catalogue, route, schema or transaction semantics changed.
- This closes additional inventory evidence links for the POS helper surface and InventoryService method family under INV-SVC-008. GAP-01 remains **IN PROGRESS** pending exhaustive INV-SVC-007 persisted role × tenant × branch × resource-selector coverage and equivalent evidence for every remaining public service method under INV-SVC-008. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 93. GAP-01 vendor employee invitation tenant isolation increment — 2026-12-08

- Added `VendorRoleServiceProvisioningTest#invitationStatusAndResendRejectEmployeeOutsideTenantBeforeInvitationAdapter`. A vendor administrator with USER_VIEW, USER_CREATE and ROLE_ASSIGN supplies an employee username that has no row in the authenticated tenant. Both `invitationStatus` and `resendEmployeeInvitation` return non-disclosing 404; the test verifies both lookups are tenant-qualified and `IdentityInvitationPort` receives no calls.
- Updated the VendorRoleService inventory row to link the new negative case alongside the existing same-tenant positive status/resend paths, 20-method no-actor denial sweep, foreign-role ID denial, and non-delegable-permission checks.
- No production authorization logic, permission, route, invitation token format, business rule or schema changed.
- This strengthens tenant isolation evidence under INV-SVC-008 and the persisted tenant-resource dimension of INV-SVC-007. GAP-01 remains **IN PROGRESS** until the full protected-resource selector cross-product and every remaining service method's deny-before-side-effect/trusted-caller evidence are complete. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 94. GAP-01 public service method evidence references increment — 2026-12-08

- Reconciled existing boundary-test coverage with the §9 method inventory by adding explicit `Class#method` references for CartService, MarketplaceEnquiryService, SolarPackageService, ProductImageService, CheckoutReceiptService, VendorPaymentAccountService, CustomerAccess, VendorCustomerPurchaseHistoryService, VendorAccessAuditService, QuotationService, ServiceRequestService, ServiceVisitService, ServiceSlaService, InstallationService, CustomerProfileService, CustomerAssociationService, OnlineReceiptService, AuthenticationService and CustomerEmailVerificationService.
- The linked tests provide direct missing-grant/wrong-actor no-collaborator denials, tenant/customer/branch binding, operation-specific permission checks, assigned-resource restrictions, or one-time token/actor-session assertions as applicable to each service. This update records evidence already present in test sources; it does not claim that each service method is individually exhausted beyond the linked cases.
- No production code, authorization policy, permission catalogue, route, schema or business rule changed.
- GAP-01 remains **IN PROGRESS**: INV-SVC-007 still requires the exhaustive persisted role × tenant × branch × assigned-resource selector matrix for every protected resource family and selector/search/count/export/document route; INV-SVC-008 still requires the remaining unproven public method cases to be individually closed or explicitly classified as trusted/public adapters. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 95. GAP-01 method-inventory evidence completeness guard — 2026-12-08

- Corrected the §9 rows (not the earlier caller inventory section) for `VendorCustomerService` and `VendorRoleService`. The former now links both `associate` overload denials plus its sole trusted caller; the latter links its all-20-method missing-actor sweep, tenant-bound invitation status/resend cases and cross-tenant audit selector tests.
- Added `ServiceBoundaryMethodInventoryTest#everyNonEmptyMethodInventoryRowLinksTestEvidenceOrTrustedCallerClassification`, which rejects a non-empty public-method inventory row unless its policy cell cites a test class or explicitly identifies its caller/consumer/publisher/worker/adapter classification. This supplements the existing exact 90-component / 409-method reconciliation.
- The guard validates evidence references are present; it does not assert that every method is exhaustively tested or silently upgrade GAP-01 status.
- No production code or authorization behavior changed. GAP-01 remains **IN PROGRESS** pending the exhaustive INV-SVC-007 persisted role × tenant × branch × assigned-resource selector matrix and closure of each remaining method-level INV-SVC-008 evidence gap. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 98. GAP-01 WarrantyClaimService assigned-employee command boundary increment — 2026-12-08

- Added a same-tenant vendor actor with SERVICE_VIEW, SERVICE_UPDATE and SERVICE_RESOLVE but without SERVICE_ASSIGN and an assigned claim owned by a different employee. The direct service test proves vendor detail, inspect, decision, resolution and vendor-evidence upload each return non-disclosing 404 rather than allowing access based only on tenant membership or general service permission.
- The test permits only the tenant-qualified claim row lookup required to establish assignment ownership and verifies there is no database update, event-outbox append, object-storage operation or SLA side effect after the mismatch.
- Updated the WarrantyClaimService public-method inventory and INV-SVC-007/008 summaries to link the direct employee-assignment evidence alongside the existing persisted same-role list/detail matrix.
- No production code, permission grant, role, route, customer ownership flow, schema or migration changed. GAP-01 remains **IN PROGRESS** until the exhaustive persisted role × tenant × branch × assigned-resource selector matrix and remaining 409 public-method denial/trusted-caller evidence are complete. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 99. GAP-01 CartService authenticated customer-ID binding increment — 2026-12-08

- Added a customer-identity mismatch test that passes a different customer ID to every CartService operation: read, product/package add and remove, checkout package snapshot, quote, history, restore and both `archivePurchased` overloads.
- Each path resolves the customer ID from the authenticated CUSTOMER username and returns non-disclosing 404 before `CustomerAccess.lock`, cart/item/package repositories, catalogue, inventory, pricing, tenant entitlement or solar-package adapters. The existing vendor-actor deny-before-access test remains.
- Updated the CartService public-method inventory and INV-SVC-008 summary. No production code, role/grant, API route, cart or checkout behavior, schema or migration changed.
- This closes direct customer ownership/no-side-effect evidence for all 11 inventoried public CartService methods. GAP-01 remains **IN PROGRESS** until the exhaustive persisted role × tenant × branch × assigned-resource selector matrix and remaining method-level denial/trusted-caller evidence across the 409 public methods are complete. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 100. GAP-01 test compilation correction — 2026-12-08

- Corrected the CartService ownership test's AssertJ static import so its HttpStatus.NOT_FOUND assertion compiles in the Maven test source set.
- The initial exact-head run reported this test-source compilation error in the H2 P0-06 gate before execution; no application source or production behavior was involved. The corrected branch head is being rerun on both database engines.


## 101. GAP-01 persisted customer service-request ownership and direct-denial increment — 2026-12-08

- Added `RuntimeAuthorizationPersistedRoleTest#persistedCustomerServiceRequestSelectorsStayInsideOwnedPaidOrders`: two persisted customer identities in one tenant each see only their own paid-ONLINE eligible-order and service-request workspace. Each can read their own request, receives a non-disclosing 404 for the other customer's request ID, and cannot create a request against the other customer's paid order.
- Both cross-customer create attempts assert the service-request row count is unchanged. The test uses real login/JWT authentication and rolls back its tenant-owned fixtures.
- Added direct no-side-effect tests for `ServiceRequestService.eligibleAssignees` without SERVICE_ASSIGN, for the customer list/order/detail methods when the delegated authenticated-customer ownership check denies, and for createForCustomer when called by a Vendor actor or with a mismatched customer username.
- Updated the service-boundary method inventory and runtime authorization matrix with the exact test references and expected 403/404 outcomes. No production code, permissions, tenant isolation rules, API routes, schema or business rules changed.
- The preceding branch head `8df11877fc53cd72052fd570ff0c92aefdb19079` passed all four CI jobs in run [#48120019330](https://github.com/rambrij/solar-energy-platform/actions/runs/48120019330); this increment requires its own exact-head H2, MySQL 8.4, frontend and Browser E2E run before its results can be accepted.
- GAP-01 remains **IN PROGRESS**: this closes one customer-owned service-request resource slice and several service-method denial cases, not the exhaustive INV-SVC-007 protected-resource matrix or all 409 INV-SVC-008 methods. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 102. GAP-01 evidence-link validation, GAP-07 accessibility and GAP-08 verification harness increment — 2026-12-08

- Added a source-backed assertion to ServiceBoundaryMethodInventoryTest that every referenced *Test class in §9 exists in backend test sources and every Class#method evidence reference names a method in that test source. This detects stale evidence links; it does not prove every overload has complete deny-before-side-effect coverage across all 409 public methods.
- Added full-page Playwright axe-core WCAG 2.2 AA scans on representative customer transactional routes, vendor product/employee workspaces and their open forms, cashier session selection and Platform Administration at mobile and desktop widths. Added horizontal-overflow assertions for those states.
- Added npm run perf:api, a token-based API performance harness with safe GET/HEAD defaults, explicit mutation opt-in, fresh idempotency keys for writes, bounded concurrency, p50/p95/p99 latency, throughput, error-rate and threshold reporting. Added Node built-in tests for argument, actor, route, mutation and load-runner safeguards. No token or test credential is committed.
- Added a MySQL 8.4 CI smoke that dumps the disposable test schema, restores into a separate temporary schema, compares base-table names and row counts, and checks counts of foreign keys, check constraints, views, triggers, routines and events. It drops only the dedicated restore-verification schema on exit.
- No production domain behavior, authorization policy, permission grant, customer/vendor ownership rule, live integration, schema migration or API contract changed.
- GAP-01 remains **IN PROGRESS**: source-valid evidence links are a maintenance guard only; the exhaustive DB-backed role × tenant × branch × resource-selector matrix and complete direct-denial/trusted-caller evidence for all remaining public methods are not complete.
- GAP-07 remains **IN PROGRESS** pending approved complete route/state inventory and manual accessibility review. GAP-08 remains **IN PROGRESS** pending actual staging load results and production backup/recovery, RPO/RTO and availability evidence. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 103. GAP-07 shared workspace accessibility and brand-name correction — 2026-12-08

- The Browser E2E run `#48129473764` exposed WCAG 2.2 AA color-contrast failures on the shared customer, vendor and cashier workspace shell: breadcrumb, page description, page-group label, cashier session strip and footer text. The brand link also failed axe's visible-label/name consistency rule.
- The UI correction in `74b6c7ae02f9a874f4a7e319ba5aecf2ae12c65f` moves those shared text colors to a higher-contrast existing neutral and includes the visible brand tagline in the accessible link name. The exact-head frontend run then revealed a unit test still asserting the old shorter link name; commit `9aa730b1ef31a25e375bb1dfd181c44ee8e43c2d` updates that assertion to the expanded accessible name.
- WCAG axe scans and mobile horizontal-overflow checks remain enabled. No failing rule, route, state or role was excluded, and no product/workspace business behavior changed.
- GAP-07 remains **IN PROGRESS** pending a successful exact-head Browser E2E run, the approved complete route/state inventory and manual keyboard/screen-reader review. GAP-01 remains **IN PROGRESS** and GAP-02 remains **ACCEPTED** for the unchanged V1 schema.


## 104. GAP-01 report/export and shipment service denial-evidence increment — 2026-12-08

- Added `ReportExportServiceAuthorizationBoundaryTest` covering every required permission for both sales and cash-refund CSV exports. Removing any required grant, supplying a Customer actor with forged export grants, or substituting another vendor username returns 403 before the sales/refund report delegate and audit repository are touched.
- Expanded `VendorTenantRefundAnalyticsServiceAuthorizationBoundaryTest` to prove the independent POS_REPORT_VIEW grant is required and a Customer actor carrying forged report/refund authorities is rejected before repository access.
- Reconciled the §9 inventory with existing direct-denial evidence in `VendorTenantReportServiceAuthorizationBoundaryTest`, `VendorTenantRefundAnalyticsServiceAuthorizationBoundaryTest` and `ShipmentServiceAuthorizationBoundaryTest`, including wrong actor-domain and customer ownership failures before data access.
- No production authorization, report or export calculations, permission grants, route, tenant/branch boundary, schema or migration changed. Existing positive export/report and persisted tenant/branch evidence remains in place.
- GAP-01 remains **IN PROGRESS**: this closes specific direct service-method cases and evidence references, not the exhaustive persisted role × tenant × branch × resource-selector matrix or all 409 public methods. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 105. GAP-01 catalogue trusted-caller assertion correction — 2026-12-09

- Fixed the exact-head H2 and MySQL CI failure in `CatalogServiceTrustedCallerInventoryTest#selectedSellerAndPublicCatalogueProjectionsRemainBehindReviewedAdapters`. The failing assertion omitted the existing `CatalogSearchService` production call to `CatalogService.categories`; both database lanes observed the same single test failure, while the other backend tests and the frontend lane passed.
- The source review confirms `CatalogSearchService.search` calls `requireSelectedOnlineVendor(slug)` before the category projection and scopes its catalogue query to the selected tenant. The regression assertion now pins both `CatalogSearchService` and `MarketplaceController` as the complete production caller set for `categories`, and the method inventory records that precondition.
- This is a test and evidence correction only. No production authorization, seller selection, permission, tenant isolation, business rule, API or schema behavior changed. The corrected head requires a fresh exact-head H2, MySQL 8.4, frontend and Browser E2E workflow before the CI repair is accepted.
- GAP-01 remains **IN PROGRESS** pending the remaining INV-SVC-007 persisted role × tenant × branch × assigned-resource selector matrix and complete INV-SVC-008 method-level evidence. GAP-02 remains **ACCEPTED** for the unchanged consolidated V1 schema.


## 106. GAP-07 shared brand accessible-name correction — 2026-12-09

- Exact-head Browser E2E run `#48134992592` passed H2 (1,282 tests), MySQL 8.4, frontend tests/build and MySQL backup/restore, but Playwright identified a shared `.brand` WCAG 2.2 AA `label-content-name-mismatch` on customer, vendor and cashier routes. The customer purchase-history journey also still queried the retired accessible name `Saumya Solar home`.
- Updated the shared Shell link accessible name to include the exact visible brand and uppercase tagline, and aligned the Marketplace unit and browser selectors with that full name. The axe scans and accessibility assertions remain enabled; no violations were excluded.
- This is a shared presentation/accessibility and test-selector correction only. No route, authorization, tenant boundary, business behavior, API or schema was changed. A fresh exact-head full workflow is required before GAP-07 progress is accepted; GAP-07 remains **IN PROGRESS** pending the route/state inventory and manual keyboard/screen-reader review.


## 107. GAP-01 authorization matrix and method-level evidence crosswalk — 2026-12-09

- Added `docs/security/GAP-01_AUTHORIZATION_MATRIX.md`: actor-domain and resource-scope evaluation order, persisted selector evidence currently proven, exact service policy/evidence-set mapping, and a method crosswalk with one row for each of the 409 public method entries across 90 managed components. Added the approved platform/vendor/customer role-to-feature tables, permission families, sensitive-action controls and acceptance criteria as a linked snapshot of the canonical role matrix. The 90 `EVID-nnn` service evidence rows contain 197 distinct `Test#method` anchors across 82 source-resolved test classes; all evidence links are traceable, but grouped links do not prove independent behavior coverage for every overload.
- Upgraded class-only §9 test references to exact `Test#method` links; strengthened the backend inventory test to require method-level anchors, compare the complete 409-entry matrix against §9, retain exact test anchors on each method row, and verify each `EVID-nnn` row mirrors the corresponding §9 test-method anchors.
- The crosswalk distinguishes a resolvable test link from proven per-method behavior. INV-SVC-007 still needs the exhaustive persisted role × tenant × branch × assigned-resource selector matrix; INV-SVC-008 still needs assertion-body and trusted/public/delegated-caller review for every method or method group.
- GAP-01 / P0-02 remains **IN PROGRESS — NOT ACCEPTANCE-COMPLETE**. No production authorization, permission, tenant/branch scope, actor identity, route, schema or business rule changed.

## 108. GAP-01 ReturnService method-level denial evidence gate — 2026-12-09

- Added `ServiceBoundaryMethodInventoryTest#returnServiceMethodEvidencePairsAllPublicMethodsWithDenialBeforeSideEffects` to verify that all five public `ReturnService` methods (`eligibility`, `create`, `review`, `inspect` and `get`) are invoked by the linked direct-denial test, reject an actor missing operation-specific return grants with HTTP 403, and leave return repositories, sale access and inventory collaborators untouched.
- Updated the §9 service policy row and `EVID-083` so the evidence-set crosswalk includes the executable method-level guard. The method-level rows continue to reference the actual test body that invokes each service method.
- Test and evidence documentation only; no production authorization, role grant, tenant/branch scope, route, business rule, schema or migration changed.
- This closes one five-method INV-SVC-008 evidence slice. GAP-01 remains **IN PROGRESS — NOT ACCEPTANCE-COMPLETE** because INV-SVC-007 still requires the exhaustive persisted role × tenant × branch × assigned-resource matrix and INV-SVC-008 still requires equivalent reviewed evidence for every remaining method/public/trusted caller.

## 109. GAP-01 persisted same-tenant POS return branch-selector evidence — 2026-12-09

- Extended `RuntimeAuthorizationPersistedRoleTest#persistedCashRefundSelectorsAndHistoryStayInsideAssignedBranch` with real login/JWT requests for two persisted same-role cashiers assigned to separate branches of one tenant. Each can read the POS return in their own branch; selecting the other branch's return ID returns non-disclosing 404 in both directions.
- Added four expected outcomes to `runtime-authorization-matrix.json`, refined the `ReturnController#get` scope/assignment metadata, and added persisted selector evidence row 30 to `GAP-01_AUTHORIZATION_MATRIX.md`. The documented route-scenario count is now 91; actor profiles and operation-policy counts remain 22 and 285.
- The extension uses fixture-owned branch, register, cashier, return and return-item records inside the existing rollback-managed test. No production authorization logic, permission grant, tenant query, API route, lifecycle/business rule, schema or migration changed.
- This closes one persisted POS return branch-selector slice only. GAP-01 remains **IN PROGRESS — NOT ACCEPTANCE-COMPLETE** pending the complete INV-SVC-007 role × tenant × branch × assigned-resource × operation × lifecycle matrix and the remaining INV-SVC-008 service-method evidence.

## 110. GAP-01 CashRefundService method-level permission/register evidence gate — 2026-12-09

- Added `ServiceBoundaryMethodInventoryTest#cashRefundServiceMethodEvidenceMatchesPermissionAndRegisterDenials`, which verifies all six public `CashRefundService` methods are invoked by the direct missing-permission test and that the four read/copy operations are also covered by the assigned-register denial test.
- The assertion contract requires HTTP 403 plus zero interactions with refund, item, return, event, sale, allocation and rule collaborators. Updated the §9 inventory and `EVID-077` evidence set to include this guard.
- No production source, permission grant, authorization rule, tenant/branch query, route, business rule or schema changed.
- This closes one six-method INV-SVC-008 slice. GAP-01 remains **IN PROGRESS — NOT ACCEPTANCE-COMPLETE** until the exhaustive INV-SVC-007 persisted role × tenant × branch × assigned-resource selector matrix and the remaining INV-SVC-008 direct-denial or trusted/public-caller evidence are complete.

## 111. GAP-01 vendor profile tenant isolation and method evidence increment — 2026-12-09

- Extended `RuntimeAuthorizationPersistedRoleTest#forgedTenantHeaderCannotChangePersistedVendorMembershipScope` with a second persisted tenant, user, employee membership and minimal `TENANT_PROFILE_VIEW` role. The two persisted identities read their own vendor profiles via real login/JWT; forged `X-Tenant-ID` and `X-Tenant-Id` headers cannot switch the first actor to the other tenant's profile.
- Added four declared runtime outcomes: each tenant profile is visible only to its own persisted vendor identity, forged tenant headers do not switch scope, and a persisted view-only actor receives 403 on profile update with tenant-profile audit/subscription counts unchanged. Updated `VendorTenantProfileController#read` metadata; persisted selector row 31 records the tenant read and mutation boundary. The runtime matrix now contains 95 scenarios, 22 actor profiles and 285 operation policies.
- Added `ServiceBoundaryMethodInventoryTest#vendorTenantProfileMethodEvidencePairsBothOperationDenialsAndActorBoundary` to enforce per-method denial evidence for `VendorTenantProfileService#read` and `#update`, including forged-Customer actor denial, HTTP 403 and no repository/audit interactions. Linked the guard into §9 and `EVID-086`.
- No production source, authorization policy, role permission, route, business rule, API contract, schema or migration changed.
- This closes one persisted tenant selector family and two INV-SVC-008 method entries. GAP-01 remains **IN PROGRESS — NOT ACCEPTANCE-COMPLETE** pending the full INV-SVC-007 resource/selector cross-product and the remaining INV-SVC-008 direct-denial or source-verified trusted/public-caller evidence.

## 112. GAP-01 tenant analytics method denial evidence — 2026-12-09

- Tightened direct service tests for `VendorTenantReportService#report` and `VendorTenantRefundAnalyticsService#report` to assert exact HTTP 403 for missing reporting grants and forged Customer actors, with no repository reads. Added the explicit forged-Customer case for `POS_REPORT_VIEW` and exact missing-`POS_REFUND_VIEW` status assertion.
- Added `ServiceBoundaryMethodInventoryTest#tenantReportingServiceMethodsPairPermissionDenialsAndPersistedTenantEvidence` to verify both methods are called by their exact denial tests, the repository remains untouched, and the crosswalk retains the existing persisted vendor-A/vendor-B tenant-isolation evidence. Updated §9 and `EVID-048`/`EVID-049`.
- No production source, report calculations, permission grant, route, tenant query, API contract or schema changed.
- This closes two additional INV-SVC-008 method entries. GAP-01 remains **IN PROGRESS — NOT ACCEPTANCE-COMPLETE** pending the exhaustive INV-SVC-007 actor/tenant/branch/resource-selector matrix and the remaining INV-SVC-008 method-level or source-backed caller evidence.

## 113. GAP-01 customer profile identity and actor-boundary evidence — 2026-12-09

- Added `RuntimeAuthorizationPersistedRoleTest#persistedCustomerProfilesRemainBoundToAuthenticatedGlobalIdentity`: two persisted customer identities use real login/JWT sessions to read and update the global customer profile endpoint. Forged username, user ID, customer ID and tenant headers do not redirect either profile read; Customer A's update changes only Customer A's profile row, and Customer B's profile remains unchanged. Added three corresponding runtime scenarios; the route-policy and actor-profile totals remain 285 and 22, while persisted runtime scenarios increase from 95 to 98.
- Added a real-`CustomerAccess` Vendor-actor denial for both `CustomerProfileService#read` and `#update`; each returns exact HTTP 403 before any `CustomerRepository` interaction. Added `ServiceBoundaryMethodInventoryTest#customerProfileServiceMethodsPairIdentityAndActorDenialsBeforeRepositoryAccess` to bind both method entries to the identity-mismatch denial, the Vendor-actor denial and the no-collaborator assertion. Updated §9, `EVID-038` and both method crosswalk rows.
- Test and evidence documentation only; no production actor resolution, customer ownership, permission, API route, tenant boundary, schema or business rule changed.
- This closes one persisted global-customer profile selector slice and two INV-SVC-008 method entries. GAP-01 remains **IN PROGRESS — NOT ACCEPTANCE-COMPLETE** pending the full INV-SVC-007 protected-route/resource cross-product and method-by-method direct-denial or source-backed public/trusted/delegated caller evidence for all remaining inventoried public methods.

## 114. GAP-01 ServiceRequestService 11-method denial evidence — 2026-12-09

- Tightened the unrelated-vendor-grant denial for `ServiceRequestService` so the six vendor-side public operations assert exact HTTP 403 and verify JDBC, paid-order, outbox and SLA collaborators remain untouched. The missing `SERVICE_ASSIGN`, transition-specific permission, Customer identity-mismatch and delegated paid-order tests retain their distinct denial and ownership checks.
- Added `ServiceBoundaryMethodInventoryTest#serviceRequestServiceMethodEvidenceMatchesActorAndOwnershipDenials`, which maps all 11 public service methods to their exact denial/ownership test, checks direct 403/no-side-effect evidence or authenticated paid-order delegation, and requires the persisted Customer A/B and same-role employee selector references to remain in the crosswalk. Updated §9 and `EVID-031`; the method crosswalk remains 409 rows.
- No production source, permission, controller route, tenant/branch/resource predicate, outbox contract or business rule changed.
- This closes one 11-method INV-SVC-008 evidence slice. GAP-01 remains **IN PROGRESS — NOT ACCEPTANCE-COMPLETE** because the complete INV-SVC-007 actor/tenant/branch/assigned-resource/operation/lifecycle cross-product and remaining INV-SVC-008 methods/caller classifications are still outstanding.



## 115. GAP-01 vendor shipment tenant-selector continuation — 2026-12-09

Added persisted vendor A/B shipment authorization evidence on `feature/phase1-implementation-gap-analysis`. The fixture uses separate persisted vendor identities, tenant-owned paid online orders, eligible unshipped orders, shipments, shipment events and serial assets, with equivalent `SHIPMENT_VIEW`-only role grants.

The real vendor shipment queue, shipment list and shipment serial-asset endpoints are checked for both tenants while requests supply forged tenant headers. Each response is constrained to the authenticated vendor membership tenant; a guessed foreign shipment serial-assets ID returns 404. Attempts to create a shipment, capture serial assets or append an event with the view-only role return 403, with shipment, event, serial-asset and audit counts unchanged.

The direct ShipmentService serial-assets permission denial is separately asserted before JDBC, and the service-boundary inventory gate checks its exact crosswalk/evidence links. No production policy, permission, schema or business behavior changed. This is one additional persisted selector/operation slice; INV-SVC-007, INV-SVC-008 and GAP-01 remain in progress pending exhaustive cross-product and method-by-method evidence reconciliation.


## 116. INV-SVC-008 Service-SLA method evidence gate — 2026-12-09

Added a method-evidence guard for the 13 public methods across `ServiceSlaService` and `ServiceSlaEscalationService`. It checks direct invocation of each interactive method in its operation-specific denial suite, no JDBC/outbox effects on denied calls, and source-backed callsite restrictions for internal case-clock ports and the scheduled due-processing methods.

The gate is linked from the 13 GAP-01 crosswalk rows, both component inventory summaries, and evidence sets `EVID-033` / `EVID-034`. No production behavior changed; full INV-SVC-007 / INV-SVC-008 acceptance remains open.


## 117. INV-SVC-008 ServiceVisitService method evidence gate — 2026-12-09

- Tightened the nine public-method authorization-boundary cases for `ServiceVisitService`: missing vendor grants and mismatched Customer identity now assert exact HTTP 403; a customer list/detail read is explicitly bound to the authenticated paid-order-reference resolver and preserves the non-disclosing 404 when no owned order contains the requested visit.
- Extended the persisted same-role employee assignment scenario so every engineer-visit list/detail selector is also called with a forged `X-Tenant-ID`; each employee still sees only their own assigned visit and receives 404 for a peer's visit.
- Added `ServiceBoundaryMethodInventoryTest#serviceVisitServiceMethodEvidenceMatchesActorAndOwnershipDenials` and linked it to all nine `ServiceVisitService` crosswalk rows and the component evidence inventory. The gate requires each method invocation to resolve to its operation-specific direct-denial or delegated customer-ownership test, exact 403/no-collaborator assertions, and the positive owned-paid-order resolver case.
- No production service logic, permission grant, route, tenant/branch rule, lifecycle rule, database schema or business workflow changed.
- This closes one nine-method INV-SVC-008 evidence slice and strengthens one persisted assigned-resource selector slice for INV-SVC-007. GAP-01 remains **IN PROGRESS — NOT ACCEPTANCE-COMPLETE** pending the complete role × actor-domain × tenant × branch × assigned-resource × operation × lifecycle matrix and direct-denial / source-backed public or trusted-caller evidence for all remaining inventoried methods.


## 118. INV-SVC-008 WarrantyService method and persisted customer selector evidence — 2026-12-09

- Tightened vendor warranty permission denials so `vendorList`, `eligibleOrders`, `eligibleItems` and `register` assert exact HTTP 403 responses and zero warranty database, order-history or outbox interactions when SERVICE_VIEW / SERVICE_CREATE is missing.
- Added `ServiceBoundaryMethodInventoryTest#warrantyServiceMethodsPairOperationDenialsAndCustomerOwnershipEvidence`, binding all six public `WarrantyService` methods to their operation-specific direct-denial or delegated paid-order ownership tests, including the positive owned-order list path and a non-disclosing foreign warranty-ID denial.
- Extended `RuntimeAuthorizationPersistedRoleTest#persistedCustomerWarrantySelectorsStayInsideOwnedOrders`: Customer A and Customer B now supply forged Vendor B tenant headers on all warranty list/detail selectors. Each still sees only its own paid-order warranty; peer warranty IDs remain 404. Added six explicit persisted runtime outcomes.
- Reconciled the component authorization inventory, `EVID-035`, all six WarrantyService method crosswalk rows, and persisted selector evidence row 41. No production service logic, permission grants, routes, tenant/customer ownership policy, schema, or business workflow changed.
- This closes one six-method INV-SVC-008 evidence slice and strengthens one persisted customer-owned selector family for INV-SVC-007. GAP-01 remains **IN PROGRESS — NOT ACCEPTANCE-COMPLETE** pending the full role × actor-domain × tenant × branch × assigned-resource × operation × lifecycle cross-product and method-level direct-denial / public / trusted-caller evidence for all remaining inventoried public methods.


## 119. INV-SVC-008 OrderHistoryService method evidence and customer selector tenant-header resistance — 2026-12-09

- Strengthened `OrderHistoryServiceTest` so denied CUSTOMER and unavailable POS actor paths assert zero payment-history reads and zero assigned-register checks, in addition to zero order/line/vendor reads.
- Added `ServiceBoundaryMethodInventoryTest#orderHistoryServiceMethodsPairActorRegisterAndOwnershipDenials`, tying all six public `OrderHistoryService` methods to exact HTTP 403 direct-denial tests, before-access counters, assigned-register denial and the generic 404/no-line-read detail selector case. Positive bounded customer history and persisted paid-online ownership evidence remain linked.
- Extended `RuntimeAuthorizationPersistedRoleTest#persistedCustomerOnlineReturnWorkspaceAndCreateSelectorsStayInsideOwnedOrders` with forged `X-Tenant-ID` / `X-Tenant-Id` headers on Customer A/B workspace reads and Customer A's cross-customer create attempt. Added three runtime outcomes and persisted selector row 42.
- Updated the component authorization inventory, `EVID-043`, and all six method crosswalk rows. No production order-history code, authentication, permissions, customer ownership, tenant isolation, route, schema or business rule changed.
- This closes one six-method INV-SVC-008 evidence slice and adds a persisted global-customer tenant-header selector slice for INV-SVC-007. GAP-01 remains **IN PROGRESS — NOT ACCEPTANCE-COMPLETE** pending the exhaustive role × actor-domain × tenant × branch × assigned-resource × operation × lifecycle cross-product and remaining public/trusted/direct-denial method evidence.


## 120. INV-SVC-008 VendorAccessAuditService actor-domain and method evidence — 2026-12-09

- Strengthened all six `VendorAccessAuditService` direct missing-grant denials to assert exact HTTP 403 and zero audit-repository interaction.
- Expanded the Customer actor test to call all six public methods while the actor carries forged `LEAD_UPDATE`, `LEAD_ASSIGN` and `LEAD_VIEW` grants; each is rejected with exact HTTP 403 before audit persistence.
- Added `ServiceBoundaryMethodInventoryTest#vendorAccessAuditServiceMethodsPairVendorGrantAndActorDomainDenials`, which verifies the six service methods are individually invoked by both vendor missing-grant and wrong-actor denial test bodies, requires zero repository effects, and ties each method row to this gate.
- Updated the component security inventory and `EVID-028`. No production authorization, audit event policy, permission grant, tenant identity, route, API, schema or business logic changed.
- This closes one six-method INV-SVC-008 denial-evidence slice. GAP-01 remains **IN PROGRESS — NOT ACCEPTANCE-COMPLETE** pending the exhaustive INV-SVC-007 persisted selector/operation/lifecycle cross-product and equivalent per-method or source-backed caller evidence for the remaining 409-row inventory.


## 121. INV-SVC-007 persisted branch settings operation and tenant/branch selector evidence — 2026-12-09

- Added `RuntimeAuthorizationPersistedRoleTest#persistedBranchSettingsManagerStaysInsideAssignedBranchAndOperationGrant`, using a real persisted employee assigned only to Branch B with `POS_SETTINGS_MANAGE`. The actor cannot read settings without `POS_VIEW`, can update only its assigned Branch B despite forged `X-Tenant-ID` / `X-Branch-ID` headers, and cannot create a register because that service requires both `POS_VIEW` and `POS_SETTINGS_MANAGE`.
- The persisted test checks Branch A's name, version and event count remain unchanged; Branch B's version/event advance only for its own settings update; a denied register attempt does not add a register or event.
- Added three declared runtime scenarios and persisted selector/operation row 43. The documented runtime matrix now reflects 43 actor profiles, 147 runtime scenarios and the unchanged 285 controller operation policies.
- Added `ServiceBoundaryMethodInventoryTest#branchPolicyServiceMethodsPairBranchAndOperationDenials` and linked the five public `BranchPolicyService` method entries to the direct HTTP 403/no-collaborator denial test and the persisted branch-scoped manager scenario. Updated the service boundary component inventory and `EVID-071`.
- No production authorization, permission grants, tenant/branch resolution, API route, business rule or schema changed. GAP-01 remains **IN PROGRESS — NOT ACCEPTANCE-COMPLETE** pending the exhaustive persisted actor × tenant × branch × assigned-resource × operation × lifecycle matrix and remaining INV-SVC-008 method-level evidence.


## 122. INV-SVC-007 and INV-SVC-008 vendor CRM tenant-selector and method evidence — 2026-12-09

- Expanded the persisted Vendor A/B CRM fixture so customer list and foreign note read/create/update selectors carry a forged Vendor B tenant header. Vendor A can still create and update a note for its own consented relationship; foreign Vendor B note selectors return 404.
- The same persisted test asserts the Vendor A CRM note/audit counts advance only for the two owned operations; Vendor B's seeded note and CRM audit counts remain unchanged after foreign attempts. Added three explicit runtime scenarios and persisted selector row 44.
- Strengthened `VendorCustomerCrmServiceAuthorizationBoundaryTest#customerActorIsRejectedBeforePersistenceAccess`: a Customer actor carrying forged CUSTOMER_RELATION_VIEW, CRM_NOTE_VIEW, CRM_NOTE_CREATE, CRM_NOTE_UPDATE and POS_REPORT_VIEW grants is rejected by all five public service methods before relationship/note/audit repository access.
- Added `ServiceBoundaryMethodInventoryTest#vendorCustomerCrmServiceMethodsPairActorAndTenantOwnershipDenials`, tying all five public `VendorCustomerCrmService` method entries to the exact actor-domain, operation-grant, relationship-ownership and delegated purchase-history tests. Updated the service boundary inventory and `EVID-026`.
- No production service logic, permissions, tenant scope, routes, API contracts, schema or business behavior changed. GAP-01 remains **IN PROGRESS — NOT ACCEPTANCE-COMPLETE** pending the remaining persisted actor × tenant × branch × resource × operation × lifecycle combinations and method-level direct-denial/trusted/public caller evidence across the 409-row inventory.


## 123. GAP-01 persisted warehouse-transfer source/destination lifecycle continuation — 2026-12-10

- Added a real persisted three-actor/two-branch test for warehouse transfer, using the same minimal `INVENTORY_VIEW` + `INVENTORY_TRANSFER` role for the source maker, source checker and destination receiver. The authenticated membership/branch, not request headers, selects the actor scope.
- Acceptance slice now covers source-only create, different-employee maker-checker approval, source-only dispatch, destination-only partial and final receipt, same-tenant branch-filtered transfer list/detail, and forged tenant/branch-header resistance.
- Wrong-branch approve/cancel/dispatch/receive requests return 404; maker self-approval returns 409. The test asserts rejected commands do not change transfer state, stock, event rows or movement rows, then checks the final source and destination inventory balances.
- Added 12 persisted runtime scenarios, selector matrix row 50 and method-crosswalk references for the relevant WarehouseInventoryService methods. No production authorization policy, permission grant, API, schema, migration, route or business behavior changed.
- The complete INV-SVC-007 resource/selector/operation/lifecycle cross-product and the 409-method INV-SVC-008 review are still outstanding. GAP-01 remains **IN PROGRESS — NOT ACCEPTANCE-COMPLETE** until both inventories are fully reconciled and the exact final head passes H2, MySQL 8.4, frontend/build, browser E2E and backup/restore verification.


## 124. INV-SVC-008 platform subscription method-evidence continuation — 2026-12-10

- Added a dedicated structural gate for all eight public `TenantSubscriptionServiceImpl` methods. It maps each method to the exact vendor-actor or missing-platform-grant denial test, checks the linked 403 and no-collaborator assertions, and verifies the per-method crosswalk/evidence links.
- The gate also pins stale-version transition failure to no event write and confirms mock-invoice detail lookup is constrained by the persisted subscription ID and tenant ID.
- Combined with the preceding warehouse-transfer selector increment, the persisted runtime manifest now contains 190 scenarios and 47 actor profiles; the 285 controller operation policies are unchanged. The warehouse transfer row now enumerates all 12 new scenario IDs and uses the correct same-tenant other-branch profile for the unrelated selector denial.
- This closes one eight-method INV-SVC-008 evidence group and corrects the runtime matrix evidence metadata. It does not close the remaining public-method groups, the exhaustive INV-SVC-007 resource/selector/operation/lifecycle cross-product or GAP-01. Acceptance remains **IN PROGRESS — NOT ACCEPTANCE-COMPLETE**.


## 125. GAP-01 CI fixture and evidence-index reconciliation — 2026-12-10

- The first validation of the warehouse-transfer lifecycle increment exposed a test-fixture bind-order error in the employee_role_assignments insert: branch ID and username were supplied in the reverse order. Corrected the test arguments to match the declared SQL column order; no production authorization or inventory code was changed.
- The same workflow also identified that the new warehouse lifecycle method reference had been added to the §9 service inventory but not mirrored in evidence set EVID-062. Reconciled that reference. Updated the platform-subscription method-evidence gate into EVID-085 and corrected the actor-profile total to the actual runtime JSON count (47).
- The H2 and MySQL runs for the earlier commit failed on the fixture error and evidence index. The corrected changes require a fresh exact-head workflow before their evidence is treated as passing.
- GAP-01, INV-SVC-007 and INV-SVC-008 remain IN PROGRESS — NOT ACCEPTANCE-COMPLETE.


## 126. GAP-01 subscription method-gate compile correction — 2026-12-10

- The first build of the new subscription method-evidence gate caught an undeclared local gate-reference identifier. Added the exact `ServiceBoundaryMethodInventoryTest#tenantSubscriptionServiceMethodsPairPlatformPermissionDenialsAndTenantScopedReads` reference to the test method.
- This is a test compile correction only; it does not change the eight method policies, permissions, tenant scope, subscription state transitions, API, or persistence.
- The latest full workflow must pass before the new method evidence is counted as verified. GAP-01 / INV-SVC-007 / INV-SVC-008 remain IN PROGRESS.


## 127. INV-SVC-008 TenantService method-level caller and denial continuation — 2026-12-10

- Added a structural evidence gate for all 15 public `TenantService` methods. It ties every method row to exact test bodies for direct platform-grant denial, selected online seller/publication, Platform Configuration and Platform Admin delegation, active-tenant identity revalidation, tenant lifecycle locking and the SLA scheduled worker.
- The gate checks the matching source-backed trust classification and the test evidence links in the GAP-01 method crosswalk; the five directly protected administrative methods must retain their no-repository/no-sequence denial assertions.
- Linked the gate into all 15 method rows, `EVID-087` and the §9 service inventory. No application source or production behavior was changed.
- INV-SVC-007 and INV-SVC-008 remain IN PROGRESS — the remaining public method groups and exhaustive protected resource selector/operation/lifecycle cross-product are still required for GAP-01 acceptance.


## 128. TenantService direct-denial assertions tightened — 2026-12-10

- Tightened the TenantService direct service denial test cases so every protected platform mutation and platform directory/analytics read asserts exact HTTP 403 before repository/sequence interactions.
- Updated the 15-method structural gate to require the exact 403 evidence for the six protected operations grouped across the service-boundary tests.
- No production code or permission policy changed. GAP-01 acceptance remains in progress.


## 129. TenantService direct-denial fixture actor-context strengthening — 2026-12-10

- Explicitly marked the shared TenantService direct-denial test principal as a Vendor actor while retaining its POS_VIEW grant. The evidence gate requires that Vendor marker together with HTTP 403 and no repository/sequence interaction.
- This narrows the test to the intended actor domain without changing any production identity, Platform grant or business rule.


## 130. INV-SVC-008 MembershipService five-method caller and provisioning gate — 2026-12-10

- Added a method-specific evidence guard for all five public MembershipService methods. It reconciles identity resolution, permission-bearing membership access, `hasMembership`, the currently unused `require` port, and initial Vendor Admin provisioning with the source-backed production caller inventory.
- The direct provisioning denial remains an explicit Vendor actor 403 before all membership/tenant/JDBC/entitlement collaborators. Trusted ports retain exact caller sets; no public or unreviewed consumer is introduced.
- Updated all five crosswalk rows, `EVID-063` and the §9 service inventory. No production source or permission behavior changed.
- INV-SVC-007/008 and GAP-01 remain IN PROGRESS pending the remaining 409-method method-specific review and full persisted resource/selector/operation/lifecycle matrix.


## 131. MembershipService caller-gate source-pattern correction — 2026-12-10

- Tightened the MembershipService method gate to match the literal source-scanned invocation patterns and the zero-caller `require` assertion without depending on mismatched Java escape levels.
- Retained the method-specific caller file expectations and the direct Vendor-actor provisioning 403/no-side-effect check. No application code, membership resolver contract, tenant entitlement or permission behavior changed.


## 133. TenantService public projection classification correction — 2026-12-10

- The TenantService evidence gate now requires an explicit Vendor actor, exact HTTP 403 and no repository/sequence side effects only for the two checked-in direct platform-denial test bodies. Public selected-seller projections continue to be evaluated through their own filtered-public caller evidence.
- The current MembershipService method gate already contains its corrected caller-pattern and zero-caller checks; this commit leaves that gate unchanged.
- The prior H2 run failed only the new TenantService classification assertion; production authorization and application source were not changed. A fresh exact-head workflow is required to verify the corrected gate.
- INV-SVC-007, INV-SVC-008 and GAP-01 remain IN PROGRESS — NOT ACCEPTANCE-COMPLETE.


## 135. TenantService selected-seller and worker-positive evidence gate correction — 2026-12-10

- The TenantService method gate now checks the selected-seller, no-selected/inactive seller and active-vendor enumeration test bodies through their actual positive/negative result assertions. It no longer incorrectly requires the source-callsite scanning helper in those direct behavioral tests.
- Caller-source pattern checks remain for the TenantLifecycle and Service SLA trusted-caller inventory tests; protected operations still require exact Vendor actor 403/no-side-effect evidence.
- The H2 run identified only this test-evidence scope mismatch; no production source or permissions were modified. A new exact-head run is required.


## 136. TenantService selected-seller projection evidence-index CI correction — 2026-12-10

- Investigated failed full workflow run [#48487486103](https://github.com/rambrij/solar-energy-platform/actions/runs/48487486103) on commit `1aa5136bcc7520f7ef06ee47b8f2eef6438713ce`.
- Both H2 and MySQL 8.4 failed the same structural evidence assertion: the `TenantService#allowsOnline` crosswalk did not list the already-implemented `TenantServiceDirectoryValidationTest#publicShoppingIsUnavailableWhenNoSellerIsSelectedOrTheSelectedTenantIsInactive` test.
- Added that checked-in test reference to the `GAP-01_AUTHORIZATION_MATRIX.md` method crosswalk and `SERVICE_BOUNDARY_AUTHORIZATION_INVENTORY.md` component evidence row. The fail-closed selected-seller behavior itself was already tested; this change aligns the evidence index with the required per-method caller classification.
- No production Java, permission grants, marketplace seller-selection rules, tenant/branch isolation, routes, schema or business behavior changed. GAP-01 and INV-SVC-007/008 remain IN PROGRESS until the exact-head full validation and remaining acceptance cross-products are complete.


## 137. TenantService selected-seller evidence crosswalk and EVID-087 reconciliation — 2026-12-10

- H2 workflow run [#48499293719](https://github.com/rambrij/solar-energy-platform/actions/runs/48499293719) identified two remaining evidence-index failures after the initial no-seller test reference correction.
- Updated `TenantService#selectedOnlineVendor` as well as `TenantService#allowsOnline` to reference `TenantServiceDirectoryValidationTest#publicShoppingIsUnavailableWhenNoSellerIsSelectedOrTheSelectedTenantIsInactive`. The test exercises both no configured seller and an inactive selected tenant.
- Updated `EVID-087` to mirror the same checked-in test anchor and keep the evidence-set/index structural invariant consistent.
- The latest H2 result contained 1,372 tests with two failures, both limited to these structural evidence references in `ServiceBoundaryMethodInventoryTest`; frontend tests and build passed. MySQL validation for the prior head was still running when this correction was prepared.
- No production Java, actor resolution, permission grants, tenant/branch policy, selected-seller behavior, routes, schema or migrations changed. GAP-01 and INV-SVC-007/008 remain IN PROGRESS until the corrected exact-head full workflow succeeds and remaining acceptance matrices are closed.

## 138. INV-SVC-008 Marketplace, solar-package and site-survey method-evidence continuation — 2026-12-10

- Added a MarketplaceEnquiryService structural gate for all eight public method entries (including both `leads` overloads). It ties consent and delegated-customer flows, customer/vendor actor denial, LEAD_VIEW/LEAD_ASSIGN/LEAD_UPDATE denials, authenticated-tenant inbox reads, same-role assigned-lead selectors and cross-vendor customer request/survey ownership to exact test bodies.
- Added a SolarPackageService gate for all seven method entries. It binds vendor PRODUCT_VIEW/PRODUCT_CREATE/PRODUCT_UPDATE denials, platform-selected seller checks, checkout/payment trusted-caller order scope and persisted Vendor A/Vendor B package list/foreign-ID update isolation.
- Added a VendorSiteSurveyService gate for all three method entries. It binds customer and missing-LEAD_VIEW denials, tenant/assignment-filtered list, employee/manager lead ownership, missing-LEAD_UPDATE denials and persisted same-role survey-assignment visibility.
- The GAP-01 crosswalk still reconciles all 409 public methods; the new gate anchors are mirrored in their evidence rows and the §9 service inventory. The test-reference summary is updated to 438 distinct `Test#method` references across 104 checked-in test classes.
- These are method-evidence and bounded persisted-selector increments only; no production authorization code, role grant, tenant/branch boundary, route, API, schema or business workflow changed. INV-SVC-008 remains open for the remaining methods and behavioral/caller review. INV-SVC-007 remains open for the exhaustive actor × role × tenant × branch × assigned-resource × operation × lifecycle selector cross-product. GAP-01 remains **IN PROGRESS — NOT ACCEPTANCE-COMPLETE** pending both criteria and exact-head full CI.

## 139. CatalogService 19-method public and trusted caller evidence continuation — 2026-12-10

- Added a method-specific structural evidence gate for all 19 public CatalogService methods. It binds selected-seller public catalogue reads, ProductDetailService projections, cart stock checks, tenant-bearing internal lookups, POS stock scope, checkout/quotation locks and manual tender-review locks to their exact checked-in caller and denial tests.
- The gate reconciles all 19 rows with the §9 inventory and EVID-011, and confirms no method row has been silently dropped by the strict matrix parser. The 90 evidence rows now carry 461 distinct `Test#method` anchors across 104 checked-in test classes.
- No production authorization code, public seller selection, permission grant, tenant/branch boundary, POS/payment workflow, route, schema or business rule changed.
- INV-SVC-008 remains open pending the remaining method groups and their behavioral/caller review. INV-SVC-007 remains open pending the full persisted role × tenant × branch × assigned-resource × operation × lifecycle cross-product. GAP-01 remains **IN PROGRESS — NOT ACCEPTANCE-COMPLETE**.


## 140. INV-SVC-008 customer email-verification trusted-caller continuation — 2026-12-14

- Added executable sole-consumer/call-site proof for the three public CustomerEmailVerificationService methods, pinning them to AuthenticationService and the existing permitAll authentication routes.
- Added negative-path tests for invalid registration identities, malformed verification tokens, and resend eligibility; exact evidence is linked in the maintained service inventory and GAP-01 authorization matrix.
- This is a bounded assurance increment, not a production behavior change. The complete INV-SVC-007 persisted selector cross-product and remaining INV-SVC-008 method-by-method review remain open. GAP-01 remains IN PROGRESS — NOT ACCEPTANCE-COMPLETE.

## 141. INV-SVC-008 JWT codec trusted-caller continuation — 2026-12-14

- Added source scans that pin JWT decoding to the Spring Security resource-server filter chain and JWT issuance to the authenticated session factory.
- Added a method-level crosswalk gate for both JwtService methods and corrected the customer email-verification evidence-cell placement in the authorization matrix.
- Existing JWT behavior tests cover vendor tenant/membership claims, customer/platform scope separation, malformed actor scopes, tampering and production signing-key requirements.
- This closes only the trusted-caller classification slice for these two JWT infrastructure methods. GAP-01 remains IN PROGRESS — NOT ACCEPTANCE-COMPLETE pending the exhaustive INV-SVC-007 persisted selector matrix and all remaining INV-SVC-008 method reviews.


## 142. INV-SVC-008 POS customer-association method/caller continuation — 2026-12-14

- Added source-backed sole-caller and Spring consumer proof for CustomerAssociationService.create, preview and approve, linked to the exact cashier/customer routes.
- Added a structural method-evidence crosswalk gate for the three methods, tied to their direct 403/no-side-effect and challenge lifecycle tests.
- No production behavior or permission policy changed. INV-SVC-007's exhaustive persisted resource/selector cross-product and the remaining INV-SVC-008 public method reviews remain open. GAP-01 remains IN PROGRESS — NOT ACCEPTANCE-COMPLETE.


## 143. INV-SVC-008 POS tender-review trusted orchestrator continuation — 2026-12-14

- Added source-backed sole-consumer and route-grant evidence for TenderReviewService.review.
- Verified the orchestrator does not replace payment-service authorization: it records/verifies evidence first, returns non-confirmed states without finalization, and propagates denial before finalizeVerified.
- Linked the direct denial/no-finalization and committed-evidence retry behavior to the method inventory and EVID-051. No production behavior changed. GAP-01 remains IN PROGRESS — NOT ACCEPTANCE-COMPLETE.


## 144. GAP-01 service/evidence crosswalk parity correction — 2026-12-14

- Reconciled the CustomerAssociationService and JwtService component summaries with their EVID-039 and EVID-057 method evidence sets. The component inventory now retains every behavior-test and trusted-caller anchor instead of replacing prior anchors with only the newest structural gate.
- No production Java, permission, API, tenant boundary, migration or business behavior changed. GAP-01 remains IN PROGRESS — NOT ACCEPTANCE-COMPLETE; exhaustive INV-SVC-007 persisted selector coverage and the remaining INV-SVC-008 method reviews are still open.

## 145. INV-SVC-008 vendor customer purchase-history trusted-caller continuation — 2026-12-14

- Added executable sole-caller/consumer proof for VendorCustomerPurchaseHistoryService.forRelationship, confirming the controller's dual relationship-view/report permission gate and the CRM adapter's repeated tenant/permission checks.
- Added malformed relationship-selector no-collaborator coverage and linked it with the existing direct-denial and positive tenant/customer/payment/invoice projection tests.
- No production behavior or authorization policy changed. The exhaustive INV-SVC-007 selector cross-product and remaining INV-SVC-008 method review remain open; GAP-01 remains IN PROGRESS — NOT ACCEPTANCE-COMPLETE.

## 146. INV-SVC-008 POS draft recovery and customer receipt caller continuation — 2026-12-14

- Added executable sole-caller/controller source proof for the POS and customer draft-recovery methods and customer receipt read/copy methods.
- Linked the four service methods to their direct actor, register/session, ownership, invalid-reference and audit behavior tests through the central evidence gate.
- No production behavior changed. GAP-01 remains IN PROGRESS — NOT ACCEPTANCE-COMPLETE pending the full persisted selector cross-product and remaining method reviews.


## 147. INV-SVC-007 persisted POS drawer and shift-review resource selectors — 2026-12-14

- Added a database-backed runtime authorization test for POS cash movement, drawer reconciliation, shift close and independent variance review using persisted vendor roles and employee/register assignments.
- The scenario distinguishes exact-register reviewer, same-role wrong-register peer, same-tenant other-branch reviewer and unassigned peer. It also proves self-review denial, live role revocation and register revocation against the same bearer, one committed approval, and an idempotent cash-in retry after close.
- Mirrored the new test anchor into the PosService §9 inventory, EVID-074 and all 32 PosService method crosswalk rows; added one explicit INV-SVC-007 persisted-selector ledger row. No production behavior or permission grant changed.
- This is one bounded persisted slice, not the complete selector cross-product. INV-SVC-007 and INV-SVC-008 remain open and GAP-01 remains **IN PROGRESS — NOT ACCEPTANCE-COMPLETE**.


## 148. Cash drawer projection public-method evidence — 2026-12-14

- Expanded the `CashDrawerProjection#record` evidence set with malformed-event rejection, the MySQL-backed partial-cash/drawer idempotency journey, and a structural source-order check for both cash-tender publishers.
- The source check requires outlet/operation authorization and customer-order ownership before cash tender event publication, preserves the mandatory caller transaction, and links the same evidence set from §9, EVID-003 and the method row.
- No production code, POS permissions, drawer formula, tenant/branch scope or cash acceptance behavior changed. This closes only a bounded INV-SVC-008 method-evidence slice; the remaining public-method reviews, INV-SVC-007 selector cross-product and GAP-01 acceptance remain **IN PROGRESS — NOT ACCEPTANCE-COMPLETE**.


## 149. POS provider-reconciliation assigned-register revocation evidence — 2026-12-15

- Added `PosTest#providerReconciliationRejectsRevokedOriginalRegisterBeforeProviderLookup` for `PaymentCheckoutService#reconcileProvider`: the original cashier retains a second same-branch till but loses the assignment to the register attached to the draft's session.
- The provider-reconciliation endpoint returns a non-disclosing 404 before the verifier can be reached. The terminal tender remains pending with its original safe reference, review/evidence fields remain empty, the order stays DRAFT, and no reconciliation audit or inventory-ledger mutation occurs.
- Updated the active GAP-01 summary to the current 91-component / 412-method inventory. Earlier dated 90/409 counts remain historical snapshots.
- This is one bounded assigned-register lifecycle proof. INV-SVC-007's exhaustive persisted selector cross-product and INV-SVC-008's complete method-by-method assertion/caller review remain **IN PROGRESS — NOT ACCEPTANCE-COMPLETE**.


## 150. Terminal provider verifier fails before gateway access when reference is missing — 2026-12-15

- Corrected the terminal verifier order: validate that the attempt is unresolved and has its original provider reference before discovering or calling a gateway.
- The pre-existing regression test `PosTerminalPaymentVerifierTest#missingProviderAndMissingReferenceFailClosed` showed the verifier had called `providerKey()` even on a missing-reference attempt. The source-order gate now prevents that interaction and preserves 503 for a valid-reference attempt when no provider is configured.
- Corrected the terminal credential test's review projection to preserve the original safe terminal reference while continuing to assert that evidence and review reason are empty.
- This changes only fail-closed ordering and test assertions; it does not change permissions, tenant/branch scope or payment state transitions. GAP-01 remains **IN PROGRESS — NOT ACCEPTANCE-COMPLETE**.

## 151. POS split-tender refund and terminal-refund authorization regression — 2026-12-15

- Extended `PosTest#originalTenderRefundSimulationIsBoundToConfirmedTenderAndDoesNotDebitCash` to cover both single-tender UPI/card simulations and split cash+UPI/cash+card cases. For split sales, both refund preview and refund execution (using a deliberately fabricated quote hash) must fail with non-disclosing 404; no `pos_cash_refunds` row is written, the original order remains PAID, and the refund drawer remains unchanged.
- Added `CashRefundServiceAuthorizationBoundaryTest#originalTerminalRefundRequiresManualVerificationGrantBeforeAnyRefundSideEffect`: base refund grants alone cannot invoke original-terminal refund preview or execution; the distinct `POS_TENDER_MANUAL_VERIFY` permission is required before locks, resource reads or repository/audit collaborators.
- Updated the POS acceptance traceability, the GAP-01 method/evidence crosswalk and the detailed service-boundary policy inventory. Split-tender refunds remain explicitly unsupported; no allocation or settlement behavior was added.
- Extended the connected POS cashier browser journey with WCAG 2.2 AA axe scans and horizontal-overflow assertions for the current-sale view at 390/768/1280 px and the issued receipt at 390/1280 px.
- No production service behavior, permission grant, payment adapter, WhatsApp adapter, database schema or migration changed. Customer purchase/subscription payments and WhatsApp remain mock-only; split refunds remain blocked.
- GAP-01 remains **IN PROGRESS — NOT ACCEPTANCE-COMPLETE**; these tests close only the named direct-denial and POS evidence slices. The complete persisted actor/resource selector cross-product, remaining public-method evidence, accessibility manual review and external tax/provider approval gates remain open.
- Exact-head CI verification is pending for the resulting feature-branch commit; no functionality is marked complete until the H2, MySQL 8.4, frontend/build and browser E2E jobs succeed.


## 152. POS tablet layout and persisted refund-permission evidence — 2026-12-15

- The failed Playwright run identified the tablet current-sale root cause at 768 px: the more-specific desktop `.pos-workspace .checkout-grid` rule retained a 380 px second-column minimum, overriding an earlier tablet single-column rule. This left the current-sale region too narrow for the three cash shortcuts.
- Corrected `frontend/src/style.css` with a later `@media (max-width: 800px)` override for `.pos-workspace .checkout-grid`. The current-sale scan then passed across the run's browser projects, while the expanded receipt scan identified a distinct contrast defect in its eyebrow label: `#6a7f92` on white measured 4.14:1. A receipt-scoped `.sale-receipt .eyebrow { color:var(--muted) }` rule corrects the text contrast without altering unrelated eyebrow styling. The strict WCAG 2.2 AA and no-overflow checks remain enabled.
- Added `PosTest#persistedSupervisorNeedsSeparateManualVerificationGrantForOriginalTenderRefund` for CARD and UPI to prove the persisted supervisor role retains `POS_REFUND_VIEW`, `POS_REFUND_APPROVE` and `POS_REFUND_CASH_RECORD`, but cannot preview or execute an original-tender refund after losing `POS_TENDER_MANUAL_VERIFY`. The test asserts exact 403, no refund rows/events, unchanged PAID order and unchanged drawer cash.
- The receipt scan now covers 390/768/1280 px. Updated the GAP-01 method/evidence crosswalk, detailed service-boundary inventory, POS traceability and POS status note.
- No production payment/refund logic, permission grants, database schema or Flyway migrations changed; split-tender refunds remain blocked.
- GAP-01 remains **IN PROGRESS — NOT ACCEPTANCE-COMPLETE**. The full INV-SVC-007 persisted selector cross-product and remaining INV-SVC-008 public/trusted-caller method review are still required. GAP-02 remains accepted for the unchanged schema. GAP-03/04/05/10 remain approval-gated; GAP-06 requires repository administrator access; GAP-07 still requires manual keyboard/screen-reader review; GAP-08 still requires staging load and production DR evidence; GAP-09 remains a product-scope decision.
- Exact-head H2, MySQL 8.4, frontend/build and browser validation of this complete next increment are required before it can be treated as accepted.


## 153. Releases A–D and POS exact-head review — 2026-12-15

**Reviewed base:** `feat/releases-a-d-pos-acceptance-hardening-20261215` at `f514f14577ef58276f879f421eaee32026573c52`.  
**Destination requested:** existing `feature/releases-a-d-pos-acceptance` (fast-forward only; no new branch).  
**Business source SHA:** `65aaa1ef3a6a2c8ea5de88e33879d38966db472d`.  
**SRS/HLD source SHA:** `c8c6556748edf0799e5547c090af0e1675ba8db9`.

### Repository inventory and implementation coverage

The current tree contains 1,065 tracked blobs: 432 backend production Java files, 247 backend Java test files, 210 frontend TypeScript/TSX files, 91 frontend unit/component test files, 11 Playwright specs, one CI workflow, and ten Flyway SQL migrations (V1–V10). The existing modular monolith already contains substantial Release A foundation and identity/RBAC/tenant enforcement; Release B selected-storefront, catalog, customer identity/CRM and solar-package journeys; Release C cart/checkout/orders, POS, payments abstraction, receipts/returns and shared inventory; and Release D SaaS subscription lifecycle, fulfilment, shipment, installation, warranty, service, reporting and audit. Existing implementations were reused; this review did not find evidence supporting a replacement architecture or duplicate service layer.

### Current evidence and acceptance status

- **GAP-01 / INV-SVC-007 / INV-SVC-008 — OPEN:** 91 managed components and 412 public method entries are inventoried. Latest runtime evidence passed 216/216 declared actor scenarios, 265 anonymous-route checks, 264 missing-permission checks and 144 persisted-actor endpoint checks; the report lists zero protected routes lacking persisted-actor authorization evidence. This still does not prove every role × actor × tenant × branch × assigned-resource × selector × operation × lifecycle combination or direct-denial/no-side-effect behavior for every remaining method. Do not mark GAP-01 complete.
- **GAP-02 — ACCEPTED for the current tenant-ownership schema evidence:** 225 composite-FK edges across 97 tenant-owned child tables and 850 source-linked DML references are covered by the recorded persistence evidence. No schema or migration was changed in this increment; rerun the ownership ledger if a future FK/schema change occurs.
- **GAP-03 / GAP-04 — APPROVAL/RELEASE-E GATES:** no concrete vendor-direct live PSP connector, provider-backed merchant verification flow or live platform subscription processor is activated. Payment remains mock-only as requested; mock mode is guarded to explicit local/test profiles and the normal application default is disabled. With no concrete gateway connector, live payment fails closed.
- **GAP-05 — APPROVAL/RELEASE-E GATE:** WhatsApp/SMS delivery remains mock-only; the mock provider is guarded to local/test profiles. No real WhatsApp provider is introduced.
- **GAP-06 — REPOSITORY GOVERNANCE:** the reviewed branch metadata reports branch protection disabled. Enabling required checks/rulesets is a repository settings action and remains outstanding; source code cannot certify it.
- **GAP-07 — PARTIAL:** automated axe-core WCAG 2.2 A/AA and no-overflow checks now cover the customer/vendor/POS/platform route matrix at 390/768/1280 px; keyboard coverage includes vendor product/employee forms, a POS session-to-receipt workflow and mobile drawer focus trapping. The new exact-head CI run is required to validate this increment. Manual keyboard and screen-reader review plus Product/QA sign-off remain outstanding.
- **GAP-08 — PARTIAL:** the workflow's MySQL 8.4 backup/restore verification passed (132 tables). Load/performance, production RPO/RTO, availability and production recovery rehearsal remain unverified.
- **GAP-09 — POLICY-DEPENDENT:** paid-sale void/reversal and above-cap discount exception handling remain fail-closed pending approved financial/document/stock policy. Split-tender refund allocation remains deliberately blocked per the current instruction; do not implement it.
- **GAP-10 — EXTERNAL APPROVAL GATE:** statutory tax invoice/credit-note rules, buyer-data retention, provider eligibility and payment/legal/commercial approvals must be supplied by qualified owners. The application must not guess these rules.

### Exact-head CI evidence

GitHub Actions [run #49552957904](https://github.com/rambrij/solar-energy-platform/actions/runs/49552957904) validated this exact base SHA on 2026-12-15; all four jobs succeeded:
- H2 backend: 1,467 tests, 0 failures/errors, 13 skipped.
- MySQL 8.4 backend: 1,467 tests, 0 failures/errors/skips.
- Frontend: 91 test files passed; production TypeScript/Vite build passed.
- Browser E2E: 184 Playwright executions passed across Chromium, Firefox, WebKit and mobile Chromium.
- MySQL backup/restore: PASS; 132 tables.
- Runtime authorization report: 216/216 actor scenarios, 265 anonymous-route checks, 264 missing-permission checks and 144 persisted-actor endpoint checks passed; zero protected routes were reported without persisted-actor authorization evidence.

No local clone/build is claimed: the container could not resolve github.com. The validation above is from the successful hosted GitHub Actions run and applies only to `f514f14577ef58276f879f421eaee32026573c52`. The requirements and SRS/HLD source documents were not modified. The latest commit does not certify all Release A–D acceptance: open items above remain blockers or external gates.


## 154. GAP-07 responsive route matrix and keyboard POS journey — 2026-12-15

- Expanded the accessibility route/state scans so the complete listed customer and vendor route sets, customer/vendor core screens, cashier session selection and Platform Administration run axe-core WCAG 2.2 A/AA plus horizontal-overflow checks at 390×844, 768×1024 and 1280×900. Tablet coverage is no longer limited to a small route subset.
- Added a Chromium Playwright keyboard-only POS journey using seeded non-production data: the mobile workspace drawer is opened, focus-contained, wrapped in both directions and dismissed with Escape; an assigned register is resumed; a product is scanned; the cashier navigates by keyboard to Current Bill; cash is entered; the sale is completed; and the receipt is checked. The session, catalogue, bill and receipt states are scanned at all three breakpoints.
- Updated docs/accessibility/GAP-07_MANUAL_REVIEW.md to map the automated coverage while retaining the human review and sign-off as OPEN. Automated results are not represented as NVDA/VoiceOver evidence.
- No production UI component, authorization rule, role grant, tenant/vendor boundary, business workflow, API contract, database schema or migration changed. Existing single-vendor and POS cashier/session behavior is preserved.
- GAP-07 remains **PARTIAL** until the exact-head CI checks pass and Product/QA approve the route inventory and record manual keyboard and screen-reader evidence with named reviewers.


## 155. Commercial MVP delivery branch and Browser E2E CI opt-in — 2026-12-16

- Created `feature/commercial-mvp-pos-implementation` from `develop` at `a9f2118fb15695ef6cd9910270aa7cf7f7e7353f`; no change was made directly to `develop`.
- Read both Version 2.0 source-of-truth documents in full. The approved business and technical requirements remain unchanged; current implementation/evidence disposition is consolidated in [COMMERCIAL_MVP_RELEASE_STATUS_2026-12-16.md](COMMERCIAL_MVP_RELEASE_STATUS_2026-12-16.md).
- Updated `.github/workflows/pos-tests.yml` so Browser E2E is opt-in only when repository Actions variable `RUN_BROWSER_E2E` equals `true`. The browser job, Playwright source/configuration/dependencies, disposable MySQL 8.4 stack and artifacts/cleanup remain intact. Backend H2, MySQL 8.4 and frontend jobs remain enabled.
- Current Browser E2E disposition is **PENDING / NOT EXECUTED**; no E2E-dependent criteria are certified by a skipped job. Older exact-head results remain tied to their original SHA.
- Existing feature modules are extensive and source review confirms server-side selected-vendor validation, local/test-only mock payment policy, local/test-only mock messaging policy, shared POS/order/inventory services and blocked split-tender refund behavior. No duplicate ledger or additional commercial ownership is introduced.
- GAP-01 remains **OPEN**, GAP-07 **PARTIAL**, GAP-08 **PARTIAL**, GAP-09 **POLICY-DEPENDENT / BLOCKED**, GAP-10 **EXTERNAL APPROVAL GATE**, and GAP-06 requires repository-administrator action. No acceptance status is upgraded based solely on code presence or documentation.
- A full local test run was not possible in this execution environment because GitHub could not be resolved for cloning. Candidate H2/MySQL/frontend conclusions must be read from Actions for the resulting commit; Browser E2E stays pending until explicitly enabled.


## 156. POS catalogue availability with authorised multiple tills — 2026-12-16

- Reviewed the existing multi-register workflow and found a functional contradiction: `PosService.open` permits a second assigned register when the persisted role grants `POS_SESSION_OPEN_MULTIPLE`, but `requireOpenPosScope` denied the branch-level catalogue whenever more than one assigned OPEN session existed.
- Changed only the catalogue-read precondition from exactly one OPEN session to at least one OPEN session; the query remains tenant/branch/cashier scoped and joins active employee-register assignments. Explicit session commands continue to authorize the session ID and current state separately.
- Added `PosServiceBoundaryTest#branchCatalogueReadAcceptsMoreThanOneAssignedOpenRegister` and `#branchCatalogueReadStillRequiresAtLeastOneAssignedOpenRegister`: a two-session branch catalogue read succeeds, while the zero-session path returns 403 before the product catalogue projection. The existing persisted `PosTest#concurrentDifferentRegisterOpensRequireTheMultiRegisterGrant` still verifies the multi-register permission denial.
- No permissions were broadened, no migrations added, and no payment/refund/financial behavior changed. This resolves one in-scope POS usability gap without changing the approved multi-register business rule.
- GAP-01 remains **OPEN**: the full persisted actor/resource cross-product and remaining method-level direct-denial/trusted-caller evidence are not completed. Browser E2E remains **PENDING / NOT EXECUTED** under the CI opt-in restriction.


## 157. Live paged POS catalogue supports authorised multiple tills — 2026-12-16

- A second exact-one predicate was found in `InventoryService.requireCurrentOpenSession`, which is called by the live POS catalogue's `requirePosStockScope` and `atBranchForPos` paths. The main retail POS UI uses `GET /api/v1/vendor/pos/catalogue`, so fixing only the retained `/vendor/pos/products` endpoint did not resolve the live paged catalogue regression.
- Changed the helper to require at least one assignment-qualified OPEN register session for branch-level catalogue/stock reads. It continues to validate the server-derived tenant and branch, `POS_VIEW`, active register assignment and designated POS stock location.
- Added `InventoryServiceAuthorizationBoundaryTest#posCatalogueStockScopeAllowsMultipleAssignedOpenRegisterSessions` and `#posCatalogueStockScopeStillRejectsWhenNoAssignedOpenSessionExists`, covering multi-session success and empty-session 403 before stock quantity reads.
- The exact session-ID path `requireOwnerOpenSession` is unchanged and still requires one matching OPEN session with the right cashier/register assignment for a particular order. No session ownership, tenant isolation, permission or financial policy was relaxed.
- Combined with section 156, both the retained POS product-read path and current paged catalogue path now support the already-authorised multi-register workflow. GAP-01 remains **OPEN** and Browser E2E remains **PENDING / NOT EXECUTED**.


## 158. Persisted POS multi-register operation-grant and catalogue lifecycle — 2026-12-16

- Added persisted HTTP evidence for the independent `POS_SESSION_OPEN_MULTIPLE` rule: the second assigned-register POST is denied before session/audit side effects when the grant is absent, and succeeds only after the grant is persisted.
- The same cashier's two assignment-qualified OPEN sessions retain access to the live paged POS catalogue with membership-derived branch quantity; a same-role peer without an active register assignment remains denied.
- Added two actor profiles and four runtime authorization scenarios, plus service-boundary and POS acceptance traceability links. Production code, permissions, route definitions, schema and financial policies are unchanged.
- This is one bounded INV-SVC-007 slice only. GAP-01 remains **OPEN / NOT ACCEPTANCE-COMPLETE**; INV-SVC-008 remaining method proof, Browser E2E, manual accessibility and external approval gates remain open.

## Supplier and purchase-order management — feature branch

**Scope:** `feature/commercial-mvp-pos-implementation`; `develop` remains unchanged. The canonical role matrix already authorizes supplier master maintenance by Vendor Admin/Inventory Manager, PO preparation/submission/receipt by Inventory Manager, and independent PO approval/ordering/cancellation by Operations Manager; no new role family is required.

| Acceptance area | Implementation state | Evidence / remaining verification |
|---|---|---|
| Supplier master, search/status/pagination, controlled edits and SKU mapping | Implemented | V10 schema; ProcurementController/ProcurementService; SupplierManagement.tsx; H2 lifecycle and frontend tests |
| Tenant/branch-scoped supplier, PO, product and warehouse selectors | Implemented; exact-head CI pending | AuthorizationContext-derived identity; static tenant/branch-qualified SQL; V10 composite FKs; H2 selector/isolation tests; P202 MySQL composite-key assertions |
| Persisted permissions and standard role grants | Implemented; exact-head CI pending | Approved SRS/HLD permission IDs; StandardRoleTemplates; V10 Vendor Admin grants; local/demo role snapshot parity; runtime endpoint matrix and direct service/controller denial tests |
| PO lifecycle, maker-checker, optimistic version and cancellation boundary | Implemented on H2; MySQL service lifecycle remains open | Version-checked transitions; creator/submitter self-approval denial; cancellation only before Ordered; ProcurementServiceLifecycleTest |
| Receipt-only inventory mutation, partial receipt, replay and over-receipt rejection | Implemented on H2; concurrency test pending execution | Existing StockReceivingService and WarehouseInventoryService adapter; immutable PO receipt allocations; partial/final receipt, idempotency and over-receipt tests; new two-transaction same-version receipt race test |
| Serial-tracked receipts | Existing policy reused; PO-specific serial acceptance remains to verify | Existing ProductSerialTrackingPolicy and serial-asset receipt model remain authoritative; PO serial-number integration coverage is not yet complete |
| Batch/lot-tracked receipts | Not implemented — explicit blocker | The inspected baseline has no distinct batch/lot aggregate or validation service. Do not add a parallel batch model; obtain approved scope clarification or implement against an approved shared inventory batch domain. |
| Frontend permissions, forms, lifecycle actions and responsive tables | Implemented; exact-head CI pending | SupplierManagement.tsx, PurchaseOrderManagement.tsx and ProcurementManagement.test.tsx; hidden-until-action forms and registry-backed permissions |
| MySQL 8.4 procurement verification | Partial | P202MysqlPersistenceIntegrationTest checks V10 migration, tenant-owned tables, tenant-leading indexes, unique idempotency keys and supplier/PO composite foreign keys. A full MySQL service-level PO lifecycle, receipt, direct-denial and concurrent-receipt suite is still required. |
| H2 + frontend tests/build + authorization registry | Exact-head CI pending | H2 lifecycle/authorization/concurrency tests; 579 frontend tests; production build and registry gate must pass on the final commit. Browser E2E remains opt-in and has not been run for this feature. |

Acceptance remains **OPEN / NOT COMPLETE** until exact-head H2 and MySQL 8.4 suites, frontend tests/build and authorization-registry validation pass, and the MySQL service-level lifecycle/receipt coverage and approved serial/batch scope are resolved. PO intent operations do not alter stock; only an accepted, authorized receipt delegates to the existing receiving service.

No supplier settlement, payouts, accounting entries, tax automation, supplier portal or live supplier integration is included.
