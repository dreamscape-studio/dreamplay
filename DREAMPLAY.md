# DreamPlay

Legendary open-source game platform for Android — Windows and Linux games
you own, one library, automatic setup, plain-language repair.

Built on Winlator v11.3.0 (LGPL-2.1) with the DreamPlay layer:
device-aware smart setup (Adreno 610 never gets modern DXVK/DX12),
signed compatibility profiles, diagnostics with ordered fallbacks,
last-known-good rollback, store policy (GOG offline import, Epic behind
an unofficial-helper warning and kill switch, Steam library display via
the official API with your own key), reversible data-only mods,
deny-by-default WASM plugin policy, user-device streaming config,
encrypted sync logic, and a local-only developer mode with no tracking.

12-techniques layer (docs/TECHNIQUES-12.md): 23 inside candidates from the
58-candidate study integrated at config/policy/data/external/isolated/dev
level -- per-game cache caps and keys (Box64 DynaCache, FEX DiskCache,
Fossilize, DXVK-Sarek, Mesa), SGSR1 spatial upscale for Adreno 610 with
ZeroFG refused below Vulkan 1.3 class, restic+standby snapshot policy with
atomic promotion, anti-cheat warnings, Wine/DXVK log analyzer with local-only
crash policy, Apollo/Artemis external streaming pair, LocalSend/croc save
transfer policy, touch-overlay validation, honest frame/jank metrics,
chunked delta updates with A/B mark-good and anti-rollback floor, and
isolated ScummVM/OpenMW component gates. No upstream code from this set is
vendored yet; every component stays behind its licence/provenance gate and
device measurement on OPPO A74 is NOT TESTED.

Competitor merge K (docs/COMPETITORS-MERGE-K.md): best of 23 competitors
as original core code (no competitor code vendored; per-file licence
scope NOT VERIFIED) — Java launcher/workingDir/A: guard for the Dino
Storm gate, filedetect, local session analyzer, local mods journal,
HTML5 runtime policy without telemetry, power control, X++/DisplayX/
WineDirect selection policy (strong devices only), per-game log/save
manager (legitimate paths only), signed community-config diff/surgical
merge, Game Doctor with undo, signed runtime catalog, and GameHub-style
library UX without its tracking. Device behaviour on OPPO A74 is
NOT TESTED.

English navy/gold interface: 14 functional screens (Home, Library,
Game, Add/Import, Auto Setup, Install, Overlay, Repair, Stores, Linux,
Pro, Settings, Downloads, Controls) plus Mods/Plugins/Streaming/Sync
under Pro, all wired to the core logic and real device probes.
Simple surface, Pro depth. See docs/RELEASE-E2.md.

## Build

Android SDK 35, NDK 24.0.8215888, CMake 3.22.1, JDK 17, Gradle 8.7+.

    cd app && gradle assembleRelease   # signing via DREAMPLAY_KEYSTORE env vars

Core logic tests (595 core tests, 992 joint lane tests, pure Java, in app/app/src/test):

    javac -encoding UTF-8 -d /tmp/dp-test $(find app/app/src/main/java/com/dreamscape/dreamplay/core app/app/src/test/java -name '*.java')
    java -cp /tmp/dp-test com.dreamscape.dreamplay.core.CoreTests

## Honest status

- Release APK builds and packages: `com.dreamscape.dreamplay` 1.1.0,
  targetSdk 35, non-debuggable, release-signed locally (key outside repo).
- Dino Storm on OPPO A74: NOT TESTED yet on the real device.
  Winlator reached its login screen there; GameNative failed earlier
  with a Java/JNI error. No gameplay claim is made before the device gate.
- Licence resolution: see `docs/LICENSE-RESOLUTION.md`. Components whose
  provenance/corresponding source is not yet verified are excluded from
  any public release until rebuilt from pinned tags or hash-matched.
- No analytics, no tracking, no ads. Wine is not a sandbox: only run
  games and programs you trust. No DRM/anti-cheat bypass, no pirated games.

Store sign-in + rebuild/H merge L (docs/STORE-AUTH-L.md,
docs/REBUILD-MERGE-L.md): per-user sign-in with their own accounts —
Steam official OpenID display, Epic OAuth PKCE behind the unofficial
warning + kill switch + registered-client gate, GOG offline only; no
store password ever asked/stored/logged, tokens only in Android
Keystore-encrypted storage, logout/revoke and expiry enforced, planted
rejection tests. Rebuild merged: 11 proprietary assets deleted/replaced
(Wine builtin defaults, Liberation fonts, TimGM6mb), PulseAudio and
turnip/zink/virgl/d7vk/d8vk dropped with saved-container migration,
Box64 0.4.5 + Vortek/Gladio + 17 jniLibs rebuilt. GameNative H ported
as original Java (core/GameNativeLayer.java). SBOM:
docs/sbom-rebuild.cdx.json (84: resolved 19, rebuilt 20, replaced 5,
removed 9, dropped 22, unverified 8 gradle deps, excluded 1 rootfs).
Rootfs and gradle-lock are other paths; real store accounts and the
OPPO A74 / Dino Storm device gate are NOT TESTED yet.
