#!/usr/bin/env bash
set -Eeuo pipefail

: "${PGDATABASE:?PGDATABASE must point to a disposable CI/test database}"
: "${PGHOST:?PGHOST is required}"
: "${PGUSER:?PGUSER is required}"
command -v createdb >/dev/null
command -v dropdb >/dev/null
command -v psql >/dev/null

suffix="$(date -u +%H%M%S)_$$"
probe_table="backup_drill_${suffix}"
target_db="pos_restore_drill_${suffix}"
backup_dir="$(mktemp -d)"
payload="restore-proof-${suffix}"
source_db="$PGDATABASE"
created_target=0

cleanup() {
  psql --no-psqlrc --quiet --dbname="$source_db" --command="DROP TABLE IF EXISTS public.$probe_table;" >/dev/null 2>&1 || true
  if [[ "$created_target" -eq 1 ]]; then
    dropdb --if-exists "$target_db" >/dev/null 2>&1 || true
  fi
  rm -rf "$backup_dir"
}
trap cleanup EXIT

psql --no-psqlrc --set ON_ERROR_STOP=1 --dbname="$source_db" \
  --command="CREATE TABLE public.$probe_table (id INTEGER PRIMARY KEY, payload TEXT NOT NULL); INSERT INTO public.$probe_table(id,payload) VALUES (1,'$payload');"

backup_output="$(POS_ALLOW_LEGACY_PLAINTEXT_BACKUP=YES_I_ACCEPT_LOCAL_TEST_ONLY bash scripts/database/backup-postgres.sh "$backup_dir" 2>/dev/null)"
archive="$(printf '%s\n' "$backup_output" | sed -n 's/^Backup verified: //p')"
manifest="$(printf '%s\n' "$backup_output" | sed -n 's/^Manifest: //p')"
[[ -n "$archive" && -n "$manifest" ]]

createdb "$target_db"
created_target=1
POS_ALLOW_LEGACY_PLAINTEXT_RESTORE=YES_I_ACCEPT_LEGACY_IMPORT bash scripts/database/restore-postgres.sh "$archive" "$manifest" "$target_db"
restored="$(psql --no-psqlrc --tuples-only --no-align --dbname="$target_db" --command="SELECT payload FROM public.$probe_table WHERE id=1;")"
[[ "$restored" == "$payload" ]] || { echo "Restored data does not match source data." >&2; exit 1; }
echo "Backup/restore drill passed: restored row matches source data."
