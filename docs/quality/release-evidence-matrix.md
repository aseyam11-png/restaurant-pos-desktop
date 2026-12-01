# Release evidence matrix

| Gate | Automated evidence | Manual evidence still required |
|---|---|---|
| Linux / Windows / macOS build | Desktop Platform Gates workflow | Install and launch on supported customer OS versions |
| Database migrations and API | Local API CI with PostgreSQL; guided PostgreSQL 18 installer scripts and bootstrap syntax checks | Upgrade rehearsal from supported prior versions; data-directory retention through repair/uninstall |
| Customer receipt and kitchen ticket printing | Formatter and print-flow integration tests: customer copy omits quantity/unit price; kitchen copy includes item/quantity but no prices; kitchen dispatch requires customer receipt spooler handoff; pre-dispatch cancellation marks jobs CANCELLED | Real 58 mm / 80 mm printers, Arabic shaping, cutter/feed, out-of-paper/offline recovery, duplicate prevention after ambiguous spooler state |
| Reports, XLSX, PDF, and COGS | Report API returns completeness-gated gross profit/COGS; weighted-average inventory valuation, purchase discount allocation, sale snapshots and cancellation restoration have integration tests; XLSX round-trip and formula-safe text test; PDF report renders Arabic RTL text through the OS print dialog | Reconcile weighted-average inventory against a real opening stocktake; confirm WebView Save-as-PDF output; reconcile refunds/returns and operating expenses before claiming net profit |
| Concurrency | Multi-cashier integration test and idempotency test | Multi-terminal soak on the target LAN and target hardware |
| Backup / restore | Encrypted archive round-trip in disposable PostgreSQL CI database | Scheduled backup, off-site copy, restore drill, and application-level validation |
| Licensing | Existing Ed25519 license verification tests; tag workflow signing gates for Windows/macOS/Linux installers | Approved customer terms, issuer key custody, activation/renewal and expiry tests; Tauri update feed and signed update artifacts remain unimplemented |
| Windows/macOS/Linux production signing | v* workflow fails closed without platform signing secrets and verifies signatures before uploading tagged artifacts | Owner must provision certificates/keys, execute an authorized tag build, and retain Authenticode, notarization/stapling, and GPG verification evidence |

CI passing is necessary but is not a substitute for the manual evidence column. The release owner must retain evidence and sign off each gate.

## Current non-CI release gates

- LAN host mode remains disabled. The API binds to loopback, the desktop setup accepts only local PostgreSQL, and no TLS/device enrollment or multi-terminal authorization protocol exists.
- Physical 58 mm and 80 mm thermal printers must be qualified on real Windows/macOS hardware. CI can test formatting and dispatch contracts only.
- PDF output uses the WebView/OS print dialog. The operator must choose Save as PDF; this is not a server-generated PDF file download.
- The accounting slice calculates gross profit before refunds and tax when every sales line has a known cost. It does not claim net profit after returns, refunds and all operating expenses.
