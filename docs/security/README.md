# Security controls and verification

Backend Spring Security, service ownership checks and tenant-scoped data access are authoritative. Frontend navigation visibility is not an authorization boundary. Keep tenant/branch scoping on backend reads and mutations, and keep authentication, refresh-token and CSRF behavior covered by backend regression suites.

The GitHub Actions workflow is `.github/workflows/pos-tests.yml`. Backend validation against H2 and MySQL 8.4 and frontend checks run on normal pushes and pull requests. Browser E2E (Playwright / MySQL 8.4) remains defined with its tests, dependencies, stack and artifact handling intact, but is temporarily opt-in through repository Actions variable `RUN_BROWSER_E2E=true`. When the variable is absent or not `true`, the job is skipped. Record Browser E2E as **PENDING / NOT EXECUTED** until it is explicitly re-enabled and passes on the exact candidate SHA. Keep security evidence linked to tests and workflow jobs that actually execute.

The protected production tenant-integrity preflight remains separate from ordinary CI and must never expose production credentials to pull-request workflows. A passing CI run is not a production deployment approval or a substitute for a separately authorized production review.
