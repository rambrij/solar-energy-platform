# Performance and recovery acceptance runbook

**Authority:** SRS/HLD §§21, 22 and 26  
**Status:** Staging harness and disposable CI restore smoke added; production NFR acceptance remains open.

## Approved targets

The SRS/HLD defines p95 normal reads at or below 500 ms and p95 normal writes at or below 1 second under an agreed baseline load. The initial capacity profile is 100 active tenants, 1,000 concurrent sessions and 100 requests per second. Availability and recovery targets are 99.9% monthly availability, an initial RPO of 15 minutes and an RTO of 4 hours, subject to hosting/database capabilities. A restore rehearsal is required at least quarterly.

These are acceptance targets, not current production measurements.

## API performance harness

Run only against an isolated staging environment with seeded test identities and data:

~~~bash
cd frontend
npm ci
npm run perf:api -- \
  --base-url https://staging.example.invalid \
  --actors-file ./perf-actors.json \
  --duration-seconds 60 \
  --rps 100 \
  --max-concurrency 1000 \
  --min-actors 1000 \
  --max-read-p95-ms 500 \
  --max-write-p95-ms 1000 \
  --max-error-rate 0.01
~~~

The actor file is a locally secured JSON array of 1,000 or more distinct, short-lived staging JWTs. Example shape:

~~~json
[
  {
    "name": "staging-actor-001",
    "token": "<short-lived staging JWT>",
    "requests": [
      { "method": "GET", "path": "/api/v1/vendor/products?page=0&size=20" }
    ]
  }
]
~~~

The harness restricts paths to relative /api/v1 routes, uses GET/HEAD only by default, never prints token values, requires --allow-mutations plus an idempotencyKeyHeader for writes, assigns fresh idempotency keys, bounds in-flight requests, and reports p50/p95/p99, throughput, failures, error rate and peak concurrency.

Keep actor files and tokens out of Git and CI logs. Do not use production customer data, live payment routes, real refund endpoints or provider credentials. Use disposable staging records with deterministic cleanup for explicitly approved mutations.

A run is not capacity certification unless it actually uses the agreed 1,000-actor/100-rps profile and is reviewed with database-pool, JVM, Redis/cache and infrastructure telemetry. Record the exact commit, environment, dataset size, actor count, duration, concurrency, RPS, p50/p95/p99, errors and saturation.

## MySQL backup/restore smoke

CI runs .github/scripts/verify-mysql-backup-restore.sh after the full MySQL 8.4 suite. It dumps the disposable solar_test schema, restores into a separate temporary schema, compares base-table names and row counts, and compares counts for foreign keys, check constraints, views, triggers, routines and events. The temporary restore schema is dropped on exit.

This protects the CI migration/test-database path against basic dump/restore regressions. It is not a production backup policy or disaster-recovery rehearsal.

## Production evidence still required

Before production release, Operations must record an approved schedule, retention period, encryption and access policy, off-site/region strategy, backup monitoring/alerting, restore runbook, recovery dependencies and point-in-time recovery configuration. Run and record a restore rehearsal at least quarterly. Measure achieved RPO/RTO from the production-like topology and verify failover and application readiness after restoration.

No production backup destination, credential, retention period, infrastructure SLA or recovery approval is inferred. The 99.9% availability objective requires production telemetry over the agreed measurement window and is not proven by CI.
