#!/usr/bin/env bash
set -Eeuo pipefail
umask 077

if [[ $# -ne 1 ]]; then
  echo "Usage: $0 <private-key-directory>" >&2
  exit 2
fi
directory="$1"
mkdir -p "$directory"
chmod 700 "$directory"
private_key="$directory/license-private.pem"
public_key="$directory/license-public.pem"
public_der="$directory/license-public-key.der.b64"
if [[ -e "$private_key" || -e "$public_key" || -e "$public_der" ]]; then
  echo "Refusing to overwrite an existing key. Use a new protected directory." >&2
  exit 3
fi
openssl genpkey -algorithm ED25519 -out "$private_key"
openssl pkey -in "$private_key" -pubout -out "$public_key"
openssl pkey -pubin -in "$public_key" -outform DER | openssl base64 -A > "$public_der"
chmod 600 "$private_key" "$public_key" "$public_der"
echo "Private key created at: $private_key"
echo "Public key (PEM): $public_key"
echo "Configure POS_LICENSE_PUBLIC_KEY with the one-line base64 contents of: $public_der"
echo "Back up the private key securely. Never commit or ship it with the application."
