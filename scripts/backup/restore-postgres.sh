#!/usr/bin/env bash
set -Eeuo pipefail
umask 077

: "${POS_RESTORE_DATABASE_URL:?Set POS_RESTORE_DATABASE_URL to a separately created empty restore database}"
: "${POS_BACKUP_FILE:?Set POS_BACKUP_FILE to the encrypted backup file}"
: "${POS_RESTORE_CONFIRM:?Set POS_RESTORE_CONFIRM=RESTORE_TO_NEW_EMPTY_DATABASE after verifying the target}"

[[ "$POS_RESTORE_CONFIRM" == "RESTORE_TO_NEW_EMPTY_DATABASE" ]] || { echo "Restore confirmation value is invalid." >&2; exit 2; }
[[ -f "$POS_BACKUP_FILE" ]] || { echo "Backup file does not exist." >&2; exit 2; }
[[ -f "${POS_BACKUP_FILE}.sha256" ]] || { echo "Backup checksum manifest is missing." >&2; exit 2; }

for command in gpg pg_restore psql mktemp awk; do
  command -v "$command" >/dev/null 2>&1 || { echo "Missing required command: $command" >&2; exit 127; }
done

expected="$(awk 'NR == 1 { print $1 }' "${POS_BACKUP_FILE}.sha256")"
if command -v sha256sum >/dev/null 2>&1; then
  actual="$(sha256sum "$POS_BACKUP_FILE" | awk '{print $1}')"
elif command -v shasum >/dev/null 2>&1; then
  actual="$(shasum -a 256 "$POS_BACKUP_FILE" | awk '{print $1}')"
else
  echo "Install sha256sum or shasum to verify the backup." >&2
  exit 127
fi
[[ -n "$expected" && "$actual" == "$expected" ]] || { echo "Backup checksum verification failed." >&2; exit 3; }

tmp_dir="$(mktemp -d "${TMPDIR:-/tmp}/restaurant-pos-restore.XXXXXX")"
tmp_archive="${tmp_dir}/backup.dump"
trap 'rm -rf -- "$tmp_dir"' EXIT
gpg --batch --yes --output "$tmp_archive" --decrypt "$POS_BACKUP_FILE"
pg_restore --list "$tmp_archive" >/dev/null

table_count="$(psql "$POS_RESTORE_DATABASE_URL" -X -A -t -v ON_ERROR_STOP=1 -c "SELECT count(*) FROM pg_catalog.pg_tables WHERE schemaname NOT IN ('pg_catalog','information_schema')")"
[[ "$table_count" =~ ^[0-9]+$ ]] || { echo "Could not verify target database contents." >&2; exit 3; }
[[ "$table_count" == "0" ]] || { echo "Restore target is not empty; refusing to overwrite data." >&2; exit 3; }

pg_restore --dbname "$POS_RESTORE_DATABASE_URL" --no-owner --no-privileges --exit-on-error --single-transaction "$tmp_archive"
echo "Restore completed into the verified empty target database."
