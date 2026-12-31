# DOTNET-MONO lane — Phase A (staging only)

Date: 2026-12-31. Exclusive path: `~/workspace/dreamplay-staging/lane-phasea-dotnet-mono/`.
No repo files touched, no binary downloaded or run, no DRM interaction.

## Inspection findings (evidence .NET/Mono was 0, not covered)

Repo inspected: `~/workspace/dreamplay-repo/`.

| Surface | Finding |
|---|---|
| `wine_addons/` | 4 MSIs present, nothing else: `wine-gecko-2.47.4-x86.msi` (55,187,968 B), `wine-gecko-2.47.4-x86_64.msi` (53,898,752 B), `wine-mono-10.1.0-x86.msi` (85,491,712 B), `wine-mono-9.0.0-x86.msi` (84,583,424 B). No licence file in the directory. |
| Code references | **No Java/Kotlin code references `wine-mono`/`wine-gecko` or installs/detects them.** Only hits: docs/SBOM (audit, licence resolution), `wine_startmenu.json` manual entries, `common_dlls.json` listing `mscoree.dll`/`mshtml.dll`, `WineUtils.java:192`. |
| Prefix update actively disables it | `WineUtils.updateWineprefix()` runs `wineboot -u` with `WINEDLLOVERRIDES=mscoree,mshtml=d` — Mono and Gecko are switched **off** during prefix update, and nothing switches them back on or installs them. |
| Only install path | Manual start-menu entries in `assets/wine_startmenu.json`: `control.exe appwiz.cpl install_mono` / `install_gecko`. No detection, no preset, no repair, no user guidance. |
| MS installer path is blocked | `assets/box64/default.box64rc`: `[*dotnetfx*]`, `[*ndp452-kb*]`, `[*ndp462-kb*]`, `[*ndp472-kb*]` all `BOX64_EXIT=1`. A user running a Microsoft .NET Framework installer gets a silent exit — currently unexplained anywhere. |
| WinComponents / compat presets | `assets/wincomponents/wincomponents.json` has direct3d/directsound/directmusic/directshow/directplay/xaudio/vcrun/wmdecoder — **no dotnet/mono component**. Compat matrix row ".NET/Mono simple → Office preset" is `NOT RUN` (`dreamplay-staging/compat/LEGAL-COMPAT-TESTS.md:66`); acceptance item "simple .NET/Mono application runs using only built-in presets" unchecked (`docs/ACCEPTANCE.md:77`). |
| Licence gate (decisive) | `docs/LICENSE-RESOLUTION.md`: both Wine Mono MSIs **excluded as-is, NOT VERIFIED** (hash unproven, mixed MIT/LGPL/GPL/Ms-PL/Apache/BSD, exact expression unverified); Gecko **in with notice** pending archived corresponding source + per-file licence list. `docs/SBOM-CLOSURE.md:85`: mono 9.0.0 is a second older Mono with no in-tree consumer — drop the duplicate. |

Conclusion: packages exist, capability does not. Detection/preset/repair had to be built, and any install step must be licence-gated.

## What was built (staging, ready to land)

`src/dreamplay/dotnet/DotNetMono.java` — pure Java 17, no I/O, no download, no process execution:

- **Catalog**: the 4 audited MSIs with version/arch/size/SHA-256 (from `docs/AUDIT-winlator-v11.3.0.md`) and licence state per `LICENSE-RESOLUTION.md`. `newest()` picks Mono 10.1.0 over 9.0.0.
- **Detection** from a caller-supplied `Snapshot` (game files, prefix files, `WINEDLLOVERRIDES`, CLR-header/import flags): classifies `NONE` / `NET_FRAMEWORK` (Wine Mono serves it) / `NET_MODERN` (hostfxr/coreclr/runtimeconfig — Mono does **not** serve it) / `MONO_BUNDLED` / `MS_FRAMEWORK_INSTALLER` (dotnetfx/ndp-kb, the Box64-blocked path); detects Mono/Gecko already in prefix and `mscoree`/`mshtml` disable overrides.
- **PE CLR-header parser** `peHasClrHeader(byte[])`: bounds-checked MZ/PE/COM-descriptor (directory 14) check for PE32 and PE32+, false on malformed input, never throws. This is the real managed-exe detector landing code feeds with exe bytes.
- **Presets**: `OFF` (`mscoree,mshtml=d`, matches current prefix-update behaviour), `MONO_FRAMEWORK`, `MONO_PLUS_GECKO` (embedded HTML), `MODERN_USER_SUPPLIED`. Install command reuses the existing start-menu `control.exe appwiz.cpl install_mono`.
- **Repair planner**: ordered, idempotent steps (`CLEAR_DISABLE_OVERRIDES` → install → verify; advise-skip-MS-installer; advise-user-supplied for modern .NET; flag duplicate Mono). **Licence gate enforced in code**: an install step is planned only if the package is on disk *and* `VERIFIED_FOR_RELEASE`; otherwise the plan carries `MONO_LICENCE_NOT_VERIFIED` / `GECKO_LICENCE_PENDING` / `*_PACKAGE_MISSING` blockers and never substitutes a download.

`test/dreamplay/dotnet/DotNetMonoTest.java` — 34 checks, plain-main harness (no JUnit dependency), incl. synthetic managed/native PE32+PE32+ images, override-parser edges, licence-blocked plan, missing-package plan, healthy-prefix plan, modern/installer advice, idempotence.

## Test evidence (measured this run)

```
$ JDK=~/tools/jdk-17.0.21.1+2 ./run-tests.sh
34 passed, 0 failed   (exit 0)
```

Strength label: **unit** (synthetic snapshots/PE bytes). NOT RUN: real Wine prefix, real MSI install, on-device .NET app — those need the licence gate cleared first and a device run; the acceptance item stays unchecked until then.

## Landing checklist for Leader (not done here, by design)

1. Clear licence gate: verify Mono 10.1.0 provenance + vendored COPYING/per-assembly map (or drop Mono and ship Gecko-only), archive Gecko corresponding source; then flip the catalog `LicenceState` values — planner unblocks automatically.
2. Drop `wine-mono-9.0.0-x86.msi` (duplicate, per SBOM-CLOSURE) — model flags it via `FLAG_DUPLICATE_MONO`.
3. Wire snapshot collection (list game/prefix files, read exe head bytes, current overrides) + preset UI + plan executor behind user confirmation; surface `ADVISE_SKIP_MS_INSTALLER` instead of Box64's silent exit.
4. Add a `dotnet` entry to `wincomponents.json` / compat preset only once 1–3 land; then run the own-source Mono hello/GUI compat row on device for acceptance evidence.

## Files

- `src/dreamplay/dotnet/DotNetMono.java`
- `test/dreamplay/dotnet/DotNetMonoTest.java`
- `run-tests.sh`
- `REPORT.md` (this file)
