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

Run backend and frontend suites with Maven and npm as documented in the root README. The GitHub Actions workflow `.github/workflows/pos-tests.yml` runs backend H2 and MySQL 8.4 validation, frontend checks and Playwright browser E2E.

A green disposable CI run is not production data cleanliness, deployment approval or a substitute for manual release checks.
