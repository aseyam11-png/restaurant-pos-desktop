#!/usr/bin/env bash
set -Eeuo pipefail
umask 077

if [[ $# -ne 2 ]]; then
  echo "Usage: LICENSE_PRIVATE_KEY=/secure/path/license-private.pem $0 <payload.json> <output-license.json>" >&2
  exit 2
fi
: "${LICENSE_PRIVATE_KEY:?LICENSE_PRIVATE_KEY must point to the vendor private key}"
payload="$1"
output="$2"
[[ -f "$payload" && -f "$LICENSE_PRIVATE_KEY" ]] || { echo "Payload or signing key was not found." >&2; exit 2; }
command -v openssl >/dev/null || { echo "OpenSSL is required." >&2; exit 127; }
python3 -m json.tool "$payload" >/dev/null

signature_file="$(mktemp)"
output_temp="$(mktemp)"
trap 'rm -f "$signature_file" "$output_temp"' EXIT
openssl pkeyutl -sign -inkey "$LICENSE_PRIVATE_KEY" -rawin -in "$payload" -out "$signature_file"
payload_base64="$(openssl base64 -A -in "$payload")"
signature_base64="$(openssl base64 -A -in "$signature_file")"
cat > "$output_temp" <<EOF
{
  "payloadBase64": "$payload_base64",
  "signatureBase64": "$signature_base64"
}
EOF
mv "$output_temp" "$output"
chmod 600 "$output"
echo "Signed license created: $output"
