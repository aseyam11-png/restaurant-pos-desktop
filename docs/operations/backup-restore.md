# PostgreSQL backup and restore

## Official encrypted backup path

Use a protected destination and a configured GPG public-key recipient. The official scripts under `scripts/backup` encrypt the PostgreSQL custom-format archive and write a SHA-256 manifest.

**Linux/macOS**
```bash
export POS_DATABASE_URL='postgresql://backup_role@127.0.0.1:5432/restaurant_pos'
export POS_BACKUP_DIR='/protected/restaurant-pos-backups'
export POS_BACKUP_GPG_RECIPIENT='backup-recipient@example.invalid'
scripts/backup/backup-postgres.sh
```

**Windows PowerShell**
```powershell
$env:POS_DATABASE_URL = 'postgresql://backup_role@127.0.0.1:5432/restaurant_pos'
$env:POS_BACKUP_DIR = 'D:\RestaurantPOSBackups'
$env:POS_BACKUP_GPG_RECIPIENT = 'backup-recipient@example.invalid'
.\scripts\backup\backup-postgres.ps1
```

Replace the example recipient with an actual GPG public-key identity in the operator's keyring. Keep the GPG private key separate from the backup destination and outside the application directory. Copy encrypted archives and their `.sha256` manifests to a second location or off-site store.

## Restore drill

1. Create a new, empty PostgreSQL database using a separate restore identity. Do not target the active sales database.
2. Import the GPG private key into the restore operator's keyring.
3. Verify the archive and restore it only into the empty database.

```bash
export POS_RESTORE_DATABASE_URL='postgresql://restore_role@127.0.0.1:5432/restaurant_pos_restore'
export POS_BACKUP_FILE='/protected/restaurant-pos-backups/restaurant-pos-YYYYMMDDTHHMMSSZ.dump.gpg'
export POS_RESTORE_CONFIRM='RESTORE_TO_NEW_EMPTY_DATABASE'
scripts/backup/restore-postgres.sh
```

The restore script checks the SHA-256 manifest, decrypts to a private temporary file, validates the archive, checks that the target contains no user tables, and refuses non-empty targets. It does not use `--clean` or `--if-exists`.

## Legacy plaintext archives

The former `scripts/database/backup-postgres.*` commands are not official backup tools. The Bash command is blocked unless a test-only environment confirmation is supplied; the local CI drill uses that switch only with a disposable database. The PowerShell plaintext backup command is fully disabled. The legacy `scripts/database/restore-postgres.*` commands are blocked by default and exist only for importing historical archives into an empty database. Prefer immediately creating a new encrypted backup under `scripts/backup` after a legacy import.

## Operational controls

- Keep backup destination and GPG private keys separate from the desktop application directory and Git.
- Schedule backups to a second destination and define retention according to the business's data-retention policy. Scheduling and off-site replication are not yet implemented in the application.
- Run and retain evidence of a restore drill before each commercial release.
- CI's encrypted round-trip uses synthetic data. It does not replace a restore from a real restaurant database followed by row-count reconciliation and application-health verification.
- The current application database identity is also used by Flyway and owns its database. Separate backup, migration, and runtime identities remain a hardening requirement.