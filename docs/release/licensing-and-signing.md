# Licensing, installers, and code signing

## Release separation

Pull-request and branch CI builds unsigned development artifacts on Windows, macOS, and Linux. A tag matching v* enters the release-signing path: Windows Authenticode + timestamp, macOS Developer ID + notarization/stapling, and a detached GPG signature for the Linux Debian package. A tagged build fails closed when its platform signing secrets are missing.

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

These names define an interface only. No credential, license issuer, customer license, or production signature is present until an authorized owner provisions and verifies it.

## Update-signing status

The repository does not yet configure a Tauri updater plugin, signed update manifest endpoint, release feed, staged rollout, or rollback protocol. The current tag workflow signs installers only; it does not produce or advertise auto-update artifacts. Do not enable automatic updates until the update endpoint, signing-key rotation, version monotonicity, downgrade protection, and recovery behavior are implemented and tested.

## Release operator checklist

1. Provision the platform signing secrets in a protected GitHub release environment.
2. Run CI on a non-production branch and inspect unsigned installer build results.
3. Create a v* tag only after the release owner approves the source commit and release notes.
4. Verify Authenticode, Apple notarization/stapling, or GPG verification for each platform artifact.
5. Do not treat installer signing as proof of a valid customer license; license issuance uses a separate key and process.
