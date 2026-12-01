# ADR-0003: Secure LAN host mode and terminal enrollment

- **Status:** Accepted as a release gate; LAN mode is intentionally not enabled in the current build.
- **Date:** 2026-12-01.

## Context

The product is local-first and must eventually support multiple cashier terminals against one in-store data set. The present implementation is a single-computer deployment: Tauri starts a local Spring Boot process on loopback, creates a random local API token, stores database credentials in the OS credential vault, and configures PostgreSQL as a local dependency. The desktop setup rejects non-loopback database hosts. CORS is restricted to the local Tauri origins.

Changing the API bind address to `0.0.0.0` or opening a firewall port would expose a privileged business API on the LAN without a terminal identity, certificate lifecycle, pairing/revocation workflow, or tested network recovery protocol. A shared bearer/local token copied to all terminals would make one leaked device credential compromise the whole store.

## Decision

Keep the default host binding at `127.0.0.1`. Do not expose PostgreSQL to the LAN. Remote terminals must call the host API only; they must never receive database credentials or connect directly to PostgreSQL.

LAN mode must be implemented as a separate, explicitly enabled deployment profile with all of the following:

1. **Host identity and TLS:** the host API presents a pinned/registered certificate; client connections use TLS 1.2+ (TLS 1.3 preferred). Certificate creation, trust bootstrap, rotation, expiry, and recovery must be supported. Plain HTTP over Wi-Fi/LAN is not acceptable for login or financial operations.
2. **Explicit pairing:** the owner/manager enables enrollment on the host, obtains a short-lived one-time pairing challenge, and approves a terminal with a human-readable device name. Pairing tokens are single-use, expire quickly, and are never logged.
3. **Per-terminal credentials:** every enrolled terminal receives a unique revocable credential. A terminal identity is not a cashier identity; each cashier still signs in with their own local user account and server-side role authorization. Do not reuse the single-computer local API token across terminals.
4. **Narrow network exposure:** bind only to the selected LAN interface after explicit owner action, restrict inbound firewall rules to the chosen private subnet, and retain loopback for local administration. Reject public, guest, or untrusted network profiles.
5. **Authorization and audit:** the host validates device credentials and user sessions on every request, applies OWNER/MANAGER/CASHIER policy server-side, records device ID on sensitive audit events, supports immediate device revocation, and rate-limits failed pairing/login attempts.
6. **Data boundaries:** PostgreSQL remains bound to loopback on the host. Device secrets and TLS private keys live in the OS credential vault or protected host storage with restrictive ACLs. No secret is included in the desktop bundle, logs, or source repository.
7. **Failure semantics:** client retries use existing idempotency keys. Network loss must not create duplicate orders/payments; the UI must distinguish a pending request from a committed order. The host is authoritative; do not silently allow split-brain writes or offline multi-writer mode.
8. **Operational recovery:** test host restart, IP change, router reboot, certificate rotation, lost/replaced terminal, revocation during active session, interrupted print handoff, backups while terminals are connected, and restore/re-enrollment.

## Consequences

- Single-computer mode stays loopback-only and does not require network firewall changes.
- Multi-terminal LAN remains a production blocker until enrollment, TLS, authorization, audit, and recovery are implemented together.
- A configuration flag alone is not sufficient evidence. LAN release requires at least two physical terminals, concurrent cashier tests, network interruption/recovery tests, device revocation tests, and sustained load/soak evidence.
- This decision deliberately avoids exposing a database or privileged HTTP API as a shortcut.

## Rejected alternatives

- **Expose PostgreSQL directly:** rejected because it bypasses the application authorization/business layer and expands the data attack surface.
- **Set API bind address to `0.0.0.0` with a shared local token:** rejected because a single copied token has no per-device revocation or pairing provenance.
- **Trust source IP/CORS as authentication:** rejected because neither is a device identity or authorization boundary.
