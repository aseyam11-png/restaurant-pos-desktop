#!/usr/bin/env bash
set -Eeuo pipefail
umask 077

repo_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)"
temp_dir="$(mktemp -d)"
trap 'rm -rf "$temp_dir"; unset LICENSE_KEY_PASSPHRASE LICENSE_PRIVATE_KEY_PASSPHRASE' EXIT

export LICENSE_KEY_PASSPHRASE="ci-ephemeral-license-key-passphrase-2026"
bash "$repo_root/scripts/licensing/generate-vendor-keypair.sh" "$temp_dir/keys" >/dev/null

grep -q "BEGIN ENCRYPTED PRIVATE KEY" "$temp_dir/keys/license-private.pem"
python3 - "$temp_dir/keys/license-private.pem" <<'PY'
import pathlib
import sys

mode = pathlib.Path(sys.argv[1]).stat().st_mode & 0o777
if mode & 0o077:
    raise SystemExit(f"Private key permissions are too broad: {oct(mode)}")
PY

repo_guard_dir="$repo_root/.license-keygen-repo-guard-test"
if bash "$repo_root/scripts/licensing/generate-vendor-keypair.sh" "$repo_guard_dir" >/dev/null 2>&1; then
  echo "The key generator unexpectedly allowed key creation inside the Git checkout." >&2
  exit 1
fi
rmdir "$repo_guard_dir"

cat > "$temp_dir/payload.json" <<'JSON'
{
  "licenseId": "LIC-CI-TEST-001",
  "customerName": "CI Test Restaurant",
  "plan": "STANDARD",
  "issuedAt": "2026-01-01T00:00:00Z",
  "expiresAt": "2099-01-01T00:00:00Z",
  "features": ["POS", "REPORTS", "BACKUP"]
}
JSON

LICENSE_PRIVATE_KEY="$temp_dir/keys/license-private.pem" \
LICENSE_PRIVATE_KEY_PASSPHRASE="$LICENSE_KEY_PASSPHRASE" \
  bash "$repo_root/scripts/licensing/sign-license.sh" \
  "$temp_dir/payload.json" "$temp_dir/license.json" >/dev/null

python3 - "$temp_dir/license.json" "$temp_dir/payload.json" "$temp_dir/signature.bin" <<'PY'
import base64
import json
import pathlib
import sys

envelope = json.loads(pathlib.Path(sys.argv[1]).read_text())
payload = base64.b64decode(envelope["payloadBase64"], validate=True)
signature = base64.b64decode(envelope["signatureBase64"], validate=True)
if payload != pathlib.Path(sys.argv[2]).read_bytes():
    raise SystemExit("The signed payload differs from the original payload.")
pathlib.Path(sys.argv[3]).write_bytes(signature)
PY

openssl pkeyutl -verify -pubin -inkey "$temp_dir/keys/license-public.pem" \
  -rawin -in "$temp_dir/payload.json" -sigfile "$temp_dir/signature.bin" >/dev/null

cat > "$temp_dir/invalid-payload.json" <<'JSON'
{
  "licenseId": "LIC-CI-INVALID",
  "customerName": "CI Test Restaurant",
  "plan": "STANDARD",
  "issuedAt": "2026-12-02T00:00:00Z",
  "expiresAt": "2026-12-01T00:00:00Z",
  "features": []
}
JSON
if LICENSE_PRIVATE_KEY="$temp_dir/keys/license-private.pem" \
   LICENSE_PRIVATE_KEY_PASSPHRASE="$LICENSE_KEY_PASSPHRASE" \
   bash "$repo_root/scripts/licensing/sign-license.sh" \
   "$temp_dir/invalid-payload.json" "$temp_dir/invalid-license.json" >/dev/null 2>&1; then
  echo "The issuer unexpectedly signed a license with invalid dates." >&2
  exit 1
fi

if LICENSE_PRIVATE_KEY="$temp_dir/keys/license-private.pem" \
   LICENSE_PRIVATE_KEY_PASSPHRASE="$LICENSE_KEY_PASSPHRASE" \
   bash "$repo_root/scripts/licensing/sign-license.sh" \
   "$temp_dir/payload.json" "$temp_dir/license.json" >/dev/null 2>&1; then
  echo "The issuer unexpectedly overwrote an existing signed license." >&2
  exit 1
fi

echo "Encrypted offline license key generation, payload validation, signing, verification, and overwrite protection passed."
