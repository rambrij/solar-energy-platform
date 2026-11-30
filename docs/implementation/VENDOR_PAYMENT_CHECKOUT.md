# Online vendor payment adapters

Marketplace checkout uses the provider-neutral `VendorPaymentAdapter` interface. Business logic creates a durable attempt, initiates the selected adapter, resolves its outcome, and completes an order only after a matching SUCCESS result.

## Adapter selection and safety

- `MOCK_PAYMENT_ENABLED=true` selects the local/test mock adapter. It is enabled by default in `application-local.yml`; the base profile defaults it to false.
- `MOCK_PAYMENT_OUTCOME` accepts `SUCCESS`, `FAILURE` or `PENDING`. The mock never contacts a payment network and every attempt is persisted with `payment_mode=MOCK`.
- Startup rejects mock mode outside exclusively local/test profiles. Staging and production must keep the flag false.
- When mock mode is false, the live adapter is selected. It requires a provider-specific `LiveVendorPaymentGateway` connector. Without one, initiation fails closed with HTTP 503; it never fabricates success.
- The persisted attempt ID is the idempotency boundary. Only a matching SUCCESS completes the order; FAILURE leaves it unpaid; PENDING remains unresolved.
- A real provider connector must authenticate status responses/callbacks, implement idempotent intent creation and reconciliation, and be independently reviewed before production. This repository does not contain a PSP-specific connector or credentials.

## Local setup

Set `SPRING_PROFILES_ACTIVE=local`, `MOCK_PAYMENT_ENABLED=true`, and optionally `MOCK_PAYMENT_OUTCOME=SUCCESS|FAILURE|PENDING`. Restart the backend after configuration changes. Use normal customer marketplace checkout with UPI or card. Mock receipts and attempts explicitly state that no real funds were collected.

## POS cash collection

The server rejects cash received below the order total, calculates change, and records the authenticated cashier and collection timestamp on the cash tender. The receipt exposes this attribution and time. Cash is stored separately from online mock payment mode. Physical-terminal verification remains a separate manual-review workflow.
