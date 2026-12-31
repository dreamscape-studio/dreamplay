# DreamPlay integrations — Android form (E2, 2026-12-30)

Each staging integration proof (`dreamplay-staging/integrations/`, 15/15
Node tests) now has an Android form in
`app/app/src/main/java/com/dreamscape/dreamplay/Integrations.java`, wired
into the Pro screens. Status per integration, honestly split:

| Integration | Android form in this build | Blocker / NOT TESTED |
|---|---|---|
| WASM plugins | Manifest import + validation, deny-by-default capability grants persisted per plugin, quota self-check (`WasmPluginPolicy`). Never-grantable capabilities shown as denied. | **Execution BLOCKED**: no WASM runtime is bundled. Vendoring an isolated runtime (own process, deny-by-default imports, fuel/memory quotas — e.g. Chicory-class) needs a pinned licence + dependency lockfile + real-device tests. Until then plugins cannot run and the UI says so. |
| Encrypted sync | AES-256-GCM + PBKDF2 (`EncryptedSync`) export/import via file picker; HTTPS push/pull to the user's own server (plain HTTP only on the user's LAN); 409/conflict surfaced with explicit resolution, never silent overwrite. Server holds ciphertext only. | NOT TESTED against a real user server (needs Nero's server/account). Transport contract: `PUT` with `If-Match: "rev-<n>"`, `GET` returns envelope JSON. |
| Own-device streaming | Host config validation (private/local addresses only, cloud rejected), codec/bitrate warnings for weak devices, PIN/HMAC pairing attempt over TCP (`DREAMPLAY-PAIR/1` challenge/proof), PIN never stored. | **Video decode BLOCKED**: no Sunshine/Moonlight-class client bundled (GPL-3.0 component + MediaCodec decode + input injection need real-device testing on the A74 and a real host PC). Pairing proves reachability only. |
| GOG offline import | `goggame-<id>.info` parsing with gameId/filename match, play-task path-traversal rejection, installer-set validation (`setup_*.exe` + sequential `.bin` parts). Executes nothing, no account. | Downloading from GOG with an account is out of scope by policy (offline import only). Real GOG installer install NOT TESTED on device. |
| Component updater | HTTPS download to staging, SHA-256 verification via `SupplyChain` (mismatch deletes the file and blocks, no silent retry), `ComponentUpdates` plan validation (device rules bind: modern DXVK/VKD3D refused on Adreno 610), install keeping previous file + version, rollback. | No production update server/manifest signing key yet: the user supplies URL + expected hash. Ed25519 manifest signing exists for profiles (`SignedProfile`); a hosted signed component manifest needs Nero's key custody decision. |

Secrets: the Steam Web API key and the profile-signing private key are
stored encrypted with an Android Keystore AES-GCM key
(`Integrations.KeystoreBox`), never in plain preferences. Store
passwords are never asked for or stored (`StorePolicy`).
