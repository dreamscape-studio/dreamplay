# DreamPlay v1.2.0 — release notes

One complete version: play the Windows and Linux games you already own on
Android, with device-honest setup and limits. These notes state measured
facts for the v1.2.0 staging build only. Phone testing is the last step
and has not happened yet for this build.

## Measured build facts

| Item | Measured value |
|---|---|
| Joint tests | 992 |
| Pre-push gate | PASS — 0 fail / 34 warn |
| Integration commits | parent `0ef08b6`, app `8b7fda5` |
| GOG support | GOG offline only |
| Component downloads | Signed component manifest, fail-closed |
| In-app help (English) | 155 keys |
| Acceptance progress | 35.5% (pre-merge figure; recalculation pending) |
| Competitor rescore | 47.2/100 |
| Real-device testing | NOT TESTED |
| Dino Storm on device | NOT TESTED |

The pre-push gate result is stated as measured: **PASS, 0 fail / 34 warn**.
The 34 warnings stand as recorded; a pass with warnings is not described
here as warning-free. APK size and hash are omitted from this refresh
until a rebuild of the integrated tree is verified; no earlier APK size
or hash is asserted for the integrated tree, and any published copy must
be verified against the hash in its own build record.

Integration commits `0ef08b6` (parent) and `8b7fda5` (app) merged the
compat2, diag, input, stream and mods lanes plus dedupe and
`LinuxSurfacePolicy` into one tree, deleted 8 dropped installables, and
added a root `.gitignore`. Merged is not the same as wired: those lane
packages are not yet reachable from the main Activity/UI flow, so no
in-product behaviour is claimed for them yet.

Acceptance 35.5% is the pre-merge figure and its recalculation is
pending, so it is not presented as a post-merge result. The competitor
rescore is 47.2/100; DreamPlay does not lead that table and no
superlative claim is made for it.

## Highlights

- Owned-games library: local Windows/Linux titles + GOG offline import.
  GOG offline only — no account sign-in route. Non-owned entries are
  refused.
- Auto Setup with plain-language reasons and a self-test; impossible
  graphics paths refused with a reason, never silently downgraded.
- Repair flow: log diagnostics → one plain fix → ordered fallbacks →
  last-good rollback.
- Touch/gamepad/keyboard control profiles with accessibility options.
- Measured FPS / 1% low / temperature / battery HUD (suggest, never
  auto-apply).
- Signed data-only compat profiles (Ed25519, verify-before-parse);
  reversible data-only mods; deny-by-default WASM plugins.
- AES-256-GCM encrypted sync with visible conflicts.
- Signed component manifest, fail-closed component downloads: signature
  verified before parsing against a pinned key (no pinned key means
  downloads stay closed), each file size- and SHA-256-verified before it
  replaces the installed component, previous version kept on failure.
  Turnip/WineD3D downloads disabled, file install instead.
- English onboarding/help copy: 155 keys (first run, local games, store
  safety, Dino Storm gate, Java/JNI, thermal/battery, accessibility).
- No telemetry. Store passwords never stored or asked for.

## Test evidence (this build)

- Joint tests: 992.
- Integration commits: parent `0ef08b6`, app `8b7fda5`.
- Pre-push gate: **PASS, 0 fail / 34 warn**, as measured. The warnings
  stand as recorded.
- Acceptance: 35.5% pre-merge figure, recalculation pending.
- Competitor rescore: 47.2/100, no superlative claim.

No other test counts are asserted in these notes. Counts not measured for
this build are not stated.

## NOT TESTED in this release

- **Real-device testing: NOT TESTED.** No result on the reference device
  (OPPO A74 4G, Adreno 610, Android 13) is claimed for v1.2.0. Phone
  testing is the last step.
- **Dino Storm on device: NOT TESTED.** No cold-start, login, gameplay,
  FPS, temperature, battery, audio, touch, network, or background/resume
  result is claimed.
- Windows Java/JNI support on a real device: NOT TESTED.
- DX12 / VKD3D on a real device: NOT TESTED in these notes; no device
  result is claimed.

## Honest limits — read before downloading

- **Adreno 610 / Adreno 6xx: no DirectX 12, no VKD3D, no modern DXVK.**
  DX9/DX11 run via DXVK-Sarek/legacy, DirectDraw via WineD3D.
- DX12 requires a strong device (Vulkan 1.3+, Adreno 730+/Mali-G710+/
  Xclipse 920+, 8 GB RAM).
- Steam is display-only via the official API with your own key; no Steam
  Cloud. Epic is an unofficial helper behind a warning gate. GOG is
  offline import only. Amazon/Nile unsupported.
- **Wine is not a sandbox.** Only run installers/mods you trust.
- You must own the games you play. No DRM/anti-cheat bypass, no bots, no
  modified clients.

## Components & licences

DreamPlay builds on open-source components including Wine, Box64, FEX,
DXVK, VKD3D, Mesa/Turnip and WineD3D, each under its own licence. Only
components with proven provenance ship. Notices and SBOM live in `docs/`
(`docs/THIRD_PARTY_NOTICES.md`, `docs/LICENSE-RESOLUTION.md`). No final
licence statement for DreamPlay's own code is asserted in these notes.

## Install notes

- APK size and hash are omitted until a rebuild of the integrated tree
  is verified; verify any published copy against its build record.
- Minimum Android version, storage requirement, upgrade path, and known
  issues are not asserted in these notes because they were not measured
  or recorded for this lane. They must come from the build record, not
  from these notes.

## Thanks

Wine, Box64, FEX, DXVK, vkd3d-proton and Mesa projects, and every tester
who reported measured numbers instead of impressions.
