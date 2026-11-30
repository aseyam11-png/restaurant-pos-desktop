$ErrorActionPreference = 'Stop'
throw @'
LEGACY RESTORE ONLY: this helper imports an UNENCRYPTED historical archive.
It is blocked by default. Prefer scripts/backup/restore-postgres.ps1 for encrypted archives.
'@
