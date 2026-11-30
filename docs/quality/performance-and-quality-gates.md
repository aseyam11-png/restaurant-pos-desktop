# Performance and Quality Gates

Performance, reliability, and visual consistency are release gates.

## Initial latency objectives
Targets are measurable goals, not present capabilities or guarantees. Measure P50/P95 on named reference hardware.

| Operation | Initial objective |
|---|---:|
| Add item to order UI | P95 < 100ms |
| Recalculate displayed total | P95 < 100ms |
| Local catalog search | P95 < 200ms |
| Durable local order commit | P95 < 500ms |
| Enqueue print job after commit | P95 < 300ms |

Keep separate measurements for UI response, durable DB commit, print enqueue, OS spooler handoff, and physical output.

## Load profiles
Define catalog size, average order lines, transactions/hour, peak burst, terminal count, report range, and reference hardware. Test expected load, sustained peak, burst above peak, long-running soak, DB growth, and report-heavy workloads.

## Automated CI regression gates
- Desktop Platform Gates builds unsigned Linux, Windows NSIS, and macOS DMG packages.
- Desktop Platform Gates builds unsigned Linux, Windows NSIS, and macOS DMG packages. It creates a Java 21 runtime image with jlink, validates the Tauri resource mapping and local-token environment contract, runs Rust tests, and performs a short native process-launch smoke on Windows/macOS. It does not prove an interactive first-run database setup or physical printer output.
- Local API CI runs PostgreSQL migrations, Maven verification and integration tests, then starts the packaged API using a separately generated Java 21 runtime image. It verifies the health endpoint and the token-protected setup-status endpoint.
- Backup and Restore Drill validates the encrypted GPG archive round trip into a separate empty PostgreSQL database and verifies a known restored row.
- Performance Smoke uses k6 with 20 concurrent virtual cashiers for 120 seconds by default. It checks order creation, catalog reads, idempotent replay, HTTP failure rate, and hosted-runner latency thresholds. It is a regression guard, not a measurement on the store's target hardware.

## Required tests
- Unit/integration tests for pricing modes, totals, cancel, payment, refund, audit history.
- Concurrency tests for simultaneous orders, payment updates, stock moves.
- Retry/idempotency tests for repeated clicks and sync replay.
- Printer disconnect, out-of-paper, spooler failure, reprint.
- Offline and reconnect/sync.
- Backup during live traffic and restore to clean environment (CI drill exists; store-specific production recovery drill still required).
- Multi-terminal LAN interruption/recovery.
- Windows/macOS native compile and unsigned installer packaging (CI matrix); interactive setup, update/upgrade, permissions, and accessibility still require manual device validation.
- Physical printer acceptance on each supported printer/driver/paper-width combination; CI can test receipt formatting and spooler adapter code but cannot prove paper output.
- UI responsiveness, accessibility, RTL/LTR consistency.

## UI/UX gates
- Consistent typography, spacing, component behavior, icons, colors, status meanings.
- Arabic RTL and English LTR verification.
- Desktop monitor sizes, resizing, display scaling.
- Mouse/keyboard primary workflow; optional touch.
- Clear validation, progress, offline, and printer failure state.
- No unnecessary blocking modal or spinner during routine cashier flow.

## Release blockers
Lost/duplicated order/payment; wrong totals; historical price mutation; sender phone printed; UI freeze; printer failure loses order; failed restore; cross-customer data access; cloud outage stops local sales; migration or update corrupts DB.

## Evidence
Each release candidate includes commands/results, hardware profile, P50/P95, load/soak/concurrency summary, tested printers/OSs with driver versions and physical output evidence, backup/restore proof, Arabic/English UI screenshots, signed/notarized artifact proof, license verification evidence, and known limitations.
