# Third-Party Notices — DreamPlay

Status: founding template with the candidate component set from the two
founding studies (`DREAMPLAY-EXPANDED-STUDY.md`, 33 base sources;
`DREAMPLAY-LEGENDARY-EXPANSION-STUDY.md`, 62 expansion sources). DreamPlay's
own code is proposed as GPL-3.0-or-later. Every third-party component keeps
its own licence, notices, and corresponding source.

**How to read this file.** "Verdict" is one of:

- **Code** — candidate to bundle/link/execute, only after the exact version,
  `only`/`or-later` scope, source archive, hashes, and SBOM entry are
  verified (see `SBOM-template.md`). A candidate is not yet a shipped
  component.
- **Idea-only** — design/UX/protocol lessons adopted in original DreamPlay
  code; no code, assets, or text copied.
- **Excluded** — must not be bundled, linked, executed, or depended on.
  Listed here so the exclusion is auditable, not accidental.

Licences below are as recorded in the founding studies on 2026-12-30.
`NOT VERIFIED` means the exact licence or its `only`/`or-later` scope was not
confirmed and blocks code use until audited. Per release, this file is
regenerated from the SBOM; shipped components additionally get their full
licence texts in `LICENSES/` and copyright lines copied verbatim from
upstream.

## Template entry (copy per shipped component)

```text
## <Component name> <version>+<commit>
Copyright: <holders, verbatim from upstream>
Licence: <exact SPDX expression>
Source: <canonical URL>; archived corresponding source: <location> (SHA-256 <hash>)
Binaries: <paths> (SHA-256 <hashes>)
Modifications by DreamPlay: <patches with reasons, or "none">
Full licence text: LICENSES/<file>
```

## Base and runtime

| Component | Licence (per studies) | Verdict | Notes |
|---|---|---|---|
| Winlator v11.3.0 (base) | LGPL-2.1; some branches carry original MIT notices; `only`/`or-later` and per-file scope NOT VERIFIED | Code | The base. LGPL permits conversion of a copy to GPL; notices + corresponding source mandatory. Audit submodules/binaries before any release. |
| Wine / WineD3D | LGPL-2.1-or-later | Code | Core Windows API + DirectDraw/D3D path. Wine is not a sandbox (see `THREAT-MODEL.md`). |
| Proton | BSD-3-Clause core; mixed bundle, Steam parts proprietary | Idea-only | Selected patch ideas only; Steam/Steamworks/closed parts excluded. |
| Box86 | MIT | Code | x86 32-bit → ARM; candidate for old/Java 32-bit titles. |
| Box64 | MIT | Code | x86-64 → ARM64; 32-bit via Box86/Box32/WoW64. Core translator. |
| FEX / FEXCore | MIT (sub-dependencies via SBOM) | Code | Alternative for stronger devices/Linux path; Android/A74 fit NOT VERIFIED. Alternative, not stacked with Box64. |
| ARM64EC / WoW64 | Follows implementation (Wine/FEX/Box64) | Code | WoW64 important for 32-bit in 64-bit; ARM64EC future/complex. |
| glibc | LGPL-2.1-or-later (mostly) | Code | Ready component with source; size/complexity cost. |
| musl | MIT | Code | Clean alternative; limited binary compatibility. |
| Wine Mono / Gecko | Mixed / MPL (mostly) | Code (optional) | Only when needed; MPL files stay MPL with source/notices. |
| OpenJDK | GPL-2.0-only WITH Classpath-exception-2.0 (mostly) | Code (conditional) | Only if a lawful Java path is proven; audit exact build. |
| Oracle JRE/JDK | Proprietary/restricted | Excluded | Never bundled. |
| PRoot / proot | GPL-2.0-or-later originally; some forks `only` | Code (conditional) | `only` forks are incompatible with a GPL-3.0 combined work. Not a security boundary. |
| proot-distro | GPL-3.0 | Code (later/conditional) | Heavy rootfs. |
| Termux | GPL-3.0-only + exceptions | Idea-only / Code (components) | Linux ARM64 ideas/components; Android process-killing limits apply. |
| Termux:X11 / Lorie | GPL-3.0; `only`/`or-later` NOT VERIFIED | Code (conditional) | X server if needed. |
| X11/Xorg libraries | Mostly MIT/X11-style with exceptions | Code | Per-file SBOM entries required. |
| Andronix scripts | Scripts MIT; app closed | Code (scripts only) | With SHA-256 pinning; closed app/Modded OS excluded. |
| UserLAnd | Conflicting licence, NOT VERIFIED | Excluded (code) | Distribution ideas only; no code. |

## Graphics

| Component | Licence | Verdict | Notes |
|---|---|---|---|
| DXVK-Sarek | zlib | Code | D3D3–11 on Vulkan 1.1/1.2; key candidate for DX9/11 on Adreno 610. |
| DXVK legacy 1.10.3 | zlib | Code | Vulkan 1.1 alternative after extension checks. |
| DXVK (current, 3.x) | zlib | Excluded (for Adreno 610) | Needs Vulkan 1.4-era; may serve stronger devices only if separately verified. |
| VKD3D / VKD3D-Proton | LGPL-2.1 (mostly); `only`/`or-later` to audit | Excluded (practically, on 610) | DX12→Vulkan; stronger devices only, gameplay-measured. |
| CNC-DDraw | MIT | Code (optional) | DirectDraw 2D if a title actually uses it. |
| DDrawCompat | 0BSD (recent) | Idea-only | Does not translate API to Android. |
| dgVoodoo2 | Proprietary | Excluded | Fully. |
| GL4ES | MIT | Code | Legacy OpenGL → GLES candidate. |
| ANGLE | BSD-3-Clause (core) | Code (optional) | GLES→Vulkan etc. |
| Mesa / Turnip / Zink | Mostly MIT, per-file exceptions | Code | Turnip Vulkan for Adreno, Zink OpenGL→Vulkan; signed per-GPU packages, stock fallback mandatory; Adreno 610 stability NOT VERIFIED. |
| Mali PanVK (community builds) | Mesa MIT; community build NOT VERIFIED | Code (conditional) | Only pinned, signed, device-tested packages. |
| libadrenotools | BSD-2-Clause | Code | Load custom Turnip without root; OPPO/ColorOS fit NOT VERIFIED. |
| VirGL / Venus | MIT (core) | Idea-only | Virtual GPU fallback idea. |
| Vortek / Wrapper / Gladio | NOT VERIFIED per part | Excluded (until audited) | No use before source/licence audit; Vortek unnecessary for Adreno. |
| Xclipse alternative driver | Samsung/AMD proprietary; no proven Mesa alternative | Excluded | Stock Vulkan profile only; no leaked drivers. |
| Qualcomm proprietary driver | Proprietary | Excluded | Never bundled; device's own driver only. |

## Display, input, audio

| Component | Licence | Verdict | Notes |
|---|---|---|---|
| Wayland / Weston | MIT Expat | Idea-only | Future path, not the fastest. |
| Gamescope | BSD-2-Clause core, other parts vary | Idea-only | Android/Adreno 610 NOT VERIFIED. |
| PulseAudio | LGPL-2.1-or-later core, with dependencies | Code (careful) | Audio candidate; licence care required. |
| PipeWire | MIT core, LGPL/GPL parts | Code (later alternative) | Per-part audit. |
| Oboe / AAudio | Apache-2.0 | Code | Android audio candidate. |
| SDL3 | zlib | Code | Gamepad/touch/hotplug candidate. |
| Android GameActivity / Input APIs | Mostly Apache-2.0 (exact terms NOT VERIFIED in studies) | Code | Surface/IME/input; merge with Winlator activity untested. |
| Android ADPF / Game Mode / Thermal APIs | System APIs | Code | Thermal/performance; A74/ColorOS support NOT VERIFIED, may return NaN; fallback required. |
| Android Accessibility (TalkBack/Switch Access) | System APIs/guidance | Code | Menus/settings covered; game surface itself is not readable. |
| MangoHud | MIT | Idea-only | Native lightweight HUD/CSV/percentiles; Linux layer excluded. |
| GOverlay | GPL-3.0 | Idea-only | Visual presets/log viewer, rebuilt originally. |
| Input Remapper | GPL-3.0 | Idea-only | Remapping/combos; evdev excluded. |
| AntiMicroX | GPL-3.0 | Idea-only | Profiles/groups; scripts excluded; weak maintenance. |

## Library, stores, saves

| Component | Licence | Verdict | Notes |
|---|---|---|---|
| GameNative | GPL-3.0 + third-party/closed components | Idea-only (code only if audited) | Store UX/known-config ideas; telemetry and closed parts (e.g. libredirect.so) excluded; not the base. Community config licence NOT VERIFIED. |
| Heroic Games Launcher | GPL-3.0; `only`/`or-later` NOT VERIFIED | Idea-only / Code (selected) | Library/store-helper/cloud-save patterns; unofficial helpers may break. |
| Legendary | GPL-3.0; `only`/`or-later` NOT VERIFIED | Code (conditional, warned) | Epic-owned games only; no DRM/EOS bypass; kill switch required. |
| gogdl | GPL-3.0 | Code | GOG download/verify/save; encrypted token only. |
| GOG offline installers / docs | DRM-free owned installers; SDK is for the game's developer | Code (import path) | Import owned offline installers first; personal account never shared. |
| Lutris | GPL-3.0 | Idea-only | Runners/recipes patterns. |
| Lutris installers (scripts) | No declared licence for scripts | Excluded (copying) | Schema only; original declarative recipes; no copied scripts, no executable community tasks. |
| Bottles | GPL-3.0-only | Idea-only | Prefix/snapshot patterns; no Microsoft files. Note: `-only` code cannot be merged into GPL-3.0-or-later parts. |
| Playnite | MIT | Idea-only / Code (selected MIT) | Library/metadata patterns. |
| Steam Web API | Valve service terms; 100,000 calls/day | Code (display only) | Owned-library display with the user's own key; key never embedded. |
| Steam Cloud (direct) | Official client/developer only | Excluded | No official third-party path; client impersonation is an account risk. |
| Epic official path / EOS for others' saves | No official library API; EOS is for a game's own developer | Excluded (as official path) | Launcher permission NOT VERIFIED. |
| Nile / Amazon Games direct | Nile GPL-3.0; no official Amazon API | Excluded | Client emulation = high account/terms risk. Lawful DRM-free import only. |
| ProtonDB data | ODbL v1.0 + DbCL; freshness NOT VERIFIED | Code (data) | Compatibility indicator with attribution/share-alike; PC/Deck reports do not guarantee Adreno 610. |
| Steam/Proton ARM64 | Valve: unsupported on general ARM (secondary source) | Excluded (as dependency) | Experimental at most; never a foundation. |
| DroidDeck | GPL-3.0 | Idea-only (reference) | Real Linux/Steam ARM64 reference for stronger devices; Adreno 610 unsupported/experimental. |
| Store clients & Steamworks (Steam/Epic/GOG/Amazon) | Proprietary | Excluded | Never in code or package. |
| Dino Storm | Official client requirements NOT VERIFIED | Idea-only (acceptance gate) | Not a component; the first acceptance gate. No bots; game terms apply. |

## Smart setup, diagnostics, signed profiles

| Component | Licence | Verdict | Notes |
|---|---|---|---|
| umu-protonfixes | BSD-2-Clause | Idea-only | Declarative recipe patterns; executing community Python excluded. |
| Winetricks | LGPL-2.1 | Idea-only / Code (closed verb list) | Whitelisted verbs only; arbitrary shell/downloads excluded. |
| minisign (format/tools) | Ed25519 format; tools MIT | Code | Detached signatures, verify before parsing, offline. |
| TUF | CNCF specification; implementations Apache-2.0 | Code (simplified model) | Roles/thresholds/anti-rollback for updates and profiles. |
| Sigstore / cosign | Apache-2.0 | Code (optional, CI only) | Optional CI signing/provenance; never a runtime dependency or phone-home. |

## Mods and plugins

| Component | Licence | Verdict | Notes |
|---|---|---|---|
| Vortex | GPL-3.0 (most code) | Idea-only | Staging/conflicts/load-order/purge patterns; Windows code and Nexus account excluded; mods data-only by default. |
| Extism | BSD-3-Clause | Code | WASM plugins, deny-by-default capabilities. |
| Chicory | Apache-2.0 | Code | WASM runtime path for Android; interpreter performance on A74 NOT VERIFIED. |
| Android isolatedProcess | Android system / SELinux | Code | Isolated plugin service with no app permissions/files. |

## Streaming and sync

| Component | Licence | Verdict | Notes |
|---|---|---|---|
| Sunshine | GPL-3.0 | Code (optional companion) | Host on the user's own PC; LAN/VPN + PIN by default; no UPnP. |
| Moonlight (Android) | GPL-3.0 | Code | Streaming client; H.264/HEVC decode on A74 NOT VERIFIED. |
| Steam Remote Play / Link | Valve proprietary | Idea-only (external shortcut) | No embedding API. |
| GeForce NOW | Proprietary service | Excluded (integration) | No integration. |
| Xbox Cloud | Proprietary service | Excluded (integration) | No integration. |
| Syncthing | MPL-2.0 | Code (interop/external) | Encrypted-folder compatibility; encrypt before sync. |
| rclone | MIT | Code (partial) | WebDAV/S3 to the user's server; full binary too heavy; no embedded secrets. |
| Nextcloud / WebDAV | Server AGPL-3.0; protocol RFC 4918 | Code (client only) | Server stays outside the APK; TLS only; revocable tokens. |
| age | BSD-3-Clause | Code | End-to-end file encryption for saves. |
| libsodium | ISC | Code | Encryption/signing/derivation primitives. |
| Android Keystore | Android platform | Code | Wrap local keys/tokens; StrongBox on A74 NOT VERIFIED. |

## Developer mode, updates, supply chain

| Component | Licence | Verdict | Notes |
|---|---|---|---|
| Sentry (self-hosted) | FSL-1.1-Apache-2.0 (not OSI) | Excluded | No server, no default tracking. |
| GlitchTip | MIT; exact release NOT VERIFIED | Code (optional, manual) | User-run server only; redaction mandatory; off by default. |
| OpenTelemetry | Apache-2.0 | Code (local only) | Local developer traces; exporters off. |
| F-Droid reproducible builds | Official process/docs | Idea-only (process gate) | Reproducibility claimed only where evidenced. |
| SLSA | Specification; licence NOT VERIFIED in studies | Idea-only (process) | Provenance claimed only at evidenced level. |
| SPDX | ISO/IEC 5962:2021 | Code (format/tooling) | Licence expressions + SBOM. |
| CycloneDX | Apache-2.0; ECMA-424 | Code (format/tooling) | Primary component SBOM. |

## Forks and competitors (idea or excluded; never a base)

| Project | Licence | Verdict | Notes |
|---|---|---|---|
| Winlator-Ludashi / Bionic | GPL-3.0 (Ludashi, with original Winlator notice); Bionic repo/licence NOT VERIFIED | Idea-only | Arm64EC/FEXCore/WoWBox64 ideas; code only within GPL after sorting; package-name tricks rejected. |
| Winlator Cmod | NOT VERIFIED | Idea-only | DXVK-Sarek/Bionic/control/overhead ideas. |
| DirectGames | GPL-3.0 | Idea-only | WineDirect / fewer intermediaries. |
| Bannerlator | GPL-3.0 | Idea-only | Library/store ideas. |
| WinHub | GPL-3.0 | Idea-only | UI/library/store ideas. |
| WinNative | GPL-3.0 | Idea-only | Store and 32-bit fix ideas. |
| Orion Emu | GPL-3.0 | Idea-only | New/beta. |
| Mobox / Box64Droid / Cassia | NOT VERIFIED / GPL-3.0 / was partly planned closed | Idea-only (historical) | Deep-control history only. |
| WineBox64 | Apache-2.0 apparent; Winlator origin needs audit | Idea-only (reference) | Explicit Adreno 610+/Vulkan 1.1+ floor; beta, not a sole base. Not counted in the 33 (see `SOURCES.md`). |
| GameHub | Proprietary | Excluded (code) | UX ideas with caution only. |
| Horizon-Emu | NOT VERIFIED | Excluded | Weak historical compatibility. |
| ExaGear | No proven reuse licence | Excluded | Old/stopped. |
| WinlatorMali | NOT VERIFIED | Excluded (as base) | Aimed at non-Snapdragon. |
| Winlator Frost | NOT VERIFIED | Excluded (as base) | Possibly stopped. |
| AfeiMod | NOT VERIFIED | Excluded (as base) | — |
| SkyNetEmu | GPL-3.0 per secondary source; full verification NOT VERIFIED | Excluded (as base) | Watch only. |
| Ludashi Plus | One MIT copy, another NOT VERIFIED | Excluded (as base) | Name-confusion risk. |
| GameNative closed parts (e.g. libredirect.so) | Closed | Excluded | Fully. |

## Licence-compatibility summary

MIT/zlib/BSD/ISC/0BSD/Apache-2.0/LGPL-2.1(-or-later)/MPL-2.0 (file-level)/
GPL-2.0-or-later/GPL-3.0 components can combine into a GPL-3.0-or-later
DreamPlay under their conditions (notices, NOTICE files, marked changes,
corresponding source). GPL-2.0-only and GPL-3.0-only code cannot be
relabelled `-or-later` and constrains the parts it touches; every copied
file's exact scope must be audited. Closed components never combine.

## Measured audit — extracted Winlator v11.3.0 tree (2026-12-30)

Measured by `tools/audit_tree.py` (read-only scan of `~/workspace/dreamplay`;
full report `AUDIT-winlator-v11.3.0.md`, SBOMs `sbom-winlator.cdx.json` /
`sbom-winlator.spdx.json`). Facts only; nothing below upgrades a verdict.

- 147 files, 343239083 bytes total. Extensions: `.icp` 53, `.h` 49,
  `.tzst` 19, `.txt` 7, `.c` 6, `.msi` 4, `(none)` 2, `.conf` 2, `.md` 2,
  `.png` 1, `.sh` 1, `.yml` 1.
- Exactly 1 licence/notice file in the whole tree: root `LICENSE`,
  identified from its text as LGPL-2.1 (first line "GNU LESSER GENERAL
  PUBLIC LICENSE"). `only`/`or-later` scope NOT VERIFIED by this scan.
- 4 binaries, all `.msi`, none with a licence file in its directory
  (SHA-256 in the audit report): `wine_addons/wine-gecko-2.47.4-x86.msi`
  (55187968 bytes), `wine_addons/wine-gecko-2.47.4-x86_64.msi`
  (53898752 bytes), `wine_addons/wine-mono-10.1.0-x86.msi` (85491712
  bytes), `wine_addons/wine-mono-9.0.0-x86.msi` (84583424 bytes).
- 19 opaque `.tzst` archives under `installable_components/`
  (box64 3, dxvk 7, turnip 3, vkd3d 3, wined3d 3), hashed but NOT
  unpacked; binaries/licences inside them are unaudited.
- 3 submodules declared in `.gitmodules`, all tracking branch `main`
  with no commit pin recorded in the extracted tree, and all empty
  (0 files present): `app`, `vortek`, `gladio`. Their code and licences
  are NOT AUDITED; the extracted tree is therefore not the complete
  Winlator source.
- 29 red flags total (4 unmapped binaries, 19 opaque archives, 3 empty
  submodules, 3 unpinned submodules). Release-blocking per
  `SBOM-template.md` until each binary/archive/submodule has a verified
  component entry with exact SPDX expression and archived corresponding
  source.

## License resolution — Winlator v11.3.0 red flags (2026-12-30)

Full table: `LICENSE-RESOLUTION.md` (one verdict per each of the 29 flags).
Only proven facts are recorded here; everything else stays NOT VERIFIED.

- **In, with notice (2):** `wine-gecko-2.47.4-x86.msi` and
  `wine-gecko-2.47.4-x86_64.msi` — upstream WineHQ Wine Gecko 2.47.4,
  hash-matched to upstream (x86_64 SHA-256
  `e590b7d988a32d6aa4cf1d8aa3aa3d33766fdd4cf4c89c2dcc2095ecb28d066f`,
  53898752 bytes, matching FreeBSD ports distinfo). Bulk licence MPL-2.0
  with an assortment of other licences per WineHQ Licensing page; exact
  per-file SPDX NOT VERIFIED. Release still requires archived
  corresponding source (tag `wine-gecko-2.47.4`) and the full licence list.
- **Excluded as-is, NOT VERIFIED (27 flags):** wine-mono 9.0.0/10.1.0 MSI
  (mixed MIT/LGPL/GPL/Ms-PL/Apache-2.0/BSD family, MSI provenance
  unproven); all 19 `.tzst` archives — Box64 MIT, DXVK Zlib, Mesa Turnip
  mostly MIT with per-file exceptions, vkd3d-proton LGPL-2.1
  (versions 2.12/2.14.1/3.0b match vkd3d-proton, not WineHQ vkd3d whose
  latest is 2.2), WineD3D LGPL-2.1-or-later — because no licence file is
  inside any archive and builder/patches/corresponding source are
  unproven; submodules `app`/`vortek`/`gladio` (LGPL-2.1 detected
  upstream, `only`/`or-later` and the v11.3.0 commit pins NOT VERIFIED,
  0 files in the extracted tree).
- No proprietary/closed component was found among the 23
  binaries/archives. Excluded items flip to in-with-notice only after
  rebuild from a pinned upstream tag or hash-match to an upstream
  release, with source archived and notice added.

## 12-techniques layer (2026-12-30, DreamPlay G)

23 inside candidates from `DREAMPLAY-12-TECHNIQUES-SOURCES.md` are
integrated at policy/config/data/external/isolated/dev level only; **no
upstream code from this set is bundled or linked yet**, so none of them is
a shipped component and none appears as `code` in the SBOM. Full table,
pins, licences and blockers: `docs/TECHNIQUES-12.md`; machine-readable:
`docs/sbom-techniques.cdx.json` (generated from `TechniqueRegistry`).
Licence summary at study pins: MIT (Box64 DynaCache, FEX DiskCache,
Fossilize, AreWeAntiCheatYet data, sentry-native, croc, RetroTouch),
zlib (DXVK-Sarek), Mesa NOT VERIFIED, BSD-3-Clause (SGSR1; zstd chosen
BSD-3 over GPL-2.0 dual), Apache-2.0 (ZeroFG chosen, ACRA, LocalSend at
pin, JankStats, Perfetto), BSD-2-Clause (restic, bsdiff), CC-BY-4.0
(common-overlays assets, attribution required, none bundled yet),
GPL-3.0 external/isolated only (Apollo, Artemis, OpenMW, ScummVM;
Apollo/Artemis only/or-later NOT VERIFIED). Excluded as code: felix86,
Blink, lsfg-vk/Lossless Scaling, fuse-overlayfs, borgbackup, chiaki-ng,
GameBench, SWUpdate, DevilutionX. Each candidate flips to a shipped
component only through the SBOM gate (full pin, exact SPDX, archived
source + SHA-256, notices, device measurement where claimed).

## Competitor merge K (2026-12-30)

Best-of merge from the 23-competitor exploration (83 code candidates
+12 conditional, 163 ideas, 128 excluded): full table, pins and licence
verdicts in `docs/COMPETITORS-MERGE-K.md`; machine-readable fragment
`docs/sbom-competitors.cdx.json`. **No competitor code is vendored,
linked, or bundled by this merge** — per-file `only`/`or-later` scope is
NOT VERIFIED for GameNative (GPL-3.0 practical), Ludashi (GPL-3.0),
Bionic/Cmod/Mali (MIT-apparent, origin conflict), Bannerlator/WinHub
(GPL-3.0, web-read), and Orion (GPL-3.0), so each merged candidate is
original DreamPlay core code. WineDirect upstream is LGPL-2.1-or-later
but its native driver is not vendored (selection policy only).
GameHub is closed: UX lessons only, its tracking/permissions rejected.
Closed parts, analytics, membership, package-name tricks, Goldberg/
crack paths and anti-cheat bypass remain excluded. Device behaviour
(OPPO A74 / Dino Storm / X++ / DisplayX / WineDirect / thermals) is
NOT TESTED.

## GameNative layer (DreamPlay H, 2026-12-30)

GameNative (utkarshdalal/GameNative, v1.4.2 @ 5e5103b) is GPL-3.0 with
third-party and proprietary components; per-file only/or-later scope is
NOT VERIFIED. DreamPlay copies no GameNative code, assets, or data: the
known/community-config, config-transfer, source-lifecycle, custom-game,
signed-manifest, GPU-default and input-profile behaviours are original
DreamPlay implementations (`core/GameNativeLayer.java`) informed by a
textual exploration report. Excluded and never bundled: libredirect.so,
libsteambootstrap.so, libkgslshim.so, steamhost/eahost/rgschost/ubihost,
Qualcomm QNN/Hexagon, Samsung Performance SDK, Lossless.dll, PostHog
analytics, membership/Optimize/AI-help, and Anti-Cheat mode. Candidates
not yet bundled, each behind pin + archived corresponding source +
SHA-256 + notices + device measurement: GNAudio (LGPL-2.1-or-later),
libgamenative_drm (GPL-3.0-or-later), LSFG pipeline without Lossless.dll
(GPL-3.0-or-later, strong devices only). Full audit:
`docs/GAMENATIVE-LICENCE-AUDIT-H.md`; fragment:
`docs/sbom-gamenative-h.cdx.json`.

## Rebuild merge (DreamPlay L, 2026-12-30)

Machine-readable: `docs/sbom-rebuild.cdx.json` (84 components: resolved
19, rebuilt 20, replaced 5, removed 9, dropped 22, unverified 8 Gradle
deps pending the gradle-lock lane, excluded 1 rootfs pending its lane,
blocked-proprietary 0). Merged now: Box64 0.4.5 rebuilt (MIT, tag
v0.4.5-2), Vortek/Gladio rebuilt from pinned submodules (LGPL-2.1,
licence inside each archive), 17 jniLibs rebuilt/replaced (Xiph
BSD-3, Opus BSD-3, Oboe Apache-2.0, glib/fluidsynth/instpatch/sndfile
LGPL family, libc++_shared from pinned NDK 24.0.8215888), Liberation
Fonts 2.1.5 (SIL OFL-1.1) in clean rootfs_patches, TimGM6mb soundfont
(GPL-2, Tim Brechbill/David Bolton). Deleted: 9 Microsoft wincomponent
archives, SONiVOX soundfont, PulseAudio server + 7 jniLibs,
turnip/zink/virgl/d7vk/d8vk unverified prebuilts, box64-0.4.4.
Record: `docs/REBUILD-MERGE-L.md`. Rootfs/container_pattern and
gradle-lock are other paths and are not claimed merged here.

## Store sign-in (DreamPlay L, 2026-12-30)

No store client code is bundled. Steam sign-in uses Valve's official
OpenID route and the Steam Web API display terms with the user's own
key; Epic sign-in is OAuth PKCE against Epic's endpoints with a client
registered for DreamPlay (unofficial for library access, warned, kill
switch); GOG is offline import only. No store password is ever asked
for, stored, or logged; tokens live only in Android Keystore-encrypted
storage. Detail: `docs/STORE-AUTH-L.md`.

## Rootfs-packed libraries and runtime libGL

The five libraries below are shipped inside the rootfs archive
(supply mode: rootfs-packed) with their copyright texts under
`usr/share/licenses/`. libGL is not shipped in the rootfs; it is
supplied at runtime by the Gladio driver archive (see its entry).

### libglvnd0 1.7.0-1build1 — shipped in the rootfs

Licence: `MIT AND Apache-2.0`.
Licence status: expression recorded per Q141 (Q125/Q128/Q130); verbatim copyright text ships in the repacked rootfs at usr/share/licenses/ and as a bundle licence copy (A254/A256).
Binary: `usr/lib/libGLdispatch.so.0.0.0` (1,575,160 bytes, SHA-256 `e36407bd007c5562f469d971b2ca728b52a5ba7bc8e31da4b504dae7331a95fc`),
soname link `libGLdispatch.so.0`. Copyright text: `usr/share/licenses/libglvnd0.copyright`
(4,422 bytes, SHA-256 `37920f219f60efa2fde5d003c51be0608b2159cc74c5eb6d70d630907db2d9a3`).

### libglx0 1.7.0-1build1 — shipped in the rootfs

Licence: `MIT AND BSD-1-Clause AND Apache-2.0`.
Licence status: expression recorded per Q141 (Q125/Q128/Q130); verbatim copyright text ships in the repacked rootfs at usr/share/licenses/ and as a bundle licence copy (A254/A256).
Binary: `usr/lib/libGLX.so.0.0.0` (199,032 bytes, SHA-256 `3c0628679c6db1dc2fd68597e7101256474b91bbc540e7d7155a7849cfe494d4`),
soname link `libGLX.so.0`. Copyright text: `usr/share/licenses/libglx0.copyright`
(4,422 bytes, SHA-256 `37920f219f60efa2fde5d003c51be0608b2159cc74c5eb6d70d630907db2d9a3`).

### libidn2-0 2.3.7-2build1 — shipped in the rootfs

Licence: `(LGPL-3.0-or-later OR GPL-2.0-or-later) AND LicenseRef-Unicode`.
Licence status: verified per A267 per-object proof — pinned upstream tarball (SHA-256 `4c21a791…`, VALIDSIG Josefsson A263), 12 hand-written lib/*.c dual LGPLv3+/GPLv2+ headers plus generated Unicode data; debian.tar 2.3.7-2build1 pinned, no patches; verbatim copyright text ships in the repacked rootfs at usr/share/licenses/ and as a bundle licence copy (A254/A256); LicenseRef verbatim text is reproduced in the appendix below (A259).
Binary: `usr/lib/libidn2.so.0.4.0` (132,968 bytes, SHA-256 `53f4d926bc446d20dbb9904bf3658306787d06cccb1699625d12354ec1cf7681`),
soname link `libidn2.so.0`. Copyright text: `usr/share/licenses/libidn2-0.copyright`
(5,348 bytes, SHA-256 `41702469f28e8ff406345e3d1dd0c741f11bdfca319264f67036efd6aaa79e4b`).

### libp11-kit0 0.25.3-4ubuntu2 — shipped in the rootfs

Licence: `BSD-3-Clause AND ISC AND LicenseRef-customFSFULLRWD`.
Licence status: expression recorded per Q141 (Q125/Q128/Q130); verbatim copyright text ships in the repacked rootfs at usr/share/licenses/ and as a bundle licence copy (A254/A256); LicenseRef verbatim text is reproduced in the appendix below (A259).
Binary: `usr/lib/libp11-kit.so.0.3.1` (1,889,776 bytes, SHA-256 `ee5deae1b77fe6be64de51449772cb533a27f3acb159a8570e9f33745f12f17e`),
soname link `libp11-kit.so.0`. Copyright text: `usr/share/licenses/libp11-kit0.copyright`
(15,380 bytes, SHA-256 `d33af1e069981d1c1b576cb22e4bc260a134ffa2fce6ddd3cbbbb5b181113f0c`).

### libblkid1 2.39.3-9ubuntu6 — shipped in the rootfs

Licence: `LGPL-2.1-or-later AND MIT AND BSD-2-Clause AND LicenseRef-Public-Domain`.
Licence status: expression recorded per Q141 (Q125/Q128/Q130); verbatim copyright text ships in the repacked rootfs at usr/share/licenses/ and as a bundle licence copy (A254/A256); LicenseRef verbatim text is reproduced in the appendix below (A259).
Binary: `usr/lib/libblkid.so.1.1.0` (265,064 bytes, SHA-256 `f4b7998ebe4fa8ed0e783a507d71d01f3d888898593a951d3a5ec8e352bad93a`),
soname link `libblkid.so.1`. Copyright text: `usr/share/licenses/libblkid1.copyright`
(23,160 bytes, SHA-256 `3492fb92cb56cf517d9a899828b4f989038421a38736e49e5525ffbd33196eab`).

### libGL 1.7.0 — supplied at runtime, not shipped in the rootfs

DreamPlay does not ship `libGL.so.1.7.0` in its rootfs archive.
The rootfs contains only a `libGL.so.1` soname link, which is
dangling until a graphics driver is installed. At runtime the
library is supplied by the Gladio driver archive
(`./usr/lib/libGL.so.1.7.0`, 530,904 bytes, SHA-256
`a7c8a3145cb83ecf4838e2bdaf4fa9fa9591c44c09f661ecc4f1e8b632ee7fb0`),
which also carries its own licence text at
`usr/share/licenses/gladio/LICENSE` (26,526 bytes).

Licence: LGPL-2.1, with MIT Khronos headers (`glext.h` SPDX MIT;
`khrplatform.h` MIT-style). This library is Gladio's own code
built as libGL, not a libglvnd or libgl1 build. The pinned
Gladio tree contains no grant statement settling whether
LGPL-2.1 applies to that version alone or to later versions as
well, so no narrower SPDX form is asserted here.

By contrast, libGLdispatch (libglvnd0), libGLX (libglx0),
libidn2-0, libp11-kit0 and libblkid1 are shipped inside the
rootfs archive with their copyright texts under
`usr/share/licenses/`; see their entries above.

## Appendix — LicenseRef verbatim texts (A259)

Extracted verbatim from the shipped Debian copyright files named in each
entry above (de-indented from Debian copyright format only).


### LicenseRef-Unicode (libidn2-0)

```text
For terms of use, see http://www.unicode.org/terms_of_use.html
Copyright © 1991-2011 Unicode, Inc. All rights reserved. Distributed
under the Terms of Use in http://www.unicode.org/copyright.html.

Permission is hereby granted, free of charge, to any person obtaining
a copy of the Unicode data files and any associated documentation
(the "Data Files") or Unicode software and any associated
documentation (the "Software") to deal in the Data Files or Software
without restriction, including without limitation the rights to use,
copy, modify, merge, publish, distribute, and/or sell copies of the
Data Files or Software, and to permit persons to whom the Data Files
or Software are furnished to do so, provided that (a) the above
copyright notice(s) and this permission notice appear with all copies
of the Data Files or Software, (b) both the above copyright notice(s)
and this permission notice appear in associated documentation, and
(c) there is clear notice in each modified Data File or in the
Software as well as in the documentation associated with the Data
File(s) or Software that the data or software has been modified.

THE DATA FILES AND SOFTWARE ARE PROVIDED "AS IS", WITHOUT WARRANTY OF
ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE
WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
NONINFRINGEMENT OF THIRD PARTY RIGHTS. IN NO EVENT SHALL THE
COPYRIGHT HOLDER OR HOLDERS INCLUDED IN THIS NOTICE BE LIABLE FOR ANY
CLAIM, OR ANY SPECIAL INDIRECT OR CONSEQUENTIAL DAMAGES, OR ANY
DAMAGES WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS,
WHETHER IN AN ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS
ACTION, ARISING OUT OF OR IN CONNECTION WITH THE USE OR PERFORMANCE
OF THE DATA FILES OR SOFTWARE.

Except as contained in this notice, the name of a copyright holder
shall not be used in advertising or otherwise to promote the sale,
use or other dealings in these Data Files or Software without prior
written authorization of the copyright holder.
```


### LicenseRef-customFSFULLRWD (libp11-kit0)

```text
This file is free software; as a special exception the author gives
unlimited permission to copy and/or distribute it, with or without
modifications, as long as this notice is preserved.

This file is distributed in the hope that it will be useful, but
WITHOUT ANY WARRANTY, to the extent permitted by law; without even
the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR
PURPOSE.
```


### LicenseRef-Public-Domain (libblkid1)

```text
The files tagged with this license contains the following paragraphs:

No copyright is claimed.  This code is in the public domain; do with
it what you wish.

Written by Karel Zak <kzak@redhat.com>
```
