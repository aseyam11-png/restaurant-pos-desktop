#!/usr/bin/env bash
set -Eeuo pipefail
umask 077

if [[ $# -ne 2 ]]; then
  echo "Usage: LICENSE_PRIVATE_KEY=/secure/path/license-private.pem LICENSE_PRIVATE_KEY_PASSPHRASE=<passphrase> $0 <payload.json> <output-license.json>" >&2
  exit 2
fi
: "${LICENSE_PRIVATE_KEY:?LICENSE_PRIVATE_KEY must point to the vendor private key}"
: "${LICENSE_PRIVATE_KEY_PASSPHRASE:?LICENSE_PRIVATE_KEY_PASSPHRASE must be supplied through a protected environment or secret manager}"

payload="$1"
output="$2"
[[ -f "$payload" && -f "$LICENSE_PRIVATE_KEY" ]] || { echo "Payload or signing key was not found." >&2; exit 2; }
command -v openssl >/dev/null || { echo "OpenSSL is required." >&2; exit 127; }
command -v python3 >/dev/null || { echo "Python 3 is required to validate the payload." >&2; exit 127; }
[[ ! -e "$output" ]] || { echo "Refusing to overwrite an existing license file: $output" >&2; exit 1; }

python3 - "$payload" <<'PY'
import datetime
import json
import pathlib
import sys

path = pathlib.Path(sys.argv[1])
raw = path.read_bytes()
if not raw or len(raw) > 45_000:
    raise SystemExit("License payload must contain 1 to 45000 bytes.")

try:
    data = json.loads(raw)
except Exception as exc:
    raise SystemExit(f"License payload is not valid JSON: {exc}")

required = ("licenseId", "customerName", "plan", "issuedAt", "expiresAt")
for field in required:
    if not isinstance(data.get(field), str) or not data[field].strip():
        raise SystemExit(f"License payload field '{field}' is required.")

features = data.get("features", [])
if not isinstance(features, list) or any(not isinstance(item, str) or not item.strip() for item in features):
    raise SystemExit("License payload 'features' must be an array of non-empty strings.")

def parse_timestamp(field):
    value = data[field]
    try:
        parsed = datetime.datetime.fromisoformat(value.replace("Z", "+00:00"))
    except Exception as exc:
        raise SystemExit(f"License payload field '{field}' must be an ISO-8601 timestamp: {exc}")
    if parsed.tzinfo is None:
        raise SystemExit(f"License payload field '{field}' must include a timezone.")
    return parsed.astimezone(datetime.timezone.utc)

issued = parse_timestamp("issuedAt")
expires = parse_timestamp("expiresAt")
now = datetime.datetime.now(datetime.timezone.utc)
if issued > now + datetime.timedelta(minutes=5):
    raise SystemExit("License issuedAt cannot be more than five minutes in the future.")
if expires <= issued or expires <= now:
    raise SystemExit("License expiresAt must be later than issuedAt and the current time.")
PY

output_dir="$(dirname "$output")"
mkdir -p "$output_dir"
signature_file="$(mktemp)"
public_key_file="$(mktemp)"
output_temp="$(mktemp "$output_dir/.license.XXXXXXXX")"
trap 'rm -f "$signature_file" "$public_key_file" "$output_temp"; unset LICENSE_PRIVATE_KEY_PASSPHRASE' EXIT

openssl pkey -in "$LICENSE_PRIVATE_KEY" -passin env:LICENSE_PRIVATE_KEY_PASSPHRASE -pubout -out "$public_key_file"
openssl pkeyutl -sign -inkey "$LICENSE_PRIVATE_KEY" -passin env:LICENSE_PRIVATE_KEY_PASSPHRASE \
  -rawin -in "$payload" -out "$signature_file"
openssl pkeyutl -verify -pubin -inkey "$public_key_file" \
  -rawin -in "$payload" -sigfile "$signature_file"

payload_base64="$(openssl base64 -A -in "$payload")"
signature_base64="$(openssl base64 -A -in "$signature_file")"
cat > "$output_temp" <<EOF
{
  "payloadBase64": "$payload_base64",
  "signatureBase64": "$signature_base64"
}
EOF

chmod 600 "$output_temp"
mv "$output_temp" "$output"
echo "Signed license created: $output"
