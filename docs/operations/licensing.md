# Signed offline licensing

**Implementation status:** the local API verifies Ed25519-signed license envelopes, and the owner can install/renew a signed JSON envelope from the desktop License screen. The server verifies the complete envelope before an atomic replacement; a failed signature check leaves the current license file unchanged. Enforced commercial builds fail closed. Development builds remain unenforced unless explicitly configured. No vendor private key is stored in this repository.

## Key custody

1. Create a private key in a protected directory on a vendor-controlled machine:
   `bash scripts/licensing/generate-ed25519-keypair.sh /secure/vendor-license-keys`
2. Keep `license-private.pem` outside source control, installers, support bundles, and customer machines. Store a protected backup with restricted access.
3. Configure the one-line DER public key from `license-public-key.der.b64` as the GitHub repository variable `POS_LICENSE_PUBLIC_KEY`. The v* release workflow requires it and compiles it into the desktop host. The embedded key is authoritative in release builds; customer environment variables cannot replace it. The public key is not secret.
4. The tagged release workflow compiles `POS_LICENSE_ENFORCE=true` and stores the customer envelope at the per-user application data path `license.json`. The owner installs a new envelope from the License screen. In development builds only, `POS_LICENSE_PUBLIC_KEY` and `POS_LICENSE_ENFORCE` may be supplied at runtime for local testing.

## License payload

Create a UTF-8 JSON file containing these fields:

```json
{
  "licenseId": "license-identifier",
  "customerName": "Customer legal or trading name",
  "plan": "SUBSCRIPTION",
  "issuedAt": "2026-11-30T00:00:00Z",
  "expiresAt": "2027-11-30T00:00:00Z",
  "features": ["POS", "REPORTS", "EXPORTS"]
}
```

Sign the exact file bytes:

`LICENSE_PRIVATE_KEY=/secure/vendor-license-keys/license-private.pem scripts/licensing/sign-license.sh payload.json customer-license.json`

The resulting envelope contains Base64 payload bytes and an Ed25519 signature. The verifier validates the signature before parsing the payload, rejects malformed validity windows and future issue times, and reports `VALID`, `EXPIRED`, `INVALID`, or `UNCONFIGURED`. In the desktop app, only the owner can submit an envelope. The install endpoint remains available when an enforced license is expired, but it still requires a valid owner session and a valid local API token. It does not allow other API endpoints through the license gate.

## Important release conditions

- There is no subscription billing/renewal portal, machine binding or terminal count, trusted clock, revocation service, grace-period policy, automatic renewal, or key-rotation UX in this slice. The owner performs a signed-file replacement; it is not an in-app payment or subscription billing flow.
- Offline expiration depends on the local system clock. A clock rollback can extend apparent validity; do not market this as tamper-proof time enforcement.
- Decide contractual plans, renewal/grace periods, refund policy, transfer between computers, and support recovery before enabling enforcement for customers.
- Rotate the public key only through a versioned signed application update. Never put the signing private key in GitHub Actions or in a desktop installer.
