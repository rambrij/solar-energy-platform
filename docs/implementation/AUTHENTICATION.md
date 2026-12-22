# Global identity and secure browser sessions

The application uses global user identity with separate Customer, Vendor and Platform actor contexts. A user operates in one active actor context at a time; permissions are not merged across contexts. Customer/Vendor context selection and Vendor membership scope are resolved and validated by the server. Request-supplied tenant or membership identifiers are selectors only, never authorization evidence.

The authentication API is rooted at `/api/v1/auth`:

- `GET /csrf` obtains the CSRF token used by cookie-authenticated browser mutations.
- `POST /login`, `/register`, `/refresh`, `/context` and `/logout` manage identity and sessions.
- `GET /me` returns the authoritative active actor context and effective permissions.
- `POST /sessions/revoke-others` revokes other Customer refresh-token families while preserving the current family.

Login issues a short-lived access JWT. The refresh credential is returned only in an HttpOnly, SameSite=Strict cookie scoped to `/api/v1/auth`; it is Secure outside local/test. Refresh credentials are random bearer values persisted as SHA-256 hashes. Rotation consumes the old token; detected reuse revokes the token family. Logout and context switching revoke the prior family. Password changes require the current password, revoke all existing refresh-token families, issue a replacement session, and are audited. Successful session issuance, refresh reuse detection, logout, actor-context switching, account registration, email verification and invitation password initialization are recorded in the immutable identity-security audit ledger. Existing vendor membership, role and delegated-permission changes continue to use the tenant-scoped vendor access audit history; platform administration changes use the platform audit ledger. Platform operators with `PLATFORM_AUDIT_VIEW` can query identity-security events at `GET /api/v1/platform/identity-security-events`. The backend revalidates the global account and active actor scope against persisted state during authenticated requests and refresh.

The browser keeps access JWTs in memory and restores sessions through the refresh cookie. Browser helpers serialize refresh requests and send CSRF tokens for cookie-authenticated mutations. Do not persist access tokens in local storage or treat frontend navigation visibility as authorization.

Local/test may use an ephemeral signing key. Non-local environments must provide `AUTH_JWT_SECRET` with at least 32 random bytes encoded as base64. Supply production signing material through secret management, never source control. Local seed scripts must not run in production.

The production schema is defined by the canonical consolidated Flyway baseline at `backend/src/main/resources/db/migration/V1__base_schema.sql`. Global identity, actor-session and related persistence structures are part of this schema baseline. Do not infer schema ownership from historical migration numbers; update this document from the current schema and entity sources when ownership changes.

The current employee membership model supports one Vendor membership per username. A multi-membership selection UX is not implemented; no client-selected tenant override is accepted. Email verification is implemented for customer registration and vendor invitation activation. Optional mobile verification still requires an SMS delivery adapter before it can be enabled. Platform administration/MFA and broader identity lifecycle remain separate foundation work; do not claim the whole SRS identity module is complete from this commercial-session slice.

## Customer self-service session security

`POST /api/v1/auth/sessions/revoke-others` is available only in the authenticated CUSTOMER actor context and requires CSRF. The service derives the username and current refresh-token family from the authenticated principal and server-created actor-session details; it accepts no account ID, tenant ID, family or actor type from the request. It revokes other unspent, unexpired refresh-token families for the same global username while preserving the current family. An `identity_security_events` audit row records the customer, action, count of revoked refresh-token rows and timestamp in the same transaction. Token hashes and family identifiers are never returned.
