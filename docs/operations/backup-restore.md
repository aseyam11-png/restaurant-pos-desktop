# PostgreSQL backup and restore

## Backup

Use the dedicated backup role and a protected destination. The script requires an encrypted GPG recipient; it does not create plaintext backups.

```bash
export POS_DATABASE_URL='postgresql://backup_role@127.0.0.1:5432/restaurant_pos'
export POS_BACKUP_DIR='/protected/restaurant-pos-backups'
export POS_BACKUP_GPG_RECIPIENT='backup-recipient@example.invalid'
scripts/backup/backup-postgres.sh
```

The destination directory is restricted to the current operating-system user. Store the GPG private key separately from the backup destination. Copy encrypted archives and their `.sha256` manifests to a second location or off-site store.

## Restore drill

1. Create a new, empty PostgreSQL database using a separate restore role. Do not point this process at the production database.
2. Import the GPG private key into the restore operator's keyring.
3. Verify the archive and restore it only into the empty database.

```bash
export POS_RESTORE_DATABASE_URL='postgresql://restore_role@127.0.0.1:5432/restaurant_pos_restore'
export POS_BACKUP_FILE='/protected/restaurant-pos-backups/restaurant-pos-YYYYMMDDTHHMMSSZ.dump.gpg'
export POS_BACKUP_GPG_RECIPIENT='backup-recipient@example.invalid'
export POS_RESTORE_CONFIRM='RESTORE_TO_NEW_EMPTY_DATABASE'
scripts/backup/restore-postgres.sh
```

The restore script checks the SHA-256 manifest, decrypts to a private temporary file, validates the archive, checks that the target contains no user tables, and restores in one transaction. It refuses non-empty targets and does not use `--clean` or `--if-exists`.

## Operational controls

- Keep backup and restore roles separate from the application runtime role.
- Keep GPG private keys outside the application directory and outside Git.
- Run a scheduled backup and a restore drill before every production release; retain dated evidence of both.
- Define retention and off-site replication according to the client's data-retention policy.
- The scripts do not make a restore drill successful merely by existing. A real restore still must be run against a disposable database and its restored row counts and application health checked.
