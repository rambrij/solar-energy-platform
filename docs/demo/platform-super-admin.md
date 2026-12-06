# Platform Super Admin demo walkthrough

## Open the workspace

1. Set `SPRING_PROFILES_ACTIVE=local` in the repository root `.env`.
2. Run `docker compose up --build -d`. Open [Platform Overview](http://localhost:8080/platform) or http://localhost:5173/platform when using Vite directly.
3. Sign in with the local-only Platform Super Admin listed in the [demo account matrix](README.md). The active actor should be `PLATFORM`.
4. If the tenant directory or Configuration is missing, inspect `GET /api/v1/auth/me` for `PLATFORM_TENANT_VIEW`, `PLATFORM_CONFIG_MANAGE`, and `PLATFORM_IDENTITY_MANAGE`. Older seed data can lack these grants. Follow the [clean local database guide](../implementation/CLEAN_DEVELOPMENT_DATABASE.md) only if your volume is disposable.

## Where to go in the Platform workspace

Open **Platform overview** to return to the left navigation. **Tenant subscriptions** is in the top bar and opens its own page at `/platform/subscriptions`. The available screens and actions depend on the active Platform permissions.

| What you want to do | Where to find it |
| --- | --- |
| Create a tenant and its first Vendor Admin | **Tenants → Onboard vendor tenant**. Enter the initial Vendor Admin email. A new identity receives a one-time invitation token. |
| Review, activate, suspend, reactivate, or close a tenant | **Tenants → Tenant directory**. Enter a lifecycle reason and select an action on the tenant row. A new tenant moves from **Pending** to **Under review**, then to **Active**. Other actions depend on its current status. |
| Manage plans, prices, billing periods, and entitlements | **Subscription plans → Create subscription plan** for a new plan, or **Revise plan** on an existing plan. Saving a revision creates a new version and preserves the previous terms. |
| Assign Trial, Basic, Premium, or Enterprise | **Tenant subscriptions → Assign a plan to a tenant**. Enter the vendor's numeric Tenant ID, select the offer, and choose **Create pending subscription**. See [Assign a plan](#assign-a-plan-to-a-vendor). |
| Review or manage an existing subscription | **Tenant subscriptions → Subscription history → Billing and events**. Review the saved plan terms, invoices, payment attempts, and status history. |
| Update a vendor profile or record accepted terms | **Tenants → Tenant directory → Edit profile → Save vendor profile**. |
| Select the public online seller | **Tenants → Tenant directory → Set as online seller** on the intended active tenant. |
| View metrics, health, and audit | **Overview → Subscriptions by status** and **Tenant lifecycle**. Health appears in the top navigation. Administrative audit records are under **Platform audit**. |
| Grant or revoke support access | **Support access**. Record a tenant ID, ticket, purpose, and expiry of up to four hours. Select **Revoke** on an active grant and provide a reason. |
| Manage global settings and payment-provider references | **Configuration → Global technical settings** or **Payment providers**. Save non-sensitive values and external secret references. Live payment execution is outside the demo. |
| Store email or general payment settings | **Configuration → Category → Email delivery settings** or **General payment settings**. Enter the approved configuration key and value or secret-manager reference, then choose **Save configuration**. |
| Edit the MFA notification templates | **Configuration → Email templates**. Save a subject and plain-text body, or choose **Edit template** beside a saved template. |
| Switch the local MFA mail adapter | **Configuration → Integration adapter settings → Configure MFA mail adapter**. Choose **Local Mailpit SMTP** or **Disabled**. The next committed MFA activity uses the saved setting. |
| Issue or reset platform MFA and view activity notices | **Platform identities → Issue / reset MFA** on a different provisioned platform identity. Enter a reason and share the one-time token through the approved secure channel. Activity notices appear in [Mailpit](http://localhost:8025). |
| Simulate a vendor payment locally | Set `PAYMENTS_MOCK_ENABLED=true` with the `local` profile, then sign out of Platform and follow the [Global Customer journey](customer-journey.md#6-check-payment-and-complete-the-local-demo-order). |

**Sign out** returns Platform, Vendor POS, and Customer users to the public marketplace. The current browser session is revoked. Public product browsing remains available and opening a protected workspace requires a new sign-in.

## Vendor tenant onboarding and lifecycle

Open **Tenants → Onboard vendor tenant**. Enter a unique storefront slug, display name, legal name, and the initial Vendor Admin's email. Submission creates a pending tenant, initial branch, and Vendor Admin membership. Share a newly issued invitation token once through the approved secure channel so the nominated admin can accept the invitation. If the nominated identity is already active, use its existing credentials.

1. Sign in as `PLATFORM_SUPER_ADMIN` with `PLATFORM_TENANT_CREATE` and the applicable lifecycle grants. Create the tenant using the form above. Creating the vendor means onboarding this ordinary commercial tenant.
2. Create or choose a subscription plan and assign it using the steps below. Complete the local payment simulation if your tenant needs an active subscription to exercise the intended features.
3. In **Tenant directory**, choose **Start review** on a pending tenant. Enter an audit reason and choose **Confirm status change**. When review is complete, choose **Approve and activate**, enter the approval reason, and confirm.
4. In the same directory, use **Set as online seller** on one ACTIVE tenant to control the single public storefront. Only Platform Super Admin users with configuration permission can change this selection; every other tenant remains POS-only.
5. The initial Vendor Admin opens **Vendor Invitation** at `/vendor/invitation`, pastes the token and chooses their initial password. The onboarding flow assigns `VENDOR_ADMIN`. A previously activated identity signs in with its existing password. The Platform workspace does not reset an active Vendor Admin password.
6. In a separate browser session, sign in as the invited admin, select the Vendor actor if prompted and open **Administration / Vendor Profile**. Verify that the slug and tenant name match the new tenant. Use the Vendor Admin walkthrough to test catalogue access.


| Current state | Available transitions |
| --- | --- |
| Pending | Under review or closed |
| Under review | Active or closed |
| Active | Suspended or closed |
| Suspended | Active or closed |
| Closed | Terminal state |

Use **Edit profile** to update a tenant's legal name, contact details, tax identifier, and address. When the vendor's acceptance has been confirmed, select **Record confirmed vendor terms acceptance** during onboarding or profile editing. The server records the first confirmation time and the platform audit attributes the action to the operator. Profiles without confirmation show **Unrecorded**.

Tenant activation and subscription activation are separate. The Platform actor has no commercial catalogue, vendor POS, or customer-order authority. To test a customer purchase, sign out of the Platform identity and sign in separately with the `CUSTOMER` actor; the [Global Customer journey](customer-journey.md) covers that end-to-end flow.

## Manage subscription plans

Required permission to add, revise, retire, or restore offers is `PLATFORM_PLAN_MANAGE`. The Plan catalogue also supports read access with `PLATFORM_SUBSCRIPTION_VIEW`.

1. Open **Subscription plans → Plan catalogue** to find the database-seeded **Trial**, **Basic**, **Premium**, and **Enterprise** offers. Basic, Premium, and Enterprise have monthly, quarterly, and yearly variants. The migration preserves existing plan keys and their versions. If an offer is inactive, choose **Restore plan** on its card.
2. To create a custom offer, open **Subscription plans → Create subscription plan**. Enter a unique **Plan key**, a **Display name**, the full period **Price**, **Currency**, and **Billing interval**. Set **Included users**, **Storage (MB)**, **Branches**, **Warehouses**, **Eligible for trial**, **Grace days**, and **Included features**. Use **Vendor permission ceiling** to limit vendor access to explicit permission identifiers, one per line. Supply **Tax metadata JSON** and an **Invoice description**, then choose **Add plan**. Use a different key for each billing interval.
3. To view the saved terms, expand the version on the offer's card in **Plan catalogue**. Review the interval, price, limits, and features before assigning it.
4. To change an offer, choose **Edit plan**, edit its terms, and choose **Update plan**. New assignments use the current version. Vendors on the plan use its current feature flags, permission ceiling, and enforced capacity limits. Existing subscriptions and invoices retain their saved billing terms.
5. To remove an offer from the assignment list, choose **Disable plan** or **Delete plan → Confirm delete**. Both actions retire the offer and revoke its vendor access. Existing subscriptions and invoices are preserved. **Restore plan** makes the offer available again and restores access where the subscription and role still allow it.

## Assign a plan to a vendor

Use the `PLATFORM` actor with `PLATFORM_TENANT_VIEW` to look up the vendor and `PLATFORM_SUBSCRIPTION_VIEW` and `PLATFORM_SUBSCRIPTION_ADJUST` to use the assignment screen. The selected offer must be active.

### Find the tenant ID

- **Existing vendor**. Open **Tenants → Tenant directory**. Search by display name, legal name, or storefront slug. Confirm the correct row and copy the number shown after `#` under the vendor name. Check **Tenant subscriptions → Subscription history** for this tenant ID before assigning a plan.
- **New vendor**. Open **Tenants → Onboard vendor tenant**, fill **Store slug**, **Display name**, **Legal name**, and **Initial Vendor Admin email**, then choose **Create vendor tenant**. In **Tenant directory**, copy the ID from the new **Pending** row. You can assign its plan while onboarding. Before testing vendor operations, enter a lifecycle reason and use **UNDER REVIEW**, then **ACTIVE**, and have the invited Vendor Admin complete account activation.

### Select the offer and create the subscription

1. In the top bar, open **Tenant subscriptions → Assign a plan to a tenant**.
2. Enter the numeric **Tenant ID**. From **Plan**, choose **Trial** or the approved paid offer, such as **Basic · Monthly**, **Premium · Quarterly**, or **Enterprise · Yearly**. Check the displayed version number. If the list is empty or the offer is missing, return to **Subscription plans → Plan catalogue** to review or restore the offer, then refresh **Tenant subscriptions**.
3. Enter **Billing period start**. For a paid offer, leave **Billing period** on **Use plan interval** to calculate the end from the saved monthly, quarterly, or yearly interval. If the start day does not exist in the target month, the calculation uses the last day of that month. To set an explicit initial period, choose **Enter end date** and enter an end after the start.
4. For **Trial**, the preset costs ₹0, has a monthly interval, and is marked **Eligible for trial**. If the approved initial period is 14 days, choose **Enter end date**. For example, a start of 1 December and an end of 15 December are 14 days apart. A current no-charge trial becomes active when assigned. It does not schedule a paid conversion.
5. Enter a **Reason** of up to 500 characters, then choose **Assign subscription**. In **Subscription history**, verify the tenant ID, plan, version, dates, and status. Paid subscriptions are pending until verified payment. Open **Billing and events → Saved subscription terms → Saved feature entitlements** to check exactly what was assigned.
6. Paid subscription activation requires a verified platform payment outcome. Vendor workspace access also requires an approved active tenant and an activated employee account. For a local-only walkthrough, see [Simulate subscription invoicing, retries, and reactivation](#simulate-subscription-invoicing-retries-and-reactivation). Once the tenant and subscription are active, sign in separately as its Vendor Admin and confirm access matches both the assigned features and the vendor role.

### Existing subscriptions and assignment errors

| What you see | What to do |
| --- | --- |
| **Tenant already has an effective subscription** (HTTP 409) | Open **Subscription history → Billing and events** for that tenant. Pending, active, past-due, grace-period, suspended, and cancel-at-period-end subscriptions all block a second assignment. The console has no in-place plan switch or proration action. Assign a replacement only after the existing subscription reaches a terminal state such as **Cancelled** or **Expired** through the approved workflow. Cancellation can stop access before the replacement activates, so confirm the intended timing first. |
| **Closed tenants cannot receive subscriptions** (HTTP 409) | Confirm the tenant ID and lifecycle in **Tenants → Tenant directory**. Closed is terminal. |
| **Subscription plan changed** (HTTP 409) | Choose **Refresh**, review the new version in **Plan catalogue**, and reselect the approved offer before retrying. |
| **Assign a plan to a tenant** is missing | Confirm the active Platform actor and `PLATFORM_SUBSCRIPTION_VIEW` plus `PLATFORM_SUBSCRIPTION_ADJUST`. |
| Start, end, or reason rejected | Enter a valid start date and a nonblank reason. If entering an explicit end, use a date after the start. |

### Operate subscription billing

1. Open **Tenant subscriptions → Subscription history → Billing and events**. Expand **Saved subscription terms** to review the assignment snapshot. Older demo subscriptions can show a limited snapshot.
2. Under **Invoices**, review status, total, and any scheduled test retry. In **Subscription payment attempts**, use **Filter payment attempts by invoice**. **Subscription events** records each transition, actor, timestamp, and reason.
3. To make a permitted administrative change, select **Permitted administrative transition**, enter **Transition reason**, then choose **Apply status transition**. The console offers actions for the current status. Manual transitions cannot mark an invoice paid or activate a subscription. If the record changed since opening it, refresh and reopen **Billing and events** before retrying.
4. For **Grace period**, check the deadline on the subscription row. Once it passes, vendor writes lose the grace entitlement and the worker records **Suspended**. Tenant lifecycle and existing records are preserved.

### Subscription billing and feature matrix

Each saved plan version has one billing interval, one price, and its own entitlements and limits. To offer the same package at three billing intervals, create separate plan keys for the three offers. Set the price for the full billing period on each offer. Select the same features on all three versions if the offers should differ only in billing frequency.

| Plan or offer | Monthly (1 month) | Quarterly (3 months) | Yearly (12 months) |
| --- | --- | --- | --- |
| Trial | ₹0 preset, monthly interval | — | — |
| Basic | ₹999 | ₹2,847 | ₹10,190 |
| Premium | ₹2,999 | ₹8,367 | ₹28,790 |
| Enterprise | From ₹9,999 | From ₹26,997 | From ₹89,991 |

The seeded plan catalogue uses the INR amounts above before tax and leaves tax metadata empty for review. Enterprise starts at the listed minimums. Review and revise the saved prices and taxes before assigning plans. The Trial preset is ₹0 with a monthly billing interval and the **Eligible for trial** flag. Use an explicit initial end date if a shorter period is approved.

| Default preset | Included users | Storage (MB) | Branches | Warehouses | Included features | Grace days |
| --- | --- | --- | --- | --- | --- | --- |
| Trial | 1 | 512 | 1 | 0 | Core cash POS, catalogue, and profile viewing | 0 |
| Basic | 3 | 2,048 | 1 | 0 | Trial features plus Inventory, Staff and roles, Leads, Quotations, Orders, and Reporting | 7 |
| Premium | 12 | 10,240 | 3 | 2 | Basic plus CRM, Returns, Finance, Shipments, and additional POS permissions | 7 |
| Enterprise | 50 | 51,200 | 10 | 10 | All supported features in the matrix below | 7 |

The included user count includes the Vendor Admin. These starter limits apply to each interval within a tier. Review them before assignment and adjust them through a new version.

| Included feature | Entitlement key | Monthly | Quarterly | Yearly | What it covers |
| --- | --- | --- | --- | --- | --- |
| Point of sale | `POS` | Selectable | Selectable | Selectable | In-store sales, cashier sessions, tenders, and receipts within POS permissions |
| Catalogue | `CATALOG` | Selectable | Selectable | Selectable | Products, categories, prices, images, and solar packages |
| Inventory | `INVENTORY` | Selectable | Selectable | Selectable | Stock receiving, warehouse operations, and transfers |
| Staff and roles | `ADMINISTRATION` | Selectable | Selectable | Selectable | Staff, roles, and vendor profile administration within the applicable role |
| Customer relationships | `CRM` | Selectable | Selectable | Selectable | Vendor-scoped customer relationships and private CRM notes |
| Leads | `LEADS` | Selectable | Selectable | Selectable | Lead and enquiry workflows |
| Quotations | `QUOTATIONS` | Selectable | Selectable | Selectable | Quotation workflows within granted permissions |
| Orders | `ORDERS` | Selectable | Selectable | Selectable | Vendor order workflows |
| Returns | `RETURNS` | Selectable | Selectable | Selectable | Eligible return workflows |
| Finance | `FINANCE` | Selectable | Selectable | Selectable | Vendor invoices and sale payments |
| Shipments | `SHIPMENTS` | Selectable | Selectable | Selectable | Shipping and tracking workflow |
| Installation and service | `SERVICE` | Selectable | Selectable | Selectable | Installation and service workflows within granted permissions |
| Reporting | `REPORTING` | Selectable | Selectable | Selectable | Vendor reports, exports, and audit views within granted permissions |

**Selectable** means a Platform Super Admin can include the feature for that interval. The assigned plan version and the user's role must both permit a vendor action. A plan does not change which vendor the platform selects for online shopping.

| Versioned limit | Monthly | Quarterly | Yearly | How to configure it |
| --- | --- | --- | --- | --- |
| Included users | Configurable | Configurable | Configurable | Set the tenant-wide active staff limit, including the Vendor Admin |
| Storage (MB) | Configurable | Configurable | Configurable | Record the storage allowance in megabytes |
| Branches | Configurable | Configurable | Configurable | Record the branch allowance |
| Warehouses | Configurable | Configurable | Configurable | Set the warehouse allocation limit. A value of zero blocks new warehouse creation |

Staff and warehouse allocations at capacity return `403 PLAN_LIMIT_REACHED`. The vendor sees **Upgrade to unlock**. The preset bundles are editable. To see what a tenant actually has, open **Tenant subscriptions → Billing and events → Saved subscription terms**.

## Dashboard, health, and platform audit

**Overview** requires `PLATFORM_ANALYTICS_VIEW` and shows tenant lifecycle totals and subscription counts by status. Choose **Refresh** to reload the totals. The top navigation refreshes health every 30 seconds after each check completes and shows when the last check succeeded. Open **Platform audit → Immutable platform audit events** with `PLATFORM_AUDIT_VIEW` to review administrative events, newest first. Enter a tenant ID and choose **Filter audit events** to narrow the results. Use **Previous page** and **Next page** to browse history, and use the correlation ID to match an event to the associated request. **Clear filter** returns to all platform audit events. The dashboard counts do not include tenant-private transaction details.

## Global configuration and supported adapters

Required permission is `PLATFORM_CONFIG_MANAGE`.

1. Open **Configuration → Global platform configuration** and choose the appropriate **Category**. For a technical, email delivery, general payment, or generic integration setting, enter the approved **Configuration key** and **Non-sensitive value**. For a sensitive setting, select **Sensitive secret reference** and enter the **Secret manager reference**.
2. Choose **Save configuration** and verify the result under **Saved configuration**. A sensitive entry shows the reference status.
3. To manage payment-provider references, set **Category** to **Payment providers**, choose **Payment setting**, provide the required value or external reference, and save. The available settings are the vendor provider name, subscription provider name, and subscription credential reference. Vendor merchant credentials are tenant-owned. Saved settings do not activate a live gateway.
4. To switch local MFA activity notifications at runtime, choose **Integration adapter settings → Configure MFA mail adapter**, select **Local Mailpit SMTP** or **Disabled**, and save. The next committed MFA activity uses that setting without a restart.

## Platform MFA and Mailpit

1. In **Configuration → Email templates**, save a subject and plain-text body for `PLATFORM_MFA_ENROLLMENT_ISSUED` and `PLATFORM_MFA_ENROLLMENT_COMPLETED`. Use **Edit template** on a saved row to change it. Default notices are used if a template is absent.
2. Open **Platform identities → Platform identities and MFA** with `PLATFORM_IDENTITY_MANAGE`. Review enrollment, failed attempts, lockout, and permissions. Enter **Reason for enrollment/reset** and choose **Issue / reset MFA** on a different provisioned identity's row. Copy the token before leaving the page. It is shown once and expires after 30 minutes. The local seed contains one Platform Super Admin, so this flow requires an independently provisioned second identity. Self-reset remains blocked. See [Platform MFA operations](../security/platform-mfa-operations.md).
3. Share the one-time token through the approved secure channel. The target opens **Set up Platform MFA**, enters the token, scans or enters the TOTP setup in an authenticator, and submits a current code.
4. Open [Mailpit](http://localhost:8025) for the issued/reset and completed notices addressed to the target. The app sends notices only after commit. The notices carry no enrollment token, TOTP code, secret, or provisioning URI.

## Controlled support access

Open **Support access → Grant controlled support window** with `PLATFORM_SUPPORT_ACCESS`. Enter the tenant ID, ticket, purpose, and an expiry up to four hours away. Choose **Record support grant**. To revoke an active grant, choose **Recent support grants → Revoke**, enter the reason, and choose **Revoke support grant**. **Recent support grants** shows when grants were issued and who revoked them and when. The grant and first revocation are audited. Retrying a completed revocation returns the original record. An expired grant returns HTTP 409. The grant alone does not give unrestricted tenant access.

## Simulate a vendor payment

Use a disposable local environment. Set `PAYMENTS_MOCK_ENABLED=true` with `SPRING_PROFILES_ACTIVE=local`, then run `docker compose up --build -d`.

1. Sign out of the Platform account. Sign in as a demo customer with an available vendor cart and proceed to vendor checkout.
2. Choose **Start test UPI payment** or **Start test card payment**. The checkout records a pending attempt scoped to the vendor and order.
3. Choose **Simulate successful payment** for the selected method. The application verifies the attempt and completes its normal order, stock, and receipt flow with a mock reference. Reload or query status before retrying an uncertain outcome.

This simulates successful vendor payment confirmation. No network provider is contacted and no funds move. Terminal tenders and platform subscription payments use separate flows. Disable the flag when the demo is finished. For the full customer flow—including vendor discovery, single-vendor cart, draft reservation, order history, receipts and shipment visibility—follow the [Global Customer journey](customer-journey.md).

## Simulate subscription invoicing, retries, and reactivation

Use a disposable database and the local profile. The examples below are test settings. Set them in `.env` and run `docker compose up --build -d`.

```dotenv
SPRING_PROFILES_ACTIVE=local
SUBSCRIPTIONS_MOCK_BILLING_ENABLED=true
SUBSCRIPTIONS_MOCK_BILLING_OUTCOME=FAIL
SUBSCRIPTIONS_MOCK_BILLING_MAX_ATTEMPTS=3
SUBSCRIPTIONS_MOCK_BILLING_RETRY_SECONDS=120
```

1. Onboard and activate a test tenant, then assign a plan whose billing period has started. The job checks due subscriptions every minute and creates a `MOCK-SUB-` invoice for the first period or a due renewal. It uses the subscription's immutable plan version and stored billing anchor. Each period gets one mock invoice.
2. With `FAIL`, the first failed attempt moves the subscription through **Past due** to **Grace period**. If a contact email or initial Vendor Admin email is available, a grace notice is sent to [Mailpit](http://localhost:8025). The local mail send is best effort. Open **Billing and events** for the next retry time. Under **Subscription payment attempts**, filter by invoice to see its attempts, including the recorded amount, status, provider reference, attempt time and confirmation time when available. Mock subscription entries are labeled separately.
3. Set the outcome to `SUCCESS` and run `docker compose up -d backend` before retries are exhausted. The next due attempt marks the simulated invoice paid, advances the billing period, and activates or reactivates the subscription if the tenant is still active. A separately suspended tenant is skipped.
4. Retries use doubling delays from the configured base and stop at the configured attempt limit. Disable the flag when finished. The worker refuses to enable outside local/test or when a production profile is active.

Mock invoices use zero tax for the simulation, charge no funds, and are unsuitable for statutory or customer billing use. Production tax, retry, and provider settings still require approval.

### Switch mock subscription reminder delivery

Open **Configuration → Integration adapter settings → Configure Mock subscription reminder adapter**. Choose **Local Mailpit SMTP** or **Disabled** and save. The next committed mock grace reminder uses the saved setting immediately. Turning off delivery leaves the mock payment retries and MFA notices running. Turning it back on applies to future reminders.

### Customize the mock grace reminder

In **Configuration**, choose **Email templates**, enter the key `MOCK_SUBSCRIPTION_GRACE`, and save a subject and plain-text body. The next grace notice uses the saved wording without a backend restart. If no usable template exists, the application uses its default wording. It always appends the mock invoice reference, grace deadline, and simulation notice. Open Mailpit to see the result after a new subscription's first failed mock attempt.

### Download a mock subscription invoice

Open **Tenant subscriptions → Billing and events**, then choose **Download mock invoice PDF** on a `MOCK-SUB-` invoice. The PDF uses the saved billing period and amounts and identifies the status at download time. It is clearly marked as a simulation.

`GET /api/v1/platform/subscriptions/{id}/invoices/{invoiceId}/document` returns an attachment with `application/pdf` and `Cache-Control: no-store`. It requires the Platform actor and `PLATFORM_SUBSCRIPTION_VIEW`. An invoice belonging to another subscription or an invoice outside the mock series returns HTTP 404.
