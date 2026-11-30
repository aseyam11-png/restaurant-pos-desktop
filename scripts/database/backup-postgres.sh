#!/usr/bin/env bash
set -Eeuo pipefail
umask 077

usage() { echo "Usage: PGDATABASE=... PGHOST=... PGUSER=... [PGPASSWORD=...] $0 <backup-directory>" >&2; exit 2; }
[[ $# -eq 1 ]] || usage
: "${PGDATABASE:?PGDATABASE is required}"
: "${PGHOST:?PGHOST is required}"
: "${PGUSER:?PGUSER is required}"
command -v pg_dump >/dev/null || { echo "pg_dump is required." >&2; exit 127; }
command -v pg_restore >/dev/null || { echo "pg_restore is required." >&2; exit 127; }

PASSFILE_CREATED=0
if [[ -n "${PGPASSWORD:-}" ]]; then
  escape_field() { local v="$1"; v="${v//\\/\\\\}"; v="${v//:/\\:}"; printf '%s' "$v"; }
  passfile="$(mktemp)"
  printf '%s:%s:%s:%s:%s\n' \
    "$(escape_field "$PGHOST")" "${PGPORT:-5432}" \
    "$(escape_field "$PGDATABASE")" "$(escape_field "$PGUSER")" \
    "$(escape_field "$PGPASSWORD")" > "$passfile"
  chmod 600 "$passfile"
  export PGPASSFILE="$passfile"
  unset PGPASSWORD
  PASSFILE_CREATED=1
fi
cleanup() { if [[ "$PASSFILE_CREATED" -eq 1 ]]; then rm -f "$passfile"; fi; }
trap cleanup EXIT

backup_dir="$1"
mkdir -p "$backup_dir"
backup_dir="$(cd "$backup_dir" && pwd)"
safe_db="$(printf '%s' "$PGDATABASE" | tr -c 'A-Za-z0-9_.-' '_')"
timestamp="$(date -u +%Y%m%dT%H%M%SZ)"
archive="$backup_dir/${safe_db}-${timestamp}.dump"
manifest="$archive.manifest"
tmp_archive="$(mktemp "$backup_dir/.backup.XXXXXX")"
tmp_manifest="$(mktemp "$backup_dir/.manifest.XXXXXX")"
trap 'rm -f "$tmp_archive" "$tmp_manifest"; cleanup' EXIT

pg_dump --format=custom --no-owner --no-acl --file="$tmp_archive" --dbname="$PGDATABASE"
pg_restore --list "$tmp_archive" >/dev/null
digest="$(shasum -a 256 "$tmp_archive" | awk '{print $1}')"
version="$(pg_dump --version)"
mv "$tmp_archive" "$archive"
cat > "$tmp_manifest" <<EOF
format=postgres-custom
database=$PGDATABASE
created_utc=$timestamp
pg_dump_version=$version
archive=$(basename "$archive")
sha256=$digest
EOF
mv "$tmp_manifest" "$manifest"
chmod 600 "$archive" "$manifest"
echo "Backup verified: $archive"
echo "Manifest: $manifest"
