#!/usr/bin/env bash
set -Eeuo pipefail
cat >&2 <<'MESSAGE'
DISABLED: this legacy drill exercises a plaintext backup path.
The official encrypted backup/restore round-trip is tested by
.github/workflows/backup-restore-drill.yml using scripts/backup.
Do not re-enable the plaintext drill.
MESSAGE
exit 2
