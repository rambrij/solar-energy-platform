# System mock payment simulation

**Scope:** Phase 2  
**Money movement:** Simulated only. No payment network is contacted and no real funds are collected or settled.

## Customer marketplace purchases

The customer checkout flow uses the existing `MockVendorPaymentAdapter` through the current payment adapter interface. It follows the same request/result validation and persistence sequence as the existing checkout orchestration:

1. The authenticated customer resumes an owned one-vendor order and the checkout service revalidates the selected online seller, tenant, order contents, inventory reservation, price and amount.
2. A tenant-owned `vendor_payment_attempts` row is saved before the mock adapter returns an initiation result.
3. The first mock result is pending. The authenticated customer asks to resolve/check the attempt through the same payment-status workflow.
4. Only a result matching the saved order, merchant simulation identity, attempt, INR amount and provider key can be applied.
5. A simulated success confirms the attempt and uses the existing transaction to mark the vendor order paid, consume stock reservation and create the vendor-owned invoice/receipt and purchase history. A failure leaves the order unpaid; a pending outcome remains pending.
6. The customer order detail/receipt and the owning vendor's tenant report/consented CRM relationship view display the saved attempt and its mock mode. They explicitly state that this is not money collection or bank settlement.

The order, payment attempt and vendor invoice are owned by the vendor tenant. The authenticated global customer can see their own orders across vendors, but an individual vendor sees only its own tenant's order/payment data.

## Vendor customer record

Vendor CRM purchase history is available only for an existing consented `tenant_customers` relationship owned by the authenticated vendor and requires both `CUSTOMER_RELATION_VIEW` and `POS_REPORT_VIEW`. The CRM module verifies that relationship and returns only the tenant/customer key pair to the checkout module. Checkout reads orders using both values, reads payment attempts using the same tenant/order tuple, and reads invoices using an explicit tenant/order query. No client-supplied tenant identifier, other vendor transaction, merchant credential or API secret is exposed. A new online sale does not automatically create a CRM relationship.

## Platform tenant subscriptions

Platform subscription billing remains a separate system ledger from vendor customer purchases. The opt-in `MockSubscriptionBillingJob` writes the existing platform subscription invoice, payment attempt and lifecycle event records. Its provider key is `MOCK_SUBSCRIPTION`; invoice numbers use the `MOCK-SUB-` prefix. Success/failure/retry processing updates the existing subscription invoice and tenant subscription state. The Platform Super Admin subscription view reads these records and labels them as simulated.

These records are not vendor customer-sale invoices and do not pay a vendor. No platform payout or customer-fund custody ledger is created.

## Configuration and safety

Both mock processors are disabled by default in the base configuration. Every active Spring profile must be either `local` or `test` to use the normal development/test allowance. Any other profile or mixed set such as `test,staging` requires the corresponding explicit opt-in (`MOCK_PAYMENT_ALLOW_NON_TEST_PROFILES` or `SUBSCRIPTIONS_MOCK_ALLOW_NON_TEST_PROFILES`). An empty active-profile set never qualifies, even with the opt-in. The opt-in still selects the simulator; it does not activate the live-provider adapter. If the simulator is disabled, the operation fails closed.

Mock success is deterministic test/application state only. It does not create a bank settlement, real merchant payout, PSP webhook verification, statutory tax certification or a real refund. POS cash/terminal collection, supervisor verification and return/refund rules remain separate and unchanged.
