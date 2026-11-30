# Release evidence matrix

| Gate | Automated evidence | Manual evidence still required |
|---|---|---|
| Linux / Windows / macOS build | Desktop Platform Gates workflow | Install and launch on supported customer OS versions |
| Database migrations and API | Local API CI with PostgreSQL | Upgrade rehearsal from supported prior versions |
| Thermal printing | Receipt-render/source tests | Real 58 mm / 80 mm printers, cutter, Arabic shaping, offline recovery |
| Concurrency | Multi-cashier integration test and idempotency test | Multi-terminal soak on the target LAN and target hardware |
| Backup / restore | Encrypted archive round-trip in disposable PostgreSQL CI database | Scheduled backup, off-site copy, restore drill, and application-level validation |
| Licensing | Design constraints and release checklist | Approved customer terms, issuer key custody, activation/renewal and expiry tests |
| Windows/macOS production signing | Unsigned artifacts from CI | Certificate chain, timestamp, notarization and stapling evidence |

CI passing is necessary but is not a substitute for the manual evidence column. The release owner must retain evidence and sign off each gate.