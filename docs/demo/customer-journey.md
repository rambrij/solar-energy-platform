# Global Customer journey and demo walkthrough

This guide follows the current customer-facing journey in Saumya Solar Marketplace: public vendor discovery, product evaluation, a single-vendor cart, reserved checkout, payment status, customer-owned receipts and orders, shipment visibility, and account security.

**This is an implementation walkthrough, not a claim that every screen in the Version 2.0 product scope is complete.** The current customer portal is a working vertical slice; installation, warranty, service-ticket and advanced online-return journeys remain future Operations work and are listed explicitly below.

Requirements references: Product Requirements Version 2.0 §§2.4–7 and 10; SRS/HLD Version 2.0 §§9–12, 23–25. The [global customer dashboard implementation note](../implementation/GLOBAL_CUSTOMER_DASHBOARD.md) records the current dashboard behavior and boundaries.

> **Local/test only.** Seed accounts and mock payment controls are public development fixtures. Use a disposable local database. Never expose the local profile, demo credentials, Mailpit or mock payment configuration on a public deployment.

## 1. Customer model and journey at a glance

A customer registers once and uses one global customer identity across vendor storefronts. The customer can have orders from multiple vendors in one customer portal, but a cart and each online order belong to exactly one vendor.

The customer identity is not a vendor employee membership. A customer can see their own transactions across vendors, but cannot see vendor-private CRM notes, lead discussions, negotiated prices, employee identities or internal audit reasons.

| Stage | Customer action | Expected result |
| --- | --- | --- |
| Discover | Browse the public marketplace | The platform-selected active online seller is shown |
| Evaluate | Open one vendor storefront and browse published products | Product details show the vendor, availability and displayed price/tax |
| Ask | Submit a product enquiry with explicit consent | The selected vendor receives the enquiry; account linking is optional |
| Select | Add products from one vendor to the cart | The cart is bound to that vendor |
| Online seller | Open the public catalogue | Only the selected active seller’s published catalogue is shown (Saumya Solar Rooftops in the initial demo) |
| Review | Preview the cart, then reserve it | Current prices and stock are rechecked; a time-limited unpaid draft and stock reservation are created |
| Pay | Check payment status and complete the available payment flow | In local demo mode, the mock provider can mark the order paid without collecting money |
| Keep records | Open My Orders, receipt and any issued invoice | The customer sees only their own order and saved transaction documents, labelled by vendor |
| Follow fulfilment | Open My Dashboard or an order detail | Customer-safe shipment details and tracking events appear after the vendor registers them |
| Manage account | Update display name or revoke other sessions | The sign-in email stays read-only in the current profile screen |

The marketplace shell and selected seller’s catalogue are public. Cart, checkout, dashboard, profile, purchase history, receipts and customer-owned tracking require the authenticated CUSTOMER actor.

## 2. Prepare the local customer workspace

1. In the repository root .env, set SPRING_PROFILES_ACTIVE=local. Follow [Clean Development Database Setup](../implementation/CLEAN_DEVELOPMENT_DATABASE.md) only when the existing database volume is disposable or needs the documented reset.
2. Start the local stack with docker compose up --build -d.
3. Open the [Marketplace](http://localhost:8080/). When using Vite directly, open http://localhost:5173/.
4. Use **Sign in / Register** in the header. Create a customer account with a unique email and a password of at least 12 characters, or use one of the seeded CUSTOMER accounts in the [local demo account matrix](README.md).
5. After signing in, confirm the header identifies the active actor as **Customer**. The customer workspace menu should show My Dashboard, Your Purchases, My Profile, cart and marketplace destinations.

For a new account, open [Mailpit](http://localhost:8025), use the verification link sent to the registration address, and return to sign in. If the link has expired, use **Resend verification email**. Seeded customer accounts are ready for sign-in.

### Seeded customer test accounts

The demo account matrix contains two CUSTOMER fixtures:

- **customer.asha@somya.local** — has explicit-consent vendor relationships with Saumya Solar Rooftops, Helio Rural Energy and Lumina Solar Lighting. This is the convenient account for a multi-vendor isolation walkthrough.
- **customer.rahul@somya.local** — has an explicit-consent relationship with Helio Rural Energy only. This is useful as a second-customer ownership check.

Their local-only passwords are maintained in the [demo account matrix](README.md), rather than duplicated here. These users have customer identities only; they are not Vendor Admin or Platform users.

If an identity also has a vendor employee membership, select **Customer marketplace** when the sign-in form asks for an actor context. Only the selected actor's permissions belong to the session. A Vendor session does not automatically become a Customer session. Use the explicit Customer/Vendor context switch only when the identity is independently entitled to both contexts. Platform administration remains a separate identity and workspace.

## 3. Discover a vendor and evaluate products

1. Open the marketplace home page.
2. Use the catalogue link for the platform-selected online seller.
3. The storefront route is /vendors/{vendor-slug}. The server checks that the requested slug matches the active online seller.
4. Search the vendor's published catalogue. Select a category and a brand, switch on **In stock only** if needed, and sort the matching products. Select **All brands** to clear the brand filter. Open **View details** for a product.
5. Review the vendor name, SKU, availability, unit price before tax, displayed tax and unit total. Availability is for the vendor's designated online stock location. Checkout rechecks availability, price and tax later.

Only active vendors and published catalogue records are listed publicly. A vendor's unpublished products, internal pricing discussion and private CRM data are not exposed through the storefront.

### Track a quotation request, enquiry, or survey

Open [Request a quote or survey](http://localhost:8080/request-quote), choose the request type, enter your name, email and message, and consent to sharing those details with the selected vendor. Sign in and select **Link this enquiry to my customer account** if you want to track it in the portal. The linked form uses your sign-in email. An unlinked request stays unlinked even if you later sign in with the same email. Save the **Request #** after the form confirms submission. If you see an error, correct it and send again.

For linked requests, go to **My Dashboard → Your requests → Load your requests**. Use **Refresh requests** to see changes. The dashboard shows the original **NEW** status and later status changes recorded by the system. In the local environment, [Mailpit](http://localhost:8025) captures the customer receipt, lead status updates, survey updates, and sent quotation emails. For an unlinked request, use its reference when following up with the vendor by email or phone.

#### Get a Quotation

| Stage | What happens | Your next action |
| --- | --- | --- |
| Request pricing | Choose **Get a Quotation** and describe the installation or equipment. Successful submission creates a **NEW** enquiry and sends a receipt to the supplied email. | Save the reference. Link the request when submitting if you want to review or accept an offer in the portal. |
| Clarify scope | The vendor may contact you, mark the lead **CONTACTED** or **QUALIFIED**, or arrange a site survey. It may mark the lead **LOST** if follow-up ends. | Reply with requested details. If a visit is needed, follow the site survey steps below. |
| Review an offer | A sent or revised offer for a linked request appears in **Purchases → My Quotations** and triggers an email. It shows saved prices, taxes, terms and validity, and offers a PDF copy. | Accept while the offer is valid, reject with a reason, or contact the vendor for a revision if the offer expires or needs changes. For a guest or unlinked request, arrange follow-up directly. |
| Pay and track | Acceptance can create one unpaid reservation if stock and seller eligibility allow it. Payment confirmation makes the order eligible for fulfilment. | Recover the reservation through the quotation checkout link and pay using an available option. Check **Your Purchases** for the order, receipt and applicable fulfilment updates. |

#### Request a Site Survey

| Stage | What happens | Your next action |
| --- | --- | --- |
| Request a visit | Choose **Request a Site Survey** and describe the location or work. This creates a **NEW** enquiry and sends a receipt. The vendor still needs to schedule the appointment. | Save the reference and respond when the vendor asks for your address or availability. |
| Review the appointment | The vendor creates a **SCHEDULED** appointment. Linked customers can see the appointment in **Your requests**. Survey updates trigger a customer email. | Select **Confirm appointment** on an upcoming linked survey, or confirm directly with the vendor for unlinked requests. Contact the vendor to ask for a different time. |
| Follow changes and outcome | The vendor can reschedule, mark the appointment **CANCELLED**, or mark it **COMPLETED**. Only findings the vendor explicitly shares appear in the customer portal. | Reconfirm a rescheduled appointment where prompted. Read the shared summary or ask the vendor for findings. If you want to proceed with an offer, follow the quotation steps when one is sent. |

#### General Enquiry

| Stage | What happens | Your next action |
| --- | --- | --- |
| Send the question | Choose **General Enquiry**, or choose **Send a product enquiry** from a product's details to include its product reference. The selected vendor receives a **NEW** enquiry and you receive a receipt email. | Save the reference and check the contact details you provided for a response. |
| Follow up | The vendor replies using the shared email or phone and records the applicable lead status. A linked account can see status history in **Your requests**. | Reply directly to the vendor. If more work is needed, follow the survey or quotation steps once the vendor schedules a visit or sends an offer. |
| Close | The vendor may mark the lead **LOST** to end follow-up. A general enquiry creates no appointment or order by itself. | Contact the vendor with your reference if you still need help. |

## 4. Build and manage the single-vendor cart

1. From one storefront, select a quantity and choose **Add or update … in cart**.
2. Open **My Single-Vendor Cart**. Review product name, quantity, current estimate and availability.
3. Change quantities, update a line, or remove a product. Use **Preview checkout** to recheck the current server-calculated amounts.
4. Remember that preview is not a stock reservation. Adding a product or viewing the cart does not place an order or take payment.

Only the selected active online seller accepts new online carts. Historical carts for POS-only vendors are retained in storage and cannot be restored or checked out.

Use **Saved Vendor Carts** to load archived carts and restore one. A restored cart uses current prices and availability. Restoring it does not reserve stock or create an order.

## 5. Reserve the cart and understand the unpaid draft

1. Choose **Reserve Vendor Cart** / **Review checkout** after checking the cart.
2. Select **Reserve your vendor cart without payment**. This sends the expected cart reference and an idempotency key; it does not send a payment.
3. Review the saved draft, vendor, line snapshots, total and expiry. The default reservation TTL is 10 minutes unless the local deployment overrides the checkout reservation setting.
4. The reservation holds stock until the displayed expiry. The status is still **DRAFT** and unpaid. It is not a confirmed purchase.
5. To cancel an unpaid draft, provide a cancellation reason and use its cancel action. The application releases the stock reservation when cancellation succeeds.
6. If the request outcome is uncertain, reload or recover the saved draft reference and inspect its server status before retrying. Do not create another draft merely because a request timed out. The same saved operation should be retried where the UI offers it.

An expired or cancelled draft cannot be paid as though it were a live reservation. Return to the cart, refresh its availability and create a new reservation only after checking the previous draft outcome.

## 6. Check payment and complete the local demo order

Online payment initiation is vendor-direct by design: customer purchase funds belong to the selected vendor's merchant context, not to the platform subscription account. **The local walkthrough below uses only the mock vendor payment adapter. It does not connect to a live gateway and does not move real money.**

For a disposable local demo, set both values in the repository root .env:

- SPRING_PROFILES_ACTIVE=local
- PAYMENTS_MOCK_ENABLED=true

Restart the backend after changing the environment. Never enable the mock flag in production.

1. In the reserved draft, choose **Check payment options / status**.
2. When the mock adapter is enabled, choose **Start test UPI payment** or **Start test card payment**.
3. The attempt is recorded as pending. Choose **Simulate successful UPI payment** or **Simulate successful CARD payment** for the selected test attempt.
4. Confirm the result shows **CONFIRMED** and the order becomes paid. The UI labels this as a test payment and states that no funds were collected.
5. Return to My Dashboard or Your Purchases and load the saved order. Use the vendor label and order reference to identify it.

If the payment provider is not configured, the app may show that online vendor payment is unavailable. That is not a successful payment. If a request times out or the payment outcome is uncertain, check payment status before taking another action. Do not start a second attempt or assume the order is paid based only on a browser message.

The real-provider settlement, merchant verification, webhook and reconciliation controls are deployment/provider work. Do not use this local mock sequence as evidence of production payment readiness. Vendor SaaS subscription billing is a separate platform-owned flow and is never the customer checkout payment.

## 7. Review your purchases across vendors

Open **Your Purchases** at /customer/purchases. The customer order history is global to the signed-in customer and is not limited to the currently selected vendor.

1. Choose **Load order history**. Orders are newest first and each row is labelled with its vendor.
2. Filter by status, order-reference prefix or receipt number, and UTC date range. Use pagination to browse the results.
3. Choose **View order** to inspect the saved line items, price/tax/discount snapshots, channel, order status, payment state and total.
4. Treat a DRAFT as an unpaid reservation, not a completed purchase. A paid purchase and a receipt are separate from an active cart.
5. Use **Open receipt** for a paid order. The saved receipt shows the vendor, order reference, issue time, line totals, payment method and linked tax invoice details when an invoice was issued under the vendor's configuration.

The order-detail request verifies that the order belongs to the authenticated global customer. Changing the order ID in the URL does not grant access to another customer's order.

### Receipts and document copies

From a paid order, open its saved receipt. **Print / save receipt copy** creates an audited copy of the saved transaction document; it does not create a new sale, payment or tax invoice. The customer PDF action downloads a PDF copy with no-store response handling. A tax invoice is shown only when one exists for that transaction; do not assume every receipt has a tax invoice.

## 8. Track shipments after the vendor registers them

Customer shipment visibility begins only after the vendor registers a shipment against a paid online order and appends tracking events.

1. Open **My Dashboard** at /customer/dashboard. Its Shipment updates section shows the ten most recently registered shipments across your paid online orders, with vendor, order, carrier, tracking reference and recent customer-safe events.
2. Use **Open carrier tracking** when an HTTPS carrier tracking URL was supplied.
3. Open the matching order under **Your Purchases → View order** for that order's shipment timeline.
4. A shipment can exist before any events have been added. In that case the customer sees the carrier/tracking reference and a message that no tracking events have been recorded yet.
5. If the shipment feed is temporarily unavailable, use its retry action. The rest of the dashboard (profile, order summary and cart) loads independently.

The vendor's **Fulfilment → Shipments** workspace is responsible for registering the carrier reference and appending delivery-progress events. Customer views omit the vendor's audit reason and employee identity. The displayed timeline is a record of events entered by the vendor; it is not proof of an external carrier API integration or a verified delivery scan.

## 9. Optional: link a verified in-store purchase to your customer account

A walk-in POS purchase can be completed without creating or signing into a customer account. A guest sale is not automatically visible in the global customer portal.

When you explicitly ask the cashier to associate an eligible purchase with your existing global account, the cashier can issue a short-lived, one-time approval link/code for that draft. The customer then completes the association:

1. Sign in using your own CUSTOMER account and open the supplied /customer/associate link.
2. Check the vendor name and purchase total shown by **Review purchase**.
3. Confirm that the purchase is the one you requested.
4. Select the explicit consent checkbox and choose **Approve account association** before the approval token expires (the current challenge window is five minutes).
5. After the sale is paid and the association is complete, the purchase can appear in your own order history. Only the current vendor relationship is created; your other vendor relationships and order history are not disclosed to that vendor.

Do not approve an association token that you did not request or cannot match to the vendor and purchase total. This is not a general account lookup or a way for a cashier to search for customers. The cashier must have a customer-requested association flow, and the customer must sign in and consent.

For a paid, verified IN_STORE purchase linked to your account, the order detail can show read-only return/refund status from the existing POS return workflow. It shows permitted return state, lifecycle timestamps, returned items and cash-refund status/amount/date. The customer screen does not create, approve or inspect a return.

## 10. Manage your profile and sessions

Open **My Profile** at /customer/profile.

- Update your display name and choose **Save profile**. Use **Discard changes** to revert unsaved edits.
- The sign-in email is displayed read-only. Email changes are not supported in this profile screen.
- Under **Account security**, choose **Sign out other devices**, confirm, and the server revokes other active sessions. The current device remains signed in.
- Use **Sign out** in the header to end the current session.

The global customer identity is shared across vendors. Profile edits do not change historic order snapshots or a vendor's transaction records. Use a separate, explicitly selected actor context if you also have a vendor employee membership.

## 11. Current customer pages and API map

| Customer page | Route | Main current behavior |
| --- | --- | --- |
| Public marketplace home | / | Start browsing without an account |
| Vendor storefront | /vendors/{vendor-slug} | Browse published catalogue and open product details |
| Published catalogue and product details | /vendors/{vendor-slug}/products and /vendors/{vendor-slug}/products/{product-id} | Browse a vendor catalogue or open a product directly |
| Product enquiry | Product details dialog | Submit vendor-directed enquiry with explicit contact-sharing consent |
| My Single-Vendor Cart | /customer/cart | Add/update/remove items, view cart, preview current prices and stock |
| Reserve Vendor Cart | /customer/reserved-cart | Create/reload/cancel unpaid online drafts and check payment |
| Saved Vendor Carts | /customer/saved-carts | Archive history and restore a saved cart |
| My Dashboard | /customer/dashboard | Profile summary, five recent orders, active cart and shipment feed |
| Your Purchases | /customer/purchases | Cross-vendor order search, details, receipt, shipment and eligible in-store return status |
| My Profile | /customer/profile | Display-name edit and sign-out-other-sessions |
| Link your in-store purchase | /customer/associate | Customer-owned preview and consent for one requested POS purchase |

Customer APIs currently used by these screens include:

| Purpose | API |
| --- | --- |
| Linked enquiries and survey appointments | GET /api/v1/customer/requests |
| Customer profile | GET and PUT /api/v1/customer/profile |
| Customer cart | GET /api/v1/customer/cart; POST /api/v1/customer/cart/items; DELETE /api/v1/customer/cart/items/{productId}; POST /api/v1/customer/cart/quote; POST /api/v1/customer/cart/switch; GET /api/v1/customer/cart/history; POST /api/v1/customer/cart/restore |
| Online draft | POST and GET /api/v1/customer/checkout/drafts; GET /api/v1/customer/checkout/drafts/{id}; POST /api/v1/customer/checkout/drafts/{id}/cancel |
| Online payment | GET and POST /api/v1/customer/checkout/drafts/{id}/payment; POST /api/v1/customer/checkout/drafts/{id}/payment/mock-confirm |
| Orders | GET /api/v1/customer/orders; GET /api/v1/customer/orders/{id} |
| Receipt and PDF copy | GET /api/v1/customer/orders/{id}/receipt; POST /api/v1/customer/orders/{id}/receipt-copy; POST /api/v1/customer/orders/{id}/receipt-document |
| Shipments | GET /api/v1/customer/shipments; GET /api/v1/customer/orders/{orderId}/shipments |
| Existing in-store return status | GET /api/v1/customer/orders/{orderId}/returns |
| POS purchase association | POST /api/v1/customer/pos-association/preview; POST /api/v1/customer/pos-association/approve |
| Other-session revocation | POST /api/v1/auth/sessions/revoke-others |

Public storefront, catalogue, product-detail and enquiry APIs are separate from the customer-owned APIs above. The vendor slug selects public content; it does not let the browser choose a customer ID or tenant authorization context.

## 12. Privacy and authorization checkpoints

- One global customer identity can view only orders whose customer ownership matches the authenticated principal.
- Customer IDs, tenant IDs and vendor membership IDs are not supplied by the customer UI as authority for an order lookup.
- Each online order belongs to one vendor. Cross-vendor order history is a customer view, not a shared vendor data pool.
- Vendor A sees only Vendor A's own customer relationship and records. Vendor B's private notes, pricing discussions, customer history and audit details are never part of the customer portal.
- A guest POS order is not attached to a global account by default. Linking requires a customer-requested challenge, sign-in, token validation and explicit consent.
- Shipment events shown to customers exclude vendor-private audit reasons and employee identities.
- Receipt and order detail requests are customer-authorized; a guessed or substituted order reference must not reveal another customer's data.
- The Platform actor is not a commercial customer or vendor. Platform support access is a separate, time-limited and audited operational capability.

## 13. Follow-up purchases and account limits

1. For an offer sent by a vendor against your verified enquiry, open **Purchases / My Quotations**. Review the revision and its valid-until date, then accept or reject the current offer. Use the revision PDF action to keep a copy. Acceptance creates an unpaid reservation. Follow **Open checkout to recover this reservation**, then select **Recover reservation by reference** to check its current status and payment options. You can also use **Recover online reservation** from the unpaid online order details in **Your Purchases**.
2. For a paid eligible order, open **Purchases / My Installations** to see vendor-shared progress, or **Service & Support** to open a case and review updates. Open **Engineer Visits** after the vendor schedules a visit.
3. Open **My Warranties** after the vendor registers coverage. Open **Warranty Claims** to submit an eligible claim and follow the outcome.
4. Open **Online Returns** for a delivered order eligible under that vendor's return policy. Select the order and items and provide a reason, then use the same page to follow the vendor decision.

These pages require the `CUSTOMER` actor and show records tied to the signed-in customer's own transactions. Cart checkout accepts an optional delivery address for that reservation. If the outcome is uncertain and you reload the page, re-enter the original address before retrying. Put the postal code on the final address line. If a vendor has a configured postal-code allowlist, checkout checks that code before reservation and again before payment. Development operators can set `CHECKOUT_SHIPPING_POSTAL_ALLOWLISTS` with entries like `vendor-slug=411001,411002`, separated by semicolons. An unconfigured vendor retains its existing checkout behavior. A quotation reservation without an address cannot proceed to payment for an allowlisted vendor. The customer profile has no saved address book, email change, or password recovery. Live provider checkout requires separate approval and configuration.

## 14. Acceptance checklist for a customer demo

- [ ] Public browsing works before sign-in; customer-only pages require the CUSTOMER actor.
- [ ] A customer can browse at least two active vendors and only their published products.
- [ ] Product enquiry submission requires the customer's explicit contact-sharing consent.
- [ ] The cart contains items from one vendor only; adding another vendor requires a visible confirmation and preserves the previous cart.
- [ ] Preview rechecks prices and stock but does not reserve stock.
- [ ] Checkout creates one unpaid draft with a visible expiry and no payment taken.
- [ ] A mock payment is labelled as a test; it cannot be mistaken for real funds.
- [ ] A paid order appears in the signed-in customer's history with its correct vendor label.
- [ ] Receipt and PDF-copy actions return only the customer's own saved document.
- [ ] A shipment appears on the dashboard/order detail only after the vendor registers it.
- [ ] A customer cannot open another customer's order by changing its reference.
- [ ] A guest POS sale is not visible until the customer explicitly requests and approves the association.
- [ ] Another seeded customer does not inherit this customer's orders or cross-vendor data.
- [ ] My Profile keeps the sign-in email read-only and can revoke other sessions.

## 15. Troubleshooting

- **Customer pages show Access denied** — Check the active actor in the header. Sign in or explicitly select Customer marketplace; a Vendor or Platform actor is not a Customer session.
- **Vendor directory is empty** — Confirm the local data is seeded and the vendors are active. Inactive tenants are not public marketplace listings.
- **Product is unavailable** — Confirm the product is published and in stock at the vendor's designated online stock location. Checkout rechecks price, tax and stock.
- **A vendor storefront is unavailable** — Return to the vendor directory. Only the selected online seller accepts online enquiries and orders.
- **The draft is expired or unavailable for payment** — Reload the draft status and cart. Do not retry by creating a second draft until the prior outcome is known.
- **Payment options are not configured** — Use the documented local mock flag only in a disposable local/test environment. A missing provider is not a successful payment.
- **Shipment updates are empty** — The vendor may not yet have registered a shipment, or no tracking events have been added. Ask the vendor to check **Fulfilment → Shipments**.
- **An in-store purchase is missing** — Confirm whether it was a guest sale. Only a customer-requested and customer-approved association links it to a global account.
- **A return section is empty** — The current customer return projection is only for paid, linked IN_STORE purchases. It is not an online-order return form.
- **A document or order is unavailable** — Confirm the signed-in customer identity and use the purchase list to locate the correct vendor-labelled order. The application intentionally does not disclose another customer's record.
- **The local seed is outdated** — Follow the clean database guide only for a disposable database; resetting the volume deletes local demo data.
