# Complete customer–vendor request lifecycle

This guide covers the synchronized marketplace workflows for **Get a Quotation**, **Request a Site Survey**, and **General Enquiry**. It describes the implemented behavior of the web portals and API. The project requirements and SRS/HLD remain authoritative for product scope. [Solution requirements (Vendor business lifecycle and Functional scope)](../../saumya-solar-energy-solution-requirements.md#8-vendor-business-lifecycle) · [SRS/HLD (CRM, checkout, operations, and notifications)](../../saumya-solar-production-ready-srs-hld.md#126-enquiry-lead-and-quotation)

For portal setup, local accounts, and unrelated features, use the [Customer portal guide](customer-journey.md) or [Vendor administration guide](vendor-admin.md).

## Common intake and access

| Step | Actor and exact UI | Data and API | System behavior and handoff |
| --- | --- | --- | --- |
| 1. Open the marketplace | Anyone opens the public home page, a published product or package, or **Request a quote or survey** at `/request-quote`. | `GET /api/v1/marketplace/storefront` resolves the seller. The catalogue and product routes resolve the public vendor slug through `CatalogService`. | Only the active, eligible seller selected by Platform Super Admin receives new online requests. In the local demo that seller is normally Saumya Solar Rooftops. Other tenants retain their private sales workspaces. |
| 2. Choose identity | A guest can send a request. To use portal tracking, choose **Sign in / Register**, verify a new account by email and sign in as **Customer**, then select **Link this enquiry to my customer account**. | `MarketplaceEnquiryForm` uses the signed-in email for a linked submission. `MarketplaceEnquiryController` passes the authenticated principal to `MarketplaceEnquiryService`. `CustomerAccess` requires Customer context for linking. | The service checks the contact email against that principal, resolves and locks its global customer profile and records explicit tenant relationship consent. A signed-in but unlinked request works like a guest request. Signing in later with the same address does not claim an earlier guest request. |
| 3. Submit | Enter name, email, optional phone, question or scope and explicit sharing consent. Click **Send enquiry**. | `POST /api/v1/marketplace/vendors/{slug}/enquiries`; public browser submission obtains CSRF through `GET /api/v1/marketplace/csrf`. Body has `contactName`, `contactEmail`, `contactPhone`, `message`, optional `productId`, `consent`, `linkToAccount`. All entry points use the same three request types. New submissions send `requestType` and, where applicable, one `productId` or `packageId`. | `MarketplaceEnquiryService.submit` validates contact fields, applies the request rate limit, locks the active tenant and validates any product or package against that tenant's published catalogue. It adds the request type, seller, and available catalogue details to the saved message. Legacy requests can still use the original message-only input. It writes one `marketplace_enquiries` row with **NEW** and returns the reference. The local mail listener sends the receipt after commit. Keep the reference. |
| 4. Receive and assign | Vendor Admin or staff opens **Customer Management → Enquiries** at `/vendor/enquiries`. Use **Refresh enquiries**. Where permitted, use **Change lead assignment** and enter a reason. | `GET /api/v1/vendor/leads`, `GET /api/v1/vendor/leads/assignees`, `PUT /api/v1/vendor/leads/{id}/assignment`. The write carries employee username, expected version and audit reason. | `MarketplaceEnquiryService` uses the tenant resolved from active vendor membership. Effective `LEAD_VIEW` plus `LEAD_ASSIGN` allows tenant-wide visibility and assignment. A reader without `LEAD_ASSIGN` sees only their assigned leads. Assignment does not change the lead status. The newly assigned staff member can receive an email; the customer does not get a separate assignment notice. |
| 5. Track | For linked requests use **My Dashboard → Your requests → Load your requests** or **Refresh requests** at `/customer/dashboard`. Guests follow up directly using the reference. | `GET /api/v1/customer/requests` → `MarketplaceEnquiryService.customerRequests`. | The owned lead, original status, recorded history and linked surveys come from stored records. The projection excludes site address, private findings, notes, staff identities and audit reasons. The vendor can respond through the submitted email or phone. |

Effective vendor permissions reflect the current role and subscription. A permitted menu is an affordance. Each server operation still checks actor, tenant or customer ownership, assignment where applicable, and current state. Tenant foreign keys bind enquiries, survey rows and quotation records to their own tenant. Survey and lead edits use optimistic versions plus server-side locks. Stale forms must be refreshed before retrying.

## Get a Quotation

| Step | Actor and exact UI | API and service | Status, system result, and next action |
| --- | --- | --- | --- |
| 1. Request | Customer chooses **Get a Quotation** on **Request a quote or survey** and describes the site, equipment and quantities. From product **View details → Send a product enquiry**, choose the same request type. From package details, **Ask this vendor about this package** opens the same request form with the package name, SKU, overview and seller. | Common intake and `MarketplaceEnquiryService.submit`. The API validates the product or package ID with the current seller and attaches a catalogue snapshot to the request. | **NEW**. The selected vendor receives a lead and the customer gets the reference and local receipt. A package reference is descriptive. It does not create a package-priced quotation or reserve stock. For a portal offer, link the request while signed in. |
| 2. Qualify | Vendor opens **Enquiries**, assigns where needed, contacts the customer for scope or budget, then uses **Update lead status**. Customer replies by phone or email. | `PATCH /api/v1/vendor/leads/{id}` → `MarketplaceEnquiryService.updateLeadStatus` with `LEAD_UPDATE`, expected version and reason. | **NEW → CONTACTED → QUALIFIED** as appropriate. Each saved status change appears in linked history and triggers local customer mail. **LOST** closes the lead for new offers. If a visit is needed use the [survey workflow](#request-a-site-survey) first. A survey or a qualified status is not a mandatory precondition for sending an offer. |
| 3. Prepare and send | Vendor opens **Customer Management → Quotations** at `/vendor/pos/quotations`, selects the linked lead, chooses product lines and quantities, enters validity, optional terms and reason, then clicks **Send quotation**. | `GET /api/v1/vendor/quotation-catalogue`, `GET /api/v1/vendor/quotations`, `POST /api/v1/vendor/quotations` → `QuotationService`. | With lead write access and scope, the service validates the inputs and linked customer, snapshots product names, prices, discounts, taxes and totals, and commits an **OPEN** quotation with a **SENT** revision. There is no separate vendor approval or persistent draft editor in this flow. The customer gets a local email and the vendor waits for a decision. For an unlinked lead, contact the customer directly or ask for a new linked request. |
| 4. Review and revise | Customer opens **Purchases → My Quotations** at `/customer/quotations`, compares revisions and validity, and can use **Download PDF**. To change scope, contact the vendor. Vendor uses **Create next revision → Send quotation revision** with updated products, terms, validity and reason. | `GET /api/v1/customer/quotations`, `GET /api/v1/customer/quotations/{id}`, `GET /api/v1/{customer or vendor}/quotations/{id}/revisions/{revision}/document` → `QuotationService` and `QuotationDocumentService`. `POST /api/v1/vendor/quotations/{id}/revisions` → `QuotationService.revise`. | Only an **OPEN** offer can be revised. A previous **SENT** revision becomes **SUPERSEDED** and a new **SENT** revision is created. A **REJECTED** revision keeps that state when replaced. An elapsed validity date prevents decisions without changing the stored **SENT** value. A revised-offer email asks the customer to review again. |
| 5. Reject or accept | Customer selects **Reject quotation** with a reason, or enters the delivery address if needed and selects **Accept quotation** on the latest valid offer. Put the postal code on the last line. | `POST /api/v1/customer/quotations/{id}/revisions/{revision}/decision` with `accept`, optional `deliveryAddress` for acceptance, and required reason for rejection → `QuotationService.decide`. | Rejection sets the revision **REJECTED** with an audit entry and leaves the quotation **OPEN** so the vendor can revise it. Acceptance atomically changes the revision to **ACCEPTED** and quotation to **CONVERTED** and calls `CheckoutService.fromAcceptedQuotation` to validate shipping eligibility, save any address as a buyer snapshot, hold stock and create one unpaid **DRAFT**. A repeated accept returns that same order. A reject after conversion, stale revision, expired offer or invalid transition is refused. Another customer's quotation is unavailable. Vendor sees the decision in **Quotations** after refresh. |
| 6. Recover and pay | Customer follows **Open checkout to recover this reservation → Recover reservation by reference** in **Reserve Vendor Cart**, then **Check payment options / status**. Use the offered vendor payment method. In local mock mode start a test UPI or card payment and resolve its mock outcome. | `GET /api/v1/customer/checkout/drafts/{id}`; `GET/POST /api/v1/customer/checkout/drafts/{id}/payment`; `POST …/payment/confirm` or `…/payment/mock-confirm` → `CheckoutService` and `PaymentCheckoutService`. | Conversion can fail before committing if stock, seller, entitlement or a conflicting reservation prevents a draft. Resolve that condition and retry a still-valid offer. An accepted draft stays unpaid until payment is confirmed. Check status after a timeout before another attempt. An unpaid draft can be cancelled with a reason using `POST /api/v1/customer/checkout/drafts/{id}/cancel`, or expires and releases stock. The converted quotation does not create a second draft. Ask for a fresh offer if the saved reservation cannot be used. |
| 7. Fulfil | Vendor verifies the paid order in the eligible order picker for **Fulfilment → Shipments** or **Fulfilment → Installations**. For applicable installation work use **Fulfilment → Installations** at `/vendor/installations` to assign an engineer and schedule work. Engineer records progress/checklist, and an authorized actor commissions or cancels when applicable. Customer follows **Your Purchases** and **Purchases → My Installations** at `/customer/installations`. | `GET /api/v1/customer/orders`; `POST /api/v1/vendor/installations`; `PATCH /api/v1/vendor/installations/{id}/assignment`, `…/status`, `…/checklist/{itemKey}`; `GET /api/v1/customer/installations` and `…/{id}` → `InstallationService`. | Verified payment moves **DRAFT → PAID** and supplies order and receipt records. Installation is a separately tracked job on an eligible paid order. It moves **ASSIGNED → IN_PROGRESS → COMPLETED** after required checklist and commissioning checks, or **CANCELLED** from an open job. The customer sees shared progress and applicable purchase documents. Installation completion does not change the order's **PAID** state. For shipment and post-payment actions see [vendor operations](vendor-admin.md) and [customer purchases](customer-journey.md). |

~~~mermaid
sequenceDiagram
    participant C as Customer
    participant E as Enquiry service
    participant V as Vendor
    participant Q as Quotation service
    participant P as Checkout and fulfilment
    C->>E: Submit linked or unlinked quotation request
    E-->>C: NEW reference and local receipt
    V->>E: Read, assign, contact and qualify
    V-->>C: Ask for requirements or book optional survey
    C-->>V: Supply details
    alt Linked account
        V->>Q: Send offer with product snapshots
        Q-->>C: SENT offer and local email
        alt Reject or ask for changes
            C->>Q: Reject current revision with reason
            Q-->>V: REJECTED revision on refresh
            V->>Q: Send a revised offer
            Q-->>C: Review newest SENT revision
        else Accept valid offer
            C->>Q: Accept current revision
            Q->>P: Reserve stock with quotation key
            P-->>C: Unpaid draft reference
            C->>P: Recover draft and complete payment
            P-->>V: PAID order ready for fulfilment
            V->>P: Ship or schedule and complete installation
            P-->>C: Purchase records and shared progress
        end
    else Guest or unlinked
        V-->>C: Follow up directly or request a new linked enquiry
    end
~~~

~~~mermaid
flowchart TD
    lead["Lead states use the General Enquiry diagram"] --> initial["Quotation OPEN, revision DRAFT within send transaction"]
    initial --> sent["Quotation OPEN, revision SENT"]
    sent -->|Send next revision| superseded["Prior revision SUPERSEDED"]
    superseded --> next["New revision SENT"]
    next --> sent
    sent -->|Customer rejects| reject["Revision REJECTED, quotation OPEN"]
    reject -->|Vendor sends a revision| next
    sent -->|Validity ends| expired["Stored SENT, decision blocked"]
    expired -->|Vendor sends a revision| next
    sent -->|Accept latest valid revision| accepted["Revision and quotation ACCEPTED within transaction"]
    accepted -->|Stock reservation succeeds| accept["Revision ACCEPTED, quotation CONVERTED"]
    accepted -->|Conversion fails and rolls back| sent
    accept --> draft["Order DRAFT"]
    draft -->|Payment pending, failed, or uncertain| draft
    draft -->|Verified confirmation| paid["Order PAID"]
    draft -->|Cancel| cancelled["Order CANCELLED"]
    draft -->|Reservation elapses| expiredOrder["Order EXPIRED"]
    paid --> assigned["Installation ASSIGNED when applicable"]
    assigned --> work["IN_PROGRESS"]
    work --> completed["COMPLETED"]
    assigned --> stopped["CANCELLED"]
    work --> stopped
~~~

## Request a Site Survey

| Step | Actor and exact UI | API and service | Status, system result, and next action |
| --- | --- | --- | --- |
| 1. Request | Customer selects **Request a Site Survey** in the shared form, from the vendor, product, or package entry point, and supplies site needs and preferred times in the message. Link the request for online confirmation. | Common submission → `MarketplaceEnquiryService.submit`. | **NEW** lead, reference and local receipt. An appointment does not exist yet. Wait for the seller to contact you. |
| 2. Schedule | Vendor reads or assigns it in **Enquiries**, contacts the customer for address and availability, then opens **Customer Management → Site Surveys** at `/vendor/pos/site-surveys`. Use **Schedule a site survey → Schedule survey**. Select the lead and supply address, future date/time and reason. Roof type, monthly usage, proposed kW and notes are optional. | `GET /api/v1/vendor/site-surveys`; `POST /api/v1/vendor/leads/{leadId}/site-surveys` → `VendorSiteSurveyService.list/create`. | Guarded by vendor permissions, assignment and tenant. A lost lead cannot be used to create a survey. A **SCHEDULED** row is stored with its assignee, emits local mail, and appears in the owner's requests. Customer should confirm or contact the vendor for changes. |
| 3. Confirm | Linked customer opens **My Dashboard → Your requests**, refreshes, and selects **Confirm appointment**. A guest confirms with the vendor directly. | `POST /api/v1/customer/site-surveys/{id}/confirmation` with `expectedVersion` → `MarketplaceEnquiryService.confirmSurvey`. | The backend requires ownership, a current version and an upcoming **SCHEDULED** visit. It records a timestamp and keeps **SCHEDULED**. The vendor sees **Customer confirmed the appointment** after **Refresh surveys**. A stale or closed appointment requires refresh. |
| 4. Reschedule | Customer or vendor proposes a new time by email or phone. Authorized vendor chooses **Reschedule survey**, enters **New appointment date and time** and **Reschedule reason**, and selects **Save new appointment**. | `PATCH /api/v1/vendor/site-surveys/{id}` with **SCHEDULED**, future time, expected version and reason → `VendorSiteSurveyService.update`. | The new time keeps **SCHEDULED** and clears confirmation if the time changed. Both portals reload the saved date and local mail reports the new appointment. The linked customer confirms it again. Past dates, stale updates, another vendor's survey or a closed survey are refused. |
| 5. Cancel | Customer requests cancellation directly or vendor decides it is needed. Vendor selects **Cancel survey** for the scheduled job. | Same patch with **CANCELLED**, current version and cancellation reason supplied by the UI. | **CANCELLED** is read-only, and the customer receives the update. If another visit is needed, create a new survey on an eligible lead. |
| 6. Complete | Vendor performs the visit, enters **Findings** and optionally **Summary to share with customer**, then **Mark completed**. | Same patch with **COMPLETED**, findings, optional summary, current version and reason supplied by the UI. | **COMPLETED** is read-only. The customer gets the status mail and a linked account can read the explicitly shared summary in **Your requests**. Internal findings stay private. If the customer wants to proceed, the vendor sends a separate quotation and the customer follows the quotation steps above. |

~~~mermaid
sequenceDiagram
    participant C as Customer
    participant E as Enquiry and survey services
    participant V as Vendor
    C->>E: Request a site survey
    E-->>C: NEW reference and local receipt
    V->>E: Read or assign lead
    V-->>C: Ask for address and availability
    C-->>V: Agree an appointment
    V->>E: Schedule with audit reason
    E-->>C: SCHEDULED appointment and local email
    C->>E: Confirm if linked, otherwise contact vendor
    E-->>V: Confirmation visible after refresh
    opt New time is needed
        V->>E: Save new appointment and clear previous confirmation
        E-->>C: New appointment and local email
        C->>E: Confirm current version
    end
    alt Visit goes ahead
        V->>E: Complete with findings and optional shared summary
        E-->>C: COMPLETED status and shared summary in portal
    else Visit is called off
        V->>E: Cancel survey
        E-->>C: CANCELLED status and local email
    end
~~~

~~~mermaid
flowchart TD
    lead["Lead states use the General Enquiry diagram"] --> scheduled["SCHEDULED, awaiting confirmation"]
    scheduled -->|Owner confirms in time| confirmed["SCHEDULED, confirmation recorded"]
    scheduled -->|Change appointment date| scheduled
    confirmed -->|Change date and clear confirmation| scheduled
    scheduled -->|Complete with findings| completed["COMPLETED"]
    confirmed -->|Complete with findings| completed
    scheduled -->|Cancel| cancelled["CANCELLED"]
    confirmed -->|Cancel| cancelled
    scheduled -.->|Appointment time passes| past["Still SCHEDULED, confirmation unavailable; vendor must act"]
    past -->|Book future date| scheduled
    past -->|Record outcome| completed
    past -->|Cancel| cancelled
~~~

## General Enquiry

| Step | Actor and exact UI | API and service | Status, system result, and next action |
| --- | --- | --- | --- |
| 1. Ask | Customer selects **General Enquiry** in the shared form, from the vendor, product, or package entry point. Supplies contact details, question and consent. | Common submission → `MarketplaceEnquiryService.submit`. | **NEW** tenant-owned lead, receipt and reference. Keep the reference. Wait for a direct reply. |
| 2. Assign and answer | Vendor opens **Enquiries**, uses **Change lead assignment** where allowed, then contacts the customer by the supplied email or phone. Use **Update lead status** with reason after making contact. | Common assignment endpoints and `PATCH /api/v1/vendor/leads/{id}` → `MarketplaceEnquiryService`. | **NEW → CONTACTED**. The reply is external. The status change appears in linked history and sends local mail. Assignment alone sends no customer notification. |
| 3. Follow up | Customer replies directly with details or asks for a survey or price. Vendor checks the new requirements, then uses **Update lead status** to qualify it if appropriate. | Same patch with **QUALIFIED**, version and reason. | **CONTACTED → QUALIFIED**. The qualified lead can be used for a survey or a quotation subject to its own checks. The customer receives the recorded status update and follows the applicable workflow above. |
| 4. End | When an answer is sufficient, the customer need take no further action. If follow-up is abandoned, vendor uses **Update lead status → LOST** with reason. | Same patch with **LOST**. | **NEW**, **CONTACTED**, or **QUALIFIED → LOST**. The closed lead's status appears in history and generates local mail. There is no separate successful-resolution status or customer-visible reply thread. A guest or linked customer can submit a fresh enquiry if needed. |

~~~mermaid
sequenceDiagram
    participant C as Customer
    participant E as Enquiry service
    participant V as Vendor
    C->>E: Send question with consent
    E-->>C: NEW reference and local receipt
    V->>E: Open tenant inbox and assign when allowed
    V-->>C: Reply using the supplied email or phone
    V->>E: Record CONTACTED
    E-->>C: Status email and linked history
    alt More work is needed
        C-->>V: Reply with requirements
        V->>E: Record QUALIFIED and continue with survey or quotation
    else Follow-up is abandoned
        V->>E: Record LOST with reason
        E-->>C: Closed-status email and linked history
    else Question answered
        C-->>V: No further action required
    end
~~~

~~~mermaid
stateDiagram-v2
    [*] --> NEW: Valid submission
    NEW --> CONTACTED: Record contact
    CONTACTED --> QUALIFIED: Record qualification
    NEW --> LOST: Close with reason
    CONTACTED --> LOST: Close with reason
    QUALIFIED --> LOST: Close with reason
    LOST --> [*]
~~~

These lead transitions apply to all three workflows. Assigning or unassigning an eligible open lead changes ownership and version only. A lead status is separate from its surveys, offers and orders.

## Errors, notifications, and verified scope

| Situation | What happens and what to do |
| --- | --- |
| Intake validation or rate limit | Fix missing consent or invalid contact information. Check the active seller and published item, or wait if throttled. An error is not a receipt. For a linked-email error use the verified sign-in email and confirm the session is in Customer context. |
| Invalid action or conflicting version | The server rejects impermissible transitions or stale writes. Refresh **Enquiries**, **Site Surveys**, **Quotations**, or **Your requests** and act on the current state. Never treat a stale form as proof of success. |
| Missing permission or foreign record | The server denies unauthorized operations or reports out-of-scope records as unavailable. Check vendor staff assignment and effective entitlement. Customers cannot access a different customer's quotation, survey or request by reference. |
| Notification delivery | The Spring Mail listener runs after commit. Check [Mailpit](http://localhost:8025) locally for the request type, reference and status in the subject. Messages identify the seller and item when available, say what to do next and link directly to the request or quotation when the recipient has a portal workflow. Transport failures are logged without reversing the action. |
| Vendor and customer visibility | Vendor assignment, survey confirmation and quotation decisions appear on refresh and trigger vendor mail where an eligible recipient exists. New unassigned requests go to the configured initial vendor admin if they can view and assign leads. Assigned leads go to the active assignee with lead access. External replies still occur by phone or email. |

### Open a request from email

- Linked customers open **Your requests** for the exact request or **My Quotations** for the exact offer. Signing in from the link keeps the destination in the URL. New customers can register on the sign-in form, verify their address and return to the retained destination in the original tab. The verification page also offers the retained return link when the registration and verification share a tab.
- Vendor links open **Enquiries** on the specific request, with staff sign-in when needed. The API resolves the active vendor tenant and checks lead assignment and permissions.
- A forwarded link grants no access by itself. A customer can read only records owned by the authenticated customer. Staff can view only requests allowed by their current tenant and role. Guests continue to follow up directly using the emailed reference because their requests are unlinked.

### Requirements comparison and changes

| Authoritative area | Implementation evidence and boundaries |
| --- | --- |
| CRM-001–002 and CRM-006 | Enquiry and lead services enforce the selected online seller, authenticated tenant and row scope. Linked records resolve through authenticated customer ownership. Private notes and reasons are omitted from customer responses. |
| CRM-003–005 and assisted sales | Sent quotation revisions retain immutable product lines. Only the latest valid revision can be decided. A contradictory rejection after conversion is now rejected while repeated acceptance still returns the existing order. Quotation acceptance uses the existing cart shipping policy and captures the delivery address on the initial reservation. |
| Site survey coordination | Vendor rescheduling is available on the existing survey screen and uses the existing versioned patch API. The service rejects past appointment dates. A changed time clears confirmation and lets the customer confirm the updated appointment. No database schema change is required. |
| OPS-001–005 and NTF-001 | Orders and installations use the existing tenant-owned operations services and customer-safe views. The local listener implements Mailpit delivery. A production lifecycle-mail integration is outside the verified local flow. |
| Intent and communication limits | Request type and catalogue context are stored with the enquiry message. The API validates product and package IDs against the active selected vendor. Portal quotation drafts, separate vendor approval, direct customer cancellation of surveys, and in-app vendor reply threads are not implemented. The existing supported paths are vendor send, customer decision, direct coordination, and vendor cancellation. |

The automated checks for this change exercise the real HTTP/service path with the test database and the portal controls with frontend component tests. The survey test checks cross-tenant denial, stale confirmation, and confirmation reset. The quotation test checks owner-only decisions, one-draft replay and conflicting rejection. The enquiry test checks tenant-specific listing, invalid status transitions and customer history. These checks do not verify Mailpit delivery or a live payment provider.
