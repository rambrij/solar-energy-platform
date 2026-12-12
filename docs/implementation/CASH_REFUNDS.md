# Cash refunds for inspected POS returns

This increment implements a deliberately limited POS-028/POS-031 cash workflow from requirements section 9.2 and SRS section 25.8. It is a modular-monolith JPA extension of returns, not a provider refund adapter or complete financial-return release.

## Policy and operator flow

Flyway V12 preserves existing sales/stock and defaults `branches.cash_refunds_enabled` to FALSE. A trusted administrator must explicitly approve and enable this policy. An original sale must be same-tenant/branch IN_STORE, PAID, fully cash funded, and **not a tax invoice**. Tax-invoice refunds are blocked until statutory credit notes are implemented. Physical intake must already be independently approved and INSPECTED; refunding never changes stock again.

1. Cashier creates physical intake from the original receipt. A different authorized employee reviews and inspects the goods.
2. An authorized supervisor, different from the original intake requester, opens their own register with the actual available float. A previously closed original sale session need not reopen.
3. Use **Load recent cash refund journal** to browse the latest 20 immutable payouts or recover one by return reference. In **Cash refunds**, enter the inspected return ID and calculate the server quote. Review original receipt, item quantities, original discounted prices, allocated tax, refund amount and paying drawer funds.
4. Independently approve the amount, hand cash over once, enter the reason, and confirm the handover. **Approve & record cash handover** performs financial approval and recording in one command. It is not a separate finance request/approval queue.
5. The immutable acknowledgement identifies original sale/receipt/return, payer/session, time, reason and exact line allocation. Printing obtains an authorized audited COPY first. This document is **not a tax credit note**.

Do not enable the demo policy as production tax or finance approval. Do not create artificial cash-in entries or opening floats to bypass insufficient funds.

## HTTP contract and permissions

All paths start `/api/v1/vendor/pos/refunds`; employee membership derives tenant/branch/actor. `POS_VIEW` and `POS_REFUND_VIEW` are always required.

| Route | Additional permission / behavior |
|---|---|
| GET `/` | Latest 20 paid refunds in assigned branch |
| GET `/{id}` | Own branch immutable acknowledgement |
| GET `/return/{returnId}` | Recover an existing paid refund without paying again |
| GET `/quote/{returnId}?sessionId=...` | `POS_REFUND_APPROVE` + `POS_REFUND_CASH_RECORD`; own OPEN paying session, independent actor and enabled branch policy |
| POST `/` | Same financial grants + CSRF + Idempotency-Key |
| POST `/{id}/copy` | `POS_REFUND_PRINT` + CSRF; immutable copy audit event |

POST body: `{returnId,sessionId,reason,quoteHash,confirmation:"CASH_HANDED_TO_BUYER"}`. No client amount, tenant, branch, stock disposition or actor is accepted. Unknown fields fail closed. Quote hashes bind actor, session, original sale, returned lines and cumulative prior refunds. A stale allocation conflicts. The reason is required, limited to 250 characters, and should not include buyer identity/contact details.

One paid refund per inspected return is enforced by a database unique key. All original sold-line quantities and original total remain caps across partial returns. Net allocation uses the saved discounted unit price. Tax allocation is the difference between rounded cumulative shares of the original saved line tax, so all partial refunds sum exactly to the original tax rather than accumulating rounding pennies. New catalogue prices/promotions never change a refund.

## Transactions, retries and drawer accounting

Lock order: assigned outlet, owned paying session, original order/current branch policy, inspected return, original/returned/refunded lines. Existing stock-return paths retain original-sale-first ordering after the outlet. The transaction writes the immutable JPA refund header, line allocations and return event atomically. Composite foreign keys retain tenant/branch/order/return/session identity. Current locking reads prevent stale MySQL repeatable-read balance and replay snapshots.

Drawer expectation is `openingFloat + salesCashReceived - salesChange + cashIn - cashOut - safeDrops - cashRefundsPaidByThisSession`. The reconciliation API exposes `cashApplied` as `cashReceived - changeGiven`, and the drawer labels it as **Cash applied to sales**. It includes confirmed partial cash as soon as it is recorded, with refunds and non-sale movements shown separately. Original selling drawer/order/receipt/invoice and gross sales insights remain unchanged. Cash removal and close use the same current journal-aware reconciliation, serializing against refunds. Paid refund rows are the refund journal; they are not duplicated as ordinary cash movements.

The browser stores the exact key/body before submission and blocks new sales, reservations, stock-return mutations, withdrawals and shift close while unresolved. A retry reuses the original command, even after paying-session close or branch policy disable. Never hand cash over twice. A lost response keeps recovery locked. Use **Recover paid refund**, reconcile the acknowledgement against the physical cash handover, then acknowledge it. Only a definitely rejected attempt offers discard, and only after confirming no cash was handed over. A later denied retry cannot clear an earlier uncertain outcome. Saved recovery is local to the browser session; production cross-device workflow recovery remains future work.

## Verification and remaining work

Tests cover policy default, independent actor, original tax-invoice gate, insufficient funds, scoped access/permissions/CSRF, original financial/stock preservation, exact retry after close/disable, simultaneous duplicate commands, cash withdrawal races, stale partial quotes, tax allocation conservation, saved UI retries, physical reconciliation, copy authorization and checkout-review invalidation. Both H2 and MySQL CI suites must pass before review.

Open decisions: production policy and supervisor grants; whether finance approval and physical payment must be separate people/states; statutory credit-note configuration; provider original-transaction refunds; net financial/UTC-period refund reporting; exchanges and full paginated refund history. External tenders/split tender and paid online checkout remain gated. No production-ready refund compliance or browser/device visual QA is claimed.

## Mock original-tender refund

A supervisor with the existing cash-refund grants and `POS_TENDER_MANUAL_VERIFY` can select the simulation option for an inspected POS return. The server requires the payment simulation flag and resolves a single confirmed UPI or CARD tender for the original sale, including its stored merchant context and provider reference. Split tenders and tax-invoice sales are rejected.

The quote uses the original paid line snapshots and cumulative refund caps. Submission uses the same retry key and exact quote hash envelope as cash refunds, with explicit `SIMULATE_ORIGINAL_TENDER` confirmation. Successful simulations are labeled `MOCK_REFUNDED`; the application records the original tender identifier without contacting a provider. Mock FAILURE and PENDING outcomes create no successful refund record. Cash drawer reconciliation, cash refund history and cash reports exclude simulations. Migration `V2__pos_mock_refund_journal.sql` preserves existing cash rows with the CASH default.

## Different-SKU exchange estimate

From the inspected return quote, an employee with the refund grants and `POS_SALE_CREATE` can enter a replacement SKU or barcode and quantity. The name search shows up to 12 in-stock matches from the assigned branch, and selecting a match fills its SKU for the server estimate. The server compares the allocated original return value with the current branch-scoped replacement price and tax. The preview shows the estimated amount to collect or refund. Eligible users with POS_SALE_CREATE and POS_SALE_CANCEL can reserve replacement stock from the estimate. A hold is a normal expiring stock reservation linked to the inspected return, with normal cashier and outlet ownership. Use the original register's held-bill workspace to cancel the hold. Ordinary cash and terminal tender flows reject exchange holds. Settlement uses the payment simulation flag, accepts an explicit approval for the signed price difference, and rechecks the owned return and replacement hold in one transaction. A positive difference records a mock collection, a negative difference records a mock refund, and an equal-price exchange records zero. On simulated success the same transaction consumes reserved stock and issues an exchange receipt. No provider is contacted, drawer totals stay unchanged, and simulated exchanges are excluded from gross sales reports. An exact retry returns the original receipt. A settled return is unavailable for a second refund or exchange. Tax-invoice and split-tender originals remain excluded.
