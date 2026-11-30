# PostgreSQL backup and restore

## Scope

The scripts create PostgreSQL custom-format logical backups, validate the archive with pg_restore --list, write a SHA-256 manifest, and restore only into an existing empty target database. The restore helper refuses to overwrite existing user relations and never issues DROP DATABASE, --clean, or --if-exists against the target.

These scripts are for controlled local operations. A successful restore drill is not a substitute for a store-specific disaster-recovery plan.

## Prerequisites

Install PostgreSQL client utilities matching the server generation: pg_dump, pg_restore, psql, createdb, and dropdb. Set connection values in the current process environment. Do not place passwords in command arguments, scripts, shell history, or repository files.

### macOS / Linux

    export PGHOST=127.0.0.1
    export PGPORT=5432
    export PGUSER=restaurant_pos
    export PGDATABASE=restaurant_pos
    read -s -p "Database password: " PGPASSWORD; export PGPASSWORD; echo
    bash scripts/database/backup-postgres.sh "$HOME/RestaurantPOS-Backups"

The backup script creates a temporary mode-0600 PostgreSQL password file when PGPASSWORD is present, then deletes it on exit. The archive and manifest are written with restrictive permissions.

### Windows PowerShell

    $env:PGHOST = "127.0.0.1"
    $env:PGPORT = "5432"
    $env:PGUSER = "restaurant_pos"
    $env:PGDATABASE = "restaurant_pos"
    $secure = Read-Host "Database password" -AsSecureString
    $env:PGPASSWORD = [Net.NetworkCredential]::new("", $secure).Password
    .\scripts\database\backup-postgres.ps1 -BackupDirectory "$HOME\RestaurantPOS-Backups"

The PowerShell scripts pass the password through the process environment, never as a process argument. Clear $env:PGPASSWORD after the operation.

## Restore drill

Create a new, empty database first. Do not restore over the live store database.

    createdb restaurant_pos_restore_test
    bash scripts/database/restore-postgres.sh /path/to/backup.dump /path/to/backup.dump.manifest restaurant_pos_restore_test

PowerShell:

    createdb restaurant_pos_restore_test
    .\scripts\database\restore-postgres.ps1 -Archive "C:\Backups\backup.dump" -Manifest "C:\Backups\backup.dump.manifest" -TargetDatabase "restaurant_pos_restore_test"

The helper verifies the SHA-256 digest and archive readability before restoring. It checks that the target has no user tables, then verifies that user relations exist after restore. Inspect the application and compare store-specific record counts before switching an application to the restored database.

## CI evidence

Local API CI runs scripts/database/backup-restore-drill.sh after migrations and tests. It inserts a synthetic proof row into the disposable CI database, backs up the source, restores to a separately created temporary database, and confirms the row value matches.

## Security and limitations

- Logical archives contain customer, order, payment, phone, staff, and other sensitive records. Treat them as confidential.
- The scripts do not encrypt backup archives. Keep them on access-controlled storage and encrypt them before copying to removable or off-site storage.
- Keep the manifest with the archive. A matching SHA-256 digest detects corruption or accidental alteration; it does not prove who created the backup.
- No scheduled retention/rotation, automated cloud copy, point-in-time recovery, encrypted backup key UX, or production restore drill is implemented yet.
- Do not delete or overwrite the source database as part of a restore test. Use a separate target database.
