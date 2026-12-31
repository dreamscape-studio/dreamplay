# DreamPlay E2 — real in-app integration + release-defect fixes

Date: 2026-12-30. Branch `dreamplay` (local commit, not pushed).
Nero's explicit approval to process/build/run Winlator code for
DreamPlay is recorded in the lane brief (2026-12-30 15:32 EET).

## What changed

1. **Interface**: English navy/gold, 14 functional screens (Home,
   Library, Game, Add/Import, Auto Setup, Install, Overlay, Repair,
   Stores, Linux, Pro, Settings, Downloads, Controls) plus Mods,
   Plugins, Streaming and Sync under Pro. Every core class is wired to
   a real action (library CRUD/search/filter, SmartSetup with reasons,
   Diagnostics + fallback apply, LastGoodStore save/rollback, signed
   profile export/import, store policy with Epic ack + kill switch,
   Steam key in Android Keystore, component updates with SHA-256
   verification and rollback, mods conflict/load-order plans, WASM
   capability grants, streaming pairing, encrypted sync file + HTTPS).
   State survives rotation/process death (saved-instance state +
   preferences); selected-tab visual state; content descriptions and
   ≥48dp targets throughout.
2. **Real device probes** (`DeviceProbe`): GL renderer via EGL,
   Vulkan hardware version feature, total/available RAM, battery
   level/temperature/charging, Android thermal status. The hardcoded
   OPPO A74 reference profile is no longer presented as "this device".
3. **Core gaps fixed** (compat lane findings 1–6) with regression
   tests (`GapTests`): DX8 → DX9 preset/Sarek recording directX=8;
   DirectDraw/DX7 may use DXVK-Sarek (D7VK) on Adreno, legacy/modern
   still refused; `PerfMetrics.Stats.medianFps`; Dino preset at
   960×540 gate resolution; `Engine.BOX86_WOW64` models the 32-bit
   engine (OldJava32 uses it); Linux Light on weak tier uses Box64
   with a NOT VERIFIED warning for FEX.
4. **Release build type**: `release` is non-debuggable, minified,
   signed from a keystore supplied via environment variables outside
   the repo. `debug` is debuggable and unminified. ABI filter moved
   to `defaultConfig`.
5. **targetSdk 35** (was 28), storage permissions capped by
   `maxSdkVersion`, FileProvider authority is
   `${applicationId}.fileprovider`.
6. **Winlator branding leak removed** from user-visible strings
   (foreground-service notification, pt/ru app name). Legal notices
   remain in docs and the in-app Licences entry.
7. **Integrations**: see `docs/INTEGRATIONS-ANDROID.md` for the
   Android form and the precise blocker per integration.

## Honest risks / NOT TESTED

- **No device run.** No emulator route exists on this host (no KVM,
  arm64 image unsupported) and no real device is attached. Install,
  launch, navigation, screenshots, container creation and every game
  (including Dino Storm) are NOT RUN. Runtime strength: NOT RUN.
- **targetSdk 35 exec risk**: Android 10+ W^X rules restrict
  executing binaries from app storage for targetSdk ≥ 29; the
  Wine/Box64 model historically targeted 28 to avoid this. Whether
  containers still launch at targetSdk 35 must be proven on the
  OPPO A74 before any release claim. If exec is blocked, the fix is
  an exec-via-linker/memfd route or a documented targetSdk decision
  by Nero — not a silent revert.
- **Provenance gates unchanged**: Microsoft wincomponents/fonts/
  SONiVOX, unrebuilt Box64/rootfs/Turnip/WineD3D/jniLibs and other
  excluded/unverified components (provenance lane) still block a
  public release. This build is local only.
- **Release key custody**: the local release keystore lives outside
  the repo in the DreamScape workspace. A production key, its backup
  and its custody are Nero's decision before publishing.
- WASM execution and streaming video decode are BLOCKED as documented
  in `docs/INTEGRATIONS-ANDROID.md`; their policy/config/pairing
  layers work and refuse honestly.
