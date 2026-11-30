# Local PostgreSQL setup

**Status:** Required manual prerequisite for the current engineering build. The Windows/macOS application bundle does not include a PostgreSQL server installer or server binaries.

## 1. Install and start PostgreSQL

Install a supported PostgreSQL server on the same computer. Ensure the service is running and listening on `127.0.0.1:5432` (or the selected local port). The desktop setup accepts only loopback addresses in this release; it must not send database credentials to a remote host over an unencrypted connection.

The Windows/macOS desktop package includes the local API JAR and a bundled Java 21 runtime image. Customers do not need to install Java separately. PostgreSQL is still a separate prerequisite and is not bundled or installed by the POS installer.

Install the PostgreSQL command-line tools (`psql`) and ensure they are available in PATH.

## 2. Create separate runtime and migrator roles

Run the platform helper from the repository root.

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

- PostgreSQL is a separate prerequisite; it is not installed or started automatically by the POS installer.
- The desktop setup connects only to a PostgreSQL server on the same device. Multi-terminal LAN hosting and TLS/device enrollment are not implemented.
- Runtime and Flyway use separate database identities. CI verifies that runtime can write business rows but cannot create schema objects, delete rows, inherit elevated roles, or mutate Flyway history. The bootstrap helper preserves the legacy login unless an operator explicitly requests retirement. A real upgrade rehearsal on a copy of a prior customer database is still required before release.
- Data-directory retention through upgrade, uninstall, and repair still requires Windows/macOS acceptance testing.
- A successful DB health check is not proof of recovery readiness or production reliability. Physical printer verification and an end-to-end store acceptance drill remain required.