# Release evidence matrix

| Gate | Automated evidence | Manual evidence still required |
|---|---|---|
| Linux / Windows / macOS build | Desktop Platform Gates workflow | Install and launch on supported customer OS versions |
| Database migrations and API | Local API CI with PostgreSQL; guided PostgreSQL 18 installer scripts and bootstrap syntax checks | Upgrade rehearsal from supported prior versions; data-directory retention through repair/uninstall |
| Customer receipt and kitchen ticket printing | Formatter and print-flow integration tests: customer copy omits quantity/unit price; kitchen copy includes item/quantity but no prices; kitchen dispatch requires customer receipt spooler handoff; pre-dispatch cancellation marks jobs CANCELLED | Real 58 mm / 80 mm printers, Arabic shaping, cutter/feed, out-of-paper/offline recovery, duplicate prevention after ambiguous spooler state |
| Reports, XLSX, PDF, and accounting result | Profit API calculates sales after discount/refund before tax, COGS, priced stock losses, recorded operating expenses and a completeness-gated operating result; weighted-average valuation, purchase-discount allocation, sale cost snapshots, cancellation restoration, a full-order sales return with RESTOCK/WRITE_OFF/NOT_TRACKED dispositions, partial-collection refund, idempotency, and a report happy path have integration tests; XLSX round-trip/formula-safe cells; Arabic RTL PDF HTML test validates report structure, print layout, and HTML escaping; PDF through OS print dialog | Reconcile opening stocktake and return handling with a finance owner; confirm WebView Save-as-PDF on supported OSs; reconcile every expense/tax/return category. The operating result is before tax and only includes expenses entered in the system; it is not statutory net profit |
| Concurrency | Multi-cashier integration test and idempotency test | Multi-terminal soak on the target LAN and target hardware |
| Backup / restore | Encrypted archive round-trip in disposable PostgreSQL CI database | Scheduled backup, off-site copy, restore drill, and application-level validation |
| Licensing | Ed25519 payload verification, atomic signed-envelope install, preservation of previous file on invalid signature, renewal-only filter exception, owner-only install controller; CI exercises encrypted vendor key generation, payload validation, signing, signature verification and overwrite protection; tag workflow requires embedded vendor public key and enables enforcement | Owner UX and recovery walkthrough on packaged Windows/macOS/Linux builds; production issuer-key custody and contractual terms; clock rollback, grace periods, device transfer and remote revocation remain unimplemented; Tauri update feed and signed update artifacts remain unimplemented |
| Windows/macOS/Linux production signing | v* workflow fails closed without platform signing secrets and verifies signatures before uploading tagged artifacts | Owner must provision certificates/keys, execute an authorized tag build, and retain Authenticode, notarization/stapling, and GPG verification evidence |

CI passing is necessary but is not a substitute for the manual evidence column. The release owner must retain evidence and sign off each gate.

## Current non-CI release gates

- LAN host mode remains disabled. The API binds to loopback, the desktop setup accepts only local PostgreSQL, and no TLS/device enrollment or multi-terminal authorization protocol exists.
- Physical 58 mm and 80 mm thermal printers must be qualified on real Windows/macOS hardware. CI can test formatting and dispatch contracts only.
- PDF output uses the WebView/OS print dialog. The operator must choose Save as PDF; this is not a server-generated PDF file download. CI validates RTL HTML structure and escaping, but OS-specific font shaping, page breaks and saved PDF contents still require Windows/macOS manual verification.
- The operating result is before tax: it subtracts refund allocations, COGS, priced negative inventory movements and recorded expenses. It is withheld when COGS or inventory-loss costs are incomplete and does not include unrecorded expenses. It is not a statutory net-profit figure.
- Full-order returns now have an audited RESTOCK/WRITE_OFF/NOT_TRACKED workflow: only RESTOCK reverses COGS and increases stock at the original sale cost. Partial-line returns and partial payment refunds are not implemented. Historical order lines without a reliable stock-tracking snapshot are blocked from automated returns; they require stock reconciliation first.


## Sales return accounting boundaries

- Full-order customer returns are supported only after delivery. Every order line must be represented: stock-tracked lines are RESTOCK or WRITE_OFF; non-stock-tracked lines are NOT_TRACKED.
- The return, inventory restock at original cost, confirmed-payment reversals, audit event, and outbox event are committed in one transaction and protected by an order lock, unique order return, and idempotency key.
- Pre-handoff refunds are a separate operation: refund confirmed payments first, then cancel the undelivered order to restore stock. A delivered order cannot use that path.
- Partial quantity/line returns are not implemented. The operating report records sales on order date and returns/refund events on their execution date; periods containing only returns can therefore show negative sales and negative net COGS.
- Wallet and card funds are not transferred by the POS. A delivered-order return with confirmed electronic payments is blocked until the owner/manager attests that the external refund was completed and verified. The attesting user and timestamp are persisted in the sales-return ledger. The POS then records the payment-refund ledger event; it does not initiate the external transfer.

- License renewal is a signed-file replacement from the owner UI, not a payment or subscription billing workflow. The commercial tag workflow requires the `POS_LICENSE_PUBLIC_KEY` repository variable and compiles enforced verification into the app.
