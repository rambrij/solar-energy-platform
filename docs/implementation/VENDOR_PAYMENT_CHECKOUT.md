# POS cash and marketplace online payments

## POS cash collection

Cash is a separate tender type, not an online mock transaction. The authenticated cash tender path records:
- the immutable order-total snapshot,
- applied cash amount,
- cash physically received,
- change due/given,
- authenticated cashier identity and collection timestamp.

A cash payment cannot be recorded when received cash is below the applied amount. A single-cash sale applies the full order total, so short payment cannot complete the sale. Split tenders may apply less than the order total only when the outlet's existing split-tender policy permits it; the receipt shows the original order total and applied amount for each tender. Cash rows are marked `payment_mode=CASH`, never MOCK.

## Provider-neutral online checkout

Marketplace checkout uses `VendorPaymentAdapter` for initiation and resolution. The durable payment attempt is created before contacting the provider and its attempt ID is the provider idempotency key. The application validates the result's provider, order, merchant, attempt, currency and amount. Only a matching `SUCCESS` result completes the order; `FAILURE` leaves it unpaid and permits a new attempt; `PENDING` stays unresolved until queried again.

### Local/test mock adapter

- Set `SPRING_PROFILES_ACTIVE=local` and `MOCK_PAYMENT_ENABLED=true`. `application-local.yml` defaults the flag to true; base/staging/production profiles default to false.
- `MOCK_PAYMENT_OUTCOME` accepts `SUCCESS`, `FAILURE` or `PENDING`.
- Mock mode is rejected at startup outside exclusively `local` or `test` profiles.
- Mock attempts and orders persist `payment_mode=MOCK`, provider key `MOCK`, and a conspicuous no-funds-collected receipt label. The simulator never calls a bank or payment network.
- No provider redirect is returned in mock mode.

### Live adapter

- Set `MOCK_PAYMENT_ENABLED=false` and `PAYMENT_PROVIDER_KEY` to the key of a configured `LiveVendorPaymentGateway` bean.
- The tenant must have a matching `VendorPaymentAccount` in `VERIFIED` status. Pending/rejected/unverified accounts are not eligible.
- A live attempt is persisted with `payment_mode=LIVE` and its provider key. The merchant reference is obtained from the verified tenant account; the application does not invent one.
- Provider checkout URLs are shown only for a `PENDING` response and only when HTTPS and the host is allowlisted by that gateway connector.
- If there is no matching provider connector or verified merchant account, payment is unavailable and initiation returns HTTP 503. There is no simulated-success fallback.

This repository defines the provider integration contract and adapter selection, but contains no concrete PSP client or credentials. A provider-specific connector must implement authenticated status reconciliation, idempotent initiation and the allowlisted-host declaration before live money collection can be enabled.

## Persistence

V30 added order/tender payment mode and cash-collector audit fields. V31 adds provider identity, a saved order-total snapshot and the allowlisted checkout URL to payment attempts. Both migrations are additive; previously applied Flyway migrations are not edited.
