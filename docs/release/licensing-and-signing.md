# Licensing, installers, and code signing

## Release separation

CI builds unsigned development artifacts on Windows, macOS, and Linux. These artifacts are not store-ready installers and must not be represented as signed or licensed production releases.

## Offline license design constraints

The product is a single-client desktop POS, not a marketplace. Production licensing must bind a signed license document to a customer/license identifier and the agreed entitlement (for example, subscription end date and permitted terminal count). The POS must validate a signature with an embedded public key; a private signing key must never be included in the application, repository, CI logs, or customer installation.

The licensing policy is not finalized in this repository: subscription term, grace period, offline validation window, terminal/device transfer policy, customer support process, and what happens to data after expiry still require a product decision. Do not silently invent these terms in code.

## Signing requirements

- Windows production artifacts require an Authenticode certificate and timestamp service.
- macOS production artifacts require a Developer ID Application certificate, hardened runtime, notarization credentials, and successful notarization/stapling.
- Signing secrets must be stored in repository/environment secrets, never committed or printed.
- CI may build unsigned artifacts when signing secrets are absent. A production release job must fail closed when the required certificate and notarization credentials are missing.

## Required production secret names

- `WINDOWS_CERTIFICATE_BASE64` and `WINDOWS_CERTIFICATE_PASSWORD`.
- `APPLE_CERTIFICATE_BASE64`, `APPLE_CERTIFICATE_PASSWORD`, `APPLE_SIGNING_IDENTITY`, `APPLE_NOTARY_ISSUER_ID`, `APPLE_NOTARY_KEY_ID`, and `APPLE_NOTARY_PRIVATE_KEY`.
- `LICENSE_SIGNING_PRIVATE_KEY` must exist only in a separate license-issuance environment, never in the desktop CI build job.

These names define an interface only. No credential, license issuer, customer license, or production signature is present until an authorized owner provisions and verifies it.