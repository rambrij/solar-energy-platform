# Implementation conventions

- Application source and automated tests stay in `backend/` and `frontend/`.
- Database changes stay in ordered Flyway SQL migrations. Do not edit an applied migration; this application is under active development, so schema changes should be expressed in the current migration strategy rather than adding compatibility code for retired development states.
- Docker Compose is the supported local orchestration entry point.
- CI workflows stay under `.github/workflows/`; avoid duplicate root shell wrappers.
- Architecture decisions belong in `docs/architecture/`; security controls and evidence belong in `docs/security/`.

Run `docker compose up --build` for local development. The browser E2E workflow uses the dedicated `docker-compose.e2e.yml` override:

```sh
docker compose -f docker-compose.yml -f docker-compose.e2e.yml up --build
```

Run backend and frontend suites with Maven and npm as documented in the root README. The GitHub Actions workflow `.github/workflows/pos-tests.yml` runs backend H2 and MySQL 8.4 validation and frontend checks on each push/PR. Browser E2E runs automatically on `feature/commercial-mvp-pos-implementation`; other branches and pull-request refs can opt in by setting the repository Actions variable `RUN_BROWSER_E2E` to `true`. A skipped browser job is not acceptance evidence.

A green disposable CI run is not production data cleanliness, deployment approval or a substitute for manual release checks.

## Current SRS/HLD review

- [Sections 12.1–12.14 Functional Gap Review (2026-12-23)](./SECTION_12_1_TO_12_14_GAP_REVIEW_2026-12-23.md) — requirement-wise implementation evidence, known gaps, mock-only integration boundaries, GAP-01 status and exact-candidate validation status.
- [Commercial MVP Releases A–D status](./COMMERCIAL_MVP_RELEASE_STATUS_2026-12-16.md) — consolidated release acceptance and operational approval register.
- [P0-07 Actor Context Separation](./P0_07_ACTOR_CONTEXT_SEPARATION.md) — explicit Customer/Vendor/Platform context invariants.
