# DreamPlay L — per-user store sign-in (2026-12-30)

Every user signs in with **their own** store account. DreamPlay never asks
for, receives, stores, or logs a store password: there is no password field
and no password grant, and credential payloads carrying password-like keys
are rejected in code (`core/StoreAuth.java`, planted tests in
`StoreAuthTests`). Tokens live only in Android Keystore-encrypted storage
(`Integrations.StoreVault` over `KeystoreBox`, AES-GCM under an Android
Keystore key); plain preferences/files/logs/clipboard are rejected at the
vault boundary, and session/callback/PKCE `toString` plus `logSafe` are
redacted by construction.

## Routes

| Store | Route | Official? | What DreamPlay gets |
|---|---|---|---|
| Steam | Official OpenID sign-in in the **system browser** (`steamcommunity.com/openid/login`, return `dreamplay://auth/steam`), assertion verified with Steam (`check_authentication`); owned-library display with the user's own Steam Web API key | Yes | SteamID64 only. No token. Display only — no download, launch, or save sync (`StorePolicy`) |
| Epic | OAuth 2.0 authorization-code + **PKCE S256** in the system browser, state + nonce, 10-minute flow expiry, token exchange over HTTPS with no client secret | **No** — third-party Epic library access is unofficial | Revocable access/refresh token in Keystore. Only after the user acknowledges the unofficial-route warning, only while the kill switch is off, and only with a client id registered for DreamPlay — impersonating Epic's launcher client is refused, so sign-in stays disabled until registration exists |
| GOG | **No sign-in.** GOG offers no official third-party library OAuth for this use | — | Nothing. Offline DRM-free installers the user downloaded from GOG themselves, imported as files |

Device-code flow is implemented and tested in core
(`validateDeviceCode`/`devicePollDecision`: HTTPS verification URI, expiry,
`slow_down` backoff, terminal errors) for any store that officially offers
it; none of Steam/Epic/GOG is wired to it today, and no unofficial
device-code endpoint is invented.

## Callback safety

`dreamplay://auth/<store>` only; wrong scheme/host, state mismatch, expired
flow, error responses, implicit-flow tokens in the fragment, tokens in the
query, and password material are all rejected (planted tests). Steam
claimed IDs must match `steamcommunity.com/openid/id/7656119…` after Steam
verifies the assertion.

## Logout / revoke / expiry

- Steam: deletes SteamID + saved API key on device; no token was issued.
- Epic: revokes the token with Epic (`/epic/oauth/v2/revoke`) and deletes
  it locally regardless of the network result; expired or kill-switched
  sessions are unusable and can be deleted from the Stores screen.
- GOG: nothing to sign out of; imported games stay.

## NOT TESTED

Real Steam/Epic accounts in users' own hands (by design — no account was
used here); Epic token exchange/revocation against the live service (needs
the registered client id); browser return on a real device (OPPO A74 gate
is last, per Nero). Core logic: planted tests pass (see DREAMPLAY.md count).
