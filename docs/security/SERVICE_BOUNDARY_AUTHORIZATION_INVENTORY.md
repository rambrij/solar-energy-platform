> **Current feature-branch inventory with historical audit context.** The original P0-02 review and its 2026-11-22 workflow references are historical evidence from `feature/develop-authorization-gap-analysis`; current feature-branch increments are recorded in §10 and verified by the feature branch workflow. The inventory remains a partial audit until INV-SVC-007 and INV-SVC-008 are fully satisfied.

# P0-02 — Service-Boundary Authorization Inventory

**Branch:** feature/phase1-implementation-gap-analysis  
**Base:** reviewed develop line. This document is implementation evidence, not a certification that every method is complete.  
**Scope:** backend public application-service entry points and event/internal service paths reviewed for P0-02.

## 1. Executive summary

P0-01 inventory deliverables and the three resulting same-tenant FK protections are present. P0-02 has an established method-by-method service inventory, direct service guards across POS/customer/data-plane boundaries, a source-scanning regression that compares public methods on Spring `@Service` beans against §9, explicit trusted-caller evidence for scheduled/event/internal paths, and expanded deny-before-side-effect coverage.

This remains a **partial audit and implementation**, not a PASS for the P0-02 acceptance criterion. INV-SVC-007 and INV-SVC-008 remain P0 acceptance blockers: the full database-backed role × tenant × branch × resource matrix is not yet complete, and uniform direct-denial/no-side-effect evidence does not yet cover every remaining public business method. The current status is deliberately kept IN PROGRESS.

**Latest complete validation (2026-11-22):** Run [#45012573410](https://github.com/rambrij/solar-energy-platform/actions/runs/45012573410), commit `3e55e933a8308052a4e9cbff638ef79cfe63728e`, completed H2 (678 tests; 0 failures/errors; 12 skipped), MySQL 8.4 (678 tests; 0 failures/errors/skips), frontend tests/build, and the dedicated P0-02 service-boundary gate on both databases successfully. Browser E2E (Playwright / MySQL 8.4) subsequently completed successfully; all four jobs in this run are green.

The dedicated P0-02 gate was added in commit `e2d826cb3b4e40fe4067e8e5c197990446ef68a8` and validated by run #45012573410. Its test list was broadened in commit `6c4dee45c013a36fd9e19c6ef6b5c07ca5c06e3f` to include authentication/identity, platform MFA, tenant lifecycle/directory, branch provisioning, stock receiving, POS, reports/exports, receipts/recovery, customer history/receipt and catalogue/directory suites. Additional P0-02 negative persisted-actor probes were added through commits `2561d1e53a59afe9a22c9a954706c16640d1e3f5` and `6a9eec37914ce94d43ccaea0c76e43379cb8fb4a`, then corrected to exercise only GET resource selectors in `9aad645987efc455e70ad5e635894fa961d4d118`. **The dedicated P0-02 H2 and MySQL 8.4 steps both passed in run [#45015674296](https://github.com/rambrij/solar-energy-platform/actions/runs/45015674296) on commit `6b320811ef5983352ca36c15377cb003a6c8b46c`.** This run also includes the expanded focused `PosTest` selectors for order history, sales/refund reports, exports, return audit/queue, register/shift history, receipt PDF, non-selected public vendor URL denial and promotion audit. Other full backend suite/acceptance steps in that run were still running when checked. This validates the expanded P0-02 gate but does not close the exhaustive INV-SVC-007/008 criteria.

No frontend changes or schema migrations are part of P0-02.

## 2. Enforcement rules used

1. AuthorizationContext.current() is the server-side identity source. Tenant and branch are taken from resolved membership; client-supplied IDs are compared against this context and never establish authority.
2. Vendor operations require vendor membership, exact tenant/branch scope where relevant, actor identity matching, and the required permission.
3. Customer operations require an authenticated customer actor and bind the supplied username to that actor before resolving the global customer identity.
4. Platform operations use platform-only identity and the specific PLATFORM_* permission. Platform identity does not confer vendor membership.
5. Controller @PreAuthorize remains an early-rejection layer. Service checks protect direct invocation and non-HTTP callers.
6. Resource lookups continue to use scoped repository methods and generic 404 responses where cross-scope probes must not disclose resource existence.
7. Public marketplace/catalogue reads remain public by design; vendor identity is resolved through the public vendor slug and data remains published-only.
8. Event/projection and internal data-plane methods are not HTTP entry points. Their trust boundary must be established from their caller graph and transaction/event contract, not from public Java visibility alone.

## 3. Service boundary changes implemented

| Service / entry point | Required policy added or verified | Scope binding |
|---|---|---|
| CashierSalesService.report | POS_VIEW + POS_REPORT_VIEW + POS_CASHIER_REPORT_VIEW; @PreAuthorize and service guard | authenticated employee tenant/branch and actor |
| SalesReportService.report | POS_VIEW + POS_REPORT_VIEW; @PreAuthorize and service guard | authenticated employee tenant/branch and actor |
| VendorInvoiceRegisterService.list | INVOICE_VIEW; direct service guard | authenticated vendor tenant; no caller-supplied tenant or branch selector |
| OrderHistoryService.customer/customerDetail | CUSTOMER + customer actor binding | authenticated customer identity |
| OrderHistoryService.pos/posDetail | POS_VIEW + PosService.authorize | authenticated tenant/branch and actor |
| DraftRecoveryService.customer | CUSTOMER + customer actor binding | authenticated customer identity |
| DraftRecoveryService.pos | POS_VIEW + PosService.authorize | authenticated tenant/branch and cashier |
| OnlineReceiptService | class-level CUSTOMER policy and customer actor binding before lookup | authenticated customer identity and linked order |
| CustomerAssociationService.create | POS_SALE_CREATE + actor binding | authenticated tenant/branch/cashier |
| CustomerAccess.resolve/lock | isolated CUSTOMER actor and exact authenticated username; lock re-resolves the current customer and compares requested customer ID before row lock | authenticated customer identity only; Vendor, Platform and dual customer/vendor actors are rejected; Customer A cannot resolve/lock Customer B |
| CustomerAssociationService.preview/approve | CUSTOMER + customer actor binding | authenticated customer identity and one-time consent challenge |
| ReturnSaleAccess.read/lock/cashSale | repeated service-level POS_VIEW plus the relevant POS_RETURN_* or POS_REFUND_* permission set | `AuthorizationContext`-derived vendor membership, exact tenant/branch, and return/refund permission before order, item or policy repositories |
| VendorCustomerService.associate | dedicated internal principal + `SYSTEM_CUSTOMER_ASSOCIATION`; exact principal and authority checked in service before repository access | only invoked by CustomerAssociationService.approve after customer identity, explicit consent, valid unexpired one-time challenge, owned in-store draft and open session are verified; original customer SecurityContext is restored in `finally` |
| PosCatalogService.search/scan | POS_VIEW + service guard | caller tenant/branch must exactly match requested scope |
| ProductAdminService.list/search/create/update | PRODUCT_VIEW/CREATE/UPDATE; vendor membership, tenant and actor checks; archive and price sub-permissions | authenticated tenant and actor |
| CategoryAdminService.list/create/update | PRODUCT_VIEW/CREATE/UPDATE; vendor membership, tenant and actor checks; archive sub-permission | authenticated tenant and actor |
| PromotionHistoryService.history | POS_VIEW + CATALOG_PROMOTION_MANAGE + POS_DISCOUNT_APPROVE | authenticated tenant |
| CheckoutReceiptService.receipt/reprint | POS_VIEW + POS_RECEIPT_VIEW; reprint additionally POS_RECEIPT_REPRINT | authenticated tenant/branch and POS scope |
| ReceiptDocumentService.generate | POS_VIEW + POS_RECEIPT_VIEW + POS_RECEIPT_REPRINT | authenticated tenant/branch/actor |
| StockReceivingService.receive/list | existing service-level vendor, tenant, branch, actor and INVENTORY_RECEIVE/VIEW guards | authenticated tenant/branch/actor |
| RegisterDirectoryService.directory | POS_VIEW through PosService.authorize | authenticated tenant/branch/cashier |
| ReportExportService.sales/refunds | existing POS_VIEW/report/export/refund permission checks | authenticated tenant/branch/cashier |
| RefundReportService.report | existing POS_VIEW + POS_REPORT_VIEW + POS_REFUND_VIEW | authenticated tenant/branch/cashier |
| ReturnService, CashRefundService, ReturnQueueService, ReturnAuditService, RefundHistoryService | existing service-level POS permission checks verified in reviewed methods | authenticated tenant/branch/cashier |
| PaymentCheckoutService | existing POS/customer ownership and permission checks verified in reviewed methods | customer identity or tenant/branch/order owner |
| CheckoutService | online, fromAcceptedQuotation, pos, cashSale, onlineList, posList, cancelOnline, cancelPos, finalizeCash, expire | `fromAcceptedQuotation` is the internal accepted-quotation conversion port. It re-resolves the authenticated global customer, verifies the customer ID, validates immutable line/total snapshots, uses the quotation-derived tenant for idempotent existing-order lookup and reserves stock through the existing InventoryService. Other methods retain their customer or POS actor/resource guards; `expire` accepts SYSTEM_DRAFT_EXPIRY only. |
| ShipmentService | eligibleOrders, shipments, createShipment, addEvent, customerShipments, customerShipmentFeed, captureSerialAssets, vendorSerialAssets, customerSerialAssets | Vendor reads/writes derive tenant from active membership; customer reads verify authenticated global customer owns the order; events are append-only | authenticated vendor tenant or authenticated global customer order |
| OrderHistoryService | customerPaidOnlineOrderReferences | Validates authenticated CUSTOMER actor and derives PAID ONLINE order references and their tenant IDs through the customer-owned JPA query; no request-supplied identity or tenant | authenticated global customer identity |
| VendorRoleService | method-specific vendor permission checks verified across role/employee operations; employeeBranches additionally requires USER_VIEW, USER_CREATE or USER_UPDATE and queries only branches for the authenticated tenant | authenticated vendor tenant |
| PlatformAdminService, PlatformSupportServiceImpl, PlatformAuditServiceImpl.search, PlatformConfigurationServiceImpl, subscription plan/tenant subscription services | existing platform-only permission gates verified in reviewed methods | authenticated platform identity |

## 4. Direct-invocation and side-effect tests added

- PosTest.directServiceCallsRejectMissingPermissionBeforeBusinessQueries: directly invokes Spring service proxies for cashier reports, POS order history, draft recovery and POS catalogue search after removing required POS grants; verifies denial before business writes.
- PosTest.catalogAdminServicesRejectMissingPermissionAndForgedTenantOnDirectInvocation: verifies missing PRODUCT_VIEW and forged cross-tenant product/category scopes are denied.
- PosTest.everyProtectedControllerRouteRejectsAnonymousHttpRequests: discovers every protected controller mapping and exercises the actual MockMvc/Spring Security filter for anonymous 401 responses, excluding only explicitly public routes.
- PosTest.everyEligibleProtectedGetRouteRejectsAuthenticatedPrincipalWithNoAuthorities: discovers protected GET mappings with authority policies and safe argument binding, then uses the real MockMvc/Spring Security method-security path to assert authenticated zero-authority callers receive 403.
- AuthorizationPolicyMatrixTest: scans every mapped controller method, requires an explicit method/class policy, rejects anonymous and authenticated zero-grant principals, and evaluates the declared positive/minimal grant paths, including conditional tender rules.
- ServiceBoundaryMethodInventoryTest: source-scans every Spring `@Service` implementation with public methods and asserts its declared public method names exactly match the §9 inventory row and have a non-empty policy/caller classification; zero-public-method transaction collaborators remain documented in §5.
- BackgroundEntryPointInventoryTest: source-scans scheduled methods, event listeners, async methods, broker listeners, application runners and webhook/callback routes and asserts the exact inventory.
- DraftExpiryAuthorizationTest: rejects forged SYSTEM_DRAFT_EXPIRY principals before checkout/inventory repository access and verifies the worker installs the dedicated principal and restores the previous SecurityContext.
- InventoryService direct-denial coverage: denied read/write/order/return operations touch neither inventory/order repositories nor event publishers; inventory-owned JPA projections replace direct cross-module JDBC ownership lookups.
- InventoryServiceAuthorizationBoundaryTest: directly invokes the protected quantity, POS-scope, adjustment, receiving, reserve/release/consume and return-inspection methods under a VIEW-only vendor context; every denied call must return 403 before inventory/order/return repositories, adapters or event publishers.
- CustomerReceiptDocumentServiceAuthorizationBoundaryTest: directly invokes PDF generation as a vendor actor and as a different customer username; the delegated OnlineReceiptService customer/owned-paid-order guard rejects both before customer resolution, order/line/invoice repositories or PDF rendering.
- CartServiceAuthorizationBoundaryTest: invokes `cart`, `put`, `remove`, `quote`, `archivePurchased`, `history` and `restore` under an authenticated vendor identity with no customer context; verifies the customer resolver, cart repositories, catalogue and inventory adapters are never touched.
- VendorRoleServiceAuthorizationBoundaryTest: exercises all 20 public role/employee methods and verifies denied calls do not reach JDBC, invitation or membership collaborators.
- PaymentCheckoutServiceTest: invokes every public payment entry point under a denied actor and verifies no order, tender, customer, catalogue, inventory or provider adapter access.
- CatalogServicePaymentReviewAuthorizationTest and PosServiceBoundaryTest: prove that denied supervisor product locks, POS/inventory locks, receipt allocation, payment-review session access and sale-audit operations stop before persistence.
- ReturnsExportsAuthorizationBoundaryTest: invokes every public CashRefundService and ReturnService method, RefundHistoryService.history and both ReportExportService export paths under a denied POS actor; asserts return/refund repositories, sale access, inventory, reports, audit storage and CSV writer are untouched.
- BranchPolicyServiceAuthorizationBoundaryTest: denies branch policy find/lock/current/update/register-creation methods before branch repositories, settings-event storage or register-sequence access.
- ReadOnlyServiceAuthorizationBoundaryTest: denies sales/refund reports, return queue/audit, register directory, shift history, receipt and reprint reads before their report/return/session/receipt/buyer repositories.
- CheckoutServiceAuthorizationBoundaryTest: directly denies every public CheckoutService command under VIEW-only, wrong actor-type and anonymous contexts before order/line/cart/customer/catalogue/inventory/pricing/event collaborators; a separate Vendor A → Vendor B order probe returns the established non-disclosing 404 without changing the foreign draft, reservation or audit state.
- PosTest.everyProtectedControllerMethodRejectsAuthenticatedZeroAuthorityDirectInvocation: invokes every permission-gated controller method through Spring method-security proxies with an authenticated zero-authority actor and verifies 403/404 plus unchanged order/audit counts. `permitAll()` and authentication-only endpoints are intentionally excluded from this permission-specific scan; the anonymous route scan and AuthorizationPolicyMatrixTest cover their distinct policies.
- CustomerAssociationServiceTest.vendorActorsCannotInvokeCustomerChallengeBoundariesBeforeAnyRepository and VendorCustomerServiceTest.associationWriteRejectsUntrustedCallersBeforeRepositoryAccess: reject direct vendor/customer or forged internal-identity calls before challenge/order/customer/relationship repositories; the trusted association writer requires both the exact `system:customer-association` principal and `SYSTEM_CUSTOMER_ASSOCIATION` authority.
- ReceiptDocumentServiceTest.authenticatedVendorWithoutReceiptReprintGrantIsDeniedBeforeReceiptRenderOrAudit: proves a VIEW-only direct call cannot reach the receipt service, PDF renderer or audit repository.
- InstallationService.completeChecklistItem requires INSTALLATION_UPDATE, tenant-qualified installation/checklist row locks and assigned-engineer or INSTALLATION_ASSIGN scope; each evidence update increments the installation version, appends immutable checklist history and transactional outbox events. The final required item records CHECKLIST_SUBMITTED; commissioning is rejected until all required items are complete and INSTALLATION_COMMISSION is held.
- `PlatformMfaTest.platformMfaServiceRejectsVendorDirectCallsBeforeAnyRepositoryOrAuditAccess` and `platformMfaTokenEntryPointsRejectMalformedTokensBeforeAnyPersistenceOrCryptoAdapter`: direct MFA enrollment/status calls reject vendor identity before persistence, and malformed one-time enrollment tokens reject before repository or crypto access.
- ReturnSaleAccessAuthorizationBoundaryTest: denies missing return/refund operation grants, customer/platform actors and forged tenant/branch IDs before order, line or branch-policy repositories.
- `PosTest#p006EveryApplicableLiveEndpointExecutesWithMatchingPersistedActor` now also performs P0-02 negative probes for each permission-gated live route using a persisted token from the wrong actor domain; each request runs inside a rollback transaction and must return 403/404. Resource-selector routes additionally probe Vendor A resources as a persisted Vendor B Admin and Customer A resources as a persisted Customer B, requiring non-disclosing 403/404. This broadens the live endpoint sweep from positive actor matching to wrong-domain and cross-tenant/customer resource rejection; same-branch register/session ownership remains supplemented by the focused cashier assignment tests.
- `PlatformMfaTest` adds direct vendor-denial tests for enrollment issuance/status before repository/audit access and malformed one-time token rejection before repository/crypto access. `PlatformAdminServiceAuthorizationTest` adds a direct tenant-transition check proving the target lifecycle permission is required before tenant reads or writes.
- `ProductImageServiceAuthorizationBoundaryTest` directly calls all public vendor-image operations with an authenticated vendor missing image permissions and asserts repositories/object storage are untouched; selected-seller public reads are also denied before image persistence access.
- `SolarPackageServiceAuthorizationBoundaryTest` directly denies package list/create/update without their respective grants before package/component access and denies public reads for an unselected seller before package repositories.
- `PlatformIdentityQueryServiceAuthorizationBoundaryTest` verifies platform-only actor and PLATFORM_IDENTITY_MANAGE are required before identity/grant repository reads, including a vendor principal carrying a forged platform grant.
- `QuotationServiceAuthorizationBoundaryTest` verifies the vendor quotation catalogue enforces membership + LEAD_VIEW before delegating to the catalogue service.
- `VendorAccessAuditServiceAuthorizationBoundaryTest` directly denies all six public audit methods for missing operation grants and wrong actor domain before audit writes.
- CustomerAccessAuthorizationBoundaryTest: denies vendor/platform and dual customer/vendor actors, mismatched usernames and cross-customer profile locks; verifies the lock repository is not reached for a foreign customer ID and that the matching customer can resolve/lock only their own profile.
- PaymentCheckoutServiceTest.paymentReviewQueueLoadsEachOrderWithTheAttemptTenantAndNeverUsesGlobalIdLookup: asserts the review queue loads its order by the authenticated tenant + resource ID and rejects global `findById` lookups.
- `TenderReviewServiceAuthorizationBoundaryTest.rejectedEvidenceAuthorizationNeverReachesVerifiedFinalization` invokes the public review orchestrator directly and proves the delegated `PaymentCheckoutService.verifyEvidence` denial propagates before the finalization method can run.
- CatalogPromotionAuthorizationBoundaryTest: denies DiscountPolicyService.maximum/configure, PromotionService.approve, PromotionHistoryService.history and discounted SaleDiscountService.calculate before repositories or the tenant discount-policy adapter.
- PlatformConfigurationServiceTest, PlatformSupportServiceTest, SubscriptionPlanServiceTest and TenantSubscriptionServiceAuthorizationTest: verify platform configuration, support-access and subscription operations reject vendor actors before repository, tenant or audit access.
- PlatformAdminServiceAuthorizationTest, PlatformAuditServiceTest, BranchProvisioningServiceTest, IdentityProvisioningServiceTest, MembershipServiceTest and TenantServiceDirectoryValidationTest: verify platform actor/permission boundaries and provisioning denials before their repositories/sequences.
- `QuotationServiceAuthorizationBoundaryTest` directly invokes vendor create/revise/list/document and customer list/get/document/decision entry points; denied calls are asserted before quotation, revision, line, audit, customer, catalogue or checkout collaborators are reached.
- `QuotationDocumentServiceTest.vendorAuthorizationDenialPropagatesBeforePdfRendering` and `customerOwnershipDenialPropagatesBeforePdfRendering` verify the document adapter propagates the guarded `QuotationService` denial and never invokes the PDF renderer; the paired `QuotationServiceAuthorizationBoundaryTest` exercises the underlying vendor permission and customer-identity denials before persistence collaborators.
- `MarketplaceEnquiryServiceAuthorizationBoundaryTest` directly denies the public lead/customer entry points, including both `leads()` overloads, lead assignee discovery, status update, assignment, customer request history and survey confirmation, and verifies repository/JDBC/audit collaborators remain untouched.
- `VendorSiteSurveyServiceAuthorizationBoundaryTest` covers direct customer/wrong-grant reads, assignment scope and missing LEAD_UPDATE on both create and update before survey, enquiry or audit access.
- `CustomerProfileServiceTest` directly rejects vendor actors on both public profile read and update through CustomerAccess before CustomerRepository access.
- Existing POS/API tests cover 401/403 and cross-tenant 404 cases for inventory, product/category management, customer order/receipt ownership, POS sessions/tenders, returns/refunds, history, reports and exports.

- `ServiceSlaTrustedCallerInventoryTest.escalationServiceHasOnlyReviewedControllerAndScheduledWorkerConsumers` scans Spring component injection and pins the escalation service consumers; `tenantEscalationProcessingRemainsExclusiveToScheduledActiveTenantWorker` source-scans the production call graph and requires `processDueEscalationsForTenant` to be called only by the scheduled worker.

- `VendorPaymentAccountServiceTest.listUsesOnlyTheAuthenticatedMembershipTenantAndMasksProviderReference` verifies the positive tenant binding for the tenant-owned payment-account list and confirms that only the masked reference reaches the returned view; existing direct-denial tests enforce `TENANT_PROFILE_VIEW`/`TENANT_PROFILE_UPDATE` before account and event repositories.

**Verified CI:** [GitHub Actions run #44048006296](https://github.com/rambrij/solar-energy-platform/actions/runs/44048006296) completed successfully on code commit `e6250e19acd59742cd850d1966bff3f7733b98fc`: H2 backend **565 tests passed**, MySQL 8.4 backend **565 tests passed**, frontend tests and production build passed, and the ArchUnit module architecture test passed. Both backend profiles report 0 failures and 0 errors. This run includes the method-inventory regression, direct CheckoutService denials, CustomerAccess and ReturnSaleAccess boundaries, trusted customer-association boundary, and controller method-security scan.

## 5. Trusted-internal boundaries and caller verification

These methods are not independent user-facing operations. Their production callers and trust contracts are enumerated below. Public Java visibility or transactional annotations alone are not accepted as proof of a trusted boundary.

| Service / method family | Production caller / trust contract | Verified boundary |
|---|---|---|
| InventoryService.issue | No production caller found; administrative adjustment remains permission-gated | INVENTORY_ADJUST plus authenticated vendor tenant/branch before stock lookup |
| InventoryService.receive | StockReceivingService.receive | INVENTORY_RECEIVE plus authenticated tenant/branch; mandatory transaction; denied call stops before repository/inventory adapter |
| InventoryService.reserve | CheckoutService online/POS draft creation | Authenticate customer or vendor operation before order lookup; persisted channel, tenant, stock branch, customer/cashier ownership are checked before stock reservation write |
| InventoryService.release | CheckoutService cancellation; PaymentCheckoutService payment resolution; DraftExpiryJob | Customer/order owner or exact POS cancellation/payment-resolution permission; expiry additionally requires dedicated system principal and reserved authority before order lookup |
| InventoryService.consume | CheckoutService cash finalization; PaymentCheckoutService tender completion | Authenticated customer/order owner or POS sale/payment-review permission before order lookup and stock consumption |
| InventoryService.inspectReturn | ReturnService.inspect | Vendor actor, tenant/branch, actor-name match and POS_RETURN_INSPECT before approved-return lookup and stock mutation |
| SaleDiscountService.calculate, SaleDocumentsService, BuyerDetailsService | CheckoutService orchestration; document/buyer methods are package-private transaction helpers | Not exposed as HTTP, scheduler or event entry points; discount calculation independently checks POS_DISCOUNT_APPLY, reason and tenant discount policy |
| VendorCustomerService.associate | CustomerAssociationService.approve only, after customer authentication, consent and challenge validation | Exact `system:customer-association` principal plus `SYSTEM_CUSTOMER_ASSOCIATION` authority is installed only around the write; VendorCustomerService independently rejects other principals/grants before repository access; MANDATORY transaction and caller SecurityContext restoration in `finally` |
| PromotionService.price / approve | `CatalogService.info` invokes the tenant-scoped price projection for active/public catalogue rendering; `approve` is invoked by the promotion administration flow | `price` reads `(tenant_id,product_id)` only and returns computed list/net price; it is not exposed as a controller method. `approve` requires vendor membership, exact tenant/actor, CATALOG_PROMOTION_MANAGE and POS_DISCOUNT_APPROVE before product/promotion/audit persistence. |
| DiscountPolicyService.maximum / configure | `SaleDiscountService.calculate` calls `maximum` only after a non-zero discount request has passed POS_DISCOUNT_APPLY and reason checks; settings controller calls `configure` | Both methods independently require vendor membership and exact tenant; maximum requires POS_VIEW and configure requires POS_DISCOUNT_OVERRIDE before repository/pricing access. |
| SaleDiscountService.calculate | CheckoutService POS draft/cash-sale orchestration only | Pure pricing for zero-discount requests; non-zero discounts require POS_DISCOUNT_APPLY, reason and tenant maximum before sale persistence; direct denied-call regression asserts no policy lookup. |
| CatalogAvailabilityService.changed | InventoryService StockAvailabilityChanged publisher | Sole stock availability projection subscriber; `DomainEventProjectionTrustedCallerInventoryTest` pins the only production event constructor to InventoryService and asserts `@EventListener` plus `Propagation.MANDATORY`; tenant/branch/product tuple retained |
| CashDrawerProjection.record | CheckoutService CashTenderRecorded publisher after confirmed cash tender | `DomainEventProjectionTrustedCallerInventoryTest` pins the only production event constructor to CheckoutService and asserts `@EventListener` plus `Propagation.MANDATORY`; cash fact validation remains before the drawer projection write |
| DraftSessionProjection.changed | CheckoutService PosDraftStateChanged publisher | `DomainEventProjectionTrustedCallerInventoryTest` pins the only production event constructor to CheckoutService and asserts `@EventListener` plus `Propagation.MANDATORY`; tenant/branch/cashier/session/order tuple retained on insert/delete |
| PosService.requireOpen | CheckoutService, ReturnService and CashRefundService | Rechecks authenticated POS actor, tenant/branch and operation permission before session lookup |
| PosService.requireOpenForPaymentReview | PaymentCheckoutService.finalizeVerified | Supervisor requires POS_TENDER_MANUAL_VERIFY while locked session remains scoped to original cashier; no POS_SALE_CREATE elevation |
| PosService.lockOutlet / lockInventoryOutlet | POS checkout/return/refund/settings flows; StockReceivingController for inventory lock | Separate POS and INVENTORY_RECEIVE permission boundaries; direct denied-call tests assert no JDBC access |
| PosService.allocateReceipt / draftAudit / customerDraftAudit | Checkout/payment completion, receipts and online receipt copies | Actor-specific operation permission or authenticated customer ownership and paid online order verification before persistence |
| MembershipService.resolve/access/hasMembership/require | AuthenticationService, AuthorizationContext and VendorRoleService | `MembershipServiceTrustedCallerInventoryTest` pins interface-typed resolver consumers to AuthenticationService, PlatformMfaService and AuthorizationContext, concrete Spring-scanned MembershipService consumers to VendorRoleService and PlatformAdminService, and exact method call sites; a separate reflection assertion verifies that package-private local-profile `LocalCustomerRequestMail` is a transactional event adapter with a concrete MembershipService dependency. `resolve` feeds AuthenticationService and AuthorizationContext before actor context construction; `hasMembership` prevents customer/platform/vendor identity overlap in AuthenticationService and PlatformMfaService; `access` is used by VendorRoleService to re-resolve active persisted permissions; `require` currently has no production caller. No HTTP controller exposes these resolver ports directly. |
| TenantService.get/isActive/onlineBranch | MembershipService.access, MembershipService.provisionInitialVendorAdmin, PlatformAdminService/TenantSubscriptionService, and CatalogService vendor/checkout/cart ports | `isActive` supports trusted membership revalidation; `get` is invoked by platform-guarded orchestration or after authenticated customer/vendor scope; public routes use slug-based ACTIVE/published projections rather than the full TenantSummary. |
| TenantService and BranchProvisioningServiceImpl | PlatformAdminService tenant lifecycle and initial branch onboarding | Exact PLATFORM_TENANT_* or PLATFORM_TENANT_CREATE permission before tenant/branch repository or sequence access |
| MembershipService.provisionInitialVendorAdmin | PlatformAdminService onboarding | PLATFORM_TENANT_CREATE before membership/grant/JDBC provisioning; `MembershipServiceTrustedCallerInventoryTest` directly invokes the method with a persisted Vendor actor and asserts 403 before membership, tenant, entitlement or JDBC access. |
| IdentityProvisioningServiceImpl.ensureVendorEligible / issueInvitation / invitationStatus / acceptInvitation | PlatformAdminService and vendor employee invitation flows | Platform tenant-create or vendor USER_CREATE for invitation issue; one-time token hash/expiry/consumption for acceptance |
| PlatformAuditServiceImpl.record / search | PlatformAdminService, configuration, support and subscription services through audit ports | Action-to-permission map for writes; PLATFORM_AUDIT_VIEW for reads; vendor write rejected before repository |
| PlatformConfigurationServiceImpl.put / list | Platform configuration controller/application flow | PLATFORM_CONFIG_MANAGE plus actor binding before repository/audit access |
| PlatformSupportServiceImpl.grant / revoke / recent | Platform support controller/application flow | PLATFORM_SUPPORT_ACCESS plus actor binding before support repository, tenant lookup or audit access |
| SubscriptionPlanServiceImpl and TenantSubscriptionServiceImpl | Platform subscription administration flows | Platform-only permission and actor binding before plan/subscription repositories or tenant lifecycle lookup |
| CheckoutService.expire | DraftExpiryJob.runBatch and expireOne only | Requires exact system:draft-expiry principal and SYSTEM_DRAFT_EXPIRY before DraftRepository access; ReservationCleanup.sweep is unscheduled and delegates to DraftExpiryJob |
| DraftExpiryJob.scheduledCleanup / runBatch / expireOne | Spring scheduler; deterministic test/internal entry points | Bounded draft expiry worker; installs dedicated identity/authority and restores previous SecurityContext in finally |
| SubscriptionGraceExpiryJob.expireGrace | Spring scheduler only | Reads a bounded, write-locked batch selected by persisted subscription status and the server clock. Persists suspension and its event in one transaction with a disabled audit actor. |
| PlatformIdentityQueryService.list | PlatformIdentityController.list | PLATFORM_IDENTITY_MANAGE and platform-only actor are now enforced both at controller and application-service boundary before identity/grant repository reads; direct denied-call test verifies no repository interactions |
| PlatformMfaService.issueEnrollment / start / complete / status | Platform MFA controller and one-time enrollment flow | PLATFORM_IDENTITY_MANAGE or token hash/expiry/one-time checks; status is actor-bound |

## 6. Gaps still open

| Finding | Priority | Current gap | Required next action |
|---|---|---|---|
| INV-SVC-001 | P0 | **Implemented:** method-by-method inventory for the 57 concrete service implementations (constructors and DTO record accessors excluded); the 8 service interfaces are represented by their implementations; scheduled facades and all discovered event projection methods are separately listed in §9. `ServiceBoundaryMethodInventoryTest` now scans Spring `@Service` implementations and requires the public declared-method set to match §9 exactly; zero-public-method transaction collaborators are covered by their documented package-private caller contracts | keep the inventory and source-scan regression checklist synchronized when service or worker methods are added |
| INV-SVC-002 | P0 | **Implemented for reviewed data plane:** InventoryService validates actor, tenant, branch and operation before order/stock repository reads; order and approved-return ownership use inventory-owned JPA projections rather than cross-module JDBC; POS primitives enforce exact actor/scope and operation grants; direct denied-call tests assert repositories, event publishers and adapters are untouched | retain caller graph and direct-denial tests; review any future data-plane method additions |
| INV-SVC-003 | P0 | **Verified in source and tests:** DraftExpiryJob is the sole scheduled worker and installs both a dedicated system principal and private system authority around CheckoutService.expire; prior SecurityContext is restored in `finally`. ReservationCleanup is an unscheduled compatibility facade delegating to that worker. Forged worker identities are rejected before checkout/inventory repository access | verify cleanup-enabled and cleanup-delay configuration in deployment; no HTTP route exposes the job |
| INV-SVC-004 | P1 | **Verified for identified platform write paths:** PlatformAuditServiceImpl.record maps each supported action to a specific PLATFORM_* permission; tenant lifecycle, initial branch, initial membership, identity invitations, platform configuration, support-access and subscription mutations enforce platform-specific grants and actor binding. PlatformAuthorization now resides in the shared security boundary to avoid reverse module dependencies | preserve action-to-permission mapping and add the same direct-denial test pattern for any new platform write |
| INV-SVC-005 | P1 | **Verified absence:** the source-scanning `BackgroundEntryPointInventoryTest` asserts there are no webhook/callback controller mappings. Current payment operations are authenticated application flows; there is no provider-to-server callback contract or handler to audit. No unauthenticated callback route has been added | when a real provider callback is introduced, require provider signature verification, replay/idempotency controls and tenant/order binding before any persistence or adapter side effect |
| INV-SVC-006 | P1 | The source scan expects three scheduled methods (`DraftExpiryJob.scheduledCleanup`, `SubscriptionGraceExpiryJob.expireGrace` and `MockSubscriptionBillingJob.runDueBilling`) and three event listeners (`CashDrawerProjection.record`, `CatalogAvailabilityService.changed`, `DraftSessionProjection.changed`). It also checks for unexpected async, message, startup, and webhook entry points. | Keep the scanner current when adding background entry points. |
| INV-SVC-007 | P0 | **P0-02 acceptance blocker — expanded, still partial:** runtime scans exercise all protected controller mappings for anonymous 401, eligible protected GET mappings for authenticated zero-authority 403, and every permission-gated controller method through the Spring method-security proxy for authenticated zero-authority 403/404 with unchanged order/audit counts. AuthorizationPolicyMatrixTest evaluates every mapped `@PreAuthorize` policy against anonymous, zero-grant and sufficient/minimal grant sets. Data-backed 404 cases cover inventory, POS, products/categories, customer orders/receipts, returns/refunds and reports. The persisted endpoint actor sweep probes all permission-gated live routes with a wrong actor-domain token (129 checks) and GET resource selectors with a second persisted vendor/customer identity. Focused DB-backed suites cover same-branch unassigned registers, foreign cashier sessions, same-tenant wrong-branch inventory read/write denial, order-history pagination/detail ownership, sales/refund reports, CSV exports, return audit/queue, register/shift history, receipt PDF/reprint, non-selected public vendor URL denial and promotion audit. `RuntimeAuthorizationPersistedRoleTest#persistedWarrantyClaimAssignmentRestrictsSameRolePeersOnListAndIdSelectors` now also proves that two persisted employees with the exact same role in the same tenant/branch see only their own assigned warranty claims; peer-owned and unassigned claim ID selectors return non-disclosing 404 responses. `RuntimeAuthorizationPersistedRoleTest#persistedCustomerShipmentFeedTrackingAndSerialSelectorsStayInsideOwnedOrders` additionally creates two persisted customer identities in the same tenant and proves feed, per-order tracking and serial-asset selectors return only each customer's own shipment data; cross-customer tracking and serial selectors return non-disclosing 404 responses, and customer event projections omit internal actor/reason fields. New persisted-actor cases now cover same-tenant branch-A/branch-B register/session substitution and branch-B warehouse visibility (own-branch 200, other-branch 404). `RuntimeAuthorizationPersistedRoleTest#persistedRoleIsBoundToSameTenantBranchAndAssignedRegisterResources` now also creates a second employee in the same tenant and branch with the same persisted view role and verifies that role membership alone cannot read the first employee's assigned-register session (404); the assigned employee still reads the session (200). These focused suites now run inside the dedicated P0-02 gate on both database engines. Still missing is the fully exhaustive database-backed role × tenant × branch × resource cross-product for every protected resource family, including every branch-bound resource selector and every selector/search/count/export/document route | complete the all-resource DB-backed negative matrix and record exact controller/resource coverage before acceptance |
| INV-SVC-008 | P0 | **P0-02 acceptance blocker — expanded, still partial:** existing direct-denial suites cover InventoryService, CartService, all 20 public VendorRoleService methods, every public PaymentCheckoutService entry point, returns/refunds/history/exports, branch policies/registers, read-only reports/queues/history/receipts, platform configuration/support/subscriptions/provisioning, catalogue promotions and POS primitives. New tests cover all public CheckoutService commands, wrong actor/anonymous contexts and a real cross-tenant service probe with no foreign-state mutation; CustomerAssociationService/VendorCustomerService trusted writes; CustomerAccess customer/username/ID binding; ReceiptDocumentService adapter/render/audit denial; and ReturnSaleAccess read/lock/cashSale tenant/branch/permission checks before repositories; PlatformMfaService vendor denial and malformed-token no-adapter checks; PlatformAdminService transition-specific permission denial before tenant access; CatalogService sale locks, POS stock scope/location and POS catalogue reads denied before product/inventory repositories; DiscountPolicyService direct read/write denial before policy persistence; ProductImageService, SolarPackageService, PlatformIdentityQueryService, QuotationService vendor-catalogue delegation and VendorAccessAuditService direct denial before persistence. WarehouseInventoryService now has direct 403/no-JDBC/no-event denial assertions for all public read and mutation signatures/overloads, plus a tenant-and-branch-qualified warehouse lookup test. Latest increments add QuotationDocumentService vendor/customer delegate-denial-before-render assertions, TenderReviewService review-denial-before-finalization assertion, VendorWorkspaceDisplayService customer-denial plus source-backed sole AuthenticationService caller classification, ServiceSlaEscalationService worker-only due-processing caller proof, and VendorPaymentAccountService positive membership-tenant list binding. `PublicCatalogProjectionCallerInventoryTest` now proves the published catalogue search and product-detail projections have only their intended public GET controllers as Spring consumers and production call sites, and that both routes retain explicit `permitAll()` declarations; their focused service tests continue to enforce selected-active-seller/publication boundaries. `MembershipServiceTrustedCallerInventoryTest` pins the concrete Spring-scanned and interface-typed consumer sets, source-scans the `LocalCustomerRequestMail` invocation, and reflectively proves that its package-private class is local-profile-only and consumes MembershipService through an after-commit transactional listener; it confirms the public `require` method has no production caller and separately proves initial vendor-admin provisioning rejects a vendor context before any membership, tenant, entitlement or JDBC interaction. `DomainEventProjectionTrustedCallerInventoryTest` now pins all three public event-projection methods to their sole source-domain publishers and asserts each listener remains inside the publisher transaction with `Propagation.MANDATORY`. Uniform no-persistence/no-adapter assertions or source-backed public/trusted-caller classification for every remaining public application-service method are not yet present | finish the remaining public-method denial matrix and explicitly classify public-read and trusted-internal methods with source-backed caller evidence |
| INV-SVC-009 | P2 | **Classified:** the public catalogue resolves only the single ACTIVE seller selected by Platform Super Admin configuration; no public vendor directory or customer seller selector exists. Marketplace controllers expose only that seller's published product/category/package data through slug routes, and every request slug is checked against the configured selection. Internal tenant-ID catalogue ports are service-to-service projections used by checkout/cart/search/detail flows; sensitive POS reads and product locks have distinct POS permission guards | preserve the single-selected-seller boundary; do not expose tenant-ID service-port methods or vendor discovery through new HTTP controllers without an explicit actor/resource policy |




**P0-02 CI expansion (2026-11-22):** Commit `6c4dee45c013a36fd9e19c6ef6b5c07ca5c06e3f` expands the dedicated H2/MySQL gate to execute the additional service-domain suites enumerated in `.github/workflows/pos-tests.yml` (authentication/identity, platform MFA, tenant/branch provisioning, stock receiving, POS, reports/exports, checkout/receipt/recovery, customer order/receipt, catalogue and selected-storefront route checks). This is targeted regression breadth, not a complete method-by-method deny-before-side-effect proof; the new commit must pass CI before this expanded gate is considered validated.

### Verified CI evidence

Historical baseline: GitHub Actions run [#44048006296](https://github.com/rambrij/solar-energy-platform/actions/runs/44048006296) completed successfully on code commit `e6250e19acd59742cd850d1966bff3f7733b98fc`: H2 and MySQL 8.4 each passed 565 backend tests; frontend tests/build and module architecture checks passed.

Exact latest predecessor validation: GitHub Actions run [#47697855081](https://github.com/rambrij/solar-energy-platform/actions/runs/47697855081) passed all four jobs on commit `b214b09e94a6c15bda92536299ea4aa63234fc57`: H2 backend, MySQL 8.4 backend, frontend tests/build and Browser E2E (Playwright / MySQL 8.4). The grouped service-denial/FK-test/documentation commit that follows is a new code snapshot and must pass its own workflow before this evidence is attributed to it.

Earlier feature-branch evidence before the December 7 continuation: run [#45011292605](https://github.com/rambrij/solar-energy-platform/actions/runs/45011292605) on `bfde26eab2c42e54a6ced1b061ad2a1504b61ec8` passed H2 and MySQL 8.4 full suites (678 tests each; H2 had 12 skips), frontend tests/build, Browser E2E and all configured focused gates. This run validates its exact commit only. Commit `e2d826cb3b4e40fe4067e8e5c197990446ef68a8` adds a dedicated P0-02 H2/MySQL gate; that commit's run is still required.

A green run validates only the code snapshot attached to that run. INV-SVC-007 and INV-SVC-008 remain partial because the available evidence does not yet prove the complete DB-backed role × tenant × branch × resource matrix and deny-before-side-effect behavior for every remaining public method.
## 7. REQUIRES CLARIFICATION

- RC-02 warehouse scope is resolved for later Operations by V21. Existing SRS `INVENTORY_TRANSFER` permission was activated by V22; no new permission ID was invented. Warehouse ownership and stock transfer remain tenant- and branch-qualified.
- Customer/vendor identity overlap and customer cross-vendor order-history policy remain governed by existing approved requirements and the existing RC register.
- No new business permission ID was invented for warehouse operations: the existing SRS `INVENTORY_TRANSFER` permission moved from reserved to assignable and V22 backfills it to Vendor Admin and Inventory Manager role templates. `SYSTEM_CUSTOMER_ASSOCIATION` remains a separate internal authority paired with the exact internal principal; it is not a user/role grant.

## 8. Completion status

**P0-02: IN PROGRESS — NOT ACCEPTANCE-COMPLETE.**

INV-SVC-001 through INV-SVC-006 have documented inventories/caller evidence and dedicated source or regression tests. `ServiceBoundaryMethodInventoryTest` now checks that every public method declared on a Spring `@Service` implementation is present in §9 with a non-empty classification. The historical baseline (run #44048006296, commit `e6250e19acd59742cd850d1966bff3f7733b98fc`) passed **565 backend tests on H2 and 565 on MySQL 8.4**, with zero failures/errors, plus frontend tests/build and module architecture checks. The latest predecessor snapshot (run #47697855081, commit `b214b09e94a6c15bda92536299ea4aa63234fc57`) passed the full H2 and MySQL 8.4 suites, frontend tests/build and Browser E2E.

INV-SVC-007 remains partial: the implementation exercises all protected controller mappings for anonymous 401, eligible protected GET mappings for runtime authenticated-zero-grant 403, and every declared policy's sufficient/minimal grant sets; data-backed cross-tenant 404 tests cover the principal tenant-owned resource families. It does not yet provide the complete DB-backed role × tenant × branch matrix for every protected resource family.

INV-SVC-008 remains partial: denied calls now prove no persistence/adapter access across customer cart operations and CustomerAccess identity binding; inventory, payment, vendor roles, catalogue promotion/discount policy reads and writes, return/refund/history/export paths and ReturnSaleAccess; branch settings/register creation; sales/refund reports; return queue/audit; register/shift history; POS receipts/reprints; POS primitives; customer-association and trusted relationship writes; platform audit/configuration/support; subscriptions and provisioning. A uniform no-persistence/no-adapter assertion for every remaining public application-service method is not yet implemented.

Expiry hardening is verified: CheckoutService.expire and InventoryService.release require both the reserved SYSTEM_DRAFT_EXPIRY authority and exact system:draft-expiry principal before repository access. DraftExpiryJob is the only scheduled expiry worker; ReservationCleanup is an unscheduled delegate.

A passing CI run is necessary but does not replace the still-open acceptance matrices. Do not mark P0-02 PASS until INV-SVC-007 and INV-SVC-008 have complete evidence.



## 9. Complete public business-method inventory (method-by-method)

> `InboxService.consume` is package-private and intentionally excluded from this public-method inventory. It remains an internal adapter hook; no provider adapter or HTTP route currently invokes it.

The source inventory contains **66 service-type Java source files** (58 concrete service/component implementations plus 8 service interfaces) and **44 backend controller classes** on the reviewed branch. The following list enumerates public business methods; constructors, DTO/record accessors and Spring infrastructure accessors are excluded. Interface contracts are represented by their concrete implementation. This list is the method-level index for the policy and caller evidence above.

| Service implementation | Public business methods | Policy / caller classification |
|---|---|---|
| CartService | cart, put, putPackage, remove, removePackage, packageItemsForCheckout, quote, archivePurchased, archivePurchased, history, restore | Every public customer cart method calls `requireCustomer(customerId)` before customer/cart/catalogue/inventory access; requires `AuthorizationContext.isCustomer()` and exact `CustomerAccess.resolve(authenticatedUsername)==customerId`. Package writes retain the platform-selected online vendor and CATALOG/ORDERS entitlements. Package checkout exposes only a customer-checked `PackagePurchaseLine` DTO; checkout never reads cart persistence internals. `archivePurchased` independently repeats the customer binding after payment. Direct denied-call tests assert all collaborators remain untouched. |
| CatalogAvailabilityService | changed | Synchronous StockAvailabilityChanged event projection published only by InventoryService; `DomainEventProjectionTrustedCallerInventoryTest` pins the sole publisher and mandatory listener transaction |
| CashDrawerProjection | record | Synchronous CashTenderRecorded projection published only by CheckoutService after a confirmed cash tender; `Propagation.MANDATORY`; `DomainEventProjectionTrustedCallerInventoryTest` pins the publisher and transaction contract | 
| DraftSessionProjection | changed | Synchronous PosDraftStateChanged projection published only by CheckoutService on POS draft state transitions; `Propagation.MANDATORY`; `DomainEventProjectionTrustedCallerInventoryTest` pins the publisher and transaction contract |
| CatalogSearchService | search | Public active-vendor slug and published catalogue projection. `CatalogSearchServiceTest` verifies the selected seller is required before search reads; `PublicCatalogProjectionCallerInventoryTest` pins the sole Spring consumer and production invocation to `CatalogSearchController.search`, whose GET route is explicitly `permitAll()` and serves only the selected seller's published catalogue. |
| IntegrationOutboxService | append | The sole public method implements the cross-module `EventOutbox.append` port and is invoked inside the source domain transaction after that domain service has authorized and resolved the aggregate tenant/actor. `claim`, `published` and `failed` are package-private; `IntegrationOutboxWorker#dispatchOnce` is their only production caller. The worker is a scheduled integration component with a server-generated/configured worker identity, bounded batch/lease and handler-type allow-list; no HTTP route exposes these operations. `IntegrationOutboxWorkerTest` verifies only registered handler dispatch, acknowledgement after all handlers succeed, retry on handler failure, and no claim when no handler is registered. |
| InboxService | — | No public business methods. `consume` is package-private and is an internal adapter hook only; no HTTP/callback adapter currently invokes it. Retained here to make the complete service-entry inventory explicit without counting the package-private hook as a public method. |
| MarketplaceEnquiryService | submit, customerRequests, confirmSurvey, leads, leads, leadAssignees, updateLeadStatus, assignLead | Public submission requires explicit vendor-sharing consent; vendor tenant is resolved from the active storefront slug and re-locked through TenantLifecycleService; optional customer association requires authenticated CUSTOMER actor, matching account email and explicit link consent. Vendor inbox requires LEAD_VIEW and returns all tenant leads only to LEAD_ASSIGN managers, otherwise only the actor’s assigned leads. Assignee discovery and assignment require LEAD_ASSIGN and an active same-tenant employee with LEAD_VIEW. Status transitions require LEAD_UPDATE plus assignment ownership or manager scope, expected-version validation and a reason; reads and mutations are audited. Customer request history and survey confirmation resolve the authenticated customer through the same-tenant linked enquiry. Confirmation locks the matching survey and checks its version and appointment time. `MarketplaceEnquiryServiceAuthorizationBoundaryTest` directly denies all public lead/customer methods (including both leads overloads) before repository/JDBC/audit access. |
| VendorSiteSurveyService | list, create, update | Active Vendor membership and tenant are derived from AuthorizationContext. Reads require LEAD_VIEW and return tenant-scoped results; employees without LEAD_ASSIGN see only surveys assigned to them. Creation locks a same-tenant lead and checks assignment ownership; LOST leads are excluded. Updates lock a tenant-owned survey, enforce expectedVersion and make COMPLETED/CANCELLED terminal. Read and mutation events are audited; mutations require a reason. `VendorSiteSurveyServiceAuthorizationBoundaryTest` directly denies list/create/update for wrong actor or missing operation grant before survey, enquiry or audit access. `RuntimeAuthorizationPersistedRoleTest#persistedLeadAndSiteSurveyAssignmentRestrictSameRolePeersOnSelectors` proves persisted same-role employees with LEAD_VIEW but without LEAD_ASSIGN receive only their own surveys from the real HTTP list selector. |
| CatalogService | categories, publishedCategories, selectedOnlineVendor, activeVendor, allowsOnline, vendor, onlineBranch, onlineAvailableAtLeast, onlineInStock, products, product, published, quotationCatalogue, requirePosStockLocation, requirePosStockScope, lockForSale, lockForSaleForPaymentReview, lockForQuotation, posProducts | `selectedOnlineVendor` resolves the single active public seller from platform configuration. `activeVendor(slug)`, `categories(slug)` and `products(slug)` reject every slug other than that selected seller; there is no public vendor directory. `allowsOnline` exposes only whether a slug matches the platform-selected marketplace vendor; it does not grant administrative access. `quotationCatalogue` and `lockForQuotation` require active Vendor membership, authenticated tenant and LEAD_VIEW/LEAD_UPDATE respectively; every product lookup is published and tenant scoped. Sale/stock methods retain their existing POS and branch policies. CatalogServiceAuthorizationBoundaryTest directly denies its guarded quotation/sale lock ports and POS stock/catalogue operations before product, promotion, category or inventory collaborators are touched. |
| SolarPackageService | list, publicList, publicPackage, publicPackageForCheckout, publicPackageForPaymentValidation, create, update | Vendor operations require active Vendor membership and derive tenant from AuthorizationContext. New public/customer views resolve only the Platform-selected active online seller and require a published package with all components still published in the same tenant. `publicPackage` validates package publication and quantity-aware component availability; `publicPackageForCheckout` locks the selected seller's package and rechecks quantity-aware stock before reservation. Payment-time validation receives the original tenant from the already-owned order, locks/rechecks the original package and component configuration without depending on the currently selected public storefront or treating the order's own stock reservation as unavailability. Existing vendor create/update permissions, pricing guard, expected-version and audit rules remain intact. `SolarPackageServiceAuthorizationBoundaryTest` verifies view/create/update grants and selected-seller rejection before package/component repositories. |
| ProductImageService | listVendor, upload, deactivate, vendorImage, publicList, publicImage | Vendor metadata/object access requires active membership and PRODUCT_VIEW/UPDATE; image content signature is validated (PNG/JPEG/WebP, 5 MB max), object keys include tenant/product; public reads require an active vendor slug and published product; deactivation is soft-delete and audited. `ProductImageServiceAuthorizationBoundaryTest` covers each direct vendor operation before repository/object-storage access and rejects a non-selected seller before public image reads. |
| CategoryAdminService | list, create, update | Vendor membership, tenant, actor and PRODUCT_* permissions; archive sub-permission. `CategoryAdminServiceAuthorizationBoundaryTest` denies list/create/update before category, assignment, sequence or audit repository access and rejects a client-selected foreign tenant. `RuntimeAuthorizationPersistedRoleTest#persistedCategoryListAndIdSelectorStayInsideAuthenticatedTenant` proves a persisted Vendor A role lists only its own categories, can update its own row, and receives a generic 404 for Vendor B's guessed category ID while the foreign row remains unchanged. |
| DiscountPolicyService | maximum, configure | Vendor membership, tenant and POS_VIEW/POS_DISCOUNT_OVERRIDE. `DiscountPolicyServiceAuthorizationBoundaryTest` directly denies missing operation grants and tenant substitution before repository, pricing or persistence interaction. |
| PosCatalogService | search, scan | POS_VIEW plus exact tenant/branch match; PosCatalogServiceAuthorizationBoundaryTest directly denies both methods for missing POS_VIEW, foreign tenant/branch selectors and unavailable assigned stock scope before product/catalogue reads |
| ProductAdminService | list, search, create, update | Vendor membership, tenant, actor and PRODUCT_*; archive and PRICE_UPDATE sub-permissions. `ProductAdminServiceAuthorizationBoundaryTest` denies list/search/create/update before product/category/assignment/sequence/audit access and rejects a client-selected foreign tenant. `RuntimeAuthorizationPersistedRoleTest#persistedProductListSearchAndIdSelectorStayInsideAuthenticatedTenant` proves a persisted Vendor A role sees only its own product list/search result and receives a generic 404 when it guesses Vendor B's product ID for update; Vendor B's product row remains unchanged. |
| ProductDetailService | detail | Public published-product projection restricted to the platform-selected active seller and published product. `ProductDetailServiceTest` verifies invalid/inactive seller rejection before product lookup; `PublicCatalogProjectionCallerInventoryTest` pins the sole Spring consumer and production invocation to `ProductDetailController.detail`, whose GET route is explicitly `permitAll()`. |
| PromotionHistoryService | history | POS_VIEW, CATALOG_PROMOTION_MANAGE and POS_DISCOUNT_APPROVE. `PromotionHistoryServiceAuthorizationBoundaryTest` directly denies missing grants and tenant substitution before product or audit repository access. |
| PromotionService | price, approve | `approve` requires authenticated vendor membership, exact tenant, actor identity, CATALOG_PROMOTION_MANAGE and POS_DISCOUNT_APPROVE before product/promotion/audit access; `price` is a non-HTTP catalogue projection called only by private `CatalogService.info`; `approve` is exposed only through `PromotionController`, which also requires both authorities at the route and delegates to the service-side tenant/actor/permission checks. `PromotionServiceProjectionCallerInventoryTest` scans Spring components to ensure only `CatalogService` and `PromotionController` inject the service, then verifies `price` call sites stay inside CatalogService and `approve` call sites stay inside PromotionController. CatalogService reaches the projection only through its existing selected-seller public catalogue, authenticated customer cart, guarded quotation and POS/checkout product paths; those entry points retain their existing authorization/ownership checks. |
| CashierSalesService | report | POS_VIEW, POS_REPORT_VIEW and POS_CASHIER_REPORT_VIEW; assigned register is required. `CashierAndSalesReportServiceAuthorizationBoundaryTest` directly denies missing permission and missing register assignment before aggregate repository access. |
| CheckoutReceiptService | receipt, reprint | POS_RECEIPT_VIEW; reprint also POS_RECEIPT_REPRINT; buyer snapshot audit uses POS_RECEIPT_VIEW. `CheckoutReceiptServiceAuthorizationBoundaryTest` directly denies missing receipt grants and missing assigned-register scope before order, line, invoice, tender, buyer or audit access. |
| CheckoutService | online, fromAcceptedQuotation, pos, cashSale, onlineList, posList, cancelOnline, cancelPos, finalizeCash, expire | `fromAcceptedQuotation` is an internal accepted-quotation conversion port. It re-resolves the authenticated global customer, verifies the customer ID, validates immutable line/total snapshots, uses the quotation-derived tenant for idempotent existing-order lookup and reserves stock through the existing InventoryService. It is called only from the customer-owned quotation decision transaction. Other methods retain their customer or POS actor/resource guards; `expire` accepts SYSTEM_DRAFT_EXPIRY only. |
| VendorPaymentAccountService | list, submit | Vendor-owned account references are tenant-scoped by active AuthorizationContext and TENANT_PROFILE_VIEW/UPDATE; references are masked on read, optimistic versions protect resubmission, and append-only events record changes. `VendorPaymentAccountServiceAuthorizationBoundaryTest` denies missing view/update grants and non-vendor actors before account/event access. `VendorPaymentAccountServiceTest.listUsesOnlyTheAuthenticatedMembershipTenantAndMasksProviderReference` verifies the list query is keyed only by the active membership tenant and the raw merchant reference is never returned. Vendor requests cannot set verification status; only a future signature-verified provider integration may mark an account VERIFIED. |
| CustomerAccess | resolve, lock | Customer identity adapter; `resolve` requires isolated authenticated CUSTOMER actor (not Vendor, Platform or a dual customer/vendor context) and exact username match; `lock` re-resolves that principal and compares its customer ID before row lock; no HTTP controller exposes either method |
| VendorCustomerCrmService | customers, notes, createNote, updateNote, purchaseHistoryOwner | Each method checks the active isolated Vendor actor and operation grants; purchaseHistoryOwner additionally requires CUSTOMER_RELATION_VIEW + POS_REPORT_VIEW and returns only the membership tenant/customer key for an existing relationship owned by that tenant. |
| VendorCustomerPurchaseHistoryService | forRelationship | CUSTOMER_RELATION_VIEW + POS_REPORT_VIEW; consumes the public CRM owner adapter, then queries orders by authenticated membership tenant plus linked customer ID, payment attempts by tenant/order and invoice by tenant/order. Read-only, bounded to 100 records; no customer-module persistence internals cross into checkout. |
| VendorAccessAuditService | recordLeadInboxRead, recordLeadAssigneesRead, recordLeadMutation, recordSiteSurveyRead, recordSiteSurveyMutation, recordQuotationMutation | Each operation requires active Vendor membership and derives tenant/actor from AuthorizationContext. Inbox reads require LEAD_VIEW; assignment reads require LEAD_ASSIGN; lead, survey and quotation mutations require LEAD_UPDATE, a supported action and a nonblank reason. `VendorAccessAuditServiceAuthorizationBoundaryTest` directly denies each method for a vendor without the relevant grant and for a customer actor before audit persistence. |
| QuotationService | create, revise, vendorCatalogue, vendorList, customerList, decide, vendorDocument, customerDocument, customerGet | Vendor create/revise/list/document operations require active tenant membership and LEAD_UPDATE/LEAD_VIEW with assigned-lead scope; `vendorCatalogue` now repeats vendor membership + LEAD_VIEW at this service boundary before delegating to CatalogService. Product snapshots use the tenant's published catalogue. Customer reads/decisions/documents resolve the global CUSTOMER identity and scope quotations by customer ID. Document generation uses immutable revision/line snapshots and appends an access audit event; acceptance and idempotent conversion reuse CheckoutService. `QuotationServiceAuthorizationBoundaryTest` directly checks denied vendor create/revise/list/document and customer list/get/document/decision paths before quotation, revision, line, audit, customer, catalogue or checkout collaborators. |
| QuotationDocumentService | vendor, customer | Download adapter only. `vendor` delegates first to `QuotationService.vendorDocument`, which enforces active vendor membership, LEAD_VIEW, tenant and assigned-lead scope; `customer` delegates first to `QuotationService.customerDocument`, which resolves and locks the authenticated customer and tenant-scopes the quotation by customer ID. The document service renders only the immutable saved revision projection returned by those guarded methods. `QuotationDocumentServiceTest` proves both delegated denials propagate before the PDF renderer is invoked; `QuotationServiceAuthorizationBoundaryTest` proves the underlying vendor/customer denials stop before quotation persistence collaborators. No direct repository access, live repricing or payment action.
| ServiceRequestService | eligibleVendorOrders, eligibleCustomerOrders, eligibleAssignees, vendorList, vendorGet, createForVendor, createForCustomer, assign, updateStatus, customerList, customerGet | Vendor reads require SERVICE_VIEW and active tenant membership; `vendorList` is tenant-wide only for SERVICE_ASSIGN-capable actors, otherwise filters by authenticated `assigned_to`, and `vendorGet` applies the same assignment check. Vendor creation requires SERVICE_CREATE and a tenant-owned paid online order; customer creation/reads bind to authenticated customer paid-order references. Assignment requires SERVICE_ASSIGN and an active same-tenant service employee. `updateStatus` rejects unsupported targets and checks SERVICE_UPDATE or SERVICE_RESOLVE before the tenant-qualified request lock/read; state-machine/version checks and event, SLA and outbox work remain transactional. |
| ServiceVisitService | eligibleAssignees, vendorList, vendorGet, create, assign, updateStatus, recordNote, customerList, customerGet | One tenant-owned visit workflow serves WARRANTY_CLAIM and SERVICE_REQUEST; exactly one tenant-qualified case FK is populated. Vendor reads require SERVICE_VIEW and tenant scope; `vendorList` is tenant-wide only for SERVICE_ASSIGN-capable actors, otherwise it filters by the authenticated `assigned_to` username, and `vendorGet` applies the same assignment check before returning details/events. Scheduling/reassignment requires SERVICE_ASSIGN and an enabled same-tenant employee with SERVICE_VIEW; progress and visit notes require SERVICE_UPDATE, completion requires SERVICE_RESOLVE, and cancellation requires SERVICE_ASSIGN. `updateStatus` rejects unsupported states and resolves the requested transition's exact permission before locking or reading the visit. Customer reads derive ownership only from the authenticated customer's paid-online order references and expose only customer-visible events. Mutations use tenant-qualified locks/optimistic versions; immutable events and transactional outbox records are written with the visit mutation. |
| ServiceSlaService | policies, updatePolicy, startForServiceRequest, startForWarrantyClaim, recordFirstResponse, closeCase, dashboard, processDueForTenant | Tenant-owned service SLA policies and case clocks; reads require SERVICE_VIEW, policy mutations require SERVICE_ASSIGN and a reason, first-response/closure updates require the existing service actor scope. The HTTP policy/dashboard methods are called only by ServiceSlaController; customer clock creation is called only by the already-authorized ServiceRequestService/WarrantyClaimService paths; actor-bound response/closure ports are called only by ServiceRequestService, ServiceVisitService and WarrantyClaimService; scheduled tenant processing is called only by ServiceSlaEscalationWorker using active TenantSummary records. `ServiceSlaTrustedCallerInventoryTest` pins these injection and call-site sets. Immutable event and policy audit rows plus conditional outbox breach events make escalation tenant-scoped and idempotent. |
| ServiceSlaEscalationService | policies, savePolicy, processDueEscalationsForTenant, queue, acknowledge | Tenant-owned escalation policy and queue operations. Interactive reads/mutations derive tenant ownership from AuthorizationContext; the scheduled worker receives only persisted active TenantSummary records. Policy changes require SERVICE_ASSIGN and a reason, acknowledgement requires SERVICE_UPDATE and a note, and all changes write immutable audit/events and transactional outbox records. `processDueEscalationsForTenant` is the scheduled worker port: `ServiceSlaTrustedCallerInventoryTest` scans all Spring component consumers and pins the exact consumers to `ServiceSlaEscalationController`, `ServiceSlaEscalationEmailHandler` and `ServiceSlaEscalationWorker`, then source-scans the due-processing invocation to require the worker as its sole call site. Escalation materialization is idempotent and tenant-qualified. A package-private recipient resolver uses the persisted outbox tenant and requires an active tenant, enabled employee, enabled/verified global identity, active role assignment and active matching tenant role before returning email recipients. |
| WarrantyService | vendorList, eligibleOrders, eligibleItems, register, customerList, customerGet | Vendor reads/registration require active membership and SERVICE_VIEW/SERVICE_CREATE; tenant is derived from AuthorizationContext. Registration locks a paid ONLINE customer order, verifies the purchased item and optional same-order installation, and writes one immutable coverage snapshot plus append-only event and outbox in the same transaction. Customer reads derive tenant/order scope exclusively from the authenticated customer's paid-order references and return a customer-safe projection without vendor-private registration identity. `WarrantyServiceAuthorizationBoundaryTest` now verifies mismatched customer identity denial propagates from the paid-order ownership port for both customer selectors before warranty database/outbox access. |
| WarrantyClaimService | submit, vendorList, vendorGet, assign, inspect, decide, resolve, customerList, customerGet, uploadCustomerEvidence, uploadVendorEvidence, vendorEvidence, customerEvidence | Customer claim creation/list/detail/evidence reads derive tenant/order ownership only from authenticated customer paid-online order references and registered coverage. Vendor operations require active membership plus SERVICE_VIEW/SERVICE_ASSIGN/SERVICE_UPDATE/SERVICE_RESOLVE and assigned-employee scope unless SERVICE_ASSIGN. Claim status changes use tenant-qualified row locks and expected versions; claim events/evidence metadata are append-only; object keys are tenant/claim-qualified and customer reads exclude internal evidence/events. `WarrantyClaimServiceAuthorizationBoundaryTest` proves missing vendor grants deny claim reads, state changes and evidence writes before JDBC/object-storage access, and mismatched customer identities are rejected before ownership lookup. `RuntimeAuthorizationPersistedRoleTest#persistedWarrantyClaimAssignmentRestrictsSameRolePeersOnListAndIdSelectors` supplies DB-backed same-tenant/same-branch same-role evidence that list/detail reads remain bound to the assigned employee unless SERVICE_ASSIGN is present. |
| InstallationService | eligibleOrders, eligibleEngineers, vendorList, create, assign, completeChecklistItem, updateStatus, customerList, customerGet, vendorGet | Vendor operations require active tenant membership and INSTALLATION_* permissions; jobs originate only from tenant-owned PAID ONLINE customer orders, engineers must be enabled with persisted INSTALLATION_VIEW, and row writes use tenant-qualified locks/version checks. `vendorList` is tenant-wide only for INSTALLATION_ASSIGN-capable actors; otherwise it filters by the authenticated `assigned_to` username. `vendorGet` enforces the same assignment restriction through `findVendor`. Checklist evidence requires INSTALLATION_UPDATE and assigned-engineer or INSTALLATION_ASSIGN scope, optimistic job version and non-empty evidence; final submission is immutable. `updateStatus` requires the existing INSTALLATION_UPDATE grant plus INSTALLATION_COMMISSION for completion or INSTALLATION_ASSIGN for cancellation before reading the job. Commissioning additionally requires every required checklist item complete. Customer operations use authenticated paid-order references and restricted customer projections. |
| CustomerProfileService | read, update | Global profile lookup is reached only through CustomerAccess.resolve for the authenticated CUSTOMER actor; update locks that principal-derived profile ID before persistence. Email remains read-only. `CustomerProfileServiceTest` denies vendor-actor read/update through CustomerAccess before CustomerRepository access. |
| CustomerAssociationService | create, preview, approve | POS sale actor or customer identity; approve requires explicit consent and one-time challenge |
| DraftRecoveryService | pos, customer | POS scope or customer identity and owned order |
| OnlineReceiptService | read, copy | Customer identity and owned online order; copy writes a customer-owned audit event |
| CustomerReceiptDocumentService | generate | Customer identity and owned PAID order via OnlineReceiptService.copy; reuses the CUSTOMER_RECEIPT_COPY audit event; renders saved snapshots only; no payment, invoice or inventory writes |
| OrderHistoryService | customer, pos, customerOrderTenant, customerDetail, posDetail, customerPaidOnlineOrderReferences | Customer order ownership or POS tenant/branch permission. `RuntimeAuthorizationPersistedRoleTest#persistedCustomerOnlineReturnWorkspaceAndCreateSelectorsStayInsideOwnedOrders` exercises two real customer identities in the same tenant: each workspace returns only that customer's online return, item and event projections; Customer A receives a non-disclosing 404 when attempting to create a return against Customer B's paid online order, and no cross-customer return row is written. |
| CustomerReturnHistoryService | history | CUSTOMER actor; order loaded through OrderHistoryService.customerDetail; only owned, paid IN_STORE purchases are queried; tenant derived from the returned owned Order entity; customer-safe projection only. `CustomerReturnHistoryServiceTest` verifies both foreign-order 404 and mismatched-customer 403 propagation before any return, item or cash-refund repository access. |
| PaymentCheckoutService | tenderStatus, tender, finalizeTenders, status, start, confirm, unknown, reviewStatus, awaitingReview, finalizeVerified, verifyEvidence | Owned order plus customer/POS actor and operation-specific tender permissions |
| SaleDiscountService | calculate | Internal checkout calculation; applied discounts require POS_DISCOUNT_APPLY before tenant policy lookup, plus a reason and tenant policy. `SaleDiscountServiceTest#missingPermissionDeniesAppliedDiscountBeforeTenantPolicyRead` asserts an ungranted applied discount does not query the tenant policy |
| SalesReportService | report | POS_VIEW and POS_REPORT_VIEW; assigned register is required. `CashierAndSalesReportServiceAuthorizationBoundaryTest` directly denies missing permission and missing register assignment before aggregate repository access. |

| VendorTenantReportService | report | POS_REPORT_VIEW; direct service guard; tenant-wide overview derives only the authenticated vendor membership tenant and performs separate order, item, tender, outlet and customer aggregates; no client tenant/branch selector. `RuntimeAuthorizationPersistedRoleTest#persistedVendorTenantReportTotalsAndTopProductsStayInsideAuthenticatedTenant` proves a real persisted Vendor A session sees only Vendor A's paid order totals and product ranking even when Vendor B's larger paid order exists and a forged tenant header is supplied. |
| VendorTenantRefundAnalyticsService | report | POS_REPORT_VIEW + POS_REFUND_VIEW; direct service guard; derives tenant only from authenticated membership and aggregates immutable POS cash-refund headers and lines separately. `RuntimeAuthorizationPersistedRoleTest#persistedVendorRefundReportAggregatesOnlyAuthenticatedTenantRefunds` verifies a real persisted Vendor A sees only its own refund count, cash, units, net and tax, despite a larger Vendor B refund and a forged tenant header. |
| VendorInvoiceRegisterService | list | INVOICE_VIEW; direct service guard | authenticated vendor membership and tenant derived from active AuthorizationContext; tenant predicates bind all invoice/order/confirmed-payment queries; date, channel and pagination filters are bounded |
| TenderReviewService | review | Thin review orchestrator. `verifyEvidence` is always the first operation and enforces the caller's tender-review actor/permission/order scope in `PaymentCheckoutService`; only a `CONFIRMED` evidence result proceeds to `finalizeVerified`, which repeats the finalization ownership and permission boundary. `TenderReviewServiceAuthorizationBoundaryTest` proves a denial from `verifyEvidence` propagates and `finalizeVerified` is not called. |
| VendorCustomerService | associate, associate | Trusted internal call from CustomerAssociationService.approve only; exact `system:customer-association` principal plus `SYSTEM_CUSTOMER_ASSOCIATION` authority required before relationship repository access; MANDATORY transaction and original customer context restored by caller |
| ReceiptDocumentService | generate | POS receipt/reprint permissions and owned receipt |
| AuthenticationService | login, login, login, register, refresh, logout, authenticate, me, switchContext, revokeOtherSessions, verifyCustomerEmail, resendCustomerVerification | Authentication protocol/token/session checks; `switchContext` requires the authenticated actor's matching persisted refresh family, permits only Customer↔Vendor, validates the target vendor membership/tenant server-side, revokes the prior family and issues a new one; verification methods delegate to the one-time email-token flow and never create a pre-verification session |
| CustomerEmailVerificationService | sendInitial, resend, verify | Public registration and resend operations use generic responses; 256-bit random one-time token stored only as SHA-256, 24-hour expiry, single-use lock/consume, 60-second resend cooldown; verification requires an enabled customer profile and is audited by identity lifecycle records |
| IdentityProvisioningServiceImpl | ensureVendorEligible, issueInvitation, invitationStatus, acceptInvitation | Platform tenant-create or vendor USER_CREATE for issue; invitationStatus is token-free and called only after VendorRoleService tenant-scoped employee authorization; acceptance is one-time token-authorized |
| JwtService | decoder, issue | Security infrastructure; decoder is consumed by Spring Security, issue is called by AuthenticationService |
| PlatformMfaService | issueEnrollment, start, complete, status | Platform identity-management permission; enrollment token hash/expiry/one-time checks; status actor binding |
| InventoryService | publicInStock, publicAvailableAtLeast, available, atBranch, atBranchForPos, requirePosStockLocation, requirePosStockScope, issue, receive, reserve, release, consume, inspectReturn | `requirePosStockLocation` validates vendor membership, tenant/branch and the sole active server-designated POS_DEFAULT location; `requirePosStockScope` additionally requires POS_VIEW, an active branch/register assignment and the cashier's OPEN session. Stock mutations enforce INVENTORY_* or POS permission, server-resolved location, tenant/branch/actor, persisted order/session ownership or system-expiry authority |
| CatalogProductSerialTrackingPolicy | serialTrackingRequired | Inventory-owned port implementation; MANDATORY transaction and INVENTORY_RECEIVE method guard; independently validates authenticated vendor membership, tenant, branch, actor and INVENTORY_RECEIVE before locking the tenant-owned product and reading the persisted serial-tracking flag. Called only by StockReceivingService.receive. `CatalogProductSerialTrackingPolicyAuthorizationBoundaryTest` directly denies missing permission, foreign tenant, foreign branch, mismatched actor and forged customer context before `ProductRepository.locked`. |
| StockReceivingService | receive, list | Vendor membership, tenant/branch, actor and INVENTORY_RECEIVE/VIEW |
| WarehouseInventoryService | warehouses, warehouseStock, createWarehouse, updateWarehouse, transfers, transfer, createTransfer, createTransfer, approve, cancel, dispatch, receive, receive | Every public method independently resolves the active vendor membership and operation-specific INVENTORY_VIEW/INVENTORY_TRANSFER grant before JDBC access. Tenant comes only from AuthorizationContext; source branch is the authenticated active branch; destination branch and warehouse IDs are tenant-qualified; transfers use row locks, maker-checker approval, optimistic versions, idempotent receipts, append-only transfer events and signed immutable movement ledger entries with transactional stock changes. Serial-tracked products reserve exact tenant-owned inbound serials at their source location, dispatch them into transit, reconcile exact partial receipts and retain unresolved units as discrepancies; serial positions are tenant scoped and serial movement history append-only. Branch stock remains in the existing POS inventory table; warehouse stock is separate. `WarehouseInventoryServiceAuthorizationTest` verifies direct denials before JDBC, and `RuntimeAuthorizationPersistedRoleTest#persistedRoleIsBoundToSameTenantBranchAndAssignedRegisterResources` proves persisted `INVENTORY_VIEW` actors can enumerate only their own same-tenant branch warehouse. |
| MembershipService | resolve, access, hasMembership, require, provisionInitialVendorAdmin | `MembershipServiceTrustedCallerInventoryTest` pins the exact concrete and resolver-interface consumer sets and each production call site; `require` has no production caller. `resolve` supplies revalidated membership to AuthenticationService and AuthorizationContext before tenant actor context construction; `access` is used by VendorRoleService to re-resolve active persisted permissions for role operations and by local-profile transactional `LocalCustomerRequestMail` to validate tenant-scoped `LEAD_VIEW`/`LEAD_ASSIGN` recipients before notice delivery; the adapter is guarded by `@Profile("local & !prod & !production")` and runs as an after-commit transactional event listener; `hasMembership` prevents customer/vendor/platform identity overlap. These are security-infrastructure ports, not HTTP methods. `provisionInitialVendorAdmin` requires PLATFORM_TENANT_CREATE before membership/grant/JDBC writes and has direct vendor-context deny-before-side-effect coverage. |
| ShipmentService | eligibleOrders, shipments, createShipment, addEvent, customerShipments, customerShipmentFeed, captureSerialAssets, vendorSerialAssets, customerSerialAssets | Vendor read/write methods independently require shipment permissions and active tenant membership; direct tests also deny customer actors carrying forged shipment grants before JDBC. Customer shipment and serial tracking obtains tenant only from OrderHistoryService-owned order references after authenticated ownership proof; direct tests prove a delegated customer-identity denial propagates before JDBC for the feed, per-order tracking and serial methods. `RuntimeAuthorizationPersistedRoleTest#persistedCustomerShipmentFeedTrackingAndSerialSelectorsStayInsideOwnedOrders` proves two real customer sessions in one tenant can see only their own shipment feed, per-order tracking, safe event projection and serial assets; cross-customer order/serial selectors return 404. Serial capture validates paid order-line quantities and tenant-unique serial numbers; installation links and serial event history are append-only |
| VendorRoleService | roles, role, roleAccessHistory, delegablePermissions, create, applyTemplate, update, deactivate, employees, employeeBranches, createEmployee, assignRoles, assignRegisters, updateBranch, disableEmployee, reactivateEmployee, invitationStatus, resendEmployeeInvitation, employeeAccessHistory, effectivePermissions | Role/employee operations require method-specific vendor permissions and tenant/branch scope; invitation status and resend first resolve the employee inside the authenticated tenant. Status is token-free and read-only; resend requires USER_CREATE + ROLE_ASSIGN, rotates the existing one-time token, and audits the result; employeeAccessHistory requires USER_VIEW, resolves the employee within the authenticated tenant before reading only that tenant's subject_username audit rows, and is read-only with a 50-event bound; roleAccessHistory requires ROLE_VIEW, resolves the role within the authenticated tenant before reading the same tenant's role and role-assignment events, and is read-only with a 50-event bound. employeeBranches requires USER_VIEW, USER_CREATE or USER_UPDATE and returns only the authenticated tenant's branch ID/name choices. Effective permissions are resolved from active tenant role assignments and filtered by tenant entitlements. delegablePermissions exposes only current actor grants that remain valid in the persisted membership, tenant entitlement and vendor permission registry; it is read-only and cannot widen delegation. |
| PlatformAdminService | onboard, update, transition, tenants, dashboard | Platform identity and specific PLATFORM_TENANT_* / PLATFORM_ANALYTICS_VIEW permissions |
| PlatformAuditServiceImpl | record, search | Action-mapped platform permission on writes; PLATFORM_AUDIT_VIEW on search |
| PlatformConfigurationServiceImpl | put, list | PLATFORM_CONFIG_MANAGE for writes and reads |
| PlatformSupportServiceImpl | grant, revoke, recent | PLATFORM_SUPPORT_ACCESS for support access operations; platform audit/view policy for recent |
| ReportExportService | sales, refunds | POS/report/export/refund permissions; tenant/branch actor scope and export audit. `RuntimeAuthorizationPersistedRoleTest#persistedSalesExportContainsOnlyTheAuthenticatedBranchAndWritesScopedAudit` proves a persisted Branch A cashier export excludes a larger same-tenant Branch B sale and records the CSV audit against only Branch A. |
| BranchPolicyService | find, lock, current, update, createRegister | find/lock require POS_VIEW and exact tenant/branch; writes require POS_SETTINGS_MANAGE |
| VendorWorkspaceDisplayService | display | A trusted presentation adapter called only through AuthenticationService's authenticated account projection after the active vendor membership has been revalidated. It obtains the current tenant/branch from AuthorizationContext.current(), requires vendor membership, reads the branch through the retail-owned tenant-qualified BranchConfigurationRepository and the vendor name through TenantLifecycleService.get; read-only and not an HTTP endpoint. `VendorWorkspaceDisplayServiceTest.displayPortHasOnlyTheAuthenticatedAccountPresentationConsumer` scans Spring component injection and production call sites to pin AuthenticationService as the only consumer and call site. |
| BranchProvisioningServiceImpl | createInitialBranch | Platform identity plus PLATFORM_TENANT_CREATE |
| PosService |scope, authorize, authorizeCustomer, requireAssignedRegisterScope, requireOpenPosScope, products, activeSessions, sessionDetails, resume, open, reopen, requireOpen, requireOpenForTender, requireAssignedSession, requireOpenForPaymentReview, requireOpenResourceSession, requireAssignedResourceSession, requireOpenForCustomer, lockOutlet, lockInventoryOutlet, allocateReceipt, allocateReceiptForCustomer, draftAudit, customerDraftAudit, closeStatus, close, close, close, pendingVariances, reviewVariance, cashMovement, reconciliation|User-facing methods enforce POS grants; internal primitives re-check actor/tenant/branch and operation grant; customer audit verifies owned paid online order `close` enforces cashier/supervisor session state; variance queue and review enforce active register, branch and supervisor permissions.|
| RegisterDirectoryService | directory | POS_VIEW and assigned tenant/branch |
| ShiftHistoryService | history | POS_VIEW and assigned tenant/branch |
| CashRefundService | quote, pay, get, byReturn, list, copy | Return ownership, POS refund/cash permissions and scoped audit |
| RefundHistoryService | history | POS refund/history permissions and tenant/branch scope |
| RefundReportService | report | POS_VIEW, POS_REPORT_VIEW and POS_REFUND_VIEW |
| ReturnAuditService | history | POS_RETURN_AUDIT_VIEW and tenant/branch scope |
| ReturnQueueService | queue | POS_RETURN_VIEW and tenant/branch scope |
| ReturnSaleAccess | cashSale, read, lock | Internal data-plane service called by ReturnService and CashRefundService; independently validates authenticated vendor membership, exact tenant/branch and operation-specific POS_RETURN/POS_REFUND permissions before order, line or branch-policy access |
| ReturnService | eligibility, create, review, inspect, get | Order ownership and POS_RETURN_* permissions; inspect invokes guarded InventoryService.inspectReturn |
| SubscriptionPlanServiceImpl | create, revise, setActive, list | Platform subscription-plan permissions |
| TenantSubscriptionServiceImpl | create, transition, forTenant, all, statusCounts, events, billingHistory, mockInvoice | Platform subscription permissions and tenant/actor audit. Status counts require PLATFORM_ANALYTICS_VIEW and contain no tenant identifiers. |
| VendorTenantProfileService | read, update | Both operations derive tenant scope only from `AuthorizationContext.current()` after `requireVendorMembership()` and require TENANT_PROFILE_VIEW or TENANT_PROFILE_UPDATE before repository access; update locks the membership tenant, checks the expected @Version value, excludes slug/lifecycle fields, and writes a transactional append-only audit containing changed field names only. `VendorTenantProfileServiceAuthorizationBoundaryTest` denies read/update before tenant/audit repository interaction and rejects Customer actors carrying forged profile grants. |
| TenantService | create, updateProfile, transition, assignOnlineBranch, get, findBySlug, selectedOnlineVendor, activeVendor, activeVendors, isActive, lockActive, onlineBranch, statusCounts, search, allowsOnline | Mutations require platform identity and specific tenant lifecycle permission. `isActive` is consumed by MembershipService.access during identity resolution; `get` is consumed by platform-admin/onboarding/subscription orchestration after platform authorization, CatalogService/cart/checkout flows after customer or vendor scope is established, and VendorWorkspaceDisplayService after AuthenticationService has verified the active authenticated vendor membership. `selectedOnlineVendor` resolves the sole public seller from the fixed platform configuration key and requires ACTIVE lifecycle status; `activeVendor(slug)` rejects every other slug. `activeVendors` is an internal bounded enumeration for the scheduled SLA worker, not a public directory; `TenantServiceDirectoryValidationTest.activeVendorEnumerationUsesOnlyActiveNonblankTenantRowsForScheduledWorkers` verifies its ACTIVE-only repository selector and blank-slug exclusion, and `ServiceSlaTrustedCallerInventoryTest.activeTenantEnumerationRemainsExclusiveToTheScheduledSlaWorker` pins its only production call site. `onlineBranch` is called after customer checkout authorization. |
| DraftExpiryJob | scheduledCleanup, runBatch | Trusted system worker; installs SYSTEM_DRAFT_EXPIRY only around CheckoutService.expire; processes persisted due drafts in bounded batches |
| ReservationCleanup | sweep | Unscheduled compatibility facade in checkout.internal; delegates to DraftExpiryJob.scheduledCleanup and installs no authority itself. `ReservationCleanupTest` verifies the compatibility entry point delegates exactly once to `DraftExpiryJob.scheduledCleanup` and performs no independent work |

| PlatformIdentityQueryService | list | PLATFORM_IDENTITY_MANAGE; platform actor only; read-only identity inventory; repositories remain inside identity module |

### 9.1 InventoryService caller graph (INV-SVC-002)

| Inventory method | Production caller(s) | Authorization boundary |
|---|---|---|
| publicInStock / publicAvailableAtLeast | CatalogService and customer CartService projections | Returns boolean availability only; no exact quantity is exposed |
| available / atBranch | Inventory/report internal query surface | INVENTORY_VIEW plus authenticated tenant/branch |
| atBranchForPos | CatalogService.posProducts | POS_VIEW plus authenticated tenant/branch |
| issue | No production caller found; test/administrative adjustment surface only | INVENTORY_ADJUST plus authenticated tenant/branch |
| receive | StockReceivingService.receive | INVENTORY_RECEIVE plus actor/tenant/branch; MANDATORY transaction retained |
| reserve | CheckoutService.online/pos draft creation | Persisted order channel, tenant, stock branch and customer/cashier owner checked |
| release | CheckoutService cancellation; PaymentCheckoutService payment-resolution path; DraftExpiryJob | Customer/order owner or POS cancellation/payment-resolution grant; expiry requires SYSTEM_DRAFT_EXPIRY |
| consume | CheckoutService cash finalization and PaymentCheckoutService tender completion | Customer/order owner or POS sale/payment-confirmation permission |
| inspectReturn | ReturnService.inspect | Approved return, actor/tenant/branch and POS_RETURN_INSPECT |

### 9.2 Other internal data-plane caller graph

- `PosService.requireOpen`: CheckoutService POS draft/cash sale, ReturnService and CashRefundService; now re-checks one of POS_SALE_CREATE, POS_RETURN_CREATE or POS_REFUND_CASH_RECORD and authenticated scope.
- `PosService.requireOpenForPaymentReview`: PaymentCheckoutService.finalizeVerified only; requires the current supervisor's POS_TENDER_MANUAL_VERIFY permission while locking the original cashier's session using the order's persisted owner identity.
- `CatalogService.lockForSaleForPaymentReview`: PaymentCheckoutService.payable during independently verified terminal finalization only; it locks and revalidates the original product snapshot under POS_TENDER_MANUAL_VERIFY without granting the supervisor POS_SALE_CREATE.
- `PosService.lockOutlet`: checkout, return, cash-refund and branch-register settings flows; now re-checks tenant/branch/actor plus an operation-specific POS permission.
- `PosService.allocateReceipt`: POS checkout/payment finalization; now re-checks sale/tender permission.
- `PosService.draftAudit`: DRAFT_RESERVE, DRAFT_CANCEL, RECEIPT_REPRINT, BUYER_SNAPSHOT_VIEW and REGISTER_CREATE are mapped to their specific permissions; SALE_COMPLETE and INVOICE_ISSUE accept either the cashier's POS_SALE_CREATE or the independently authorized supervisor's POS_TENDER_MANUAL_VERIFY.
- `PosService.customerDraftAudit`: OnlineReceiptService.copy only; verifies current customer ID and the matching paid ONLINE order before writing.
- `VendorCustomerService.associate`: CustomerAssociationService.approve only, after customer identity, explicit consent, the one-time challenge, owned in-store draft and open-session checks. The caller temporarily installs the exact `system:customer-association` principal plus `SYSTEM_CUSTOMER_ASSOCIATION`; the service independently rejects any other principal/grant before relationship repository access. The original customer context is restored in `finally`; the write remains `Propagation.MANDATORY`.
- `CustomerAccess.resolve/lock`: CartService, CheckoutService online/onlineList/cancelOnline, CustomerAssociationService.preview/approve, OnlineReceiptService.read, OrderHistoryService.customer/customerDetail and customer-facing PaymentCheckoutService flows. The adapter independently requires an isolated `AuthorizationContext.isCustomer()` actor (not Vendor or Platform), exact authenticated username, and re-resolves the current customer ID before row lock; it returns a non-disclosing 404 for a different customer's ID. The resolver itself is not exposed through an HTTP controller.
- `ReturnSaleAccess.cashSale`: CashRefundService.context only after POS_VIEW, POS_REFUND_VIEW, POS_REFUND_APPROVE and POS_REFUND_CASH_RECORD; the data-plane service repeats vendor/tenant/branch and all four permission checks before order/policy/item reads.
- `ReturnSaleAccess.read`: ReturnService.eligibility only after POS_VIEW, POS_RETURN_VIEW and POS_RETURN_CREATE; the data-plane service repeats membership/tenant/branch and permission checks before order reads.
- `ReturnSaleAccess.lock`: ReturnService.create/review/inspect through its private `locked` orchestration only; the data-plane service repeats membership/tenant/branch, POS_VIEW/POS_RETURN_VIEW and at least one relevant POS_RETURN_CREATE/POS_RETURN_APPROVE/POS_RETURN_INSPECT permission before order/policy/item reads.
- `CatalogAvailabilityService.changed`: InventoryService is the only publisher found for StockAvailabilityChanged; the listener updates a tenant/branch/product projection in the same transaction.
- `CashDrawerProjection.record`: CheckoutService publishes CashTenderRecorded only after persisting a confirmed cash tender; the listener writes the drawer-tender projection under `Propagation.MANDATORY` in the existing transaction.
- `DraftSessionProjection.changed`: CheckoutService publishes PosDraftStateChanged as a draft transitions; the listener inserts/deletes the tenant/branch/cashier/session/order tuple under `Propagation.MANDATORY` in the existing transaction.
- `SaleDocumentsService` and `BuyerDetailsService`: package-private orchestration helpers called from CheckoutService/CheckoutReceiptService, not public HTTP service entry points.
- Public catalogue surface: MarketplaceController exposes `CatalogService.vendors/products(slug)/categories(slug)`; CatalogSearchController, ProductDetailController and VendorDirectoryController expose search/detail/directory routes with `permitAll()`. `CatalogSearchService` and `ProductDetailService` resolve an ACTIVE vendor by public slug, then query only tenant-owned published products/categories and return public catalogue fields. They do not confer vendor administration or POS inventory access.
- Internal catalogue port boundary: tenant-ID overloads on CatalogService are not HTTP-mapped; their current production use is from CartService/CheckoutService/payment/marketplace search-detail orchestration with a tenant resolved from the public vendor slug, authenticated customer cart or authenticated vendor order. Keep the tenant ID server-derived at callers; add an explicit service guard if any future controller exposes one of these ports.

### 9.3 Scheduled, event, webhook and asynchronous entry-point audit (INV-SVC-003/005/006)

- `DraftExpiryJob.scheduledCleanup` processes at most 100 expired drafts per batch with the exact `system:draft-expiry` principal and restores the previous SecurityContext. `SubscriptionGraceExpiryJob.expireGrace` processes up to 100 due subscriptions per batch. It uses `subscriptions.grace-expiry-delay-ms` (60 seconds by default) and records events as `system:subscription-grace-expiry`, a disabled identity with no grants.
- `CheckoutService.expire` now requires both SYSTEM_DRAFT_EXPIRY and the dedicated `system:draft-expiry` principal before repository access. `InventoryService.release` validates the same principal before even querying the order; a normal authenticated principal carrying a forged reserved grant is rejected before JPA ownership or reservation access. `DraftExpiryAuthorizationTest` asserts no repository interaction for forged worker authority.
- `CatalogAvailabilityService.changed` consumes StockAvailabilityChanged from InventoryService. Two additional synchronous listeners are present: CashTenderRecorded → CashDrawerProjection.record and PosDraftStateChanged → DraftSessionProjection.changed. `BackgroundEntryPointInventoryTest` asserts this exact listener inventory.
- No `@Async`, message consumer, startup runner, outbox processor, webhook controller, or provider callback endpoint was found in the reviewed backend Java/controller tree. The payment module currently exposes authenticated application operations; it does not implement provider-to-server webhook callbacks. Do not add signature-validation logic for a nonexistent adapter.



The latest workflow [#45108345529](https://github.com/rambrij/solar-energy-platform/actions/runs/45108345529) completed SUCCESS on code commit `f429125f8e3f20c712e5a6b921687069e032c016` on `feature/develop-authorization-gap-analysis`. The dedicated **P0-02 service-boundary authorization acceptance** step passed on both H2 and MySQL 8.4. The full H2 and MySQL 8.4 suites each passed 737 tests (H2: 14 skipped; MySQL: 0 skipped), and frontend plus Playwright jobs passed. `ServiceBoundaryMethodInventoryTest` passed 2/2 on both database lanes. The P0-06 generated report also completed on both lanes: 41/41 actor scenarios, 18/18 actor-context cases, 130 missing-permission checks, 131 anonymous route checks, 66 VIEW-only mutation denials, and zero protected routes without persisted matching-actor authorization evidence.

**P0-02 disposition: IN PROGRESS — NOT ACCEPTANCE-COMPLETE.** The new run proves that the expanded configured gate and full regression suites pass on this commit. It does not automatically close the separately defined exhaustive service-boundary criteria. INV-SVC-007's route-level matching-actor, anonymous and missing-permission evidence is now green for the current live protected endpoint inventory; retain the explicit distinction between that endpoint evidence and the complete database-backed role × tenant × branch × resource negative cross-product if additional resource/assignment combinations remain unenumerated. INV-SVC-008 remains open until every remaining public application-service method is either covered by a direct denial/no-persistence/no-adapter assertion or explicitly classified as public-read/trusted-internal with source-backed caller evidence. Do not mark P0-02 COMPLETE based solely on the green workflow.

No production authorization policy or test was weakened to obtain this result. Re-run these gates whenever a service method, controller operation, tenant-owned resource, event listener or scheduled entry point is added.


### INV-007 — inbound serial receiving (2026-11-28)

`StockReceivingService.receive` retains its mandatory caller transaction, assigned-outlet lock, authenticated vendor/tenant/branch/actor checks and `INVENTORY_RECEIVE` grant. It locks the tenant-owned product before reading the serial-tracking policy, requires exactly one normalized unique serial per unit for tracked products, and writes inbound serial identities in the same transaction as the stock receipt. Idempotency replay compares the normalized serial list. `ShipmentService.captureSerialAssets` requires an unused inbound serial belonging to the same tenant/product when tracking is enabled; legacy non-tracked product capture remains compatible. Database uniqueness and composite foreign keys are the final integrity boundary.


## 10. Current feature-branch follow-up — 2026-12-06

The current implementation branch is `feature/phase1-implementation-gap-analysis`, based on the reviewed `develop` baseline. The current increment does not modify `develop`, production schema migrations, tenant scope, role definitions or existing business workflows.

Added direct service-boundary evidence:
- `PlatformIdentityQueryService.list` now repeats the platform-only actor and `PLATFORM_IDENTITY_MANAGE` checks at the application-service boundary before reading the platform identity/grant repositories; the controller check remains in place.
- `QuotationService.vendorCatalogue` now repeats the vendor-membership + `LEAD_VIEW` requirement before delegating to the already-guarded catalogue read.
- Direct no-side-effect tests now cover `SolarPackageService`, `ProductImageService`, `CategoryAdminService`, `ProductAdminService`, `PlatformIdentityQueryService`, `QuotationService.vendorCatalogue`, every public `VendorAccessAuditService` operation, `VendorPaymentAccountService`, `VendorTenantProfileService` and `ServiceSlaEscalationService`.

**Disposition:** INV-SVC-008 has materially expanded source-backed classifications and direct service-denial coverage, but remains **IN PROGRESS** until all public application-service methods meet the defined direct-denial or explicit trusted/public caller-evidence criterion. INV-SVC-007 also remains **IN PROGRESS** until the exhaustive persisted role × tenant × branch × assigned-resource cross-product is recorded for every relevant protected resource family and selector. The current branch CI run must pass on the exact final commit; previous historical run references above do not certify this branch head.


### 10.1 Same-tenant branch/resource runtime evidence — 2026-12-07

PosTest#p006CashierHttpChecksSameBranchUnassignedRegisterAndForeignSession now includes a second persisted employee and register in a second branch under the same tenant. It verifies denial/no-session-persistence for (1) branch A cashier → branch B register and (2) branch B cashier → branch A session, while proving each cashier can still open its own assigned register. The runtime matrix records both cases independently. This is a concrete branch-dimension addition, not certification of every branch-bound resource family or every role combination.

P202MysqlPersistenceIntegrationTest#tenantRoleAndResourceCompositeForeignKeysRejectCrossTenantInsertAndUpdateOnMysql now also exercises employee-role and employee-register assignments across two branches of the same tenant, including positive exact-branch tuples and negative INSERT/UPDATE tenant or branch substitutions.


MySQL follow-up for commit a23d7e9: the first full MySQL suite run exposed two scalar snapshot assertions that became non-unique after the new valid branch-B assignment was added. Both snapshot queries are now scoped to the original tenant-A / branch-A / role tuple. This is a fixture assertion correction only; it does not relax or change any FK or authorization constraint.


### 10.2 WarehouseInventoryService direct-denial coverage increment — 2026-12-07

WarehouseInventoryServiceAuthorizationTest invokes all four reads (warehouses, warehouseStock, transfers, transfer) under an actor with INVENTORY_TRANSFER only and all nine mutation signatures (createWarehouse, updateWarehouse, both createTransfer overloads, approve, cancel, dispatch and both receive overloads) under an actor with INVENTORY_VIEW only. Each direct invocation must return 403 and produces no JDBC or event-publisher interaction. An authorized lookup test verifies the warehouse selector is bound by both authenticated tenant_id and branch_id, with 404 for a warehouse outside the active branch.

### 10.3 Tenant composite-FK metadata reconciliation — 2026-12-07

P202's MySQL metadata audit compares the live ordered child/parent column tuples for the complete **225-edge** tenant-owned composite FK inventory in V1 against an explicit manifest spanning **97 child tables**. The earlier 107-edge/52-child-table counts were preliminary and incomplete; the parser correction includes multiline declarations and constraints introduced through ALTER TABLE. The query inspects complete key-column rows and detects a tenant-owned FK omitting tenant_id on either side. Three historic single-column subscription relationships remain explicitly allow-listed as compatibility constraints.

P004–P008/P202 contain table-family and increasingly specific relationship-level DML probes, but this is not edge-by-edge positive and negative DML certification. The remaining per-edge foreign-parent and tenant-substitution INSERT/UPDATE reconciliation stays open.


### 10.4 Customer receipt and inventory direct-denial increment — 2026-12-07

`CustomerReceiptDocumentServiceAuthorizationBoundaryTest` checks both wrong actor domain and mismatched customer username by invoking the public document service directly. `OnlineReceiptService.copy` rejects before customer profile/order/line/invoice access and before the PDF renderer can run. `InventoryServiceAuthorizationBoundaryTest` directly checks the protected quantity, POS scope, inventory mutation, order reservation/payment and return-inspection entry points with a vendor actor missing the operation-specific grant; denied calls must have no repository, adapter or event-publisher interaction.

These tests add method-level evidence but do not close INV-SVC-007/008: customer/public projections, trusted internal callers, other protected resource families and every remaining public service method still require the documented source/caller and persisted actor/resource matrix.
### 10.4 Persisted warehouse branch-selector evidence — 2026-12-07

The persisted P006 actor scenario seeds branch-A and branch-B warehouses inside tenant 930001, then verifies the branch-B employee (with persisted INVENTORY_VIEW) can read branch-B stock but receives 404 when selecting branch-A's warehouse. Warehouse row count is unchanged. This adds a persisted same-tenant/branch selector probe; it does not certify every protected resource family.


### 10.6 Persisted branch fixture cleanup — 2026-12-07

PosTest.seed() now removes warehouse child rows (serial positions, transfer serial/event/movement rows, audit rows, inventory rows and transfers), then warehouse rows, before deleting their employee and branch parents. This keeps cross-test cleanup consistent with the composite tenant/branch/employee FKs introduced by the persisted warehouse branch-selector test.


### 10.7 Full 225-edge composite-FK manifest — 2026-12-07

The P202 manifest now includes all 225 tenant-owned composite FK definitions found in both CREATE TABLE blocks and ALTER TABLE statements in V1. The earlier 107-edge manifest omitted multiline and post-create constraints and was incomplete; this has been corrected rather than relaxing the live metadata assertion. These 225 constraints span 97 distinct child tables. Table-family DML coverage must not be described as per-edge DML proof; the per-edge positive/negative insert/update reconciliation remains open.

### 10.8 Authorization and tenant-DML continuation — 2026-12-07

GAP-01 follow-up:
- PosTest#p006ExecutePersistedEndpointActorMatrix now replays each permission-gated vendor endpoint with each persisted same-tenant vendor role that lacks the endpoint's declared grant (VENDOR_ADMIN, VENDOR_ADMIN_SUPERVISOR, SALES_MANAGER, INVENTORY_MANAGER, POS_CASHIER, ACCOUNTANT). Each request runs in a rollback transaction and must be denied with non-disclosing 403/404; the test records counts and fails on any unexpected response. This adds persisted role × operation evidence, but does not by itself prove every branch and assigned-resource selector combination.
- PosCatalogServiceAuthorizationBoundaryTest covers both public service methods (search, scan): missing POS_VIEW, tenant mismatch, branch mismatch and missing assigned stock scope are denied before product/catalogue reads.
- CatalogServiceAuthorizationBoundaryTest directly denies its guarded quotation/sale lock ports and POS stock/catalogue operations before product, promotion, category or inventory collaborators are touched.
- INV-SVC-007 and INV-SVC-008 remain IN PROGRESS until the persisted actor matrix is exhaustive for every relevant role × tenant × branch × assigned-resource selector and every public service method has direct denial/no-side-effect evidence or a source-backed trusted/public caller classification.

GAP-02 follow-up:
- P005 adds foreign-parent / tenant-substitution UPDATE probes for receipt serial assets, returns, refund items/refunds, shipment aggregates/events/serials, installation events/checklists, service-request/SLA events, warranty events/claims/evidence and service visits/events.
- P006 adds UPDATE probes for online return aggregates/items/events, serial-asset positions, inventory transfer events/movements/serial rows, serial-asset movements, installation serial links and shipment serial events.
- P007 adds UPDATE probes for CRM notes, enquiry/status events, marketplace enquiries, site surveys, quotation revisions/lines/audit events, vendor payment accounts/events and product-image metadata.
- P008 adds UPDATE probes across catalogue/package/cart/order rows, POS cash/shift records, inventory ledger, buyer snapshots, customer challenges, returns/dispositions, warehouse audit, online-return policy and service-SLA escalation rows.
- These are additional relationship-level DML checks against the existing composite constraints; they do not change migrations or relax any FK. The 225-edge P202 manifest remains the schema inventory, not a claim that every one of the 225 edges now has an independent positive and negative DML assertion. GAP-02 remains IN PROGRESS pending the explicit edge-by-edge reconciliation and proof for every FK in that manifest.

No authorization policy, tenant boundary, schema migration or production business rule was weakened or changed in this increment. CI must pass on the exact final branch head before the new tests are treated as accepted evidence.


### 10.9 Receipt and authenticated-workspace direct-denial increment — 2026-12-07

- `OnlineReceiptServiceAuthorizationBoundaryTest` invokes both public receipt methods (`read` and `copy`) directly under a persisted-shape vendor actor. Both calls must be denied by the customer-actor guard before CustomerAccess resolution or order, line and invoice repository access.
- `VendorWorkspaceDisplayServiceTest` covers the positive tenant/branch-qualified display, no-display behavior for a branch outside the authenticated tenant and customer-actor denial before repository access. `displayPortHasOnlyTheAuthenticatedAccountPresentationConsumer` adds a Spring injection scan and source-call-site scan pinning `AuthenticationService` as the sole consumer/call site, so the adapter cannot silently become an unreviewed application or HTTP entry point.
- These additions improve direct method evidence and verify the documented caller contract. They do not close INV-SVC-007/008: the full persisted role × tenant × branch × assigned-resource matrix and the method-by-method direct-denial or source-backed public/trusted caller classification still require exhaustive reconciliation.


### 10.10 Mutable commerce, inventory, warehouse and transfer parent-update probes — 2026-12-07

P004 now exercises foreign-parent UPDATE rejection for both tenant-owned parents of `cart_items` and `order_items`, for `vendor_payment_attempts` and `vendor_invoices` order ownership, and for `warehouse_inventory` warehouse/product ownership. The same fixture retains valid A/B rows and foreign-parent INSERT controls.

P006 adds direct `inventory_transfers` header UPDATE probes for source branch, destination branch, product and creator. P008 adds mutable `warehouses` UPDATE probes for branch, creator and updater, and `service_sla_escalation_policies` UPDATE probes for creator/updater. These checks exercise the existing composite constraints without changing their definitions.

This is incremental evidence, not closure: the 225-edge manifest still requires a named per-edge positive/negative reconciliation, including nullable and polymorphic references and immutable audit/event contracts.

### 10.11 Public-service denial and POS composite-parent DML increment — 2026-12-07

GAP-01:
- QuotationServiceAuthorizationBoundaryTest directly exercises all public quotation entry-point families with denied vendor/customer actors and checks that denial occurs before repositories, audit, catalogue or checkout collaborators.
- MarketplaceEnquiryServiceAuthorizationBoundaryTest directly covers both leads overloads, lead assignment/status operations and customer request/survey methods, including no-JDBC/no-repository side-effect checks.
- VendorSiteSurveyServiceAuthorizationBoundaryTest adds explicit missing-LEAD_UPDATE denials for create and update before repository/audit interactions.
- CustomerProfileServiceTest adds vendor-actor denials for both read and update before profile repository access.
- These additions close only the named service-method slices. INV-SVC-007 still needs the exhaustive persisted role × tenant × branch × assigned-resource cross-product, and INV-SVC-008 remains open for every other inventoried public method without direct-denial or source-backed trusted/public caller evidence.

GAP-02:
- P004 adds positive A/B subscription event, invoice and payment rows plus invalid foreign-subscription/foreign-invoice INSERTs and parent/tenant UPDATE substitutions. It also exercises mutable vendor-role, vendor-role-permission, employee-role-assignment and employee-register-assignment composite references with positive same-tenant controls.
- P005 adds invalid foreign order/branch/product UPDATEs for stock reservations, foreign order/session/cashier UPDATEs for active drafts, foreign branch/session/order UPDATEs for drawer tenders, and foreign order/product UPDATEs for cash refund items.
- P006 adds a foreign reviewer UPDATE on online returns using a valid approved-state shape. P007 adds CRM note updater and SLA policy updater checks, plus POS session/order branch, cashier, register, stock-branch and session tuple substitutions while preserving valid tenant-A and tenant-B session/order controls.
- These are focused additions against existing constraints and do not change migrations or weaken any constraint. They are not a claim that each of the 225 edges now has a standalone positive and negative probe; INV-DB-005 remains open until every manifest edge is individually reconciled, including nullable and immutable/polymorphic records.


### 10.12 Catalogue serial-tracking policy direct-denial increment — 2026-12-07

- Added `CatalogProductSerialTrackingPolicyAuthorizationBoundaryTest` with direct calls to the public `serialTrackingRequired` port method.
- The test covers missing `INVENTORY_RECEIVE`, tenant substitution, branch substitution, actor mismatch and a non-vendor/customer context carrying a forged receive grant. Every denial must be HTTP 403 and the product repository must remain untouched.
- This closes only the serial-tracking policy method slice. It does not close INV-SVC-007's exhaustive persisted role × tenant × branch × assigned-resource matrix or INV-SVC-008's complete method-by-method direct-denial / source-backed caller classification.


### 10.13 Reservation cleanup trusted-facade contract — 2026-12-07

- Added `ReservationCleanupTest` for the public compatibility `sweep` method.
- The test verifies that the facade delegates exactly once to the single trusted `DraftExpiryJob.scheduledCleanup` boundary and performs no independent cleanup work or authority installation.
- This is source-backed trusted-caller evidence for the facade, not a direct-denial test. The complete GAP-01 public-method and persisted actor/resource matrix remains open.


### 10.14 Same-role persisted peer / register-assignment denial — 2026-12-07

- Extended `RuntimeAuthorizationPersistedRoleTest#persistedRoleIsBoundToSameTenantBranchAndAssignedRegisterResources` with a second real user in the same tenant and branch, assigned the exact same persisted `runtime-matrix-viewer` role and view permissions.
- The assigned user reads the assigned register session (200). The same-role peer, with no `employee_register_assignments` row for that register, receives a non-disclosing 404 for the exact same session. Existing assertions continue to reject an unassigned peer session for the assigned user.
- This proves one additional persisted role × tenant × branch × assigned-resource combination. It does not close INV-SVC-007's exhaustive resource-selector cross-product.


### 10.15 Direct-denial and FK marker-uniqueness increment — 2026-12-07

GAP-01:
- Added `DiscountPolicyServiceAuthorizationBoundaryTest` for both public methods: `maximum` rejects missing POS_VIEW; `configure` rejects missing POS_DISCOUNT_OVERRIDE. Both checks assert denial before repository, pricing or persistence interaction. Both methods also reject a caller-supplied foreign tenant before those collaborators are touched.
- Added `PromotionHistoryServiceAuthorizationBoundaryTest` for its public `history` method. It directly verifies missing promotion-read grants and tenant substitution are rejected before product or audit repository access.
- These tests close only the named direct-service method slices. The complete persisted role × tenant × branch × assigned-resource matrix and source-backed classification/denial evidence for every other inventoried method remain open.

GAP-02:
- Corrected two reused source-marker references in the 225-edge manifest: the two `order_items` parent edges now have distinct same-tenant positive-INSERT markers, and each `vendor_payment_account_events` parent edge now has a distinct immutable-trigger marker.
- `TenantCompositeFkEvidenceTraceabilityTest` now rejects reuse of the same source-file/method/marker identity across different FK evidence claims, in addition to requiring exactly one marker occurrence inside the referenced method. This turns global marker uniqueness into a regression-tested invariant.

No production authorization behavior, schema, migration, FK definition or business rule changed in this increment.


### 10.16 Persisted report permission and register-assignment denial increment — 2026-12-07

- Added `CashierAndSalesReportServiceAuthorizationBoundaryTest` for `CashierSalesService.report` and `SalesReportService.report`.
- Each service now has direct invocation checks for a missing operation grant and for an actor with the operation grant but without the required active register assignment. All four denial paths assert that the corresponding aggregate repository is not queried.
- This is limited service-method and register-assignment evidence; it does not complete the role × tenant × branch × assigned-resource matrix or the remaining public-method classification work.


### 10.17 Same-role accountant report / unassigned-register runtime proof — 2026-12-07

- Extended `PosTest#p006AccountantCanReadAssignedFinancialReportsButCannotReceiveInventory` with a second persisted employee in the same tenant and branch, assigned the exact same ACCOUNTANT role ID as the report-authorized accountant.
- The assigned accountant continues to read the sales report successfully. The same-role peer has no active `employee_register_assignments` row and receives HTTP 403 for the same report selector.
- The runtime matrix records this as a distinct same-tenant/same-branch/same-role resource-assignment case. This closes one more assignment-specific scenario only; the complete resource-family and selector cross-product remains open.


### 10.18 POS receipt direct permission and register-assignment denial increment — 2026-12-07

- Added `CheckoutReceiptServiceAuthorizationBoundaryTest` for both public methods, `receipt` and `reprint`.
- Each method is exercised directly for missing operation permission and for a permission-bearing actor without an active assigned register. The four denial paths assert no order, line, invoice, tender or buyer repository access; receipt reprint is denied before the audit side effect.
- This closes only the POS receipt service-method slice. GAP-01's other public methods and the exhaustive persisted role × tenant × branch × assigned-resource matrix remain open.


### 10.19 Draft recovery direct-denial / no-read increment — 2026-12-07

- Extended `DraftRecoveryServiceTest` with direct denied-call checks for `DraftRecoveryService.pos` and `DraftRecoveryService.customer`.
- The POS denial returns 403 before `DraftRepository` is queried. The customer denial returns 403 before either `CustomerAccess.resolve` or `DraftRepository` is called.
- Existing positive-path tests continue to verify that POS recovery binds tenant, branch and cashier from the server-side POS scope and that customer recovery resolves the authenticated customer identity rather than trusting a supplied customer ID.
- This closes only the two direct-denial slices. GAP-01's full persisted role × tenant × branch × assigned-resource matrix and the direct-denial or explicit source-backed public/trusted caller classification for every inventoried method remain open.


### 10.20 Cash refund direct-denial / no-side-effect increment — 2026-12-07

- Added `CashRefundServiceAuthorizationBoundaryTest` covering all six public methods: `quote`, `pay`, `get`, `byReturn`, `list` and `copy`.
- The test invokes each method directly with an authenticated vendor context that has `POS_VIEW` but lacks refund-specific permissions. Each method must return 403 before refund, return, return-item, amount, event, sale-access or allocation collaborators are touched.
- The controller-level authorization tests remain in place; this adds the missing service-boundary/no-side-effect layer rather than replacing controller enforcement.
- This closes the six named method slices only. The full persisted role × tenant × branch × assigned-resource matrix and the direct-denial or source-backed public/trusted caller classification for every inventoried method remain open.


### 10.21 Refund and return read-service direct-denial increment — 2026-12-07

- Added denied-call/no-read assertions to `RefundHistoryServiceTest`, `RefundReportServiceTest`, `ReturnAuditServiceTest` and `ReturnQueueServiceTest`.
- Each method is invoked with a valid same-tenant/branch scope but without the required refund/report/return permission. The direct service call returns 403 before the corresponding refund aggregate, return-case or return-event repository is queried.
- Existing positive-path tests continue to assert the canonical tenant/branch predicates and assigned-register checks. No controller authorization or service policy was removed or relaxed.
- This closes only these four read-service method slices; it does not close the exhaustive protected-resource selector matrix or remaining public-method classification in GAP-01.


### 10.22 Return lifecycle and stock-receipt direct-denial increment — 2026-12-07

- Added `ReturnServiceAuthorizationBoundaryTest` for all five public return entry points: `eligibility`, `create`, `review`, `inspect` and `get`. A vendor context with only `POS_VIEW` is denied with 403 before return, item, event, sale-access or inventory collaborators are touched.
- Extended `StockReceivingServiceTest` so the public receipt-list method also rejects a vendor actor without `INVENTORY_VIEW` before querying the receipt repository. Existing direct denial for `receive` without `INVENTORY_RECEIVE` remains in place.
- These checks extend direct service-boundary evidence and do not replace controller authorization, tenant/branch ownership checks, register requirements or inventory transaction rules. GAP-01's full persisted actor/resource matrix and remaining method classifications remain open.


### 10.23 Persisted-actor warranty registration / cross-tenant denial increment — 2026-12-07

- Added `PosTest#p006VendorWarrantyRegistrationIsTenantScopedOverPersistedHttpActor` as a real HTTP integration probe for `POST /api/v1/vendor/warranties`. The test builds a paid online order through the existing customer checkout and mock-payment flow, then authenticates vendor actors through persisted users, tenant membership, roles and permissions.
- The Vendor A administrator can register the warranty for the paid order item (201); the test verifies one tenant-owned warranty row and one `REGISTERED` warranty event. A Vendor A accountant without `SERVICE_CREATE` is denied (403) without an event append. A Vendor B administrator has `SERVICE_CREATE` but receives a non-disclosing 404 for Vendor A's order; Vendor B warranty/event rows remain unchanged.
- The runtime authorization matrix now points `P006-VENDOR-WARRANTY-TENANT-REGISTER` to this persisted-actor HTTP test rather than relying only on a mocked controller test and separate service unit test.
- This closes the named warranty-registration HTTP scenario only. GAP-01's complete role × tenant × branch × assigned-resource cross-product and remaining public-method direct-denial/trusted-caller reconciliation are still open.


### 10.24 Customer order-history direct-denial / no-read increment — 2026-12-07

- Extended `OrderHistoryServiceTest` to deny all four customer entry points—`customer`, `customerPaidOnlineOrderReferences`, `customerOrderTenant` and `customerDetail`—when the caller is not in an authenticated Customer actor context.
- Each direct call must return 403 before `CustomerAccess.resolve`, order repository access, line reads or vendor-name resolution. The existing customer positive-path test continues to prove that the authenticated username is resolved to the global customer profile.
- Extended the denied-employee test to cover both POS order history and POS order detail; both reject before repository access.
- This closes the named order-history method slices only. INV-SVC-007's complete persisted role × tenant × branch × assigned-resource selector matrix and INV-SVC-008's remaining method-level denial/trusted-caller classification remain open.

### 10.25 Promotion approval cross-tenant and actor-substitution direct denial — 2026-12-07

- Extended `CatalogPromotionAuthorizationBoundaryTest` with tenant-substitution and actor-substitution denial paths for `PromotionService.approve`.
- The calls carry both required promotion grants so the test reaches the service's tenant and authenticated-actor comparisons. Both receive 403 before product, promotion, pricing or audit collaborators are touched.
- `PromotionService.price` remains a catalogue projection port invoked by `CatalogService.info`; seller selection and product visibility remain enforced by existing catalogue entry points. No public route or new caller was introduced.
- This closes two additional denial cases for one method only. GAP-01's exhaustive public-method and persisted actor/resource matrices remain open.

### 10.26 GAP-02 composite-FK evidence acceptance — 2026-12-07

- All 225 edges across the 97 tenant-owned child tables are recorded as `ACCEPTED`. The manifest contains 850 unique source-linked DML proof references, including explicit structural justifications for every `NOT_APPLICABLE` dimension.
- `TenantCompositeFkEvidenceTraceabilityTest` enforces accepted status, source file/method/marker references, exactly one occurrence per marker, global marker uniqueness, the complete edge/table census and immutable/nullable constraints.
- The exact-head workflow [#47865954731](https://github.com/rambrij/solar-energy-platform/actions/runs/47865954731) passed H2, MySQL 8.4, frontend and Browser E2E on `b4e37a272f53df521069d7b283d6b01bd29b85a4`.
- GAP-02 / INV-DB-005 is **ACCEPTED** for the consolidated V1 schema at the recorded schema blob SHA in the manifest. A schema change must regenerate and revalidate the edge ledger; this acceptance does not waive future migration review.


### 10.27 Promotion pricing projection trusted-caller regression — 2026-12-07

- Added `PromotionServiceProjectionCallerInventoryTest` to assert that only `CatalogService` and `PromotionController` inject `PromotionService`. The only `promotions.price(...)` invocation remains inside CatalogService, while the only `promotions.approve(...)` invocation remains inside PromotionController.
- This explicitly classifies `PromotionService.price` as a catalogue projection port rather than an HTTP/service selector. The projection is reached inside private `CatalogService.info` through selected-seller catalogue reads, authenticated customer cart reads, permission-guarded quotation/POS paths and checkout validation.
- The controller's only promotion service call is `approve`; its route requires both promotion authorities, and the service repeats tenant, actor and permission checks before repository access.
- This closes the source-backed trusted-caller classification for the two `PromotionService` methods when combined with the direct-denial tests for `approve`. GAP-01 remains open for the other inventoried methods and the complete persisted actor/resource matrix.


### 10.28 Persisted lead-assignment selector and same-role peer evidence — 2026-12-07

- Added `RuntimeAuthorizationPersistedRoleTest#persistedLeadAndSiteSurveyAssignmentRestrictSameRolePeersOnSelectors` as a real HTTP integration test using the seeded tenant and persisted `runtime-matrix-viewer` role.
- Two employees in the same tenant and branch receive the same persisted role with `LEAD_VIEW` and without `LEAD_ASSIGN`. Each employee sees exactly their own assigned lead in `GET /api/v1/vendor/leads`.
- The optional `request` selector returns the assigned lead to its owner but returns an empty list for a peer-owned or unassigned lead. This verifies that the resource selector cannot bypass the inbox assignment restriction.
- The test is transactional and leaves no persistent test records. It changes no role grants, tenant boundaries or lead workflow rules.
- This closes one additional persisted resource-family / selector slice for INV-SVC-007. The full tenant × role × branch × assigned-resource cross-product and the 407-method INV-SVC-008 evidence classification remain open.


### 10.29 Persisted installation-assignment selector evidence — 2026-12-07

- Added `RuntimeAuthorizationPersistedRoleTest#persistedInstallationAssignmentRestrictsSameRolePeersOnListAndIdSelectors` as a real HTTP acceptance test using persisted users, employee memberships, the exact same persisted `runtime-matrix-viewer` role, and JWT login.
- Both employees have `INSTALLATION_VIEW` but not `INSTALLATION_ASSIGN`. The test creates valid tenant-owned paid online order parents and two installation jobs, each assigned to a different employee.
- `GET /api/v1/vendor/installations` returns only the authenticated employee's assigned job. The `/{id}` selector returns the owned job and a non-disclosing 404 for the peer-owned job in both directions.
- The fixtures are wrapped in a transaction and roll back. No production authorization rule, permission grant, assignment, installation state transition, API contract or schema is changed.
- This closes one additional persisted role × tenant × branch × assigned-resource family/selector slice for INV-SVC-007. The complete cross-product and direct-denial or source-backed public/trusted caller classification for all 407 methods remain open.


### 10.30 Persisted service-visit assignment selector evidence — 2026-12-07

- Added `RuntimeAuthorizationPersistedRoleTest#persistedServiceRequestAndVisitAssignmentsRestrictSameRolePeersOnListAndIdSelectors` using two persisted employees in the same tenant and branch, the exact same persisted `runtime-matrix-viewer` role, and real JWT login.
- Both actors have `SERVICE_VIEW` but not `SERVICE_ASSIGN`. The test creates two valid tenant-owned PAID ONLINE order parents, corresponding customer-originated service requests, and one service visit assigned to each employee.
- `GET /api/v1/vendor/service-visits` returns only the authenticated employee's visit. The direct `/{id}` selector returns 200 for the employee's own visit and a non-disclosing 404 for the peer's visit, verified in both directions.
- The test is transactional; customer, order, request, visit and peer identity fixtures roll back. No production authorization rule, permission grant, case lifecycle, service assignment, API contract or schema changed.
- This closes one additional persisted role × tenant × branch × assigned-resource family/selector slice for INV-SVC-007. The complete cross-product and direct-denial or source-backed public/trusted-caller classification for all 407 methods remain open.


### 10.31 Service-visit transition permission before resource access — 2026-12-07

- Moved the existing transition-specific permission check in `ServiceVisitService.updateStatus` ahead of the tenant-qualified visit row lock/read. `IN_PROGRESS` still requires `SERVICE_UPDATE`, `COMPLETED` still requires `SERVICE_RESOLVE`, and `CANCELLED` still requires `SERVICE_ASSIGN`.
- Added direct service-boundary tests proving that a VIEW-only vendor actor is rejected for all three transition types before the visit repository is accessed.
- Added missing-permission/no-JDBC assertions for `eligibleAssignees`, `vendorGet` and `recordNote`, and extended mismatched-customer identity denial to both customer visit selectors.
- The change moves existing checks earlier and does not grant permissions, alter valid transition rules, change status state-machine outcomes for authorized actors, or change event/outbox behavior.
- This closes additional INV-SVC-008 deny-before-read evidence for the ServiceVisitService public methods. The full 407-method classification remains open.


### 10.32 Installation status transition permission before resource access — 2026-12-07

- Moved the existing transition-specific permission checks in `InstallationService.updateStatus` ahead of the tenant-qualified job lock/read. The method continues to require `INSTALLATION_UPDATE` for every status change; completion additionally requires `INSTALLATION_COMMISSION`, and cancellation additionally requires `INSTALLATION_ASSIGN`.
- Added direct service-boundary tests proving actors with only `INSTALLATION_VIEW` and `INSTALLATION_UPDATE` receive 403 for commission and cancellation before any job repository, order history or event outbox access.
- Existing lifecycle transitions, checklist completeness checks, tenant/assignment scope, optimistic version checks, immutable history and outbox behavior are unchanged for authorized actors.
- This closes two additional INV-SVC-008 deny-before-read paths. The remaining service-method classifications and exhaustive persisted actor/resource cross-product remain open.


### 10.33 Unsupported service-visit states rejected before resource lookup — 2026-12-07

- Added an explicit supported-state check for `IN_PROGRESS`, `COMPLETED` and `CANCELLED` before the service-visit row lock/read. Unsupported transition values retain a conflict response but no longer reveal whether a supplied visit ID exists.
- Added a direct service test using a vendor actor without service permissions; an unsupported status returns 409 without touching JDBC, order history, the event outbox or SLA collaborators.
- No supported transition, permission requirement, resource scope, event or outbox behavior changed.


### 10.35 Warranty-claim direct-denial and identity-binding increment — 2026-12-07

- Added direct invocation coverage for `vendorGet`, `inspect`, `decide`, `resolve`, `uploadVendorEvidence` and `vendorEvidence` with missing operation grants. Each denied call must stop before JDBC, outbox, SLA or object-storage access.
- Added mismatched-customer-identity checks for `customerList`, `customerGet`, `customerEvidence`, `submit` and `uploadCustomerEvidence`; each rejects before order-history, database or object-storage access.
- Existing controller permissions, tenant and assigned-engineer scoping, claim lifecycle, evidence validation, immutable evidence/event metadata and object-key ownership remain unchanged.
- This closes additional INV-SVC-008 direct-denial evidence for warranty-claim service methods; the exhaustive 407-method proof remains outstanding.



### 10.36 Persisted site-survey assignment selector evidence — 2026-12-08

- Extended `RuntimeAuthorizationPersistedRoleTest#persistedLeadAndSiteSurveyAssignmentRestrictSameRolePeersOnSelectors` with two persisted employees in the same tenant and branch who share the exact `runtime-matrix-viewer` role. Both have `LEAD_VIEW` and neither has `LEAD_ASSIGN`.
- The transactional fixture creates one tenant-owned lead and site survey assigned to each employee, authenticates both employees through the real login/JWT flow, and calls `GET /api/v1/vendor/site-surveys` as each actor.
- Each response contains only the authenticated employee's survey; the peer-owned survey is absent. This verifies that the persisted assignment restriction applies to site-survey list reads as well as the parent lead inbox.
- The test leaves no persistent fixture records. It changes no production code, role grants, tenant/branch boundaries, API behavior, survey lifecycle or schema.
- GAP-01 remains **IN PROGRESS**: this closes one additional persisted resource-family slice only. The exhaustive role × tenant × branch × assigned-resource matrix and the complete 407-method denial/no-side-effect or source-backed public/trusted-caller classification remain outstanding.


### 10.37 Warranty customer-selector delegated identity denial — 2026-12-08

- Added `WarrantyServiceAuthorizationBoundaryTest#customerListAndDetailPropagateIdentityDenialBeforeWarrantyDatabaseAccess`.
- Both `customerList` and `customerGet` are invoked with a username rejected by the authenticated paid-order ownership service. The expected 403 is propagated from that boundary before the warranty database or outbox is touched.
- Existing positive-path behavior continues to query only tenant/order pairs returned by the authenticated customer's paid-online order references. The test changes no customer ownership policy, vendor grants, schema or workflow.
- This closes the named delegated-denial/no-side-effect slice for the two WarrantyService customer selectors; GAP-01 remains **IN PROGRESS** for the other inventoried methods and exhaustive persisted actor/resource matrix.


### 10.38 Customer return-history identity-mismatch denial — 2026-12-08

- Added `CustomerReturnHistoryServiceTest#mismatchedCustomerIdentityStopsBeforeReturnRepositoryAccess`.
- A username that does not match the authenticated customer is rejected by the delegated `OrderHistoryService.customerDetail` boundary with 403. The history projection propagates the denial without querying return cases, return items or cash refunds.
- Existing positive-path projection remains restricted to an owned, paid IN_STORE order and exposes only customer-safe return/refund fields. No authorization policy, tenant boundary, API, return workflow or schema changed.
- This closes the direct delegated-identity denial path for `CustomerReturnHistoryService.history`; GAP-01 remains **IN PROGRESS** for the other inventoried methods and exhaustive persisted actor/resource matrix.


### 10.39 Sale-discount permission denial before tenant policy read — 2026-12-08

- Added `SaleDiscountServiceTest#missingPermissionDeniesAppliedDiscountBeforeTenantPolicyRead`.
- The test invokes `calculate` with a nonzero line discount and no `POS_DISCOUNT_APPLY` authority. It expects the existing permission denial and asserts `DiscountPolicyService.maximum` is not called, so an unauthorized request does not read tenant discount policy.
- Zero-discount calculations remain unaffected and require no override authority. No pricing formula, permission grant, tenant policy, API or schema changed.
- This adds deny-before-policy-read evidence for the `SaleDiscountService.calculate` public method; GAP-01 remains **IN PROGRESS** for the other inventoried method paths and exhaustive matrices.


### 10.40 Service SLA trusted caller and worker entry-point inventory — 2026-12-08

- Added `ServiceSlaTrustedCallerInventoryTest` to pin the only Spring components that may inject `ServiceSlaService`: `ServiceSlaController`, `ServiceRequestService`, `ServiceVisitService`, `WarrantyClaimService` and `ServiceSlaEscalationWorker`.
- The source-call inventory requires policy/dashboard HTTP calls to remain in the controller; service-request and warranty-claim clock creation to remain in their respective authorized case-creation services; actor-bound first-response/closure calls to remain in their service-domain callers; and `processDueForTenant` to remain exclusive to the scheduled worker.
- This classifies the service's public methods that accept tenant IDs, actor contexts or worker tenant summaries as trusted internal ports rather than independently exposed routes. Existing service-level vendor/permission checks and worker active-tenant selection remain unchanged.
- No production authorization behavior, role grants, tenant scope, schema or lifecycle behavior changed. GAP-01 remains **IN PROGRESS** for the remaining method-level proofs and full persisted actor/resource matrix.

### 10.41 CI startup-failure recovery checkpoint — 2026-12-08

- The push-triggered workflow run `47900195689` for commit `18ea86782286aa7efeb8efadd6a2a850ff9db2c4` concluded with GitHub Actions `startup_failure` and created no jobs. This is a runner/workflow-startup failure; it produced no application test results and is not evidence of a passing or failing GAP-01 check.
- GitHub rejected the failed-job retry request because the run was not retryable. A new push-triggered run is required to verify the current branch head.
- This checkpoint changes no application code, authorization policy, role grant, tenant/branch boundary, schema or business workflow. GAP-01 remains **IN PROGRESS** pending fresh CI validation and the outstanding method-level and persisted actor/resource evidence.


### 10.42 Quotation document adapter deny-before-render evidence — 2026-12-08

- Extended `QuotationDocumentServiceTest` with direct wrapper-call denial cases for both public methods: `vendor` and `customer`.
- The vendor case propagates the `QuotationService.vendorDocument` permission/scope denial; the customer case propagates the `QuotationService.customerDocument` authenticated-customer ownership denial. Both assert that the PDF renderer is untouched after denial.
- These tests complement `QuotationServiceAuthorizationBoundaryTest`, which proves vendor document access requires the vendor operation grant before quotation/revision repositories and that a vendor identity cannot pass the customer document identity resolver.
- The methods remain thin adapters: all actor, tenant, assigned-lead/customer ownership, revision visibility and audit checks stay in `QuotationService`; only its returned immutable saved-revision projection reaches rendering. No authorization policy, permission grant, API, PDF content policy, payment flow, tenant boundary or schema changed.
- This closes the delegated-denial/no-render proof for these two methods only. GAP-01 remains **IN PROGRESS** for the remaining public-method evidence and exhaustive persisted actor/resource matrix.


### 10.43 Tender review orchestrator delegated-denial evidence — 2026-12-08

- Added `TenderReviewServiceAuthorizationBoundaryTest` for the only public business method, `review`.
- The test invokes the service directly, makes the first delegated `PaymentCheckoutService.verifyEvidence` boundary reject with 403, asserts the same denial propagates, and verifies `finalizeVerified` is never invoked.
- This complements `PaymentCheckoutServiceTest`, which exercises the payment/tender service entry points and their actor, permission and order-scope guards. The orchestration method cannot skip evidence verification and cannot finalize after a denied evidence check.
- No payment state transition, tender policy, permission grant, customer/POS ownership rule, API contract, tenant boundary or persistence behavior changed.
- This closes the delegated-denial/no-finalization proof for `TenderReviewService.review` only. GAP-01 remains **IN PROGRESS** for the remaining public-method evidence and exhaustive persisted actor/resource matrix.


### 10.44 Service SLA escalation scheduled-port caller proof — 2026-12-08

- Extended `ServiceSlaTrustedCallerInventoryTest` to scan all Spring component consumers of `ServiceSlaEscalationService` and pin the exact set to `ServiceSlaEscalationController`, `ServiceSlaEscalationEmailHandler` and `ServiceSlaEscalationWorker`.
- Added a source-call-site assertion requiring `processDueEscalationsForTenant` to be invoked only from `ServiceSlaEscalationWorker`. The worker iterates persisted active tenant summaries from `TenantLifecycleService.activeVendors()` and passes each tenant to the bounded, tenant-qualified escalation processing port.
- Interactive controller operations continue to use the existing SERVICE_VIEW, SERVICE_ASSIGN and SERVICE_UPDATE service checks; the scheduled processing port remains non-HTTP and worker-only. No controller route, permission, tenant lifecycle behavior, queue state, notification handling or schema changed.
- This closes the source-backed trusted-caller proof for `ServiceSlaEscalationService.processDueEscalationsForTenant` only. GAP-01 remains **IN PROGRESS** for the remaining public-method evidence and exhaustive persisted actor/resource matrix.


### 10.45 Vendor payment-account list membership-tenant evidence — 2026-12-08

- Added `VendorPaymentAccountServiceTest.listUsesOnlyTheAuthenticatedMembershipTenantAndMasksProviderReference`.
- The test supplies a vendor actor whose active membership resolves to tenant 71, stubs only the tenant-qualified repository method for tenant 71, and verifies the service returns the account with its merchant reference masked. It also verifies the event repository is not involved in this read.
- This complements existing direct-denial coverage for missing `TENANT_PROFILE_VIEW`, missing `TENANT_PROFILE_UPDATE` and a customer actor carrying a forged vendor profile grant; existing submission coverage also asserts the created immutable event uses the authenticated membership tenant.
- No caller-supplied tenant selector, branch selector, provider verification grant, credential storage, schema or business workflow was introduced or changed.
- This closes the positive membership-tenant/read-projection evidence for `VendorPaymentAccountService.list` only. GAP-01 remains **IN PROGRESS** for the remaining public-method evidence and exhaustive persisted actor/resource matrix.


### 10.46 Persisted warranty-claim assignment selector evidence — 2026-12-08

- Added `RuntimeAuthorizationPersistedRoleTest#persistedWarrantyClaimAssignmentRestrictsSameRolePeersOnListAndIdSelectors` as a rollback-scoped HTTP integration test. It creates two persisted employees in the same tenant and branch with the exact same persisted role; both have `SERVICE_VIEW` and neither has `SERVICE_ASSIGN`.
- The fixture creates a tenant-owned paid online order, product line, immutable warranty registration, and three warranty claims: one assigned to each employee and one unassigned. Both employee tokens are obtained through the real login/JWT flow.
- Each employee's `GET /api/v1/vendor/warranty-claims` list contains only that employee's assigned claim. The ID selector returns 200 for the actor's claim and a non-disclosing 404 for the peer-owned and unassigned claims in both directions.
- The test runs inside a transaction so the customer, order, product, warranty and claim fixtures roll back. It changes no production authorization logic, role grant, branch/tenant boundary, warranty lifecycle, API contract or schema.
- This closes one additional persisted role × tenant × branch × assigned-resource family and its list/detail selectors for INV-SVC-007. It does not complete the full resource-family × selector cross-product. GAP-01 remains **IN PROGRESS**.


### 10.47 Vendor workspace display trusted-caller evidence — 2026-12-08

- Extended `VendorWorkspaceDisplayServiceTest` with an injection inventory and production source-call-site scan for `VendorWorkspaceDisplay`.
- The regression pins `AuthenticationService` as the only Spring component injecting the display port and the only production Java file calling `workspaceDisplay.display()`.
- Existing direct tests prove that display requires vendor membership, returns no display when the branch is not found under the authenticated tenant, reads the branch with the authenticated tenant/branch pair, and denies a customer actor before branch/tenant lookup.
- This explicitly classifies `VendorWorkspaceDisplayService.display` as a trusted presentation adapter rather than a standalone endpoint. No authentication flow, permission grant, tenant/branch binding, response contract or schema changed.
- This closes the trusted-caller proof for this display port only. GAP-01 remains **IN PROGRESS** for the remaining public-method evidence and exhaustive persisted actor/resource matrix.


### 10.48 Persisted customer shipment and serial-asset ownership evidence — 2026-12-08

- Added `RuntimeAuthorizationPersistedRoleTest#persistedCustomerShipmentFeedTrackingAndSerialSelectorsStayInsideOwnedOrders` as a transaction-rollback HTTP integration test using two distinct persisted Customer identities and real login/JWT tokens.
- Both customers have tenant-owned paid online orders, order lines, shipment records, shipment events and serial-asset records in the same tenant. Each customer's shipment feed contains only their own order and tracking reference.
- The per-order shipment and serial-asset selectors return 200 only to the owning customer. The other customer receives non-disclosing 404 responses for both tracking and serial-asset selectors, in both directions.
- The assertions also verify that the customer tracking projection omits internal event reason and actor fields and that each feed excludes the other customer's order, tracking reference and serial number.
- The fixture rolls back, and no production ownership logic, role grant, order state, tenant boundary, shipment lifecycle, API contract or schema changed.
- This closes the persisted customer actor × tenant × owned-order resource slice for shipment feeds, tracking and serial-asset selectors. The companion `ShipmentServiceAuthorizationBoundaryTest` now also invokes every vendor-facing shipment method with a customer actor carrying forged `SHIPMENT_VIEW`/`SHIPMENT_UPDATE` grants, and proves delegated customer actor denial stops feed/tracking/serial reads before JDBC. It does not establish every customer/vendor resource family or branch/resource cross-product. GAP-01 remains **IN PROGRESS**.


### 10.49 Shipment service direct actor-domain denial evidence — 2026-12-08

- Extended `ShipmentServiceAuthorizationBoundaryTest` with a direct-call test that supplies a customer actor carrying forged `SHIPMENT_VIEW` and `SHIPMENT_UPDATE` authorities, then invokes every vendor-facing shipment method: eligible-order list, shipment list, create, event append, serial capture and vendor serial-asset read. Each call is denied before JDBC.
- Added delegated-denial coverage for the customer feed, per-order tracking and serial-asset methods. A vendor identity passed as the requested username is rejected by the existing `OrderHistoryService` actor/ownership boundary; the exact denial propagates and no JDBC collaborator is touched.
- These tests complement the persisted two-customer HTTP test in §10.48, which proves successful access remains limited to each customer's own paid-online order resources.
- No production service logic, permission grant, customer ownership rule, tenant boundary, API or schema changed. GAP-01 remains **IN PROGRESS** pending the remaining public-method and persisted actor/resource evidence.


### 10.50 Active-tenant worker enumeration boundary — 2026-12-08

- Added `TenantServiceDirectoryValidationTest#activeVendorEnumerationUsesOnlyActiveNonblankTenantRowsForScheduledWorkers`. The test verifies `TenantService.activeVendors()` calls only the repository method qualified by `TenantStatus.ACTIVE`, preserves the returned active tenant order, excludes legacy blank-slug rows, and does not consult the public marketplace seller selection.
- Added `ServiceSlaTrustedCallerInventoryTest#activeTenantEnumerationRemainsExclusiveToTheScheduledSlaWorker`, which source-scans production Java and requires `TenantLifecycleService.activeVendors()` to be called only by `ServiceSlaEscalationWorker`.
- This hardens the separation between public selected-seller discovery and the bounded background worker tenant list. It adds no public endpoint, permission grant, tenant selection, lifecycle transition, schema or runtime behavior.
- This closes the positive query-contract and trusted-caller evidence for `TenantService.activeVendors` only. GAP-01 remains **IN PROGRESS** for the other inventoried public methods and exhaustive persisted actor/resource matrix.


### 10.51 Persisted cross-tenant product list, search and ID-selector evidence — 2026-12-08

- Added `RuntimeAuthorizationPersistedRoleTest#persistedProductListSearchAndIdSelectorStayInsideAuthenticatedTenant` using the real persisted Vendor A role, login and JWT path, plus a second persisted Vendor B tenant and branch.
- The product list contains Vendor A's product but never Vendor B's product. A search term that exists only on Vendor B's product returns an empty page and zero total count for Vendor A.
- The persisted Vendor A role is granted only the additional `PRODUCT_UPDATE` permission required for the selector probe. Updating Vendor B's guessed product ID returns the same 404 as an unavailable resource, and a database assertion proves Vendor B's product name and version are unchanged.
- The fixture cleanup removes its two fixed product IDs before tenant teardown. No production authorization, product workflow, role template, tenant boundary, API contract or schema changed.
- This closes one persisted tenant × product resource slice across list, search/count and update-by-ID selectors. It does not complete other tenant/customer resource families or the branch/assignment matrix. GAP-01 remains **IN PROGRESS**.


### 10.52 Persisted cross-tenant category list and ID-selector evidence — 2026-12-08

- Added `RuntimeAuthorizationPersistedRoleTest#persistedCategoryListAndIdSelectorStayInsideAuthenticatedTenant` using the persisted Vendor A role, real login/JWT authentication, and a second persisted Vendor B tenant and branch.
- Vendor A's category list includes its own category and excludes Vendor B's category. A positive update of Vendor A's category succeeds, establishing that the selector test exercises an authorized operation.
- The same Vendor A actor receives a non-disclosing 404 when updating Vendor B's guessed category ID. Database assertions verify the foreign category name and version remain unchanged.
- The test is transaction-rollback scoped and fixture cleanup removes its fixed category IDs defensively. No production authorization logic, permission grants, category lifecycle behavior, API contract or schema changed.
- This closes one persisted tenant × category slice across list and update-by-ID selectors. Search is not exposed by this category service; other resource families and the full branch/assignment cross-product remain outstanding. GAP-01 remains **IN PROGRESS**.


### 10.53 Persisted customer online-return ownership and create-selector evidence — 2026-12-08

- Added `RuntimeAuthorizationPersistedRoleTest#persistedCustomerOnlineReturnWorkspaceAndCreateSelectorsStayInsideOwnedOrders` as a rollback-scoped HTTP integration test with two persisted customer accounts, profiles, paid online orders, order lines and return/event records in the same tenant.
- Both customers authenticate through the real login/JWT path. Each `GET /api/v1/customer/online-returns` workspace contains only that customer's return ID, order, item and event message; the other customer's return and event metadata are absent.
- Customer A then submits a valid-shaped return request using Customer B's order ID. The ownership selector returns a generic 404, and database assertions prove no Customer A return was written against Customer B's order and Customer B's existing return is unchanged.
- The fixture is transaction-rollback scoped. No production ownership logic, customer identity policy, return workflow, tenant boundary, API contract or schema changed.
- This closes one same-tenant persisted customer × paid-order × online-return slice for workspace and create selectors. It does not complete other customer-owned resource families or the exhaustive role × tenant × branch × resource matrix. GAP-01 remains **IN PROGRESS**.


### 10.54 Persisted vendor report aggregate and top-product tenant isolation — 2026-12-08

- Added `RuntimeAuthorizationPersistedRoleTest#persistedVendorTenantReportTotalsAndTopProductsStayInsideAuthenticatedTenant` using the real persisted Vendor A role and JWT flow plus a second persisted Vendor B tenant and branch.
- Both tenants receive a paid online order, product line and distinct sales values. Vendor A requests the report for the fixture date while also sending a forged `X-Tenant-Id: 91002` header.
- The report contains exactly Vendor A's paid-order count, sales total, units and top-product row. Vendor B's larger amount, order ID and product name do not appear in any returned report section.
- The fixture is transaction-rollback scoped. No production report SQL, authorization policy, tenant context, role grant, API contract or schema changed.
- This closes one persisted tenant × aggregate/report resource slice. Export files, refund aggregates, other report families and the exhaustive role × tenant × branch × resource matrix remain outstanding. GAP-01 remains **IN PROGRESS**.


### 10.55 Persisted branch-scoped sales export and audit evidence — 2026-12-08

- Added `RuntimeAuthorizationPersistedRoleTest#persistedSalesExportContainsOnlyTheAuthenticatedBranchAndWritesScopedAudit` using a persisted Vendor A employee with a real branch-specific register assignment and the actual sales-export HTTP route.
- The transaction creates two paid in-store orders in different branches of the same tenant, with separate POS stock locations, registers and sessions. Only Branch A's cashier has an active register assignment.
- The generated CSV contains only Branch A's amount and branch identifier; Branch B's larger amount, branch ID and order reference are absent. The export audit row is present and tenant/branch/actor-qualified to Branch A with the expected row count.
- The test is rollback-scoped and changes no production export, permission, report, branch or register behavior. It adds no broad access to Branch B.
- This closes one persisted same-tenant cross-branch export slice. Refund exports, other output formats and the exhaustive branch/resource matrix remain outstanding. GAP-01 remains **IN PROGRESS**.


### 10.56 Persisted tenant-wide refund report isolation — 2026-12-08

- Added `RuntimeAuthorizationPersistedRoleTest#persistedVendorRefundReportAggregatesOnlyAuthenticatedTenantRefunds` with two persisted tenants, separate branches, cashiers, requesters, paid in-store orders, inspected return cases and immutable cash-refund headers/lines.
- The real Vendor A JWT requests `GET /api/v1/vendor/reports/refunds` with a forged Vendor B tenant header. The result contains only Vendor A's refund count, cash amount, units, before-tax amount and tax; Vendor B's larger refund and order identifiers are absent.
- The fixture is transaction-rollback scoped and constructs the complete tenant/branch/session/order/return/refund foreign-key chain. No production refund policy, report query, tenant boundary, API or schema changed.
- This closes one persisted tenant × refund aggregate slice only. Branch-specific POS refund selectors, refund exports and the exhaustive role × tenant × branch × resource cross-product remain outstanding. GAP-01 remains **IN PROGRESS**.


### 10.57 Persisted same-tenant cross-branch cash-refund selector and history isolation — 2026-12-08

- Added `RuntimeAuthorizationPersistedRoleTest#persistedCashRefundSelectorsAndHistoryStayInsideAssignedBranch` with Branch A and Branch B records under one authenticated tenant, separate persisted cashiers/requesters, registers, sessions, inspected returns and immutable cash-refund headers/lines.
- A persisted Branch A cashier with an explicit Branch A register assignment can list and retrieve its own refund, use its own return selector, query refund history, and print-copy its own refund. The list and history contain no Branch B row; direct Branch B refund ID, Branch B return ID and Branch B print-copy selectors return not-found.
- The test also verifies that the branch cash-refund report and CSV export contain only Branch A, the generated export audit is scoped to the authenticated tenant/branch/actor, and a successful same-branch print-copy writes its audit event while a denied cross-branch copy writes no event. The fixture is transaction-rollback scoped.
- This closes one persisted same-tenant × assigned-branch slice across cash-refund list/detail/by-return/history/report/export/copy selectors. Other export variants and the exhaustive role × tenant × branch × resource cross-product remain outstanding. GAP-01 remains **IN PROGRESS**.

### 10.58 Persisted same-tenant cross-branch cash-refund report and export isolation — 2026-12-08

- Extended `RuntimeAuthorizationPersistedRoleTest#persistedCashRefundSelectorsAndHistoryStayInsideAssignedBranch` to call the real branch cash-refund report and CSV export endpoints against persisted Branch A and Branch B refunds in the same tenant.
- The report totals include Branch A's refund amount, units, before-tax value and tax only. The generated CSV contains Branch A only; Branch B's larger amount, branch identifier, cashier and order reference are absent.
- The export audit row is verified against the authenticated tenant, branch, actor, report kind, channel and row count. The existing fixture remains transaction-rollback scoped.
- This closes one additional persisted same-tenant × assigned-branch report/export slice. Other export formats and the exhaustive role × tenant × branch × resource cross-product remain outstanding. GAP-01 remains **IN PROGRESS**.

### 10.59 Persisted vendor invoice register tenant isolation — 2026-12-08

- Added `RuntimeAuthorizationPersistedRoleTest#persistedVendorInvoiceRegisterListsOnlyAuthenticatedMembershipTenantInvoices` with paid online orders, immutable vendor invoice snapshots and confirmed tender rows for Vendor A and a separate Vendor B tenant.
- A real persisted Vendor A actor requests the invoice register with a forged Vendor B tenant header. The page and aggregate totals contain only Vendor A's invoice, issued amount and confirmed payment; Vendor B's order, invoice reference, seller, outlet and larger amount are absent.
- This closes one persisted tenant × invoice-register page/aggregate selector slice. Other invoice/report resource families and the exhaustive role × tenant × branch × resource cross-product remain outstanding. GAP-01 remains **IN PROGRESS**.

### 10.60 Persisted same-tenant cross-branch stock-receipt list and product-selector isolation — 2026-12-08

- Extended `RuntimeAuthorizationPersistedRoleTest#persistedRoleIsBoundToSameTenantBranchAndAssignedRegisterResources` with persisted Branch A and Branch B stock receipts for the same tenant and product, using the real persisted `INVENTORY_VIEW` roles and login/JWT flow.
- The actual `GET /api/v1/vendor/inventory/receipts?productId=...` selector returns only the receipt belonging to the authenticated branch in each direction. Assertions verify the peer branch's receipt ID and reason are absent, while each actor can still read its own row.
- The test also verifies the required branch POS stock-location parents and cleans its fixed receipt/product/location fixtures before the next run. No inventory mutation, receiving workflow, authorization policy, permission grant, tenant/branch scope, API contract or schema changed.
- This closes one persisted same-tenant × branch × inventory-receipt list/product-selector slice for INV-SVC-007. Receipt creation authorization and the exhaustive role × tenant × branch × resource matrix remain separate outstanding evidence; GAP-01 remains **IN PROGRESS**.


### 10.61 Persisted same-tenant cross-branch warehouse-list selector isolation — 2026-12-08

- Extended `RuntimeAuthorizationPersistedRoleTest#persistedRoleIsBoundToSameTenantBranchAndAssignedRegisterResources` with one warehouse in Branch A and one in Branch B of the same tenant. Each actor is authenticated through the real login/JWT flow and has a persisted role containing `INVENTORY_VIEW`.
- The actual `GET /api/v1/vendor/inventory/warehouses` selector returns exactly the warehouse assigned to the authenticated branch. Assertions verify the other branch's warehouse ID and name are absent in both directions.
- The existing `warehouseStock/{id}` test continues to prove a peer-branch warehouse ID returns a non-disclosing 404 while the owning branch receives 200. Fixed warehouse and stock fixture cleanup is performed before the next test run.
- This closes one persisted same-tenant × branch × inventory-warehouse list-selector slice for INV-SVC-007. It does not establish the remaining resource-family/selector cross-product; GAP-01 remains **IN PROGRESS**.
