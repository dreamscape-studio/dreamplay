# MANIFEST-KEYSTORE lane — report (staging only, no repo edits)

Base: repo HEAD `d1f2ab0`, `app` submodule `ab8231b`. Nothing published, no
accounts touched, no spend. Private keys exist ONLY in `keys/` here (0600,
dir 0700) and are never printed in this report or the patches (verified by
grep). Integrator lands the patches; Nero/integrator takes key custody (below).

## Key finding that changed the design

The fail-closed empty pin is `GeneralComponents.COMPONENT_MANIFEST_PUBLIC_KEY_B64`,
and its verifier (`ComponentManifest`) is **ECDSA P-256**, deliberately: minSdk 26,
Android exposes Ed25519 only from API 33. Pinning an Ed25519 key there would
never verify. So two distinct keys were generated locally, domain-separated:

| Key | Algorithm | Pins | SPKI SHA-256 fingerprint |
|---|---|---|---|
| `manifest-ed25519` | Ed25519 | `core/ManifestKeys` (SignedProfile, SignedFiles tree, SupplyChain digest) | `f752b6a8ead37fc0fbb05158b99fc31675f6d59c4ded87e1fb1ba6324ca3ad62` |
| `component-manifest-ecp256` | EC P-256 | `GeneralComponents` component-download manifest | `54798ca60c80888e75c5d696c44e460129305cfed9ac86f75b88cb966c8ed923` |

KeyId for Ed25519 envelopes: `dreamplay-manifest-2026-12`. Distinct keys per
domain: compromising one cannot sign for the other. Ed25519 verification on
API <33 fails closed (`SignatureException`, no unsigned fallback) — signed
profiles/trees are API 33+ until/unless a bundled provider is licence-vetted;
component downloads work on all supported devices via EC.

## Patch 0001 — manifest keys (`patches/0001-manifest-keys.patch`, 140 lines)

- New `core/ManifestKeys.java`: pinned Ed25519 SPKI + fingerprint re-checked on
  every `publicKey()` call (editing one constant without the other fails),
  `trustedKeys()`, `verifyProfile()`, `verifySupplyChainDigest()` with domain
  `DreamPlaySupplyChainDigest/v1\0` + canonical digest, and
  `supplyChainSigningBytes()` documenting exactly what the publisher signs.
- `GeneralComponents`: EC public key pinned (was `""`). Pinning alone enables
  nothing until the signed release exists; missing/unsigned/tampered manifest
  still offers no downloads.

## Patch 0002 — Keystore vault + wiring (617 lines, apply after 0001)

Existing state found: `Integrations.KeystoreBox`/`StoreVault` already existed
and Activity used them directly — but not via `DreamPlayWiring`, with three
weaknesses: field-per-entry sessions (crash mid-save = mixed old/new tokens),
no AAD (ciphertext transplantable between slots), `apply()` async writes, and
pending-PKCE rows that dropped the challenge (reconstructed as `""`).

- New `core/VaultCrypto.java` (pure JVM, no Android imports): AES-256-GCM
  seal/open, versioned `v1.<iv>.<ct>` envelope, AAD bound to slot name,
  single-blob length-prefixed session/PKCE codecs (challenge preserved),
  revoked/GOG/store-mismatch/trailing-bytes all refused.
- `Integrations.KeystoreBox`: AndroidKeyStore AES-256 GCM key
  (`setRandomizedEncryptionRequired(true)`), ciphertext-only prefs via
  VaultCrypto, `commit()` writes with failure surfaced, one-time legacy
  (pre-AAD `iv:ct`) read-and-reseal migration.
- `Integrations.StoreVault`: one slot/one blob per session, legacy field
  layout migrated once then deleted, any auth failure deletes the slot and
  reads signed-out, pending PKCE single blob (legacy pending rows, which lost
  the challenge, are cleared to force fresh sign-in).
- `DreamPlayWiring`: `storeVault/saveStoreSession/storeSession/logoutStore`
  (through StoreAuth's Keystore-only gate) and pinned-key verifiers
  `verifySignedProfile/verifySignedTree/verifySupplyChainManifest/
  manifestKeyFingerprint`. Activity call sites can now route through wiring;
  switching them is integrator's mechanical follow-up (not required for the
  vault to be correct, since Activity already uses the same StoreVault class).
- New planted tests `ManifestKeystoreTests` (21 checks) wired into `CoreTests`.

## Evidence (measured this run, JDK 17.0.21.1+2)

- Core + SignedFiles + new tests compile clean (`javac -encoding UTF-8`).
- Planted tests: **21 passed, 0 failed** — attacker-signed profile claiming the
  pinned keyId refused, unknown keyId refused, blank/garbage/attacker supply
  signatures refused, vault transplant/tamper/wrong-key/unknown-version/legacy
  refused, hostile-delimiter session roundtrip, PKCE challenge preserved.
- Publisher-side positive proof (`tools/ProvePins.java`, log in
  `evidence/prove-pins.log`): real private keys sign → pinned publics verify
  for profile envelope, signed tree (tamper detected), supply-chain digest,
  and EC component manifest (exact `ComponentManifest` domain bytes).
- `Integrations.java` + `DreamPlayWiring.java` compile against android-35
  `android.jar`. `GeneralComponents.java` could NOT be compile-checked here
  (generated `R`/commons-compress absent outside Gradle); its change is one
  string constant + comment — integrator's Gradle build is the gate.
- Both patches `git apply` cleanly onto pristine copies and reproduce the
  staging tree byte-for-byte. No `PRIVATE KEY` material in patches.

## NOT TESTED

- Real-device AndroidKeyStore behaviour (key generation, invalidation on
  lock-screen change, StrongBox absence) — no device in this lane.
- Full Gradle build / unit-test run (integrator).
- Ed25519 verify on API 33+ device; API <33 fail-closed path on device.
- Legacy-vault migration against a real installed prefs file (logic reviewed,
  JVM core tested; Android migration path untested).

## Key custody — action required before/with landing

Private keys are in `keys/*-private.pkcs8.pem` (0600) in this staging dir on
the VM. That is NOT a long-term home. Before the first signed release:
1. Move both PEMs into Nero's Secure Vault / offline encrypted backup
   (two copies, different media), verify fingerprints above after the move.
2. Delete the staging copies (`shred -u`), and never commit `keys/` — add
   `*.pem`/`keys/` to `.gitignore` if a signing workspace is ever created.
3. Never put private keys in GitHub Actions secrets for a public repo workflow
   that forks/PRs can influence; sign locally with `tools/SignManifest.java`.
   Losing a private key = rotate: new keyId + new pin in an app update, old
   manifests stop verifying (fail closed, by design).

## Hosting plan (within safeguards, nothing published now)

After legendary-delivery gates (licence/provenance/SBOM/secrets) and Nero's
publish decision: GitHub release `components-v1` on the DreamPlay repo with
flat `.tzst` assets + `manifest.json` + `manifest.json.sig` (EC-signed via
`tools/SignManifest.java component …`), matching the already-coded
`COMPONENT_RELEASE_BASE_URL`. Signed profiles/trees/supply digests (Ed25519)
ship wherever their feature ships; the app needs no key-hosting endpoint —
pins are in code, fingerprints published in release notes for out-of-band
comparison. No server, no account, no spend added by this lane.

## Bullet-10 note

Subscore was 0.25 ("Keystore-only required, no implementation wired"). After
landing: implementation exists, is AAD-bound/atomic, wired through
DreamPlayWiring, and planted-tested on JVM; remaining gap is real-device
verification only. Score change is the auditor's call, not claimed here.
