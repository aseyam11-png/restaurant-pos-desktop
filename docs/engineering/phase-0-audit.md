# Phase 0 Engineering Audit — baseline 2026-11-28 (historical)

## Executive result (historical baseline)

**Baseline verdict on 2026-11-28: FOUNDATION-ONLY / NOT A RUNNABLE PRODUCT**

This section records the state observed on 2026-11-28. It is not the status of the current branch. The repository subsequently gained an integrated desktop UI, local API, database migrations, tests, packaging workflows, and operational scripts.

The repository README explicitly states that production desktop UI, local API, PostgreSQL schema, printer integration, sync, licensing, and installers are not implemented. The product requirements, architecture outline, quality gates, and roadmap are planning artifacts, not implementation evidence.

Repository evidence inspected:
- `README.md`: current status and repository map.
- `docs/product/PRD.md`: v0.1 draft product requirements and acceptance criteria.
- `docs/architecture/overview.md`: candidate architecture and unresolved deployment decisions.
- `docs/quality/performance-and-quality-gates.md`: initial latency objectives and release blockers.
- `docs/roadmap.md`: delivery plan.
- Git history: four commits visible; latest inspected commit is `0847a4c7474e5a508981ca5479536ccd9e53d018` (2026-11-27).

The README describes a proposed repository map (`apps/desktop`, `services/local-api`, etc.). This audit has not established that all those directories contain implementation. Attempts to fetch root `package.json`, `index.html`, `src/main.js`, and `.github/workflows/ci.yml` returned 404. This is evidence those exact paths are absent on the default branch, not proof that no other tests or workflow files exist.

## Verified findings

### HIGH — No runnable application established
- Location: repository root / README current-status section.
- Trigger: attempting to build, install, or run the product based on this repository.
- Impact: no production desktop UI, local API, schema, printer integration, sync, licensing, or installers are declared implemented.
- Evidence: explicit current-status statement in README; exact common entry-point paths checked returned 404.
- Remediation: create and verify a minimal desktop shell and local service on a dedicated feature branch before claiming a runnable build.

### HIGH — Local database decision is unresolved
- Location: `README.md`, `docs/architecture/overview.md`, `docs/roadmap.md`.
- Trigger: selecting the persistence layer and packaging strategy.
- Impact: choosing PostgreSQL, SQLite, or another store without validating lifecycle, multi-terminal writes, backup/restore, migrations, and cross-platform packaging can create expensive rework.
- Evidence: README labels technology as candidate; architecture lists PostgreSQL and packaging questions as unresolved.
- Remediation: execute a bounded Windows/macOS deployment spike and record a decision with measured evidence.

### HIGH — No platform or printer verification evidence
- Location: `docs/architecture/overview.md`, `docs/quality/performance-and-quality-gates.md`.
- Trigger: claiming Windows/macOS support or thermal printer compatibility.
- Impact: native process lifecycle, permissions, signing, spooler behavior, and physical output may fail in real installations.
- Evidence: documents explicitly require executable platform/printer prototypes; no test evidence was present in inspected documents.
- Remediation: maintain a hardware/OS verification matrix and require physical printer tests before release.

### MEDIUM — Financial and operational rules remain draft requirements
- Location: `docs/product/PRD.md`.
- Trigger: implementing sale, payment, refund, inventory, or profit reporting.
- Impact: ambiguous rounding, tax, refund, stock-consumption, and payment-confirmation policies can create incorrect ledgers or reports.
- Evidence: PRD is marked Draft baseline v0.1; profit reporting itself is qualified by cost-data sufficiency.
- Remediation: convert each money-moving workflow into explicit invariants, examples, and automated tests before implementation.

## ECC 14-lens assessment

| Lens | Status | Reason |
|---|---|---|
| Requirements | COVERED | Draft PRD and acceptance criteria inspected; open policy details remain. |
| Correctness | SKIPPED | No executable business logic established to inspect. |
| Architecture | COVERED | Candidate component boundaries and unresolved decisions inspected. |
| Scope | COVERED | v1 scope and explicit exclusions documented. |
| Security | COVERED | Trust boundaries and secret-handling rules documented; implementation review remains blocked. |
| Data integrity / concurrency | COVERED | Required invariants are documented; no implementation evidence exists. |
| Resilience / idempotency | COVERED | Outbox, retry, recovery and deduplication requirements documented; not implemented. |
| Performance | COVERED | Initial measurable objectives and load profiles documented; no measurements. |
| APIs / dependencies | SKIPPED | No implemented service/API/dependency manifests were established. |
| Tests | SKIPPED | No runnable test suite or workflow was established from inspected paths. |
| Compatibility / migrations | COVERED | Cross-platform and migration risks identified in architecture/quality docs; no proof of execution. |
| Operations / deployment | COVERED | Deployment, backup, restore, signing and release requirements inspected; no installers. |
| Abuse | COVERED | Threat boundaries and sensitive-data exposure constraints identified; no executable threat tests. |
| Maintainability | COVERED | Proposed module boundaries and repository layout inspected; implementation quality cannot yet be assessed. |

## Current branch review snapshot — 2026-11-30

**Current verdict: INTEGRATED ENGINEERING BUILD / NOT A COMMERCIAL RELEASE.**

The current feature branch contains a Tauri 2 desktop application, React/TypeScript screens, a Rust launcher, a Java 21 Spring Boot local API, PostgreSQL/Flyway migrations, business-flow integration tests, encrypted backup/restore scripts, and automated release gates. The following items are verified in repository code and workflow definitions; CI conclusions must always be checked against the exact head SHA rather than inferred from workflow existence.

### Current evidence and known boundaries

- Cashier, orders, payments, catalog, dining, delivery, purchasing, expenses, inventory, cash shifts, reports, printer settings, staff and store settings are wired to local API modules. That is not proof that all end-to-end user journeys or reports are complete.
- Order/payment persistence includes transactions, idempotency, audit records, and product/price snapshots. PostgreSQL integration tests and a two-cashier concurrency test exist.
- The desktop shell stores runtime and migrator passwords in separate OS credential-vault entries and only accepts loopback PostgreSQL connections in this build.
- Native packaging maps the API JAR and bundled Java runtime to stable Tauri resource paths. The launcher uses the same POS_LOCAL_TOKEN environment variable as Spring Boot configuration and retains a bounded local API log.
- The current CI design separates frontend build, native platform packaging, local API integration/runtime smoke, encrypted backup/restore drill, and k6 workload.
- PostgreSQL remains a manual prerequisite. The branch provisions separate non-superuser roles: the migrator owns the database/schema and runs Flyway; the runtime role receives SELECT/INSERT/UPDATE and sequence access only, with no DELETE. Bootstrap migration of pre-existing ownership and CI checks for DDL/DELETE denial are configured; the latest checks still require a fresh complete CI run and a rehearsed upgrade on a copy of a prior database.
- The current DB binding is loopback-only. Multi-terminal LAN mode, device identities, and TLS between terminals and a host are not implemented.
- Physical thermal-printer output has not been verified. The implementation submits jobs through the installed OS printer driver; spooler acceptance is not evidence of paper output.
- Reports do not yet have complete PDF/Excel export, purchase/expense reconciliation, and defensible gross-profit accounting. Licensing does not yet have provisioned vendor keys, billing/renewal/revocation policy, or clock rollback controls.
- CI artifacts are unsigned. Signing/notarization, update signing, upgrade/uninstall data-retention checks, target hardware performance, long soak, and real printer acceptance remain release gates.

### Current ECC 14-lens assessment

| Lens | Status | Current evidence / boundary |
|---|---|---|
| Requirements | COVERED | Product scope and implemented/non-implemented workflows are compared; some commercial/report requirements remain open. |
| Correctness | COVERED | Order/payment flows, API validation and integration tests inspected; no final user acceptance evidence. |
| Architecture | COVERED | Tauri → local API → PostgreSQL boundaries, process/resource packaging, and split migration/runtime identities reviewed. |
| Scope | COVERED | Single-host, local-first boundary distinguished from unsupported LAN/multi-terminal mode. |
| Security | COVERED | Loopback restriction, separate OS-vault entries, local token, runtime DML-only grants, migrator DDL ownership, CORS, and secret exposure reviewed; CI and prior-database migration evidence pending. |
| Data integrity / concurrency | COVERED | Transactional order/payment writes, idempotency, snapshots, cash ledger and multi-cashier tests inspected; LAN concurrency not implemented. |
| Resilience / idempotency | COVERED | Retry keys, backup/restore drill, and print-job states reviewed; automatic database service recovery and production restore remain unverified. |
| Performance | COVERED | k6 smoke and target latency gates defined; hosted-runner smoke is not target-hardware evidence. |
| APIs / dependencies | COVERED | API controllers, DTO validation, Maven/Node/Rust build and packaging dependencies reviewed; dependency supply-chain review remains a release gate. |
| Tests | COVERED | Unit/integration/concurrency tests and CI jobs inspected; full workflow results are tied to a specific CI head SHA. |
| Compatibility / migrations | COVERED | Flyway sequence and Windows/macOS/Linux packaging paths reviewed; in-place upgrade/rollback testing remains open. |
| Operations / deployment | COVERED | Setup, backup, restore, logs and unsigned installer workflows documented; PostgreSQL installer/lifecycle is manual. |
| Abuse | COVERED | API token boundary, local user roles, account lockout and idempotency abuse cases reviewed; broad penetration testing is not done. |
| Maintainability | COVERED | Feature modules, docs, CI separation and release evidence matrix reviewed; dependency locking and broader code quality automation can improve. |

**Review limitation:** this snapshot records a focused engineering review of the current branch, not a formal independent agent review, a penetration test, or physical device acceptance.

## Original architecture challenge (historical baseline)

The PRD targets both a single-computer installation and multiple terminals. These deployment modes have different persistence and concurrency needs. A local embedded database can simplify a single-machine install, while a LAN host serving several terminals needs robust concurrent writes, backup, and recovery. A packaged local PostgreSQL service may be viable but adds lifecycle, upgrade, permissions, and support complexity.

**Current decision:** ADR-001 selects PostgreSQL behind one local Spring Boot service. The remaining deployment challenge is packaging/servicing the PostgreSQL instance safely on Windows/macOS; this repository still requires a separately installed PostgreSQL server.

## Original Phase 0 exit criteria (historical baseline)

1. Minimal desktop shell launches on Windows and macOS.
2. Local service starts, reports health, shuts down, and restarts cleanly.
3. Candidate database survives restart and passes backup/restore drill.
4. Two clients can execute concurrent test writes without loss or duplication.
5. A physical 80mm or 58mm printer test separates queue acceptance from actual paper output.
6. RTL/LTR shell is usable at supported desktop scaling.
7. CI runs reproducible build and test commands.
8. Evidence and limitations are recorded; no capability is claimed without proof.

## Historical next implementation slice

Build only the smallest vertical foundation: desktop shell + local service lifecycle + health check + persistence spike + automated smoke tests. Do not implement payments, accounting, inventory, or cloud sync until the foundation decisions are validated.
