#!/usr/bin/env bash
set -Eeuo pipefail
cat >&2 <<'MESSAGE'
DISABLED: this legacy path previously created an UNENCRYPTED PostgreSQL archive.
It is no longer supported and is not called by CI.
Use scripts/backup/backup-postgres.sh for all new backups.
See docs/operations/backup-restore.md.
MESSAGE
exit 2
