# Restaurant POS Desktop

Cross-platform, local-first POS foundation for restaurants, cafés, cafeterias, and small food businesses.

**Targets:** Windows and macOS  
**Status:** Integrated engineering build / not a commercial release

> The desktop shell now wires the cashier, orders, catalog, dining, delivery, purchasing, expenses, inventory, reports, printer, staff, and settings screens. This remains an engineering build, not a commercial release. Do not use it for live sales until the remaining database, printer, recovery, multi-terminal, licensing, and acceptance gates are closed.

## Product scope

The planned product includes categories/products, fixed and cashier-entered pricing, dine-in/takeaway/delivery, immutable order snapshots, order lifecycle, cash/wallet/card payments, inventory, purchasing, expenses, shifts, reporting, local backup/restore, thermal printing, and customer-specific licensing.

These are product requirements. Only features identified in the implementation status below should be treated as implemented.

## Technology

| Layer | Implementation |
|---|---|
| Desktop | Tauri 2, React, TypeScript, Rust |
| Local API | Java 21, Spring Boot |
| Database | PostgreSQL, Flyway |
| Native printer adapter | Java Print Service via installed OS driver |
| Performance regression | k6 |
| Licensing format | Ed25519 signed payload (verification and issuer scripts) |

## Current implementation

- Local PostgreSQL connection setup; database password is stored in Windows Credential Manager or macOS Keychain.
- Native installers package the Spring Boot API JAR and a self-contained Java 21 runtime image; a machine-wide Java installation is not required. PostgreSQL remains a separately installed prerequisite in this engineering build.
- The local API writes to the OS application log directory with bounded rotation (`local-api.log`, plus one previous file); startup diagnostics are no longer discarded.
- Spring Boot API with Flyway migrations, catalog, order lifecycle, payment ledger, inventory, cash shifts, purchasing, suppliers, expenses, delivery, dining tables, user sessions, roles, audit history, and store settings.
- Order creation is transactional and idempotent. Product name/unit/price are snapshotted on the order.
- The desktop cashier flow supports product/category browsing, search, cart quantity changes, cashier-entered prices, customer/order type, split-payment drafts, and saving orders.
- Order management supports filtering, lifecycle updates, audited cancellation/refund, manager confirmation of external payments, later balance collection with idempotency, and explicit reprint jobs.
- Manager-only financial actions are enforced by the local API, not merely hidden in navigation.
- Local printer enumeration and two separate durable print flows are implemented: the customer receipt shows item names/line amounts without quantity or unit price; the kitchen ticket shows item names/quantities without prices. The kitchen ticket is dispatched only after the customer receipt is accepted by the OS spooler. This uses the installed OS printer driver; it is not a raw ESC/POS implementation.
- Encrypted PostgreSQL custom-format backup/restore under `scripts/backup`, with GPG encryption, SHA-256 verification, and a CI restore-to-empty-database drill. Legacy plaintext backup entry points under `scripts/database` are disabled; legacy restore entry points are gated for historical imports only.
- k6 concurrent cashier API smoke test; manual and scheduled runs are available.
- Ed25519 license envelope verification, vendor-side signing scripts, and optional enforcement flag.

## Verified release evidence and limits

- CI evidence must be read against the exact current PR head SHA. Earlier code-triggering head `fcaf9d3cff62ed3ca4299a835137655136fc3a9a` passed Local API CI (bundled Java 21 runtime + PostgreSQL startup/auth smoke), encrypted backup/restore, Repository Validation, frontend build, and k6 performance smoke. Its native platform matrix was cancelled while Java runtime/Rust dependencies were being built; this was a cancellation, not a successful platform result. Subsequent code changes add the customer/kitchen ticket flow and require a fresh complete matrix.
- Desktop Platform Gates is the single native packaging workflow for Linux, Windows NSIS, and macOS DMG. It bundles Java 21, validates runtime resource paths and the local-token contract, runs Rust tests, and performs a short process-launch smoke on Windows/macOS. These unsigned CI builds do not prove interactive first-run setup, a production upgrade, or printer output.
- Desktop screens are now wired to the existing API modules, but this does not prove every workflow complete. Reports include sales, payments, products, purchases, expenses and cash shifts. Six-sheet XLSX export is implemented and CI-tested; direct PDF export, expense/purchase reconciliation, deep links to source transactions, inventory valuation/COGS and defensible gross-profit reporting remain open. Report lists have explicit row caps.
- Physical printers have not been tested. A successful spooler submission is not proof that paper physically printed.
- k6 CI thresholds are regression signals on a hosted runner, not production benchmark measurements. Sustained peak, burst, soak, multi-terminal LAN, and target-hardware tests remain outstanding.
- Official backup scripts encrypt archives with GPG. Scheduled off-site replication, retention, restoration of real restaurant data, and post-restore application verification remain open.
- Licensing verification is implemented, but no vendor key is provisioned. Commercial enforcement defaults off. Billing, renewals, revocation, clock rollback protection, machine transfer, and contractual grace policy remain open.
- CI produces unsigned installers only. Windows signing certificates, Apple Developer identity, notarization, update signing, and installer upgrade/uninstall verification are not configured.

## Database setup

Install PostgreSQL separately and run the bootstrap script under `scripts/database` to create separate non-superuser roles: `restaurant_pos_runtime` for daily DML and `restaurant_pos_migrator` for Flyway/DDL. The runtime role cannot create schema objects, delete rows, inherit elevated roles, or mutate Flyway history. The app accepts loopback PostgreSQL connections only; PostgreSQL itself is not bundled. Existing objects are reassigned from the legacy `restaurant_pos` role. Its login remains enabled by default because another database or service on the same PostgreSQL server may depend on it; disable it only through an explicit operator confirmation after checking all dependencies. Multi-terminal LAN support is not implemented.

See:
- [Local PostgreSQL setup](docs/operations/local-database-setup.md)
- [Backup and restore runbook](docs/operations/backup-restore.md)
- [Printer acceptance checklist](docs/operations/printer-validation.md)
- [Signed offline licensing](docs/operations/licensing.md)

## CI

- Desktop Foundation CI: React/TypeScript/Vite build.
- Desktop Platform Gates: unsigned Linux/Windows/macOS native packages, bundled Java 21 runtime, resource/token contract checks, Rust tests, and Windows/macOS process-launch smoke.
- Local API CI: PostgreSQL migrations, Maven verification/integration suite, and runtime launch/auth smoke using the bundled Java image. Backup and Restore Drill separately tests the official GPG-encrypted archive and restore path.
- Performance Smoke: k6 concurrent cashier API workload (20 VUs / 120 seconds by default; configurable on manual run).
- Repository Validation: static repository checks.

## Non-negotiable rules

1. Local database is the source of truth for in-store sales.
2. Internet is never required for a local order.
3. Order persistence, print-queue acceptance, OS-spooler handoff, and physical output are separate states.
4. Accepted orders are never hard-deleted; cancellation is auditable.
5. Preparation and payment have independent state machines.
6. Wallet sender phone is internal payment data; never print it.
7. Historical order lines preserve product, unit, and price snapshots.
8. Printing, reporting, backup, and sync must not block cashier UI.
9. Do not claim platform, printer, performance, recovery, or licensing capability before verifying it.
10. Never commit credentials, customer data, wallet secrets, signing keys, or production backups.

## Repository map

- apps/desktop — desktop app and native Tauri shell.
- services/local-api — local Spring Boot API.
- scripts/database — PostgreSQL setup and guarded legacy-restore/test helpers; plaintext backup entry points are disabled by default.
- scripts/backup — official encrypted backup and restore entry points.
- scripts/licensing — local vendor key generation and license-signing helpers.
- performance/k6 — concurrent cashier API smoke workload.
- docs — product, architecture, security, operations, quality, roadmap.
