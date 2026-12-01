# Local PostgreSQL setup

**Status:** Guided host installation is available through platform scripts. PostgreSQL remains a separate service and is not embedded inside the desktop application bundle. The guided flow installs or detects PostgreSQL 18, starts the local service, and runs the role/database bootstrap; the operator still enters the PostgreSQL administrator password and two new application-role passwords interactively.

## 1. Install and start PostgreSQL

Run the guided installer from the repository root:

**Windows 11 / PowerShell (Run as Administrator)**
```powershell
Set-ExecutionPolicy -Scope Process Bypass
.\scripts\database\install-postgres.ps1
```

**macOS (Homebrew required)**
```bash
chmod +x ./scripts/database/install-postgres.sh
./scripts/database/install-postgres.sh
```

Windows uses the interactive PostgreSQL 18 installer through WinGet; macOS uses the Homebrew PostgreSQL 18 service. On a machine with PostgreSQL already installed and listening on the configured local port, the scripts detect and reuse the server rather than deleting or reinitializing its data directory. The macOS helper does not change the administrator password on an existing server; it asks for the existing administrator credentials. The scripts verify that the local service is running, then invoke the separate-role bootstrap in the next section.

Keep the default local port `5432` unless you have a port conflict. The desktop setup accepts only loopback addresses in this release; it must not send database credentials to a remote host over an unencrypted connection.

The Windows/macOS desktop package includes the local API JAR and a bundled Java 21 runtime image. Customers do not need to install Java separately. PostgreSQL is still a separate prerequisite and is not bundled or installed by the POS installer.

The guided scripts locate `psql` from the PostgreSQL installation or Homebrew prefix. No separate Java installation is required.

## 2. Create separate runtime and migrator roles

The guided installation scripts call this helper automatically after PostgreSQL becomes ready. To rerun role setup on an existing server, execute the helper directly:

**Windows PowerShell**
```powershell
.\scripts\database\bootstrap-postgres.ps1
```

**macOS**
```bash
chmod +x ./scripts/database/bootstrap-postgres.sh
./scripts/database/bootstrap-postgres.sh
```

The helper prompts for the PostgreSQL administrator credential and two different application passwords. It creates or updates two non-superuser roles: `restaurant_pos_migrator` owns the database/schema and is used only by Flyway; `restaurant_pos_runtime` receives `SELECT`, `INSERT`, and `UPDATE` on application tables plus sequence `USAGE`/`SELECT`. It receives no `DELETE` privilege. Runtime has no database/schema `CREATE`, no inherited role memberships, no elevated role flags, and no write access to Flyway history. A Flyway `afterMigrate` callback removes runtime `INSERT`/`UPDATE` permissions from `flyway_schema_history`, leaving `SELECT` only.

For an existing installation, the helper transfers objects owned by the runtime role and by the legacy `restaurant_pos` role to the migrator. The legacy role remains login-enabled by default because it may be used by another database or service on the same PostgreSQL server. Disable it only after checking every database/service dependency. Bash supports the explicit environment confirmation `POS_DISABLE_LEGACY_ROLE=YES_I_CONFIRMED_NO_OTHER_DEPENDENCIES`; PowerShell supports `-DisableLegacyLogin`. Running the helper changes PostgreSQL role passwords and object ownership.

Do not paste credentials into command-line arguments, source files, issue comments, or GitHub Actions logs.

## 3. Configure Restaurant POS

- Host: `127.0.0.1`
- Port: `5432` (or the configured local port)
- Database: `restaurant_pos`
- Runtime role: `restaurant_pos_runtime`
- Runtime password: the runtime password created in step 2
- Migrator role: `restaurant_pos_migrator`
- Migrator password: the migrator password created in step 2

The Tauri shell stores both passwords in separate Windows Credential Manager or macOS Keychain entries. The adjacent JSON settings file contains the host, port, database, and role names only. Spring Boot uses the runtime credentials for daily SQL and the migrator credentials only for Flyway.

The Spring Boot local API starts and runs Flyway migrations. Login and first-owner setup appear only after the authenticated local API health check succeeds. Closing the desktop app stops its local API child process; it does not stop PostgreSQL.

## 4. Troubleshooting

- **Connection refused:** verify that the PostgreSQL service is running and listening on the configured loopback address and port.
- **Authentication failed:** rerun the helper with the correct administrator credentials, then enter both role passwords exactly as set by the helper.
- **Database does not exist:** rerun the helper or verify the database name.
- **Migration failure:** preserve the database and local API log. Do not delete `flyway_schema_history` or drop tables as a troubleshooting shortcut.
- **Local API logs:** use the app log directory for the current OS account. The file is named `local-api.log`; when it exceeds 5 MiB, the previous log is retained as `local-api.log.1`.

## 5. Backup and restore

Use only the encrypted backup and restore scripts under `scripts/backup`, as described in [the backup/restore runbook](backup-restore.md). They require a GPG recipient and verify SHA-256 manifests. Restore only into a separate empty target database.

The former plaintext backup entry points under `scripts/database/backup-postgres.*` are disabled and no longer called by CI. The matching `scripts/database/restore-postgres.*` helpers remain only for importing historical plaintext archives and are blocked by default; use them only with an explicit legacy-import environment flag and a new empty database.

CI validates an encrypted round-trip with synthetic data. A store-specific backup schedule, off-site copy, retention, real application restore, and post-restore health check remain release requirements.

## 6. Current limitations and release blockers

- PostgreSQL is still a separate host service rather than an embedded database. Guided install scripts exist, but first-run setup inside the POS installer does not yet download/install PostgreSQL automatically; the owner runs the one-time platform script.
- The desktop setup connects only to a PostgreSQL server on the same device. Multi-terminal LAN hosting and TLS/device enrollment are not implemented.
- Runtime and Flyway use separate database identities. CI verifies that runtime can write business rows but cannot create schema objects, delete rows, inherit elevated roles, or mutate Flyway history. The bootstrap helper preserves the legacy login unless an operator explicitly requests retirement. A real upgrade rehearsal on a copy of a prior customer database is still required before release.
- Data-directory retention through upgrade, uninstall, and repair still requires Windows/macOS acceptance testing.
- A successful DB health check is not proof of recovery readiness or production reliability. Physical printer verification and an end-to-end store acceptance drill remain required.