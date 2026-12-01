# Licensing, installers, and code signing

## Release separation

Pull-request and branch CI builds unsigned development artifacts on Windows, macOS, and Linux. A tag matching v* enters the release-signing path: Windows Authenticode + timestamp, macOS Developer ID + notarization/stapling, and a detached GPG signature for the Linux Debian package. A tagged build fails closed when its platform signing secrets are missing.

## Vendor license key generation and issuance

Generate the Ed25519 key pair on a trusted vendor workstation, using a directory outside the repository and a protected/offline location:

```bash
bash ./scripts/licensing/generate-vendor-keypair.sh /secure/vendor-license-keys
```

The script asks for a passphrase (at least 16 characters) and creates an AES-256-CBC-encrypted Ed25519 private PEM key plus the public PEM, DER, and one-line Base64 DER value. It refuses to write into a non-empty directory and applies owner-only permissions. Store the passphrase separately from the private-key file, ideally in an offline password manager or hardware-backed secret store. Copy only the Base64 DER value from `license-public-key.base64` into the GitHub repository variable `POS_LICENSE_PUBLIC_KEY`. The private key and passphrase stay with the license issuer and are never uploaded to GitHub or included in a customer build.

A license payload contains the following signed fields:

```json
{
  "licenseId": "customer-license-id",
  "customerName": "Customer legal or trading name",
  "plan": "AGREED_PLAN",
  "issuedAt": "2026-12-01T00:00:00Z",
  "expiresAt": "2027-12-01T00:00:00Z",
  "features": ["POS", "REPORTS", "BACKUP"]
}
```

Issue a customer envelope with:

```bash
read -r -s -p "Vendor key passphrase: " LICENSE_PRIVATE_KEY_PASSPHRASE
printf '\n'
export LICENSE_PRIVATE_KEY_PASSPHRASE
LICENSE_PRIVATE_KEY=/secure/vendor-license-keys/license-private.pem \
  bash ./scripts/licensing/sign-license.sh customer-payload.json customer-license.json
unset LICENSE_PRIVATE_KEY_PASSPHRASE
```

The issuer validates required fields, timezone-qualified ISO-8601 dates, expiry ordering, and payload size before signing. It decrypts the private key using the passphrase supplied through the protected process environment, verifies its own Ed25519 signature, refuses to overwrite an existing license envelope, and writes the output with owner-only permissions. Never place a passphrase directly in a command-line argument or source file. Deliver only the resulting `customer-license.json` to the customer through an authenticated channel. Back up the private key offline with controlled recovery; loss of that key prevents issuing renewals for the embedded public key. A key rotation requires a new signed application release containing the replacement public key.

The CI issuer test generates a temporary key pair, signs a disposable test payload, verifies the signature, and deletes the temporary key material. It does not exercise or store a production vendor key.

## Offline license design constraints

The product is a single-client desktop POS, not a marketplace. Production licensing must bind a signed license document to a customer/license identifier and the agreed entitlement (for example, subscription end date and permitted terminal count). The POS must validate a signature with an embedded public key; a private signing key must never be included in the application, repository, CI logs, or customer installation.

The licensing policy is not finalized in this repository: subscription term, grace period, offline validation window, terminal/device transfer policy, customer support process, and what happens to data after expiry still require a product decision. Do not silently invent these terms in code.

## Signing requirements

- Windows production artifacts require an Authenticode certificate and timestamp service.
- macOS production artifacts require a Developer ID Application certificate, hardened runtime, notarization credentials, and successful notarization/stapling.
- Signing secrets must be stored in GitHub Actions secrets or a protected release environment, never committed or printed.
- Unsigned artifacts are permitted only for development/PR validation. The v* release workflow requires the appropriate Windows, Apple, and Linux signing secrets and verifies the resulting signature before artifact upload.
- Release signing runs on short-lived GitHub-hosted runners. It does not grant permission to merge the Draft PR or publish a production release.

## Required production secret names

- `WINDOWS_CERTIFICATE_BASE64` and `WINDOWS_CERTIFICATE_PASSWORD`.
- `APPLE_CERTIFICATE_BASE64` (base64 PKCS#12), `APPLE_CERTIFICATE_PASSWORD`, `APPLE_SIGNING_IDENTITY`, `APPLE_NOTARY_ISSUER_ID`, `APPLE_NOTARY_KEY_ID`, and `APPLE_NOTARY_PRIVATE_KEY` (the App Store Connect .p8 contents).
- `LINUX_SIGNING_PRIVATE_KEY` (ASCII-armored GPG private key), `LINUX_SIGNING_KEY_ID`, and `LINUX_SIGNING_KEY_PASSPHRASE`.
- `LICENSE_SIGNING_PRIVATE_KEY` must exist only in a separate license-issuance environment, never in the desktop CI build job.

These names define an interface only. In addition, tagged commercial builds require the non-secret GitHub repository variable `POS_LICENSE_PUBLIC_KEY`; the value must be the one-line Base64 DER public key created by the vendor key-generation script. The build embeds this public key and enables `POS_LICENSE_ENFORCE=true`. Release builds ignore customer-supplied runtime environment overrides for the embedded key. No license private key, customer license, or production signature is present until an authorized owner provisions and verifies it.

## Update-signing status

The repository does not yet configure a Tauri updater plugin, signed update manifest endpoint, release feed, staged rollout, or rollback protocol. The current tag workflow signs installers only; it does not produce or advertise auto-update artifacts. Do not enable automatic updates until the update endpoint, signing-key rotation, version monotonicity, downgrade protection, and recovery behavior are implemented and tested.

## Release operator checklist

1. Provision the platform signing secrets in a protected GitHub release environment.
2. Run CI on a non-production branch and inspect unsigned installer build results.
3. Create a v* tag only after the release owner approves the source commit and release notes.
4. Verify Authenticode, Apple notarization/stapling, or GPG verification for each platform artifact.
5. Do not treat installer signing as proof of a valid customer license; license issuance uses a separate key and process.


## License enforcement behavior

- The API checks the signed local license before ordinary authenticated business endpoints. Health, setup/login, license-status, and the owner-only license-install endpoint remain available so an owner can recover from an expired or missing license.
- The license-install endpoint still requires the per-installation local API token and a valid owner user session. It does not permit cashier or manager accounts to install a license.
- The desktop host stores the customer envelope under the user's application data directory as `license.json`. The server validates signature and validity dates before writing a temporary file and replacing the active envelope.
- A v* tag fails before building the installer when `POS_LICENSE_PUBLIC_KEY` is not configured. Configure the repository variable only with the vendor public key; never upload the private signing key.
- Offline expiry still depends on the local clock. The current implementation does not provide secure time, machine binding, revocation or grace-period enforcement.
