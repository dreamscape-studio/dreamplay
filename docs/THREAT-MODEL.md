# DreamPlay Threat Model

Status: founding document, pre-release. DreamPlay is proposed as open source
under GPL-3.0-or-later for original DreamPlay code, built on Winlator v11.3.0
(LGPL-2.1; exact `only`/`or-later` scope per file still to be audited) with
GameNative-style ease of use adopted as ideas, not as a base. Nothing in this
document is a claim that a control already exists or has been tested on a
device; every control below is a requirement for the single complete release,
and each must be evidenced before it is described as implemented.

## 1. What DreamPlay is, in security terms

DreamPlay runs other people's programs: Windows games and applications under
Wine/Box86/Box64/FEX, Linux programs under proot/Termux-style rootfs, mods,
community compatibility profiles, WASM plugins, store helpers, a streaming
client, and encrypted sync to storage the user owns. Almost every input is
therefore untrusted code or untrusted data. The security goal is not to make
untrusted games safe — that is impossible — but to (a) tell the user the
truth about that, (b) limit what a game, mod, plugin, profile, store helper,
or network peer can reach by default, (c) protect accounts, tokens, saves,
and the update channel, and (d) collect no telemetry.

## 2. Core truth: Wine is not a sandbox

- Wine is a compatibility layer, not a security boundary. A Windows program
  under Wine runs with the permissions of the DreamPlay process and can use
  whatever folders, devices, and network access its container is given. It
  must be treated as native untrusted code, exactly like running the same
  `.exe` on a PC.
- The same applies to Box86/Box64/FEX translation, proot (ptrace-based path
  rewriting is not isolation), and any Linux rootfs. None of these is a
  sandbox, and DreamPlay must never market them as one.
- Required user-facing wording, shown before first launch of any imported
  program and in the container settings: "Programs you run in DreamPlay are
  not sandboxed. Only run software you trust. A program can read and change
  anything inside its container and anything you share with it, and can use
  the network if you allow it."
- Default posture per container: its own private folder tree; no access to
  the user's photos, downloads, documents, or other containers; no shared
  folder unless the user explicitly adds one, per container, with a warning;
  network off or on per container with the state visible before launch;
  clipboard sharing off by default; microphone/camera never exposed to a
  container.
- A compromised or malicious game is assumed able to destroy its own
  container and exfiltrate anything inside it, including saves and any
  credentials typed into it. Mitigations are container snapshots/backup
  before first run and before mod/profile changes, and never typing store or
  DreamPlay-level credentials into a game window (see §5).

## 3. Assets

1. Store and game accounts, session tokens, refresh tokens, API keys.
2. Game saves, containers/prefixes, mods, and user-imported installers.
3. Sync encryption keys and paired-device keys.
4. The update channel: APK signing key, component packages (`.so`, drivers,
   runtimes), compatibility profiles, and their signing keys.
5. The user's device: storage, network position (LAN), battery/thermal
   safety, and other apps' data (protected by Android, and DreamPlay must
   not weaken that).
6. Privacy: library contents, play history, device model, IP address, logs.

## 4. Adversaries and abuse cases

- Malicious or compromised game/installer/mod (including a "repack" with
  malware, or a mod shipping DLLs/scripts).
- Malicious compatibility profile or plugin author.
- Malicious or compromised store-helper endpoint, or a fake store login page.
- Network attacker on the same LAN or Wi-Fi; malicious streaming host or
  client; malicious sync server (honest-but-curious or fully hostile).
- Compromised download mirror, CDN, or build machine; typosquatted component
  package; rollback to a known-vulnerable component version.
- Another app on the device probing exported components, intents, files, or
  the streaming port.
- The user being tricked: fake "performance" profiles, package-name tricks
  that impersonate benchmarks or other games (banned outright), prompts that
  train the user to approve everything.

Out of scope / refused by design: DRM circumvention, anti-cheat bypass or
concealment, pirated games, closed-source components, impersonating official
store clients where excluded (Nile/Amazon direct, Steam Cloud direct,
official Epic path, Steam ARM64 as a dependency), GeForce NOW/Xbox
integration, Sentry or any default tracking, alternative Xclipse drivers,
and storing store passwords. See `SOURCES.md` for the full exclusion list.

## 5. Accounts and tokens

- DreamPlay has no central account and no DreamPlay server. There is nothing
  to breach centrally and no password for DreamPlay itself.
- Store passwords are never requested, typed into DreamPlay UI, or stored.
  Where a store flow is supported at all (GOG offline import first; gogdl;
  Legendary for Epic-owned games with an explicit warning and an immediate
  stop switch; Steam Web API library display only with the user's own key),
  authentication happens through the store's own mechanism, and only the
  resulting token is kept.
- Tokens, API keys, and sync keys are stored only in Android Keystore-backed
  storage (hardware-backed where available; StrongBox availability is
  device-dependent and NOT VERIFIED on the OPPO A74), wrapped per purpose,
  never in plain files, preferences, logs, crash reports, screenshots,
  backups, or exported profiles. Export/import of settings must strip
  secrets and say so.
- Each token is scoped to one store/purpose, shown in a "connected accounts"
  screen with last-used time, and revocable locally in one tap (delete token
  + instructions to revoke at the store). Token invalidation on lock-screen
  change is handled as a re-login event, not a crash or silent fallback to
  plaintext.
- Unofficial store helpers (Legendary, gogdl) carry account and breakage
  risk: they can stop working or, in the worst case, put an account at risk
  if a store changes policy. This warning is shown before connecting, the
  feature can be disabled globally, and a kill switch ships in signed
  metadata so a broken or dangerous helper path can be turned off without an
  app update.
- No credential is ever entered on behalf of the user by automation, tests,
  or support. Test procedures stop at the login screen unless the account
  owner types their own password themselves (see `ACCEPTANCE.md`).

## 6. Container and plugin isolation

- One container per game by default; deleting a game never deletes another
  game's saves. Containers cannot see each other's files.
- Mods are data-only by default: staged in a separate layer, never modifying
  the original game files, with declared conflicts, load order, and one-tap
  purge/rollback. A mod containing executables, DLLs, or scripts is treated
  as untrusted code: blocked by default, and only runnable after an explicit
  per-mod warning that it runs with container permissions.
- Community compatibility profiles are declarative data only (engine,
  graphics backend, resolution, whitelisted verbs/overrides). No community
  shell/Python/script execution, no arbitrary downloads, no arbitrary DLL
  injection. Profiles are signed, verified before parsing, versioned, and
  instantly revertible to the last known-good configuration.
- WASM plugins (Extism/Chicory-style) run deny-by-default inside an Android
  isolated process (`isolatedProcess`, no app permissions, no access to app
  files), with declared capabilities, CPU-time and memory limits, and no
  network or filesystem access unless the user grants it per plugin.
  Revocation is immediate and does not require restarting the game library.
- Android surface hardening: no exported components without a reason and a
  permission check; deep links and file-open intents validate type and
  origin; imported archives are extracted with path-traversal (zip-slip)
  protection, size/count limits, and no execution of extracted content
  without the container warning; `allowBackup` and cleartext traffic are
  off; network security config requires TLS for store/sync/update traffic.

## 7. Streaming: PIN and LAN only

- Streaming (Moonlight client; Sunshine on the user's own PC as an optional
  companion) is LAN/VPN-only by default. No UPnP port opening, no public
  relay, no DreamPlay-operated server.
- Pairing requires a short-lived PIN shown on the host and typed on the
  client (or the reverse), with rate limiting, expiry, and a paired-device
  list the user can revoke. Unpaired devices get nothing, not even library
  metadata.
- The user must understand that a paired client with input enabled controls
  the host. Input can be disabled per session, and an emergency input-stop
  is always reachable. Streaming sessions are visibly indicated on the host.
- Steam Remote Play/Link, if referenced at all, is an external shortcut
  only; GeForce NOW and Xbox Cloud are excluded as integrations.

## 8. Sync and saves

- Local encrypted snapshot before any sync; encryption happens on-device
  (age/libsodium-class primitives, keys wrapped by Android Keystore) so any
  server — the user's WebDAV/Nextcloud, S3-compatible storage, Syncthing
  folder, or rclone target — only ever sees ciphertext.
- Conflicts are never resolved silently: both dated versions are kept and
  the user chooses. No silent overwrite, ever.
- Key loss means save loss; recovery-key export is offered at setup with a
  plain-language warning, and the recovery material is never uploaded.
- Sync tokens are revocable, scoped, TLS-only, and stored as in §5.

## 9. Updates, signing, and rollback

- The APK, every downloadable component (Wine/Box64/FEX builds, DXVK-Sarek/
  legacy, Mesa/Turnip/PanVK packages, runtimes), and every compatibility
  profile are signed; hashes and signatures are verified before parsing or
  loading, never after. A component without a verifiable signature, hash,
  SBOM entry, and licence record does not ship and does not load.
- Update metadata follows a TUF-style model in simplified form: signed,
  expiring metadata, role separation, threshold signing for root where
  feasible, and protection against malicious rollback to vulnerable
  versions — while still allowing a legitimate, signed, user-visible
  rollback to the last known-good component/profile when an update breaks a
  game. "Rollback" as an attack (silent downgrade) is blocked; "rollback"
  as recovery (explicit, signed, logged) is a feature.
- minisign/Ed25519-style detached signatures are the baseline for profiles
  and components (offline verification, no network dependency). Sigstore/
  cosign may be used optionally in CI for provenance; it is never a runtime
  dependency and never phones home from the user's device.
- A failed component update rolls back automatically; a crash loop after an
  update triggers fallback to the previous signed version and a comprehensible
  message, not a silent retry loop. No silent update may break a working
  game without a recovery path.
- Reproducible builds are a release gate (F-Droid-style); if any part cannot
  yet be reproduced, that gap is published and reproducibility is not claimed
  for it. SLSA provenance is claimed only at the level actually evidenced.
- Build/release keys are offline or hardware-protected, with a documented
  rotation and revocation procedure. Key compromise response: revoke,
  re-sign, publish notice, ship kill-switch metadata.

## 10. Privacy: no tracking

- No analytics, no advertising SDKs, no Sentry, no device identifiers, no
  play-history reporting, no "anonymous usage statistics" by default or by
  dark pattern. GameNative-style launch analytics are explicitly removed,
  not inherited.
- Logs and crash reports stay on the device. Developer mode provides local,
  redacted logs (paths, account names, tokens, and IPs scrubbed), local
  OpenTelemetry-style traces with exporters off, and a user-initiated export
  bundle the user can inspect before sharing. Optional manual sending to a
  user-run GlitchTip instance is the only crash-report path, and it is off
  unless the user configures it.
- Store/library queries go only to the store the user connected, with the
  user's own credentials/key. ProtonDB data, if used, is bundled or fetched
  as data under its ODbL terms with attribution; no per-user reporting back.
- Permissions are minimal and explained at point of use. No contacts,
  location, SMS, or broad storage access. Package-name impersonation tricks
  are banned.

## 11. Device safety

- Thermal/battery guardrails: HUD and diagnostics surface temperature and
  battery drain; DreamPlay suggests resolution/FPS reductions before thermal
  throttling and warns on abnormal heat or rapid drain. Testing stops on
  system thermal warnings (see `ACCEPTANCE.md`).
- Downloads are size-capped, resumable, hash-verified, and never executed
  from a download location without the container flow. Storage use per
  container/component is visible and reclaimable.

## 12. Residual risks, stated plainly

- A trusted game can still be compromised upstream; container isolation
  limits blast radius but cannot make it safe.
- Unofficial store helpers may break or create account risk; the kill switch
  and warnings reduce, not remove, this.
- Turnip/PanVK driver packages are native code with GPU access; they are
  signed and sandboxed by Android's process model only. Stock-driver
  fallback is mandatory, and Xclipse devices use the stock Vulkan driver
  only.
- Anti-cheat and DRM titles may refuse to run or may treat graphics-layer
  translation as tampering; DreamPlay will not bypass or hide from them, and
  multiplayer use of translation layers carries account risk that must be
  disclosed per title where known.

## 13. Verification requirements

Each control above needs evidence before release: a test that fails when the
control is removed (planted-bug check), a non-executor review, and, for
device-dependent claims (Keystore/StrongBox, thermal APIs, Turnip on Adreno
610), a real-device result on the OPPO A74 or an explicit NOT VERIFIED /
BLOCKED label. Documentary closure is not progress.
