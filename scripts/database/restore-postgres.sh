#!/usr/bin/env bash
set -Eeuo pipefail
umask 077

if [[ "${POS_ALLOW_LEGACY_PLAINTEXT_RESTORE:-}" != "YES_I_ACCEPT_LEGACY_IMPORT" ]]; then
  cat >&2 <<'MESSAGE'
LEGACY RESTORE ONLY: this helper imports an UNENCRYPTED historical archive.
It is blocked by default. Prefer scripts/backup/restore-postgres.sh for encrypted archives.
Set POS_ALLOW_LEGACY_PLAINTEXT_RESTORE=YES_I_ACCEPT_LEGACY_IMPORT only when importing an existing archive into a new empty database.
MESSAGE
  exit 2
fi

usage() { echo "Usage: $0 <backup.dump> <backup.dump.manifest> <existing-empty-target-database>" >&2; exit 2; }
[[ $# -eq 3 ]] || usage
archive="$1"
manifest="$2"
target_db="$3"
[[ -f "$archive" && -f "$manifest" ]] || { echo "Backup archive or manifest not found." >&2; exit 2; }
[[ "$target_db" =~ ^[A-Za-z][A-Za-z0-9_]{0,62}$ ]] || { echo "Target database name is invalid." >&2; exit 2; }
: "${PGHOST:?PGHOST is required}"
: "${PGUSER:?PGUSER is required}"
command -v pg_restore >/dev/null || { echo "pg_restore is required." >&2; exit 127; }
command -v psql >/dev/null || { echo "psql is required." >&2; exit 127; }

expected="$(awk -F= '$1=="sha256"{print $2}' "$manifest")"
recorded_archive="$(awk -F= '$1=="archive"{print $2}' "$manifest")"
actual="$(shasum -a 256 "$archive" | awk '{print $1}')"
[[ -n "$expected" && "$actual" == "$expected" ]] || { echo "Backup checksum does not match its manifest." >&2; exit 3; }
[[ "$recorded_archive" == "$(basename "$archive")" ]] || { echo "Manifest archive name does not match the selected archive." >&2; exit 3; }
pg_restore --list "$archive" >/dev/null

table_count="$(psql --no-psqlrc --tuples-only --no-align --dbname="$target_db" --command="SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE c.relkind IN ('r','p','v','m','S') AND n.nspname NOT IN ('pg_catalog','information_schema') AND n.nspname NOT LIKE 'pg_toast%';")"
[[ "$table_count" =~ ^[0-9]+$ ]] || { echo "Could not inspect target database." >&2; exit 4; }
[[ "$table_count" -eq 0 ]] || { echo "Target database is not empty; restore refused. Create a new empty database and retry." >&2; exit 4; }

echo "Restoring into empty database: $target_db"
pg_restore --exit-on-error --no-owner --no-privileges --dbname="$target_db" "$archive"
restored_tables="$(psql --no-psqlrc --tuples-only --no-align --dbname="$target_db" --command="SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE c.relkind IN ('r','p','v','m','S') AND n.nspname NOT IN ('pg_catalog','information_schema') AND n.nspname NOT LIKE 'pg_toast%';")"
[[ "$restored_tables" =~ ^[0-9]+$ && "$restored_tables" -gt 0 ]] || { echo "Restore completed but no user tables were detected." >&2; exit 5; }
echo "Restore completed and verified: $restored_tables user relations detected."
