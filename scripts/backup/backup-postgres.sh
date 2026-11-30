#!/usr/bin/env bash
set -Eeuo pipefail
umask 077

: "${POS_DATABASE_URL:?Set POS_DATABASE_URL to the source PostgreSQL connection URI}"
: "${POS_BACKUP_DIR:?Set POS_BACKUP_DIR to a protected backup directory}"
: "${POS_BACKUP_GPG_RECIPIENT:?Set POS_BACKUP_GPG_RECIPIENT to a configured GPG public-key recipient}"

for command in pg_dump gpg date mktemp; do
  command -v "$command" >/dev/null 2>&1 || { echo "Missing required command: $command" >&2; exit 127; }
done
if ! command -v sha256sum >/dev/null 2>&1 && ! command -v shasum >/dev/null 2>&1; then
  echo "Install sha256sum or shasum to create a verifiable backup." >&2
  exit 127
fi

mkdir -p -- "$POS_BACKUP_DIR"
chmod 700 "$POS_BACKUP_DIR"
timestamp="$(date -u +%Y%m%dT%H%M%SZ)"
base="restaurant-pos-${timestamp}-$$"
tmp_dir="$(mktemp -d "${POS_BACKUP_DIR%/}/.${base}.XXXXXX")"
tmp_dump="${tmp_dir}/backup.dump"
tmp_encrypted="${tmp_dir}/backup.dump.gpg"
tmp_manifest="${tmp_dir}/backup.dump.gpg.sha256"
trap 'rm -rf -- "$tmp_dir"' EXIT

pg_dump "$POS_DATABASE_URL" --format=custom --compress=9 --no-owner --no-privileges --file "$tmp_dump"
gpg --batch --yes --trust-model always --output "$tmp_encrypted" --encrypt --recipient "$POS_BACKUP_GPG_RECIPIENT" "$tmp_dump"
if command -v sha256sum >/dev/null 2>&1; then
  checksum="$(sha256sum "$tmp_encrypted" | awk '{print $1}')"
else
  checksum="$(shasum -a 256 "$tmp_encrypted" | awk '{print $1}')"
fi
final_archive="${POS_BACKUP_DIR%/}/${base}.dump.gpg"
mv -- "$tmp_encrypted" "$final_archive"
printf '%s  %s\n' "$checksum" "$(basename "$final_archive")" > "$tmp_manifest"
mv -- "$tmp_manifest" "${final_archive}.sha256"
chmod 600 "$final_archive" "${final_archive}.sha256"

echo "Encrypted backup created: $final_archive"
echo "SHA-256 manifest: ${final_archive}.sha256"
