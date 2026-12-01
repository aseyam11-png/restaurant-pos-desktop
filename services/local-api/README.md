# Restaurant POS Local API

Spring Boot service that owns catalog validation, order creation, payment and cash ledgers, audit history, and durable customer-receipt/kitchen-ticket queues. The desktop UI must never connect directly to PostgreSQL.

## Implemented API slices

- Local-token guard and persisted user sessions; password hashing, temporary-password change, account lockout, and role checks.
- Product/category catalog with fixed and cashier-entered pricing.
- Order creation with server-side BigDecimal totals, server-configured tax, immutable order-line snapshots, and idempotency.
- Separate preparation/payment status transitions, cancellation, refunds, wallet confirmation, audit events, outbox events, and durable customer-receipt plus kitchen-ticket creation in the order transaction.
- Inventory movements and balance control; dining zones/tables; delivery riders and assignment.
- Cash shifts and movements, purchases, supplier payments, expenses, and sales reports.
- Store currency/tax/business identity settings.
- OS printer discovery through Java Print Service, customer receipt and kitchen-ticket formatting for 58 mm/80 mm, test-page dispatch, and print-job dispatch. Customer receipts omit quantity and unit price; kitchen tickets contain item/quantity only. Kitchen dispatch requires the customer receipt spooler handoff first.
- Ed25519 signed offline license verification. Enforcement is opt-in via POS_LICENSE_ENFORCE and defaults off in development.
- PostgreSQL schema managed by Flyway.

## Important operating semantics

- Each accepted order queues a customer receipt and a kitchen ticket transactionally. A queued print job is not a printed document. DISPATCHED means the OS printing API accepted the submission; it is not proof that paper physically emerged.
- The printer adapter uses the currently installed Windows/macOS printer driver. It does not send raw ESC/POS commands or handle printer-specific cutters, drawers, sensors, logos, or barcode features.
- A DISPATCHED print job is not automatically retried because physical output may be unknown. Use an explicit reprint after checking the printer. Cancelling an order before dispatch marks queued/failed jobs CANCELLED; already dispatched jobs remain as audit evidence.
- A thermal test page is available at POST /api/v1/printing/test. Real printer models, drivers, paper feed, Arabic output, and out-of-paper behavior must be physically verified.
- The licence verifier only validates a signed payload and expiry against a configured public key. No vendor key, billing, renewals, revocation, device binding, grace-period policy, or trusted-clock control is included in this branch.

## Local development

Requires Java 21, Maven 3.9+, PostgreSQL, and the PostgreSQL client tools.

1. Set environment variables from .env.example in the current process environment. Generate strong POS_DB_PASSWORD and POS_LOCAL_TOKEN values; do not reuse examples.
2. Start PostgreSQL with docker compose up -d.
3. Start the API with mvn spring-boot:run.
4. Verify GET http://127.0.0.1:17890/actuator/health.
5. Bootstrap the first owner through POST /api/v1/auth/bootstrap after the desktop local-token header is configured.

All /api/v1/** calls require X-POS-Local-Token. Protected business endpoints also require Authorization: Bearer <user-session>. Order creation additionally requires a unique Idempotency-Key.

## Key endpoint groups

- GET/POST /api/v1/catalog/categories
- GET/POST /api/v1/catalog/products
- GET/POST /api/v1/orders
- POST /api/v1/orders/{id}/cancel
- PATCH /api/v1/orders/{id}/preparation
- POST /api/v1/orders/{id}/payments/{paymentId}/confirm
- POST /api/v1/orders/{id}/refund
- GET /api/v1/print-jobs
- GET /api/v1/printing/printers
- POST /api/v1/printing/test
- POST /api/v1/printing/jobs/{id}/dispatch
- GET /api/v1/license/status
- GET/PUT /api/v1/settings/store
- GET/POST /api/v1/cash-shifts
- GET/POST /api/v1/purchases
- GET/POST /api/v1/expenses
- GET /api/v1/reports/sales/summary

## Release limitations

- The desktop navigation now wires cashier, orders, catalog, operations, dining, delivery, inventory, reports, staff, printer, and store settings pages to the local API. This is an integrated engineering build; individual workflows and reports still require end-to-end acceptance testing.
- PostgreSQL is a separate install prerequisite. The installer does not bundle the database.
- The app connects only to a local loopback PostgreSQL instance; LAN terminals and secure device enrollment are not implemented.
- Database bootstrap and the desktop credential vault separate the runtime account from the schema-owning Flyway account. The runtime role is limited to SELECT/INSERT/UPDATE and sequence reads; it cannot DELETE application records or execute DDL. CI verifies these denials; test a copy of each supported prior customer database before commercial migration.
- No real printer was connected to CI. OS-spooler handoff and physical paper output remain separate acceptance gates.
- The official scripts under `scripts/backup` use GPG encryption and SHA-256 manifest verification. The store must configure an appropriate recipient key, off-site copy, retention policy, and a real restore drill before production use.
- Performance smoke results from GitHub-hosted runners are regression signals, not target-hardware benchmarks.
