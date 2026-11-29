# Vendor Admin Onboarding Invitation Email

## Behavior

When Platform Administration creates a tenant and provisions its initial Vendor Admin membership, the application issues the existing one-time identity invitation and schedules an invitation email after the onboarding transaction commits.

Recipient selection is deterministic:

1. Use the tenant's **Contact email** when it is non-blank.
2. Otherwise use **Initial Vendor Admin email** (the Vendor Admin account username).

The message identifies the Vendor Admin account and includes a link to `/vendor/invitation?token=...`, which opens the existing activation page. The invitation retains the existing 48-hour expiry and one-time-use rules. When the nominated identity is already active, no new token is issued and no invitation email is sent.

Email delivery is registered for transaction after-commit. A rollback cannot send a usable invitation, and an SMTP failure cannot roll back tenant creation or membership provisioning. The raw token is never written to the platform audit record.

## Local Mailpit

The local Spring profile sends invitation messages through Spring Boot SMTP to Mailpit. Docker Compose already provides the SMTP endpoint:

- SMTP host: `mailpit`
- SMTP port: `1025`
- Mailpit inbox: [http://localhost:8025](http://localhost:8025)
- Public activation base URL: `APP_PUBLIC_URL` (defaults to `http://localhost:8080`)

Start the local workbench with `SPRING_PROFILES_ACTIVE=local` and inspect the message in Mailpit after creating a tenant. The recipient follows the precedence above.

The local adapter is restricted to `local & !prod & !production`. A no-op adapter is used outside that profile: no live email is sent until an approved production email provider and operational configuration are implemented. The Mailpit adapter must never be activated in production.

## Verification

- Unit tests verify contact-email precedence, fallback to Initial Vendor Admin email, and suppression when the identity is already active.
- Mail adapter tests verify delivery only after transaction commit, no delivery on rollback, correct activation URL and recipient, and rejection of invalid recipient data.
- Frontend tests verify the destination is shown after tenant creation and provide a direct link to the local Mailpit inbox.
