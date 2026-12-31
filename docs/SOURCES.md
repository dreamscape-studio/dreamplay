# DreamPlay Sources and Verdicts

Every source examined in the two founding studies, with its verdict.
**33 base sources** (`DREAMPLAY-EXPANDED-STUDY.md`) + **62 expansion
sources** (`DREAMPLAY-LEGENDARY-EXPANSION-STUDY.md`) = **95 decision
sources**. These are study/decision sources, not the file/library count of
the eventual SBOM (see `SBOM-template.md`).

Verdicts: **Base** (the foundation), **Code** (candidate to bundle/link,
after exact-version and licence audit), **Idea-only** (lessons adopted in
original code; nothing copied), **Excluded** (must not be used as stated).
Licences are as recorded on 2026-12-30; `NOT VERIFIED` blocks code use.
DreamPlay's own code is proposed as GPL-3.0-or-later; Winlator v11.3.0
(LGPL-2.1) is the base, GameNative ease is adopted as ideas.

## Part 1 — The 33 base sources

### 1 base

| # | Source | Licence | Verdict | Why |
|---|---|---|---|---|
| 1 | Winlator | LGPL-2.1 apparent, original MIT notices in some branches; `only`/`or-later` per file NOT VERIFIED | **Base** | Reached Dino Storm login on the reference OPPO A74; compatibility depth is hard to port, ease is a layer we can build. Audit licences/submodules/binaries first. |

### 14 code/runtime components

| # | Source | Licence | Verdict | Role |
|---|---|---|---|---|
| 2 | Wine / WineD3D | LGPL-2.1-or-later | Code | Windows API; DirectDraw/D3D via WineD3D. Core. |
| 3 | Box86 | MIT | Code | x86 32-bit → ARM; old/Java 32-bit candidate. |
| 4 | Box64 | MIT | Code | x86-64 → ARM64; 32-bit via Box86/Box32/WoW64. Core. |
| 5 | FEX | MIT (+ sub-dependencies) | Code | x86/x86-64 → ARM64, WoW64/ARM64EC; future/stronger-device alternative, A74 fit NOT VERIFIED. |
| 6 | DXVK-Sarek or DXVK legacy | zlib | Code | D3D9/11 on Vulkan 1.1/1.2; the realistic path on Adreno 610. Current DXVK excluded for 610. |
| 7 | CNC-DDraw | MIT | Code | Optional DirectDraw 2D if a title uses it. |
| 8 | GL4ES | MIT | Code | Legacy OpenGL → GLES. |
| 9 | Mesa / Turnip | Mostly MIT, per-file exceptions | Code | Turnip Vulkan for Adreno; only after proof on the A74, stock fallback mandatory. |
| 10 | libadrenotools | BSD-2-Clause | Code | Load custom Turnip without root; OPPO/ColorOS NOT VERIFIED. |
| 11 | Zink | Mesa, mostly MIT | Code | OpenGL → Vulkan (part of Mesa; counted separately as a decision source in the study). |
| 12 | PulseAudio | LGPL-2.1-or-later core + dependencies | Code | Audio candidate, licence care required. |
| 13 | Oboe / AAudio | Apache-2.0 | Code | Android audio candidate. |
| 14 | SDL3 or Android Input APIs | zlib / mostly Apache-2.0 | Code | Touch/gamepad/input candidate. |
| 15 | Termux:X11 | GPL-3.0; `only`/`or-later` NOT VERIFIED | Code | Android X server if needed. |

### 10 idea-only sources

| # | Source | Licence | Verdict | What we take |
|---|---|---|---|---|
| 16 | GameNative | GPL-3.0 + third-party/closed parts | Idea-only | Store UX, known configs, library ease. Not the base (Java/JNI failure on the A74); telemetry and closed parts excluded. |
| 17 | Winlator-Ludashi / Bionic | GPL-3.0 (Ludashi); Bionic NOT VERIFIED | Idea-only | Arm64EC/FEXCore/WoWBox64, Bionic direction. Code only within GPL after sorting; package-name tricks rejected. |
| 18 | Winlator Cmod | NOT VERIFIED | Idea-only | DXVK-Sarek, controls, lower overhead. |
| 19 | DirectGames | GPL-3.0 | Idea-only | WineDirect, fewer intermediaries; older-SoC fixes. |
| 20 | DroidDeck | GPL-3.0 | Idea-only | Real Linux/Steam reference for stronger devices; Adreno 610 experimental only. |
| 21 | Bannerlator | GPL-3.0 | Idea-only | Library/store patterns. |
| 22 | WinHub | GPL-3.0 | Idea-only | UI/library/store patterns. |
| 23 | WinNative | GPL-3.0 | Idea-only | Store patterns, 32-bit fixes. |
| 24 | Orion Emu | GPL-3.0 | Idea-only | New/beta; DXVK/VKD3D + WineD3D fallback shape. |
| 25 | Mobox / Box64Droid / Cassia (grouped historical) | NOT VERIFIED / GPL-3.0 / partly planned closed | Idea-only | Deep-control history only. |

### 8 excluded as a base

| # | Source | Licence | Verdict | Why |
|---|---|---|---|---|
| 26 | GameHub | Proprietary | Excluded | Closed code, absolutely. Cautious UX ideas only. |
| 27 | Horizon-Emu | NOT VERIFIED | Excluded | Weak historical compatibility. |
| 28 | ExaGear | No proven reuse licence | Excluded | Old/stopped. |
| 29 | WinlatorMali | NOT VERIFIED | Excluded | Aimed at non-Snapdragon; unmaintained. |
| 30 | Winlator Frost | NOT VERIFIED | Excluded | Possibly stopped. |
| 31 | AfeiMod | NOT VERIFIED | Excluded | No verified base. |
| 32 | SkyNetEmu | GPL-3.0 per secondary source, NOT VERIFIED | Excluded | Watch only; unproven 610/Java claims. |
| 33 | Ludashi Plus | One MIT copy, another NOT VERIFIED | Excluded | Two projects, same name; confusion risk. |

Counting note: WineD3D is part of Wine and Turnip/Zink are parts of Mesa;
the study counts them as decision sources above without double-counting
projects. WineBox64 (Apache-2.0 apparent, explicit Adreno 610+/Vulkan 1.1+
floor, beta) was examined as a reference for the 610 floor but is not one
of the 33. Store libraries were deferred in the base study and decided in
Part 2.

## Part 2 — The 62 expansion sources (52 in, 10 excluded)

67 decision entries across the expansion study's tracks, minus 5 duplicates
(Lutris, GameNative, ProtonDB, TUF, Sigstore) = 62 unique sources:
25 code/data/API, 27 idea/protocol/process, 10 excluded. "In" means inside
the single complete release.

### Windows/Linux, unified library, stores, cloud saves

| # | Source | Licence | Verdict |
|---|---|---|---|
| 1 | Heroic Games Launcher | GPL-3.0; `only`/`or-later` NOT VERIFIED | In — idea + selected code (library, store helpers, saves) |
| 2 | Legendary | GPL-3.0; `only`/`or-later` NOT VERIFIED | In — conditional code for Epic-owned games, warned, kill switch; no DRM/EOS bypass |
| 3 | gogdl | GPL-3.0 | In — code (GOG download/verify/save) |
| 4 | Nile | GPL-3.0 | **Excluded** — Amazon client emulation; account/terms risk |
| 5 | Lutris | GPL-3.0 | In — idea (runners, declarative recipes) |
| 6 | Lutris installers | No declared script licence | In, restricted — schema only, original recipes; copying scripts excluded |
| 7 | Bottles | GPL-3.0-only | In — idea (prefixes, snapshots); no Microsoft files |
| 8 | Playnite | MIT | In — idea + selected MIT code (library/metadata) |
| 9 | Steam Web API | Valve service terms | In — code, owned-library display only, user's own key |
| 10 | Steam Cloud | Official client/developer only | **Excluded** — no official third-party path |
| 11 | Epic EULA/EOS (official path) | No official library API | **Excluded** as an official path |
| 12 | GOG docs / offline installers | DRM-free owned installers | In — import owned offline installers first |
| 13 | Amazon Games (direct) | No official API | **Excluded** direct; lawful DRM-free import only |
| 14 | ProtonDB data | ODbL v1.0 + DbCL; freshness NOT VERIFIED | In — data, compatibility indicator with attribution |
| 15 | GameNative | GPL-3.0 | In — code/idea for store UX and configs; telemetry and closed parts removed |
| 16 | DroidDeck | GPL-3.0 | In — reference for Linux/Steam ARM64 on stronger devices |
| 17 | Steam/Proton ARM64 | Unsupported on general ARM (secondary source) | **Excluded** as a dependency |
| 18 | Termux | GPL-3.0-only + exceptions | In — idea/components for Linux ARM64 |
| 19 | proot | GPL-2.0-or-later | In — code, rootfs without root; not a security boundary |
| 20 | UserLAnd | Conflicting licence NOT VERIFIED | **Excluded** code; distribution ideas only |
| 21 | Andronix | Scripts MIT; app closed | In — scripts only, SHA-256 pinned |
| 22 | Box64 | MIT | In — code, core x86-64 translation |
| 23 | FEX | MIT | In — code, Linux/Proton path for stronger devices; alternative, not stacked |
| 24 | Dino Storm | Client requirements NOT VERIFIED | In — acceptance gate, not code; no bots |

### Smart setup, diagnostics, signed compatibility profiles

| # | Source | Licence | Verdict |
|---|---|---|---|
| 25 | umu-protonfixes | BSD-2-Clause | In — idea (declarative recipes); executing community Python excluded |
| 26 | Winetricks | LGPL-2.1 | In — closed verb list; arbitrary shell/downloads excluded |
| 27 | minisign | Ed25519 format; tools MIT | In — code (detached signatures, offline verify) |
| 28 | TUF | CNCF spec; implementations Apache-2.0 | In — simplified signed-metadata/anti-rollback model |
| 29 | Sigstore/cosign | Apache-2.0 | In, optional — CI signing only; no runtime dependency |

### Controls, accessibility, performance/thermal/battery measurement

| # | Source | Licence | Verdict |
|---|---|---|---|
| 30 | MangoHud | MIT | In — idea (native lightweight HUD/CSV/percentiles); Linux layer excluded |
| 31 | GOverlay | GPL-3.0 | In — idea (visual presets, log viewer), rebuilt originally |
| 32 | Android ADPF / Game Mode / Thermal | System APIs | In — code with fallback; A74 support NOT VERIFIED |
| 33 | SDL3 | zlib | In — code (gamepad/touch/hotplug) |
| 34 | Android GameActivity | AndroidX/AGDK; exact terms NOT VERIFIED in study | In — code (Surface/IME/input); merge untested |
| 35 | Input Remapper | GPL-3.0 | In — idea, simplified; evdev excluded |
| 36 | AntiMicroX | GPL-3.0 | In — idea, limited; scripts excluded |
| 37 | Android Accessibility | System APIs/guidance | In — TalkBack/Switch Access, 48dp targets, gesture alternatives |

### Mods and safe community plugins

| # | Source | Licence | Verdict |
|---|---|---|---|
| 38 | Vortex | GPL-3.0 (most code) | In — idea (staging/conflicts/load order/purge); data-only mods; Nexus account excluded |
| 39 | Extism | BSD-3-Clause | In — code (WASM plugins, deny-by-default) |
| 40 | Chicory | Apache-2.0 | In — code (WASM runtime on Android); A74 performance NOT VERIFIED |
| 41 | Android isolatedProcess | Android system/SELinux | In — code (isolated plugin service) |

### Streaming and private sync

| # | Source | Licence | Verdict |
|---|---|---|---|
| 42 | Sunshine | GPL-3.0 | In — code, optional companion on user's PC; LAN/VPN + PIN |
| 43 | Moonlight | GPL-3.0 | In — code (streaming client) |
| 44 | Steam Remote Play/Link | Valve proprietary | In, external only — guidance/shortcut; no embedding |
| 45 | GeForce NOW | Proprietary service | **Excluded** integration |
| 46 | Xbox Cloud | Proprietary service | **Excluded** integration |
| 47 | Syncthing | MPL-2.0 | In — encrypted-folder compatibility/external integration |
| 48 | rclone | MIT | In, partial — WebDAV/S3 to user's server; no embedded secrets |
| 49 | Nextcloud/WebDAV | Server AGPL-3.0; RFC 4918 | In — client to user's server; server outside APK |
| 50 | age | BSD-3-Clause | In — code (end-to-end file encryption) |
| 51 | libsodium | ISC | In — code (encryption/signing/derivation) |
| 52 | Android Keystore | Android platform | In — code (wrap local keys/tokens); StrongBox on A74 NOT VERIFIED |

### Developer mode, logs, reports without tracking

| # | Source | Licence | Verdict |
|---|---|---|---|
| 53 | Sentry (self-hosted) | FSL-1.1-Apache-2.0, not OSI | **Excluded** — no server, no default tracking |
| 54 | GlitchTip | MIT; exact release NOT VERIFIED | In, optional — manual send to user's own server, redacted |
| 55 | OpenTelemetry | Apache-2.0 | In, local only — developer traces, exporters off |

### Devices/GPU, component updates and rollback

| # | Source | Licence | Verdict |
|---|---|---|---|
| 56 | Mesa/Turnip | MIT mostly, per-file variance | In — signed per-GPU packages; Adreno 610 NOT VERIFIED; stock fallback mandatory |
| 57 | Mali PanVK (community) | Mesa MIT; community build NOT VERIFIED | In, conditional — pinned/signed/device-tested only |
| 58 | Xclipse alternative driver | Samsung/AMD proprietary; no proven Mesa alternative | **Excluded** — stock Vulkan profile only |
| 59 | F-Droid reproducible builds | Official process/docs | In — process gate; claim only where evidenced |

### Account/token security, isolation, supply chain

| # | Source | Licence | Verdict |
|---|---|---|---|
| 60 | SLSA | Specification; licence NOT VERIFIED in study | In — provenance at evidenced level only |
| 61 | SPDX | ISO/IEC 5962:2021 | In — licence expressions and SBOM |
| 62 | CycloneDX | Apache-2.0; ECMA-424 | In — primary component SBOM |

(TUF, Sigstore, Android Keystore, libsodium/age/minisign reappear in the
supply-chain track of the study and are counted once, above.)

## The 10 permanently excluded expansion sources

Nile (#4) and Amazon Games direct (#13), Steam Cloud direct (#10),
official Epic/EOS path (#11), Steam ARM64 as a dependency (#17), UserLAnd
code (#20), GeForce NOW integration (#45), Xbox Cloud integration (#46),
Sentry (#53), and alternative Xclipse driver (#58) — 10 excluded entries
across the 62, leaving 52 in. Beyond the source list, the following are
excluded as scope, permanently: closed-source code, DRM/anti-cheat bypass,
pirated games, executing community scripts/DLLs by default, stored store
passwords, default analytics, and package-name impersonation tricks.

## Standing rules for any future source

No source enters DreamPlay without: pinned version/commit, exact licence
expression including `only`/`or-later`, corresponding source archived, SBOM
entry, a code/idea-only/excluded verdict recorded here, and evidence graded
by strength (unit/matrix/emulator/real-device/NOT RUN). A shallow
evaluation is not completion, and registration without application to a
named surface is not progress.
