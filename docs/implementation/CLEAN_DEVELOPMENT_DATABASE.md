# Clean Development Database Setup

## Purpose

This repository is still in development. Backward compatibility with earlier development databases is intentionally not supported. A clean local install applies the baseline `V1__base_schema.sql` and subsequent versioned Flyway migrations, then runs the local-only seed callback when the `local` Spring profile is active.

Use this procedure only for a disposable local Compose database, including when an earlier Flyway run left that local schema inconsistent. It deletes the current Compose project's local data volumes and rebuilds the schema from the single checked-in production migration `V1`.

> **Destructive operation:** the reset permanently deletes all MySQL rows (including tenants, employees, roles, permissions, products, inventory, orders, payments and audit records) and all Redis and object-storage data in the current Compose project. Confirm that the selected project is only disposable local development. Do not use this procedure against production, staging, shared environments or any environment containing data you need.

## 1. Update the feature branch

Run from the repository root in PowerShell:

```powershell
git fetch origin
git switch <your-working-branch>
git pull --ff-only origin <your-working-branch>
```

Confirm that the current checkout is the intended repository and branch:

```powershell
git status --short --branch
```

## 2. Check local configuration

Keep your existing ignored `.env` file, or create it from the tracked template:

```powershell
Copy-Item .env.example .env
```

Set `DB_PASSWORD` and `MYSQL_ROOT_PASSWORD` to local-only secrets. The local profile must be active:

```dotenv
SPRING_PROFILES_ACTIVE=local
```

Do not commit `.env` or use demo credentials outside local development.

## 3. Stop containers and delete the disposable local Compose data volumes

Run:

```powershell
docker compose down -v
```

This removes the Compose project's MySQL (`mysql-data`), Redis (`redis-data`) and MinIO (`minio-data`) named volumes, not merely the containers. All three local data stores are lost. Verify that no container from this Compose project is still running:

```powershell
docker compose ps -a
docker volume ls
```

Do not manually delete arbitrary Docker volumes. The command above is scoped to the current Compose project.

## 4. Build and start from an empty database

```powershell
docker compose up --build -d
docker compose ps
docker compose logs --tail 200 mysql
docker compose logs -f backend
```

The Compose MySQL command includes `log-bin-trust-function-creators=ON` for append-only platform audit triggers when binary logging is enabled. A newly created container receives this setting. Flyway applies the production schema baseline `V1` and subsequent versioned migrations; the local profile then runs the local-only `afterMigrateApplied` seed callback. Wait for successful Spring Boot startup before opening the application at http://localhost:8080.

If startup fails, inspect the first Flyway or Spring exception. Do not run `flyway repair`, manually delete `flyway_schema_history` rows, or edit checksums as a workaround for this clean-install workflow.

## 5. Expected authorization and local seed sequence

The consolidated production migration creates the application schema, domain tables, constraints, indexes and audit structures. The local callback seeds the demo tenants, branches, registers, catalogue, inventory, global identities, role templates, role assignments and subscription entitlements. The callback runs only after the versioned production migration; it is not a replacement for production schema.

Platform authority remains separate from vendor RBAC. No vendor role may contain `PLATFORM_*` permissions. Vendor effective permissions are resolved from active persisted tenant role assignments and role permission rows, filtered by tenant entitlement policy and constrained by authenticated tenant, branch, register and session assignments.

## 6. Verify database state

Connect to the `solar` schema and run:

```sql
SELECT installed_rank, version, description, success
FROM flyway_schema_history
ORDER BY installed_rank;

SELECT tenant_id, role_key, template_key, template_version, active
FROM vendor_roles
ORDER BY tenant_id, role_key;

SELECT a.tenant_id, a.username, r.role_key, a.active
FROM employee_role_assignments a
JOIN vendor_roles r ON r.tenant_id=a.tenant_id AND r.id=a.role_id
ORDER BY a.tenant_id, a.username;

SELECT COUNT(*) AS employee_permissions_table
FROM information_schema.tables
WHERE table_schema=DATABASE() AND table_name='employee_permissions';

SELECT COUNT(*) AS vendor_platform_permissions
FROM vendor_role_permissions
WHERE permission LIKE 'PLATFORM_%';

SELECT COUNT(*) AS roles_with_invalid_template_origin
FROM vendor_roles
WHERE (template_key IS NULL) <> (template_version IS NULL)
   OR (template_version IS NOT NULL AND template_version < 1);
```

Expected results:

- Flyway history contains exactly one successful versioned production migration (`V1`).
- The local-only seed callback runs after `V1` when `SPRING_PROFILES_ACTIVE=local`.
- Supported standard role rows have `template_key` populated and `template_version=1`.
- Local demo assignments cover `VENDOR_ADMIN`, `POS_CASHIER`, `SALES_MANAGER`, `SALES_EXECUTIVE`, `INVENTORY_MANAGER`, `ACCOUNTANT`, `OPERATIONS_MANAGER`, `SERVICE_MANAGER` and `SERVICE_ENGINEER`.
- `CONTENT_MANAGER` remains a deferred demo identity without an active role assignment.
- `employee_permissions_table` is 0.
- `vendor_platform_permissions` is 0.
- `roles_with_invalid_template_origin` is 0.

See [Local demo accounts, tenant roles and permissions](../demo/README.md) for local-only fixture credentials and supported permission snapshots.

## 7. Rebuild after code changes

For ordinary code-only changes after the clean install, use:

```powershell
docker compose up --build -d
docker compose logs -f backend
```

Do not reset the database for every code change. Reset only when intentionally rebuilding the disposable local database from the current consolidated schema baseline or recovering from an inconsistent local development database.

### V5 order tenant ownership

V5 adds a direct foreign key from `orders.tenant_id` to `tenants.id`. It applies to both sales channels and preserves valid online orders with a null historical stock branch. The migration does not rewrite or delete rows. Before upgrading a database with legacy imports, identify any orders whose tenant is missing:

    SELECT o.id, o.tenant_id
    FROM orders o LEFT JOIN tenants t ON t.id = o.tenant_id
    WHERE t.id IS NULL;

MySQL rejects the migration if any such rows remain. Resolve each row from authoritative tenant records before retrying.
