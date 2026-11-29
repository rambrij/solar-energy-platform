# Security controls and verification

Backend Spring Security, service ownership checks and tenant-scoped data access are authoritative. Frontend navigation visibility is not an authorization boundary. Keep tenant/branch scoping on backend reads and mutations, and keep authentication, refresh-token and CSRF behavior covered by backend regression suites.

The existing GitHub Actions workflow is `.github/workflows/pos-tests.yml`. It runs backend validation against H2 and MySQL 8.4, frontend checks and browser E2E coverage using Playwright. Keep security evidence linked to the tests and workflow that actually execute; do not reference workflows that are absent from this repository.

The protected production tenant-integrity preflight remains separate from ordinary CI and must never expose production credentials to pull-request workflows. A passing CI run is not a production deployment approval or a substitute for a separately authorized production review.
