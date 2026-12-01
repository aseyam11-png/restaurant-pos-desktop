#!/usr/bin/env bash
set -Eeuo pipefail
umask 077

if [[ $# -ne 1 ]]; then
  echo "Usage: $0 <secure-empty-output-directory>" >&2
  exit 2
fi

output_dir="$1"
script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
repo_root="$(cd -- "$script_dir/../.." && pwd -P)"
if [[ -e "$output_dir" && ! -d "$output_dir" ]]; then
  echo "The key output path exists and is not a directory." >&2
  exit 1
fi
if [[ -d "$output_dir" ]] && [[ -n "$(find "$output_dir" -mindepth 1 -maxdepth 1 -print -quit)" ]]; then
  echo "The key output directory must be empty. Refusing to mix keys with existing files." >&2
  exit 1
fi
mkdir -p "$output_dir"
output_dir="$(cd -- "$output_dir" && pwd -P)"
case "$output_dir" in
  "$repo_root"|"$repo_root"/*)
    echo "Refusing to create vendor license keys inside the Git repository. Use an offline directory outside the checkout." >&2
    exit 1
    ;;
esac
chmod 700 "$output_dir"

private_key="$output_dir/license-private.pem"
public_pem="$output_dir/license-public.pem"
public_der="$output_dir/license-public.der"
public_base64="$output_dir/license-public-key.base64"

for path in "$private_key" "$public_pem" "$public_der" "$public_base64"; do
  if [[ -e "$path" ]]; then
    echo "Refusing to overwrite an existing key file: $path" >&2
    exit 1
  fi
done

command -v openssl >/dev/null || { echo "OpenSSL is required." >&2; exit 127; }
command -v base64 >/dev/null || { echo "base64 is required." >&2; exit 127; }

LICENSE_KEY_PASSPHRASE="${LICENSE_KEY_PASSPHRASE:-}"
if [[ -z "$LICENSE_KEY_PASSPHRASE" ]]; then
  read -r -s -p "Private-key passphrase (at least 16 characters): " LICENSE_KEY_PASSPHRASE
  printf '\n'
  read -r -s -p "Confirm private-key passphrase: " passphrase_confirmation
  printf '\n'
  if [[ "$LICENSE_KEY_PASSPHRASE" != "$passphrase_confirmation" ]]; then
    unset passphrase_confirmation LICENSE_KEY_PASSPHRASE
    echo "The passphrases did not match." >&2
    exit 1
  fi
  unset passphrase_confirmation
fi
if [[ ${#LICENSE_KEY_PASSPHRASE} -lt 16 || ${#LICENSE_KEY_PASSPHRASE} -gt 1024 ]]; then
  unset LICENSE_KEY_PASSPHRASE
  echo "The private-key passphrase must contain 16 to 1024 characters." >&2
  exit 1
fi
export LICENSE_KEY_PASSPHRASE

challenge_file="$(mktemp)"
signature_file="$(mktemp)"
trap 'rm -f "$challenge_file" "$signature_file"; unset LICENSE_KEY_PASSPHRASE' EXIT

openssl genpkey -algorithm ED25519 -aes-256-cbc \
  -pass env:LICENSE_KEY_PASSPHRASE -out "$private_key"
openssl pkey -in "$private_key" -passin env:LICENSE_KEY_PASSPHRASE -pubout -out "$public_pem"
openssl pkey -pubin -in "$public_pem" -outform DER -out "$public_der"
base64 < "$public_der" | tr -d '\r\n' > "$public_base64"

# Validate the X.509 SubjectPublicKeyInfo representation expected by LicenseService.
printf '%s' "restaurant-pos-license-key-pair-check" > "$challenge_file"
openssl pkeyutl -sign -inkey "$private_key" -passin env:LICENSE_KEY_PASSPHRASE \
  -rawin -in "$challenge_file" -out "$signature_file"
openssl pkeyutl -verify -pubin -inkey "$public_pem" \
  -rawin -in "$challenge_file" -sigfile "$signature_file"

chmod 600 "$private_key" "$public_pem" "$public_der" "$public_base64"
unset LICENSE_KEY_PASSPHRASE

echo "Encrypted vendor Ed25519 key pair created."
echo "Private key (offline; requires your separately stored passphrase): $private_key"
echo "Public key (Base64 DER; configure POS_LICENSE_PUBLIC_KEY):"
cat "$public_base64"
printf '\n'
