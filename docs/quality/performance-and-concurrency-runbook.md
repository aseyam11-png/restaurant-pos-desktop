# Performance and multi-cashier qualification

## Automated coverage

`MultiCashierConcurrencyIntegrationTest` uses eight independent cashier identities against PostgreSQL. It concurrently submits eight distinct orders and concurrently retries one identical idempotent request from eight sessions. The test verifies distinct order IDs for independent sales, one order for identical retries, and that order-audit actor names come from the authenticated request context.

`scripts/performance/orders.js` is a k6 load profile for a running local API. It ramps to 20 virtual users and checks an initial target of less than 1% failed requests, p95 below 800 ms, and p99 below 1.5 s. These are provisional engineering thresholds and must be reviewed against the actual client hardware and LAN topology.

## Running the load profile

Prepare a non-production database, a non-stock-tracked test product, a dedicated cashier session, and a local API reachable from the load generator. The test creates real orders; never point it at a production or customer database.

```bash
export POS_BASE_URL='http://127.0.0.1:17890'
export POS_LOCAL_TOKEN='local-test-token'
export POS_SESSION_TOKEN='dedicated-cashier-session'
export POS_TEST_PRODUCT_ID='00000000-0000-0000-0000-000000000000'
export POS_CURRENCY='ILS'
k6 run scripts/performance/orders.js
```

## Release evidence

Record the tested CPU, RAM, storage type, PostgreSQL version, OS, terminal count, LAN latency, API build SHA, test duration, VU profile, p50/p95/p99, failed requests, database lock waits, and CPU/memory peaks. Include both a short burst and a sustained soak run. Repeat with two or more physical terminals on the supported LAN before claiming multi-terminal readiness.

Do not equate the eight-session integration test or a 20-VU API profile with a complete multi-terminal soak test. The latter still requires the actual desktop clients, target network, and representative transaction mix.