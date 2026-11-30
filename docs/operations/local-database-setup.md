# Local PostgreSQL setup

**Status:** Required manual prerequisite for the current engineering build. The Windows/macOS application bundle does not include a PostgreSQL server installer or server binaries.

## 1. Install and start PostgreSQL

Install a supported PostgreSQL server on the same computer. Ensure the service is running and listening on `127.0.0.1:5432` (or the selected local port). The desktop setup accepts only loopback addresses in this release; it must not send database credentials to a remote host over an unencrypted connection.

The Windows/macOS desktop package includes the local API JAR and a bundled Java 21 runtime image. Customers do not need to install Java separately. PostgreSQL is still a separate prerequisite and is not bundled or installed by the POS installer.

Install the PostgreSQL command-line tools (`psql`) and ensure they are available in PATH.

## 2. Create the application database and role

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

The helper prompts for the PostgreSQL administrator credential and an application password. It creates or updates a non-superuser role and a database owned by that role. The application role is not a PostgreSQL superuser, but it currently owns the database so Flyway can apply schema migrations.

Do not paste credentials into command-line arguments, source files, issue comments, or GitHub Actions logs.

## 3. Configure Restaurant POS

- Host: `127.0.0.1`
- Port: `5432` (or the configured local port)
- Database: `restaurant_pos`
- Username: `restaurant_pos`
- Password: the application role password created in step 2

The Tauri shell stores the password in Windows Credential Manager or macOS Keychain. The adjacent JSON settings file contains only host, port, database, and username.

The Spring Boot local API starts and runs Flyway migrations. Login and first-owner setup appear only after the authenticated local API health check succeeds. Closing the desktop app stops its local API child process; it does not stop PostgreSQL.

## 4. Troubleshooting

- **Connection refused:** verify that the PostgreSQL service is running and listening on the configured loopback address and port.
- **Authentication failed:** rerun the helper with the correct administrator credentials and set a new application-role password, then save the same password in the application setup screen.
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
- The application currently uses one non-superuser DB account for both runtime and Flyway. It owns the database and has more DDL authority than a daily runtime account should have. Separate migration and runtime identities are required before commercial release.
- Data-directory retention through upgrade, uninstall, and repair still requires Windows/macOS acceptance testing.
- A successful DB health check is not proof of recovery readiness or production reliability. Physical printer verification and an end-to-end store acceptance drill remain required.