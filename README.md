# Saumya Solar Marketplace and POS

A Java/Spring modular monolith and React application for the solar marketplace, tenant-owned catalogue and inventory, global customer purchasing, in-store POS, fulfilment, service, subscriptions and platform administration.

## Product and architecture baseline

The approved business and technical requirements are the sources of truth:

- [Product Requirements — Version 2.0](saumya-solar-energy-solution-requirements.md)
- [SRS and High-Level Design — Version 2.0](saumya-solar-production-ready-srs-hld.md)

The approved sales-channel policy is platform-selected: the Platform Super Admin explicitly selects one active vendor as the online seller. Other vendors are POS-only. The server enforces seller eligibility for public catalogue, enquiry, cart, checkout and online quotation-conversion flows.

| Area | Baseline |
|---|---|
| Architecture | Modular monolith; not a microservices deployment |
| Backend | Java 21, Spring Boot 3.5, Maven |
| Frontend | React 19, TypeScript, Vite, Node.js 22 |
| Persistence | MySQL 8.4, JPA/JDBC, Flyway |
| API | REST; OpenAPI conventions and RFC 9457 Problem Details |
| Local stack | Docker Compose v2, Nginx, MySQL, Redis, S3-compatible object storage and Mailpit |

Authentication and authorization are enforced by the backend. Platform, Vendor and Customer actor contexts are separate; permissions are never merged across contexts. Vendor tenant and branch scope come from authenticated server-side membership, not request-supplied identifiers. Frontend route and action checks are for usability and are not an authorization boundary.

**Database baseline:** Flyway installs the production baseline with `V1__base_schema.sql` and then applies later versioned migrations. Local demo data is kept separately in `db/local-migration/afterMigrateApplied__local_demo.sql` and is available only when the `local` Spring profile is active. The local seed is not part of the production schema migration.

## Repository layout

- `backend/src/main/java/com/saumya/pos` — Spring Boot domain modules and application boundaries.
- `backend/src/main/resources/db/migration` — canonical production Flyway schema (`V1__base_schema.sql`).
- `backend/src/main/resources/db/local-migration` — local-only demo seed callback.
- `backend/src/test/java` — unit, integration, architecture, authorization and MySQL persistence-contract tests.
- `frontend/src` — React workspaces, navigation, session state and API clients.
- `frontend/e2e` — Playwright browser journeys.
- `.github/workflows/pos-tests.yml` — backend H2/MySQL and frontend validation; Browser E2E remains retained but is temporarily opt-in.
- `docs/demo/README.md` — local demo identities, roles and walkthroughs.
- `docs/implementation` and `docs/security` — implementation guidance and verification evidence.

## Prerequisites

For the Docker route, install Git and Docker Desktop with Linux containers enabled. For direct development, install:

| Tool | Version |
|---|---:|
| Java | 21 |
| Maven | 3.9.x |
| Node.js | 22 |
| MySQL | 8.4 |
| Docker Compose | v2 |

Use `npm ci` with the checked-in lockfile for repeatable frontend dependencies.

## Start the local application

From the repository root:

```powershell
Copy-Item .env.example .env
# Edit .env and replace DB_PASSWORD and MYSQL_ROOT_PASSWORD with local-only values.
# Keep SPRING_PROFILES_ACTIVE=local only for local development.
docker compose up --build -d
docker compose ps
docker compose logs --tail 200 mysql
docker compose logs -f backend
```

Wait for MySQL health and successful Spring Boot startup, then open:

| URL | Purpose |
|---|---|
| http://localhost:8080 | React application and proxied API |
| http://localhost:8025 | Mailpit inbox for local email |
| http://localhost:9001 | Local S3-compatible storage console |
| http://localhost:5173 | Vite dev server, when running frontend directly |

The Compose stack includes MySQL, Redis, S3-compatible object storage, Mailpit, backend and frontend. The local override publishes MySQL on `127.0.0.1:3307`; the application container connects internally to `mysql:3306`.

Copying `.env.example` creates local demo configuration. It enables the mock payment adapter for local work. Do not use the local profile, demo credentials or mock providers in production. Non-local deployments must provide `AUTH_JWT_SECRET` through secret management; never commit real secrets.

### Resetting a local database

A clean local install applies `V1__base_schema.sql` once, then runs the local-only seed callback when `SPRING_PROFILES_ACTIVE=local`. A second startup validates the same one-entry Flyway history and does not rerun the seed.

```powershell
docker compose down -v
docker compose up --build -d
```

**Destructive warning:** `docker compose down -v` deletes the Compose project's MySQL, Redis and MinIO named volumes, including their stored data. Run it only when the selected Compose project is disposable local development. Never run it against production, staging, shared or valuable data. Existing development databases using the earlier multi-file migration history require a disposable reset because this development baseline intentionally does not preserve that old Flyway history.

See [Clean Development Database Setup](docs/implementation/CLEAN_DEVELOPMENT_DATABASE.md) for verification and recovery guidance.

## Run backend and frontend directly

Start the local MySQL service:

```powershell
docker compose up -d mysql
```

Then export the database and local profile settings in the backend terminal (use the password from your local `.env`):

```powershell
$env:DB_URL = 'jdbc:mysql://127.0.0.1:3307/solar'
$env:DB_USER = 'solar'
$env:DB_PASSWORD = '<local DB_PASSWORD>'
$env:SPRING_PROFILES_ACTIVE = 'local'
cd backend
mvn spring-boot:run
```

In another terminal:

```powershell
cd frontend
npm ci
npm run dev
```

Vite normally serves http://localhost:5173 and proxies API requests to the backend. When running the backend directly, stop the Compose frontend/backend first if their ports conflict.

## Tests and validation

Run commands from the repository root unless noted.

**Backend regression suite (H2):**

```bash
mvn -B -f backend/pom.xml clean test
```

The default integration-test setup uses an isolated H2 database in MySQL compatibility mode. H2 is a fast regression lane, not evidence for MySQL-only triggers, DDL, constraints or persistence behavior.

**Backend persistence suite (MySQL 8.4):**

Start MySQL and create an isolated test schema:

```powershell
docker compose up -d mysql
docker compose exec mysql mysql -uroot -p -e "CREATE DATABASE IF NOT EXISTS solar_test"
```

Then run the suite with a test-only account that can create/drop disposable schemas:

```powershell
$env:TEST_DB_URL = 'jdbc:mysql://127.0.0.1:3307/solar_test'
$env:TEST_DB_USER = 'root'
$env:TEST_DB_PASSWORD = '<local MYSQL_ROOT_PASSWORD>'
mvn -B -f backend/pom.xml clean test
Remove-Item Env:TEST_DB_URL, Env:TEST_DB_USER, Env:TEST_DB_PASSWORD
```

**Frontend tests and production build:**

```bash
cd frontend
npm ci
npm test
npm run build
```

`npm test` runs Vitest and the authorization-registry checker. `npm run build` runs TypeScript type-checking and the Vite production build.

**Playwright browser tests:** CI installs pinned Playwright and axe-core packages and runs Chromium against a clean local-profile MySQL stack. To mirror the browser tooling locally:

```bash
cd frontend
npm ci
npm install --no-save --package-lock=false @playwright/test@1.52.0 @axe-core/playwright@4.14.0
npx playwright install --with-deps chromium
npm run test:e2e
```

The browser tests require the local application, a disposable MySQL database, and the local seed actors. Use `MOCK_PAYMENT_ENABLED` only in local/test environments.

GitHub Actions is defined in [pos-tests.yml](.github/workflows/pos-tests.yml). Backend tests on H2 and MySQL 8.4, Platform Support authorization acceptance, and frontend tests/build run normally. The Playwright / MySQL 8.4 Browser E2E job is temporarily skipped unless the repository Actions variable `RUN_BROWSER_E2E` is explicitly set to `true`. The job, Playwright tests, configuration, dependencies, MySQL stack and artifact steps are retained. To re-enable it, set **Settings → Secrets and variables → Actions → Variables → `RUN_BROWSER_E2E` = `true`**; remove the variable or set it to another value to skip it again. While disabled, Browser E2E acceptance is **PENDING / NOT EXECUTED**, and E2E-dependent criteria must not be marked complete. A green workflow does not automatically close separately tracked security or production-readiness acceptance gates.

## Security and operational boundaries

- Resolve Vendor tenant and branch context from authenticated server-side membership.
- Keep Platform, Vendor and Customer actor authority separate.
- Keep financial, inventory, identity and audit invariants on backend and database paths; do not rely on frontend visibility.
- Keep the local demo seed and mock integrations out of production.
- Never bypass migration validation with `flyway repair`, manual history-row edits or checksum changes.
- Do not reset or delete database volumes unless the entire Compose project is a disposable local environment.

## Useful documentation

- [Local demo accounts and role matrix](docs/demo/README.md)
- [Platform Super Admin walkthrough](docs/demo/platform-super-admin.md)
- [Vendor Admin walkthrough](docs/demo/vendor-admin.md)
- [Global Customer journey](docs/demo/customer-journey.md)
- [Authentication and secure browser sessions](docs/implementation/AUTHENTICATION.md)
- [Security controls and verification](docs/security/README.md)
