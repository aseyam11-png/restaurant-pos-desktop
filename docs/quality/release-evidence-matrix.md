# Release evidence matrix

| Gate | Automated evidence | Manual evidence still required |
|---|---|---|
| Linux / Windows / macOS build | Desktop Platform Gates workflow | Install and launch on supported customer OS versions |
| Database migrations and API | Local API CI with PostgreSQL | Upgrade rehearsal from supported prior versions |
| Customer receipt and kitchen ticket printing | Formatter and print-flow integration tests: customer copy omits quantity/unit price; kitchen copy includes item/quantity but no prices; kitchen dispatch requires customer receipt spooler handoff; pre-dispatch cancellation marks jobs CANCELLED | Real 58 mm / 80 mm printers, Arabic shaping, cutter/feed, out-of-paper/offline recovery, duplicate prevention after ambiguous spooler state |
| Reports and XLSX export | Purchase date-range API integration test; six-sheet XLSX round-trip test verifies cell types and formula-looking user text is not emitted as a formula | Finance-owner reconciliation against source transactions; validate caps/pagination for large ranges; PDF export and COGS/profit remain unimplemented |
| Concurrency | Multi-cashier integration test and idempotency test | Multi-terminal soak on the target LAN and target hardware |
| Backup / restore | Encrypted archive round-trip in disposable PostgreSQL CI database | Scheduled backup, off-site copy, restore drill, and application-level validation |
| Licensing | Design constraints and release checklist | Approved customer terms, issuer key custody, activation/renewal and expiry tests |
| Windows/macOS production signing | Unsigned artifacts from CI | Certificate chain, timestamp, notarization and stapling evidence |

CI passing is necessary but is not a substitute for the manual evidence column. The release owner must retain evidence and sign off each gate.