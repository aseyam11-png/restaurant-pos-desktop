$ErrorActionPreference = 'Stop'
throw @'
DEPRECATED: this helper previously created an unencrypted PostgreSQL archive.
Plaintext backup generation is disabled. Use scripts/backup/backup-postgres.ps1 for official GPG-encrypted backups.
'@
