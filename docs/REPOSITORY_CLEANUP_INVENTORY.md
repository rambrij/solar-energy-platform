# Repository cleanup inventory and execution notes

**Repository:** `rambrij/solar-energy-platform`  
**Working branch:** `refactor/repository-cleanup-baseline-2026-12-06`  
**Inventory base commit:** `da1dc544c6c04a2edee1614b3a01f74b7852abb8`  
**Inventory date:** 2026-12-06  
**Scope:** recursive tracked Git tree at the inventory base, with the 35-file Flyway consolidation described below applied to the cleanup branch. Counts are repository-tree facts, not a claim that every production source file received a line-by-line semantic audit.

## 1. Repository census

The recursive Git tree at the base commit contained 1,099 entries (998 tracked files plus directories) and was not truncated. The cleanup removes 35 superseded versioned SQL migration files; the consolidated migration remains as one SQL file. No production Java or TypeScript implementation files are removed.

| Area | Base snapshot | Cleanup branch |
|---|---:|---:|
| Tracked files | 998 | 963 |
| Backend production Java | 426 | 426 |
| Backend Java test sources | 184 | 184 |
| Frontend TypeScript / TSX | 211 | 211 |
| Frontend Vitest test files | 92 | 92 |
| Playwright files | 2 | 2 |
| Markdown documents | 89 | 89 |
| GitHub workflow files | 1 | 1 |
| Production SQL Flyway migrations | 36 (V1–V36) | 1 (V1) |
| Local-only Flyway seed callback | 1 | 1 |
| Dockerfiles | 3 | 3 |
| Docker Compose files | 3 | 3 |
| Nginx configuration files | 1 | 1 |

The backend is a single Spring Boot modular monolith rooted at `com.saumya.pos`. The frontend is a React/TypeScript application built with Vite. The sole workflow is `.github/workflows/pos-tests.yml`.

## 2. Binding product and architecture boundaries

The Version 2.0 Product Requirements and production SRS/HLD remain the source of truth:

- `saumya-solar-energy-solution-requirements.md`
- `saumya-solar-production-ready-srs-hld.md`

The approved online-sales policy requires the Platform Super Admin to select one active vendor as the online seller. All unselected vendors are POS-only. The server must enforce this policy for public catalogue, enquiry, new cart, checkout and online quotation-conversion paths. Platform, Vendor and Customer actor contexts remain separate; permissions must never be merged across actor contexts.

| Area | Required invariant | Cleanup disposition |
|---|---|---|
| Architecture | Modular monolith; no service decomposition | PRESERVED |
| Backend and frontend | Java 21 / Spring Boot 3.5; React 19 / TypeScript / Vite | PRESERVED |
| Database | MySQL 8.4, shared database and shared schema | PRESERVED |
| Identity and authorization | Server-resolved actor, tenant and branch scope; backend is authoritative | No production auth or policy code changed |
| Vendor RBAC | Active tenant role assignment and tenant-owned role grants; no client-supplied authority | No RBAC code changed |
| Financial and inventory records | Transactional ownership, idempotency and audit boundaries | No business logic changed |
| Online channel | Explicitly selected active vendor; other vendors POS-only | No seller policy code changed |
| API surface | Existing routes/contracts retained | No production controller or API changed |

Do not infer authorization from frontend navigation. Tenant/branch IDs supplied by a client are selectors only and cannot become authority. Keep audit history append-only/immutable where the current schema enforces it.

## 3. Database baseline

The original SQL migration files `V1` through `V36` were concatenated into `backend/src/main/resources/db/migration/V1__base_schema.sql` in their original version order. The original SQL statements are retained in order; section comments identify the source migration file. This packages the current development schema as a single versioned production migration.

The local demo seed remains outside the production schema at:

`backend/src/main/resources/db/local-migration/afterMigrateApplied__local_demo.sql`

The local callback is still restricted to the `local` Spring profile. It is not moved into the production V1 file and is not a substitute for schema creation.

**Compatibility boundary:** the repository's clean-development guidance explicitly states that backward compatibility with earlier development database histories is not supported. A local database with the old V1–V36 Flyway history must be reset only when it is disposable local data. This consolidation must not be represented as an in-place production upgrade path. No production database should be reset or migrated based solely on this development cleanup.

MySQL 8.4 acceptance remains essential: exact V1-only Flyway history, repeatable startup, tenant ownership constraints, composite foreign keys, generated columns, financial precision, UTC timestamps, optimistic locking, append-only audit triggers, and negative cross-tenant insert/update tests must continue to run.

## 4. Backend and frontend review rules

- Preserve backend domain module boundaries and avoid duplicate controllers, services, repositories, entities, DTOs or permission catalogues.
- Review Spring Data queries, native SQL, direct JDBC, projections, event handlers and scheduled tasks as part of the data-access surface.
- Preserve transactional boundaries, idempotency behavior, actor context, tenant/branch scope, audit writes and resource-not-found privacy behavior.
- Keep frontend route/action permission mapping synchronized with the backend authorization registry.
- Retain unit, integration, architecture, component and Playwright coverage. Do not remove a test merely because its historical name refers to an older migration number.
- Do not classify production code as unused from its filename alone; require reference/call-site and test evidence.

No production Java or TypeScript source was removed as part of this baseline cleanup. The MySQL persistence contract test is updated to assert a single V1 migration while continuing to exercise the existing MySQL schema and tenant/financial/audit constraints. The local MySQL seed test is updated to expect one production migration.

## 5. CI, Docker and local operations

The existing workflow `.github/workflows/pos-tests.yml` already provides the important regression layers:

| Job | Gate |
|---|---|
| Backend H2 | Platform Support grant/revoke acceptance plus the full Maven suite |
| Backend MySQL | Same focused authorization acceptance plus the full Maven suite against MySQL 8.4 |
| Frontend | `npm test` (Vitest and authorization registry) and production build |
| Browser E2E | Playwright against a clean local-profile MySQL 8.4 Compose stack |

The existing job topology, Maven/npm/browser caches and authorization-evidence uploads are retained. A per-ref concurrency group cancels superseded runs when a newer commit arrives; all four validation gates remain in place. The base commit's latest observed workflow run #3142 passed all four jobs; this is baseline evidence only, not a pass for a future cleanup commit.

The Compose stack has MySQL, Redis, S3-compatible object storage (Silo), Mailpit, backend and frontend services. `docker compose down -v` deletes the Compose project's named data volumes for MySQL, Redis and object storage; use it only for a disposable local project. It must never be run against shared, staging or production data.

## 6. Documentation dispositions

- Root `README.md`: rewritten around the current source-of-truth docs, supported services, environment names, one-V1 schema and current test commands.
- `docs/implementation/CLEAN_DEVELOPMENT_DATABASE.md`: updated for a clean one-V1 install and the complete local-volume reset warning.
- `docs/demo/README.md`: updated to describe the single production schema migration and separate local seed callback.
- `docs/implementation/AUTHENTICATION.md`: current schema reference updated to the canonical V1 baseline.
- `docs/security/P2-01_BROWSER_E2E_COVERAGE.md`, `P2-02_MYSQL_MIGRATION_PERSISTENCE_EVIDENCE.md`, the tenant resource/query inventories and service-boundary inventory: explicitly labeled as historical evidence where their branch, table counts, migration numbers or CI run IDs describe earlier snapshots. Their old claims must not be treated as current verification.
- Product Requirements and SRS/HLD remain authoritative and unchanged.
- The workflow keeps its existing test topology and cache setup, with per-ref concurrency to cancel superseded runs; no test gate is removed.

## 7. Open gates and honest verification status

A green CI workflow is necessary but does not close independent security acceptance items. The existing service-boundary inventory explicitly leaves the exhaustive database-backed role × tenant × branch × resource matrix and uniform direct-denial/no-side-effect coverage incomplete. The historical P0-01/P0-02/P2-01/P2-02 reports are not current acceptance evidence for this branch. Regenerate source inventories and rerun all gates on the cleanup commit before marking any security item complete.

This document is a tracked-tree inventory and cleanup record. It does not assert that all 426 production Java classes or all frontend components received a complete human semantic review. No authentication, authorization, tenant-isolation, business-rule or API behavior is claimed to have been improved by this packaging/documentation cleanup.
