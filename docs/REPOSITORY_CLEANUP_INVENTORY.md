# Repository cleanup inventory and execution plan

**Repository:** rambrij/solar-energy-platform  
**Working branch:** `refactor/development-baseline-cleanup`  
**Inventory snapshot:** 2026-11-30  
**Snapshot commit:** `d852831afee1070fa5d2d8a99224ac769f9f2572`  
**Scope:** recursive tracked Git tree at the snapshot commit. Counts are repository-tree facts, not a claim that every implementation file has received a full semantic review.

## 1. Repository census

The recursive Git tree contains **944 tracked files** and was not truncated.

| Area | Inventory |
|---|---:|
| Backend production Java | 411 files |
| Backend Java test sources | 173 files |
| Frontend TypeScript / TSX | 201 files |
| Frontend Vitest files | 90 |
| Playwright files | 2 |
| Markdown documents | 88 |
| GitHub workflow files | 1 (`.github/workflows/pos-tests.yml`) |
| Backend / frontend / GitHub helper scripts | 3 |
| SQL Flyway migrations | 29 (V1–V29) |
| Java Flyway migrations | 0 |
| Dockerfiles | 3 |
| Docker Compose files | 3 |
| Nginx configuration files | 1 |

The backend is a Spring Boot modular monolith rooted at `com.saumya.pos`. The current tree contains 66 Spring MVC controller source files. Counts should be regenerated from the branch head before being used as a release metric.

## 2. Product and architecture boundaries

The Version 2.0 product requirements and production SRS/HLD are the source of truth. Existing implementation details do not override those documents. The application is still under development: do not add compatibility layers, retain obsolete development-only APIs, or preserve superseded schema behavior merely for backward compatibility.

| Domain / boundary | Responsibilities | Disposition |
|---|---|---|
| identity | Global users, authentication, JWT, refresh sessions, Customer identity and actor-context selection | KEEP / VERIFY against SRS |
| security | Authorization context, actor/session details and policy enforcement | KEEP; backend is authoritative |
| membership | Vendor membership, tenant role assignment and permission resolution | KEEP; no legacy employee-permission fallback |
| tenant | Tenant lifecycle, provisioning and tenant-owned lookup | KEEP |
| platform | Platform identity, audit, support access, configuration and administration | KEEP |
| catalog / marketplace | Products, categories, pricing, promotions, search and public catalogue | KEEP |
| inventory | Inventory balances, receipts, reservations, ledger and transfers | KEEP |
| cart / checkout / customer | Customer carts, checkout, payment attempts, orders, receipts and customer history | KEEP |
| retail | Branches, registers, POS sessions and drawer operations | KEEP |
| returns | Return, refund, reporting and audit timeline | KEEP |
| fulfillment / installation / service / warranty | Shipments, installation jobs, service requests, warranty coverage/claims and visits | KEEP |
| documents / reporting | Receipt copies, exports and reporting | KEEP |
| subscription | Tenant subscription and platform plan persistence | KEEP |
| shared | Narrow primitives genuinely shared across domains | REFACTOR only with proven ownership and dependency evidence |
| application bootstrap / security / database configuration | Spring Boot startup, security filter chain and database setup | KEEP; runtime critical |

Do not create duplicate controllers, services, repositories, entities, DTOs, permissions, APIs, routes, migrations or UI components. Before adding a capability, trace its existing vertical slice and classify the requirement COMPLETE, PARTIAL, MISSING or CONFLICTING.

## 3. Backend and persistence review rules

- Keep tenant and branch ownership checks in backend service and persistence paths; frontend filtering is not an authorization boundary.
- Review repository methods, explicit queries, direct JDBC and native SQL together. A repository method name alone does not prove tenant isolation.
- Keep financial, inventory, identity and audit invariants transactional and covered by persistence-backed tests.
- DTOs may be nested records where that keeps ownership clear; do not create standalone DTO files solely for naming consistency.
- Do not classify an API, service or DTO for deletion from its filename alone. Prove it is unused, superseded or contrary to the V2 source of truth, including incoming references and tests.

Existing P0/P1/P2 security inventory documents are evidence snapshots. Regenerate their reports whenever the corresponding repository, query, route, permission or controller surface changes. Do not quote historical repository/query/control counts as current without rerunning their generating checks.

## 4. Frontend and navigation review rules

| Surface | Responsibility | Disposition |
|---|---|---|
| React workspaces and application router | Vendor, Customer, Platform and public marketplace experiences | KEEP / VERIFY against SRS |
| session and permission helpers | Server-resolved actor context and effective frontend permissions | KEEP; never mint permissions in the browser |
| API clients and operation registries | Reviewed transport and route/action-to-controller mapping | KEEP; maintain parity tests |
| navigation and workspace shells | Path-based routing, permission-filtered navigation and responsive layout | KEEP / REFACTOR where source and tests show a defect |
| Vitest/component tests | UI state, navigation, API-client and permission regression coverage | KEEP |
| Playwright E2E | Browser authorization and critical journeys | KEEP as an independent CI gate |

Navigation must not silently change business state, clear active forms, discard carts or alter saved attempts. Context switching must use the server-resolved session and navigate to a registered route in the newly selected actor context.

## 5. Database, Docker and CI

### Flyway

Production schema changes are defined by the ordered SQL migrations `V1__base_schema.sql` through `V29__installation_commissioning_checklist.sql`. There are no Java Flyway migrations in the current tree. The local profile also has an `afterMigrateApplied` seed callback.

These migrations are the active clean-install schema history, not a compatibility layer. For this development-stage application, implement new schema decisions directly in the current migration strategy; do not preserve obsolete schema behavior just to support legacy development data. Validate clean installs against both H2 and MySQL 8.4 where the workflow requires it.

### Runtime and CI assets

| Path | Current role |
|---|---|
| `docker-compose.yml` | Main local Compose stack |
| `docker-compose.override.yml` | Local host-port override |
| `docker-compose.e2e.yml` | Disposable browser E2E stack |
| `backend/Dockerfile` | Backend build/runtime image |
| `backend/Dockerfile.e2e` | Backend E2E image |
| `frontend/Dockerfile`, `frontend/nginx.conf` | Frontend build and Nginx SPA/API proxy |
| `.github/workflows/pos-tests.yml` | CI workflow |
| `.github/scripts/maven-retry.sh` | Maven retry helper |
| `backend/scripts/generate-p0-06-runtime-report.py` | Runtime authorization evidence report |
| `frontend/scripts/check-authorization-registry.mjs` | Frontend/backend authorization registry check |

The current workflow runs backend validation in an H2/MySQL 8.4 matrix, including the dedicated Platform Support grant/revoke acceptance step and the full backend suite. The frontend job runs `npm test` and `npm run build`. Browser E2E runs separately after backend and frontend jobs, starts a disposable MySQL 8.4 Compose stack using `docker-compose.e2e.yml`, and executes Playwright.

Do not describe absent workflows or Compose files as active. At this snapshot there is one workflow file: `.github/workflows/pos-tests.yml`.

## 6. Documentation hygiene

The following remain the product source of truth:

- `saumya-solar-energy-solution-requirements.md`
- `saumya-solar-production-ready-srs-hld.md`

Keep implementation and security documentation synchronized with current source, migrations, tests and workflows. Remove or rewrite claims that reference nonexistent files, routes, migration numbers, workflow jobs or obsolete URL behavior. Historical acceptance reports may remain, but label their branch, commit and run clearly; do not present old test counts as current branch results.

Do not delete documents solely because their titles look similar. Check incoming links and preserve decisions that still explain a current requirement.

## 7. Disposition and next actions

| Candidate | Disposition | Required evidence |
|---|---|---|
| V2 requirements and SRS/HLD | KEEP / SOURCE OF TRUTH | Resolve implementation conflicts in favor of these documents |
| Backend modules and APIs | AUDIT / REFACTOR | Requirement-to-vertical-slice trace; remove only proven obsolete code |
| Tenant-owned persistence and direct SQL | AUDIT / REFACTOR | Repository/JDBC query analysis plus cross-tenant negative tests |
| Flyway SQL migrations | KEEP / VERIFY | Clean-install H2 and MySQL 8.4 validation |
| Frontend routes and permission mapping | KEEP / VERIFY | Registry parity, component tests and browser E2E |
| Authentication and actor-context docs | REFACTOR | Match current endpoints, cookie/session behavior and actor rules |
| Navigation docs | REFACTOR | Match path-based routes and current responsive UI |
| Security README and workflow references | REFACTOR | Reference only workflows and checks present in the branch |
| Historical evidence documents | KEEP / LABEL | Record snapshot commit and workflow run; regenerate before current claims |
| Legacy compatibility paths | REMOVE when proven obsolete | No compatibility requirement exists for superseded development behavior |

A feature is complete only when its vertical slice is implemented and verified: UI, API, authorization, service logic, persistence or integration, audit where required, and automated tests. A green CI run is necessary evidence, not a substitute for requirement traceability or production release review.
