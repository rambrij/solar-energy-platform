# Platform Super Admin demo walkthrough

## Open the workspace

1. Set `SPRING_PROFILES_ACTIVE=local` in the repository root `.env`.
2. Run `docker compose up --build -d`. Open [Platform Overview](http://localhost:8080/platform) or http://localhost:5173/platform when using Vite directly.
3. Sign in with the local-only Platform Super Admin listed in the [demo account matrix](README.md). The active actor should be `PLATFORM`.
4. If the tenant directory or Configuration is missing, inspect `GET /api/v1/auth/me` for `PLATFORM_TENANT_VIEW`, `PLATFORM_CONFIG_MANAGE`, and `PLATFORM_IDENTITY_MANAGE`. Older seed data can lack these grants. Follow the [clean local database guide](../implementation/CLEAN_DEVELOPMENT_DATABASE.md) only if your volume is disposable.

## Quick reference

| What you want to do | Where to find it |
| --- | --- |
| Create a tenant and its first Vendor Admin | **Tenants → Onboard a vendor tenant**. Enter the initial Vendor Admin email. A new identity receives a one-time invitation token. |
| Review, activate, suspend, reactivate, or close a tenant | **Tenants → Tenant directory**. Enter a lifecycle reason and select an action on the tenant row. A new tenant moves from **Pending** to **Under review**, then to **Active**. Other actions depend on its current status. |
| Manage plans, prices, billing periods, and entitlements | **Subscription plans → Create subscription plan** for a new plan, or **Revise plan** on an existing plan. Saving a revision creates a new version and preserves the previous terms. |
| Manage a tenant's subscription | **Tenant subscriptions → Billing and events**. Review billing history and choose an available administrative transition. Activation requires a verified platform payment event. |
| View metrics, health, and audit | **Overview → Subscriptions by status** and **Tenant lifecycle**. Health appears in the top navigation. Administrative audit records are under **Platform audit**. |
| Grant or revoke support access | **Support access**. Record a tenant ID, ticket, purpose, and expiry of up to four hours. Select **Revoke** on an active grant and provide a reason. |
| Manage global settings and payment-provider references | **Configuration → Global technical settings** or **Payment providers**. Save non-sensitive values and external secret references. Live payment execution is outside the demo. |
| Edit the MFA notification templates | **Configuration → Email templates**. Save a subject and plain-text body, or choose **Edit template** beside a saved template. |
| Switch the local MFA mail adapter | **Configuration → Integration adapter settings → Configure MFA mail adapter**. Choose **Local Mailpit SMTP** or **Disabled**. The next committed MFA activity uses the saved setting. |
| Issue or reset platform MFA and view activity notices | **Platform identities → Issue / reset MFA** on a different provisioned platform identity. Enter a reason and share the one-time token through the approved secure channel. Activity notices appear in [Mailpit](http://localhost:8025). |
| Simulate a vendor payment locally | Set `PAYMENTS_MOCK_ENABLED=true` with the `local` profile, then sign out of Platform and follow the [Global Customer journey](customer-journey.md#6-check-payment-and-complete-the-local-demo-order). |

## Vendor tenant onboarding and lifecycle

Open **Tenants → Onboard a vendor tenant**. Enter a unique storefront slug, display name, legal name, and the initial Vendor Admin's email. Submission creates a pending tenant, initial branch, and Vendor Admin membership. Share a newly issued invitation token once through the approved secure channel so the nominated admin can accept the invitation. If the nominated identity is already active, use its existing credentials.

1. Sign in as `PLATFORM_SUPER_ADMIN` with `PLATFORM_TENANT_CREATE` and the applicable lifecycle grants. Create the tenant using the form above. Creating the vendor means onboarding this ordinary commercial tenant.
2. Create or choose a subscription plan and assign it using the steps below. Complete the local payment simulation if your tenant needs an active subscription to exercise the intended features.
3. In **Tenant directory**, enter an audit reason for each lifecycle change and select the available action.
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

## Subscription plans and tenant subscriptions

1. In **Subscription plans → Plan catalogue**, click **Add default plans** to create any missing Trial, Basic, Premium, and Enterprise offers. Trial has one offer, and each paid tier has monthly, quarterly, and yearly offers. The action preserves existing keys, including plans previously removed from new subscriptions. To create a different offer manually, enter its terms under **Create subscription plan** and choose **Add plan**.
2. Use **Revise plan** and **Save plan version** to edit an offer. Under **Plan catalogue**, expand the version summary to view its terms and entitlements. Older versions remain available and existing subscriptions keep their assigned version. To remove an offer from new subscriptions, choose **Delete plan → Confirm delete**. This retires the offer and preserves its versions, subscriptions, and invoices. Use **Restore plan** to make the same offer available again.
3. Use the top **Tenant subscriptions** link. Choose a tenant, plan, start date, and reason. **Use plan interval** calculates the end from the selected monthly, quarterly, or yearly plan version. Dates that do not exist in the target month use that month's last day. Choose **Enter end date** for an explicit period. Open **Billing and events** for history and permitted transitions. Expand **Saved subscription terms** to see the snapshot captured at assignment, including the price, limits, trial eligibility, and grace period when recorded. Local demo subscriptions can have a limited snapshot. The local subscription mock can activate or reactivate eligible subscriptions. The vendor checkout mock is separate.
4. A subscription in **Grace period** shows its deadline. Once that deadline passes, vendor writes lose their grace entitlement and the background worker records **Suspended** in billing events. The worker leaves the vendor's tenant lifecycle and existing records intact.
5. In **Billing and events**, choose one of the transitions available for the current status and enter a reason. The page refreshes the status and history after saving. If the subscription changed after you opened it, refresh before trying again.

The platform subscription API returns `allowedAdministrativeTransitions` and `version` for each subscription. The console sends `expectedVersion` with a status change. A stale version returns HTTP 409 without changing the subscription or writing an event.

For plan assignment, `POST /api/v1/platform/tenants/{tenantId}/subscription` accepts `periodStart` and either `usePlanInterval: true` with no `periodEnd`, or an explicit `periodEnd`. The console sends `expectedPlanVersion`. If that plan changed, the API returns HTTP 409 and leaves the subscription uncreated.

### Subscription billing and feature matrix

Each saved plan version has one billing interval, one price, and its own entitlements and limits. To offer the same package at three billing intervals, create separate plan keys for the three offers. Set the price for the full billing period on each offer. Select the same features on all three versions if the offers should differ only in billing frequency.

| Plan or offer | Monthly (1 month) | Quarterly (3 months) | Yearly (12 months) |
| --- | --- | --- | --- |
| Trial | Free, 14 days proposed | — | — |
| Basic | ₹999 | ₹2,847 | ₹10,190 |
| Premium | ₹2,999 | ₹8,367 | ₹28,790 |
| Enterprise | From ₹9,999 | From ₹26,997 | From ₹89,991 |

**Add default plans** uses the INR amounts above before tax and leaves tax metadata empty for review. Enterprise starts at the listed minimums. Review and revise the saved prices and taxes before assigning plans. The Trial preset is ₹0 with a monthly billing interval and the **Eligible for trial** flag. Adding it does not start a 14-day trial or assign it to a tenant.

| Default preset | Included users | Storage (MB) | Branches | Warehouses | Included features | Grace days |
| --- | --- | --- | --- | --- | --- | --- |
| Trial | 1 | 512 | 1 | 0 | Point of sale and Catalogue | 0 |
| Basic | 2 | 1,024 | 1 | 0 | Trial features plus Inventory, Staff and roles, Leads, Quotations, Orders, and Reporting | 7 |
| Premium | 6 | 10,240 | 3 | 2 | All supported features in the matrix below | 7 |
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

Staff and warehouse allocations at capacity return `403 PLAN_LIMIT_REACHED`. The vendor sees **Upgrade to unlock**. The matrix does not assign fixed feature bundles to Basic, Premium, or Enterprise. To see what a tenant actually has, open **Tenant subscriptions → Billing and events → Saved subscription terms**.

**Overview** shows platform health, tenant lifecycle totals, and subscription counts by status. The top navigation refreshes health every 30 seconds after each check completes and shows when the last check succeeded. Use **Platform audit** for administrative events, newest first. Enter a tenant ID and choose **Filter audit events** to narrow the results. Use **Previous page** and **Next page** to browse history, and use the correlation ID to match an event to the associated request. **Clear filter** returns to all platform audit events. The dashboard counts do not include tenant-private transaction details.

## Global configuration and supported adapters

- **Global technical settings** and **Integration adapter settings** are under **Configuration**. Use an external secret-manager reference for sensitive values.
- To switch local MFA activity notifications at runtime, choose **Integration adapter settings → Configure MFA mail adapter**, select **Local Mailpit SMTP** or **Disabled**, and save. The next committed MFA activity uses that setting without a restart.
- **Payment providers** keeps vendor and subscription provider settings separate. These records do not turn on a live gateway.

## Platform MFA and Mailpit

1. In **Configuration → Email templates**, save a subject and plain-text body for `PLATFORM_MFA_ENROLLMENT_ISSUED` and `PLATFORM_MFA_ENROLLMENT_COMPLETED`. Use **Edit template** on a saved row to change it. Default notices are used if a template is absent.
2. In **Platform identities**, select a different provisioned platform identity, enter the reason, and choose **Issue / reset MFA**. The local seed contains one Platform Super Admin, so this flow requires an independently provisioned second identity. Self-reset remains blocked. See [Platform MFA operations](../security/platform-mfa-operations.md).
3. Share the one-time token through the approved secure channel. The target opens **Set up Platform MFA**, enters the token, scans or enters the TOTP setup in an authenticator, and submits a current code.
4. Open [Mailpit](http://localhost:8025) for the issued/reset and completed notices addressed to the target. The app sends notices only after commit. The notices carry no enrollment token, TOTP code, secret, or provisioning URI.

## Controlled support access

In **Support access**, enter the tenant ID, ticket, purpose, and an expiry up to four hours away. Choose **Record support grant**. An active grant can be revoked with **Revoke** and a reason. **Recent support grants** shows when grants were issued and who revoked them and when. The grant and first revocation are audited. Retrying a completed revocation returns the original record. An expired grant returns HTTP 409. The grant alone does not give unrestricted tenant access.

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
