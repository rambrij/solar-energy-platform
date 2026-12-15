# GAP-07 — Manual accessibility review and sign-off

**Status: OPEN — human review has not been recorded.**  
**Target:** WCAG 2.2 AA for core transactional screens; responsive desktop, tablet and mobile behavior.  
**Automated baseline:** `frontend/e2e/accessibility.spec.ts` runs axe-core WCAG 2.2 A/AA checks and horizontal-overflow assertions for the core route/state inventory at 390×844, 768×1024 and 1280×900. Keyboard regressions cover product and employee forms, the POS session-to-receipt flow, and the mobile workspace drawer focus trap/Escape restoration. Automated scans do not replace this protocol.

## Purpose and completion rule

This document is the review record for a real keyboard-only and assistive-technology review. Do not mark a journey complete because an axe scan passes. A reviewer must record the browser, assistive technology, viewport, result and evidence for each critical workflow. Record defects with reproducible steps and link the issue or evidence; do not put customer names, personal data, tokens or payment credentials into screenshots or notes.

GAP-07 can close only after Product/QA have approved the core-screen inventory, every required journey below has a recorded result, blockers are fixed and rechecked, and the reviewer signs the final acceptance section.

## Test environment and method

Record the tested application commit and deployment environment. Use seeded non-production accounts and non-sensitive demonstration data.

Recommended coverage:
- Windows 11 + current Chrome or Edge + NVDA.
- Windows 11 + Firefox + NVDA for a second browser/engine check.
- macOS + Safari + VoiceOver for a platform-native screen-reader pass.
- iOS Safari + VoiceOver for at least one narrow mobile transactional journey.
- Keyboard only, without mouse or touch, for every critical journey.
- Viewports: 320×568, 390×844, 768×1024 and 1280×900; also test browser zoom at 200% and reflow at 400% where applicable.

For each page, inspect the page title, one main landmark, navigation landmarks, heading hierarchy, form labels/instructions, table headers and relationships, accessible names for controls, current/expanded/selected state, error summaries, live status announcements, focus order, focus visibility and focus restoration after dialogs/route transitions.

## Automated regression coverage (supporting evidence only)

- Core customer transactional routes, customer after-sales routes, vendor operational routes, cashier session selection and Platform Administration receive axe-core WCAG 2.2 A/AA scans and horizontal-overflow checks at 390×844, 768×1024 and 1280×900.
- Product creation and employee invitation forms are opened and dismissed with the keyboard.
- The POS cashier regression uses keyboard-only interaction to open and dismiss the mobile workspace drawer, resume an assigned register, scan a SKU, navigate to Current Bill, enter cash, complete a non-production sale and reach its receipt. The cashier session, active catalogue, current bill and receipt are scanned at all three automated breakpoints.
- This evidence demonstrates browser automation only. It does not record an NVDA/VoiceOver result, approve the final Product/QA inventory, or satisfy the manual sign-off below.


## Manual journey checklist

### Global customer

- [ ] Sign in and sign out; keyboard access to authentication forms, errors and session state.
- [ ] Browse selected vendor products and solar packages; navigate filters, sorting, pagination and detail links.
- [ ] Add/update cart quantities, remove items, open cart and continue to checkout.
- [ ] Checkout validation, delivery-address selection, payment state and confirmation/error messaging. Do not run a real payment; use approved test simulation only.
- [ ] Review purchase history, order detail, receipts and vendor labels.
- [ ] Review saved carts, quotations, installations, service requests, online returns, warranties, warranty claims and engineer visits.
- [ ] Update customer profile and understand success/error announcements.

### Vendor workspace

- [ ] Navigate the sidebar groups, collapsed/expanded states and selected route using keyboard only.
- [ ] Catalogue: categories, products, solar packages, images, filters, pagination and open/close create/edit forms.
- [ ] Inventory: stock receiving, warehouse/branch selection, transfers, confirmation, validation and history.
- [ ] Employees and roles: invite employee, edit role, permission selection and assignment forms; verify focus enters and returns from each dialog.
- [ ] Customer/CRM, enquiries/leads, surveys and quotations: list/table semantics, assignment controls, detail expansion, revisions and errors.
- [ ] Shipments and installations: registration/assignment forms, status updates, serials/checklists and timeline announcements.
- [ ] Service requests, warranty coverage/claims and engineer visits: queue filters, assignment, inspection/decision forms, evidence controls and status updates.
- [ ] Finance and reporting: invoice register, report filters, pagination, exports and empty/error/loading states.
- [ ] Permission-denied and expired-session states do not leave focus lost or expose disabled actions as active.

### Physical Store POS

- [ ] Open/resume a cashier session and choose only an assigned register.
- [ ] Search/scan catalogue, add/remove items, change quantity, review totals and apply an allowed discount.
- [ ] Complete a cash sale using non-production test data and navigate the receipt without a mouse.
- [ ] Review cash drawer, cash-in/out/safe-drop and shift close; inspect validation and discrepancy messaging.
- [ ] Review POS sales history, return intake, inspection and refund screens. Split-tender refunds remain unsupported and must not be tested as an accepted workflow.
- [ ] Review tender verification and supervisor review states without entering real card/bank credentials or simulating a real provider confirmation.

### Platform administration

- [ ] Navigate the platform workspace, tenant list/detail, subscription/plan and audit views.
- [ ] Review confirmation, reason, support-access and permission-denied states using non-production records.
- [ ] Confirm that focus and announcements remain understandable after state changes.

## Per-journey review record

Copy this table for each session. A result of “pass” requires evidence; “not tested” is not a pass.

| Date/time | Reviewer | Journey / route | Browser + assistive technology | Viewport / zoom | Keyboard result | Screen-reader result | Issues / evidence link |
|---|---|---|---|---|---|---|---|
| TBD | TBD | TBD | TBD | TBD | Not tested | Not tested | TBD |

## Defect classification and retest

Record each issue with: route and actor role; exact steps; expected and actual behavior; browser/assistive technology; viewport/zoom; impact; and a privacy-safe screenshot, recording or transcript. Prioritize keyboard traps, inaccessible authentication/checkout/financial actions, missing control names, missing status/error announcements and inaccessible confirmation dialogs as release blockers.

After a fix, rerun the exact journey with the same keyboard and assistive technology, then run the automated suite on the candidate commit. Add a regression test where it can be reliably automated.

## Final sign-off

- Approved core-screen inventory: **TBD**
- Commit SHA reviewed: **TBD**
- Outstanding A/AA issues: **TBD**
- Automated accessibility workflow run: **TBD**
- Manual keyboard-only review: **NOT SIGNED**
- Manual screen-reader review: **NOT SIGNED**
- Product/QA acceptance owner: **TBD**
- Final decision/date: **OPEN**

Do not change this status to complete until the manual evidence and named sign-off are supplied.
