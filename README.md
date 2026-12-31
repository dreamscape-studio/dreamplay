<p align="center"><img src="docs/assets/dreamplay-readme-banner.png" width="100%" alt="DreamPlay banner: 1130 joint tests, pre-push gate PASS 0 fail / 34 warn, 18 screens, device status NOT TESTED" /></p>

<!-- Banner source: docs/assets/dreamplay-readme-banner.svg (1280x400); social preview: docs/assets/dreamplay-social-preview.png (1280x640). Numbers on the banner are the measured facts in the table below; regenerate both together. -->

# DreamPlay

**Play the Windows and Linux games you already own, on your Android phone —
with honest setup, honest limits, and no fake promises.**

DreamPlay is an Android compatibility layer front-end built around one idea:
the app should tell you the truth about your device. It probes your GPU,
Vulkan version, RAM, temperature and battery, then chooses a graphics path
your hardware can actually run — and refuses, with a plain-language reason,
the paths it cannot.

> **Status: v1.2.0 staging build.** DreamPlay ships as one complete
> version, not stages or trials. Anything not yet evidenced on a real
> device is labelled **NOT TESTED** in the release notes. Strength labels
> (unit / matrix / emulator / real-device / NOT RUN) are never collapsed
> into "verified". Phone testing is the last step and has not happened yet
> for this build.

## Measured build facts (v1.2.0)

Every number below is a measured value for this build, not a target.

| Item | Measured value |
|---|---|
| Joint tests | 1130 |
| Core tests | 595 |
| Screens | 18 (14 functional + Mods/Plugins/Streaming/Sync under Pro) |
| Pre-push gate | PASS — 0 fail / 34 warn |
| Integration commits | parent `0ef08b6`, app `8b7fda5` |
| GOG support | GOG offline only |
| Component downloads | Signed component manifest, fail-closed |
| In-app help (English) | 155 keys |
| Acceptance progress | 38.3% partial credit; 0/10 bullets fully met, 0/41 boxes (subscores reviewed and unchanged, remeasured 2026-12-31 at parent `ba8e25e`, app `afbc75c`; wiring cap no longer binds via dedupe, device NOT TESTED) |
| SBOM licence audit | 44 components: 30 verified-spdx / 14 partial-not-verified (lane AF1); strict SBOM gate FAIL |
| Competitor rescore | 47.2/100 |
| Real-device testing | NOT TESTED |
| Dino Storm on device | NOT TESTED |

The pre-push gate result is stated as measured: **PASS, 0 fail / 34 warn**.
The 34 warnings stand as recorded; a pass with warnings is not described
here as warning-free. APK size and hash are omitted from this refresh
until a rebuild of the integrated tree is verified; no earlier APK size
or hash is asserted for the integrated tree.

Integration commits `0ef08b6` (parent) and `8b7fda5` (app) merged the
compat2, diag, input, stream and mods lanes plus dedupe and
`LinuxSurfacePolicy` into one tree, deleted 8 dropped installables, and
added a root `.gitignore`. The dedupe duplicates were later archived
(app `afbc75c`, parent `1ef21c7`; unique PerfHud relocated to core,
dex inventory 84 to 79) rather than given a second user path. The
remaining compat2/diag/input/stream/mods packages and
`LinuxSurfacePolicy` are imported by the top-level product files
(compat2 1, diag 2, input 1, stream 2, mods 1, LinuxSurfacePolicy 1;
unwired=[], wiring_cap_binds=false). Import counts are structural
evidence only: no functional or in-product behaviour is claimed for
them from imports, and device testing remains NOT TESTED.

Two honesty labels on the scores above. Acceptance 38.3% is partial
credit under the lane AM2 rubric, remeasured 2026-12-31 at parent
`ba8e25e` / app `afbc75c` (`tools/rescore.py`, rc=0): the human
subscores were reviewed against the three commits since the previous
snapshot (dedupe commit 2, fixture splice, EK2 gate — tools/gates
only, app tree unchanged) and none moves under the frozen rubric, so
the percentage is unchanged, with 0/10 bullets fully
met as written and 0/41 boxes. The wiring cap no longer binds via
dedupe — the sole unwired package was archived — but the rubric
ceiling of 0.50 per subscore remains until a bullet is demonstrated
as written and device-proven, so the measured acceptance does not
move. The competitor rescore is 47.2/100; DreamPlay does not lead
that table and no superlative claim is made for it.

## What it does

- **Owned-games library** — local Windows/Linux titles plus GOG offline
  imports in one searchable library. GOG offline only: offline
  installer / installed-game import, no account sign-in route. Non-owned
  entries are refused, not displayed.
- **Auto Setup with reasons** — recognises the game, probes the device,
  picks a preset (Box64/FEX, graphics path, resolution, FPS cap) and
  explains *why* in plain language, then self-tests. No silent tweaks.
- **Honest graphics rules** — hard, device-based rules (below). Asking for
  an impossible path is refused with a reason, never silently downgraded.
- **Repair, not guesswork** — diagnostics classify Wine/DXVK/JNI logs
  (missing DLL, Vulkan, memory, network/login, thermal…) into one plain
  fix plus an ordered fallback chain, with last-good-profile rollback that
  never silently overwrites your working setup.
- **Controls that adapt** — touch, gamepad and keyboard profiles with
  swap-never-lose remapping and accessibility options (scale, opacity,
  one-handed mirror, sticky keys, deadzone).
- **Measured performance** — FPS, frame time, 1% low, p95, temperature and
  battery drain measured on *your* device. Unmeasured games say so.
  Degrade suggestions are suggested, never auto-applied.
- **Signed, data-only compat profiles** — profiles are declarative JSON,
  Ed25519-verified before parsing. A profile can never contain a command
  line, DLL override, script or path; executable-shaped fields are
  rejected by name at any nesting level, even in a validly signed profile.
- **Reversible mods** — data files only (allowlisted extensions;
  executables/scripts rejected), conflict and dependency planning,
  rollback/purge plans.
- **Deny-by-default plugins** — WASM plugins get no capabilities unless
  granted; process, native code and credentials are never grantable.
- **Encrypted sync** — AES-256-GCM with PBKDF2-HMAC-SHA256; if both sides
  changed, the conflict is shown and resolved only by your explicit choice.
- **Verified components** — component downloads require a signed
  component manifest, fail-closed: the manifest signature is verified
  before parsing against a pinned key, and with no key pinned downloads
  stay closed. Each file downloads to a temporary part file, is
  size- and SHA-256-verified, and only then replaces the installed
  component; a failed check leaves the previous version untouched.
  Turnip/WineD3D downloads are disabled and fall back to file install.
  Rollback stays available; downgrade only via rollback.
- **In-app help** — English onboarding/help copy of 155 keys covering
  first run, adding a local game, store sign-in safety, the Dino Storm
  gate, Java/JNI troubleshooting, thermal/battery guidance and
  accessibility.
- **No telemetry, ever** — developer mode changes log visibility only
  (with redaction on ingest); it cannot weaken any safety guard.

## Honest device limits

Reference device for the first gate: **OPPO A74 4G — Snapdragon 662 /
Adreno 610 / 6 GB RAM / Android 13**. This device has **not** been used to
test the v1.2.0 build yet; phone testing is the last step.

- **Adreno 610 (all Adreno 6xx): no DirectX 12, no VKD3D, no modern DXVK**
  — even if a probe claims Vulkan 1.3. DX9/DX11 → DXVK-Sarek (or legacy);
  DirectDraw → WineD3D.
- Modern DXVK needs Vulkan 1.3+ **and** Adreno 730+ / Mali-G710+ /
  Xclipse 920+. Unknown GPUs are never assumed modern.
- DX12 (VKD3D) needs a strong device: modern DXVK + Vulkan 1.3+ + 8 GB RAM.
- No Vulkan → WineD3D. Heat (≥ 45 °C) or battery < 15% unplugged demotes a
  strong device to weak behaviour for path choice.
- Windows Java/JNI support is **NOT TESTED** on a real device for this
  build. No project guarantees it; neither do we.

## Stores — what is and isn't supported

| Store | Support |
|---|---|
| GOG | GOG offline only — offline installer / installed-game import |
| Epic | Unofficial helper behind an explicit warning + acknowledgement gate + kill switch |
| Steam | Official Web API **display only**, with your own API key. No Steam Cloud, no embedded key |
| Amazon / Nile | Not supported |
| Store passwords | **Never stored, never asked for** |

You bring games you legally own. DreamPlay does not provide games, bypass
DRM or anti-cheat, automate gameplay, or modify game clients. If a game or
its anti-cheat objects to the translation layer, that is a result, not
something to work around.

> ⚠️ **Wine is not a sandbox.** A Windows program you run can access what
> the container can access. Only run installers and mods from sources you
> trust. This warning also appears in-app at import and at the mod gate.

## Architecture

Engine/platform split: the decision logic is a pure-Java core
(`com.dreamscape.dreamplay.core`) with **zero Android dependencies and zero
external libraries** — the Android layer supplies probe values, the core
decides. That keeps the rules testable on a desktop JVM and identical
across devices.

```
app/           Android app (Gradle); DreamPlay core logic and tests live
               under app/app/src/main/java/com/dreamscape/dreamplay/core
               and app/app/src/test (pure Java, no Android, no deps)
docs/          Acceptance criteria, licence resolution, SBOM, threat model
docs/assets/   README banner + social preview (PNG + SVG, navy-gold)
DREAMPLAY.md   Build commands, layer summary and honest status
LICENSE        LGPL-2.1 text (see Licence section for scope)
```

## Build & test

```sh
# Android release build (Android SDK 35, NDK 24.0.8215888,
# CMake 3.22.1, JDK 17, Gradle 8.7+; signing via DREAMPLAY_KEYSTORE
# environment variables, key outside the repo)
cd app && gradle assembleRelease

# Core logic tests (595 core tests, 1130 joint lane tests, pure Java)
javac -encoding UTF-8 -d /tmp/dp-test $(find app/app/src/main/java/com/dreamscape/dreamplay/core app/app/src/test/java -name '*.java')
java -cp /tmp/dp-test com.dreamscape.dreamplay.core.CoreTests
```

Joint tests for the integrated tree: 1130. APK size and hash are omitted
until a rebuild of the integrated tree is verified; no earlier APK size
or hash is asserted for the integrated tree.

Tests are plain `main` runners (no JUnit): one PASS/FAIL line per check,
non-zero exit on failure, including planted cases that **must be
rejected** — executable profile fields (even validly signed), DX12/modern
DXVK on Adreno 610, non-owned library entries, tampered signed payloads,
executable mod files, public/cloud streaming hosts, tampered sync
ciphertext, and extra/tampered supply-chain bundle files. A gate that
cannot fail is not a gate.

## Security contract

- Compat profiles are **data, never code**; strict whitelist schema.
- Signed profiles verified (Ed25519) **before** parsing; signing never
  widens the schema.
- Mods are data files only. Plugins deny-by-default with a never-grantable
  capability set. Streaming is your-own-device only (private/local
  addresses; public/cloud hosts rejected; pairing PIN never stored).
- Sync conflicts surfaced, never silently overwritten.
- No telemetry in any mode. See `docs/THREAT-MODEL.md`.
- Component downloads: signed component manifest, fail-closed (signature
  verified before parsing; no pinned key means downloads stay closed).
- Measured pre-push gate: **PASS, 0 fail / 34 warn**. The warnings stand
  as recorded and are not hidden by the pass.

## Licence & third-party components

The `LICENSE` file at the repository root is the GNU Lesser General
Public License version 2.1 (LGPL-2.1) text, inherited with the Winlator
base DreamPlay builds on; whether that grant is LGPL-2.1-only or
LGPL-2.1-or-later is **NOT VERIFIED** at the pinned upstream commits, so
it is shipped as LGPL-2.1 as-is and no wider grant is claimed. No final
licence statement for DreamPlay's own added code is asserted in this
document — that decision is still open.

DreamPlay also builds on open-source components including Wine, Box64,
FEX, DXVK, VKD3D, Mesa/Turnip and WineD3D, each under its own licence
(LGPL-2.1-or-later, MIT, Zlib and others). Every shipped binary must have
provenance: rebuilt from a pinned upstream tag or hash-matched to an
upstream release, with corresponding source archived and notices included
(`docs/THIRD_PARTY_NOTICES.md`, SBOM in `docs/`). **A component whose
provenance is NOT VERIFIED does not ship** — see
`docs/LICENSE-RESOLUTION.md` for the per-component verdicts.

Current licence-audit status (lane AF1, 2026-12-30): of 44 SBOM
components, 30 are verified-spdx and 14 remain partial-not-verified
(including wine-gecko, wine-mono and the Winlator/Vortek/Gladio
only-or-later scope). The SBOM checker passes with warnings
(fails=0, warns=17) and its `--strict` mode **FAILs** — those 17
warnings are release-blocking, not cosmetic. Licence verification is
also not provenance or corresponding-source verification; those gates
stand separately.

DreamPlay is not affiliated with Valve, Epic Games, GOG, Microsoft, or any
game publisher. All trademarks belong to their owners.

## Bug reports

Include device model, GPU, Android version, DreamPlay version, the game
and preset, and a **redacted** log (remove account names, tokens, paths,
IPs). Never post passwords — nobody from this project will ever ask for
yours.

## Credits

DreamScape Studio. Built on the work of the Wine, Box64, FEX, DXVK,
vkd3d-proton and Mesa projects — thank you.

## Attribution

DreamPlay builds on Winlator (LGPL-2.1) and other open-source components listed in docs/THIRD_PARTY_NOTICES.md and the shipped SBOM. Winlator is a trademark of its respective owner; DreamPlay is not affiliated with or endorsed by Winlator.
