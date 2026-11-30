# Signed offline licensing

**Implementation status:** the local API can verify an Ed25519-signed license envelope. Commercial enforcement is opt-in and remains disabled in development unless `POS_LICENSE_ENFORCE=true`. No vendor private key is stored in this repository.

## Key custody

1. Create a private key in a protected directory on a vendor-controlled machine:
   `bash scripts/licensing/generate-ed25519-keypair.sh /secure/vendor-license-keys`
2. Keep `license-private.pem` outside source control, installers, support bundles, and customer machines. Store a protected backup with restricted access.
3. Configure the application with the one-line DER public key from `license-public-key.der.b64` using `POS_LICENSE_PUBLIC_KEY`. The public key is not secret.
4. Configure `POS_LICENSE_FILE` to the customer license envelope and set `POS_LICENSE_ENFORCE=true` only in a commercial build after the issuer and support process are operational.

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

The resulting envelope contains Base64 payload bytes and an Ed25519 signature. The verifier validates the signature before parsing the payload, rejects malformed validity windows and future issue times, and reports `VALID`, `EXPIRED`, `INVALID`, or `UNCONFIGURED`.

## Important release conditions

- There is no subscription billing, renewal portal, machine binding, trusted clock, revocation service, grace-period policy, or key-rotation UX in this slice.
- Offline expiration depends on the local system clock. A clock rollback can extend apparent validity; do not market this as tamper-proof time enforcement.
- Decide contractual plans, renewal/grace periods, refund policy, transfer between computers, and support recovery before enabling enforcement for customers.
- Rotate the public key only through a versioned signed application update. Never put the signing private key in GitHub Actions or in a desktop installer.
