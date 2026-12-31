# DreamPlay Phase A — SBOM-EXCLUSIONS (staging only)

Date: 2026-12-31. Repo read-only: `~/workspace/dreamplay-repo`
HEAD `1ad734f650907e0ad60f58e1e60a311f5e038342`, app submodule `cdbf045aec5c1e942a187e0ab984c3a608b883d9`
(note: `docs/SBOM-CLOSURE.md` §3 was written at HEAD `d1f2ab0`; consumers below
re-measured at current HEAD with `git grep --recurse-submodules`, so submodule
code is included — a plain top-level `git grep` misses all `app/` consumers).
No repo edits, no downloads, no publishing. Acceptance unchanged, not
re-measured: 38.3%, 0/10 bullets, device NOT TESTED.

## Headline

| # | Component | Size (bytes) | Real code consumers | Verdict |
|---|---|---|---|---|
| 11 | wine-mono 9.0.0 x86 MSI | 84,583,424 | **0** | Delete outright; nothing breaks |
| 12 | rootfs_patches.tzst | 3,314,553 | 1 extract site, but payload is load-bearing | Split: fonts-only archive + de-wire or evidence the rest; naive delete silently breaks file manager/browser/7-Zip |
| 13 | container_pattern.tzst | 7,399,363 | 2 extract sites, 1 fatal | Regenerate from pinned Wine (existing flow) keeping filename; naive delete = no new containers |
| 14 | libfluidsynth-assetloader.so | 8,320 | Linked, but **0 symbols used** | Delete + 3 CMake lines; functionally dead code |

Removing all 4 from the SBOM: 44 → 40 components; `docs/check_sbom.py` warns
17 → 13 (each of the 4 contributes exactly 1 partial-licence warn, measured
by running the checker read-only at HEAD: `PASS fails=0 warns=17`).

---

## 11. wine-mono 9.0.0 — delete, zero consumers

Measured:
- `git grep -i --recurse-submodules 'wine-mono'`: 28 hits, **all** in
  `docs/` + `README.md:238`. `mono.*9\.0\.0`: 9 hits, all docs/SBOM.
  Zero hits in Java/C/CMake/Gradle/assets JSON.
- `wine_addons/` is repo-root only: no Gradle `sourceSets`/`assets.srcDirs`/
  `jniLibs` wiring references it (0 hits in `*.gradle*`), so the MSI is not
  packaged into the APK by any in-tree build rule found.
- The only Mono runtime surface is version-agnostic and currently disabled:
  `wine_startmenu.json:68-70` "Wine Mono (.NET Framework)" →
  `control.exe appwiz.cpl install_mono` (Wine's own installer mechanism,
  names no version/file), and `WineUtils.java:192` sets
  `WINEDLLOVERRIDES=mscoree,mshtml=d` (Mono/HTML disabled by default).
- File: `wine_addons/wine-mono-9.0.0-x86.msi`, 84,583,424 bytes, SHA-256
  `79f6c43100675566c112f4199b9ea7b944d338164b34bd91fa11b0b0a414e1c4`
  (matches `docs/AUDIT-winlator-v11.3.0.md:41`).

Exact patch steps:
1. `git rm wine_addons/wine-mono-9.0.0-x86.msi` (top-level repo; not a submodule).
2. `docs/sbom-dreamplay-1.2.0.cdx.json`: delete the component with bom-ref
   `pkg:generic/wine-mono-wine_addons-wine-mono-9.0.0-x86.msi@9.0.0`
   (currently line 224); same component in `docs/sbom-rebuild.cdx.json:114-130`.
3. `docs/THIRD_PARTY_NOTICES.md:219-220,248`: drop the 9.0.0 mention (keep 10.1.0).
   `docs/LICENSE-RESOLUTION.md:27` and `docs/AUDIT-winlator-v11.3.0.md:41,86`:
   annotate "removed <date>, superseded by 10.1.0-only" rather than rewriting
   audit history.
4. No code change. Keep the startmenu `install_mono` entry (it serves
   whichever Mono is eventually evidenced, currently 10.1.0 stays-partial).

What breaks: nothing in-tree. Repo shrinks 84,583,424 bytes; APK byte-size
should be unchanged (MSI was never packaged). Residual risk: an out-of-tree
release script copying `wine_addons/` wholesale — none found in repo
(`tools/`, `tests/` grep: 0 hits for `wine-mono-9`).

Test to prove: `git grep -i --recurse-submodules 'wine-mono-9\|mono.*9\.0\.0'`
returns only annotated history lines; `python3 docs/check_sbom.py` warns
17 → 16; `cd app && ./gradlew assembleDebug` green and APK size delta = 0
(± build nondeterminism); .NET/Mono acceptance bullet unchanged (still
NOT TESTED on device, gated on 10.1.0 evidence, not on 9.0.0).

## 12. rootfs_patches.tzst — split, do not naive-delete

Measured:
- File: `app/app/src/main/assets/rootfs_patches.tzst` (app submodule),
  3,314,553 bytes, SHA-256
  `ad03f921bfdd5aca62117d06d2f155bec6220d9f743b5be65c735673d6b6672c`, 60 entries.
- Sole extract consumer: `XServerDisplayActivity.java:1069`
  `applyGeneralPatches()` (called from `setupWineSystemFiles():447` when
  appVersion/rfsVersion/wineprefix changed). Return value ignored;
  `TarCompressorUtils.extract` returns `false` on missing asset
  (`TarCompressorUtils.java:111-118`) — so deleting the asset does **not**
  crash, it silently skips all patches. Worse: line 1068 first deletes
  `<rootDir>/opt/apps`, so an upgrade would delete installed apps and
  restore nothing.
- Payload consumers (textual, `--recurse-submodules`, fixtures excluded):
  - `wfm.exe`: default file manager — `XServerDisplayActivity.java:979`
    (`cmdArgs` fallback), `wine_startmenu.json:46` "Computer".
  - `winhandler.exe`: `XServerDisplayActivity.java:985`;
    `WineUtils.java:114` registers it as WineBrowser `Browsers` handler.
  - 7-Zip (`7z.dll/7zFM.exe/7zG.exe`): `WineUtils.java:100-103` WFM context
    menu (Open Archive/Extract Here/Extract to Folder),
    `wine_startmenu.json:6-7`.
  - `winpreexec`: `assets/box64/default.box64rc:4,110,113` `WINPREEXEC=winpreexec`.
  - dmz cursors (15 files): `DesktopHelper.java:68` theme `dmz`.
  - `GPUInfo.exe`/`TestD3D.exe`/`winaddons.exe`: startmenu only
    (`wine_startmenu.json:37-42,83`; winaddons = "Steam (Legacy)" installer).
  - `libcdio.dll`, `libasound_module_pcm_android_aserver.so`, Liberation
    fonts: 0 textual consumers — loaded by name at runtime (Wine/ALSA/
    fontconfig), so "unused" is NOT proven for these three.

Exact patch steps (recommended split, keeps filename so code is untouched
for the evidenced part):
1. Rebuild `rootfs_patches.tzst` containing only the evidenced subset:
   12 Liberation TTFs + `usr/share/licenses/dreamplay/LiberationFonts.copyright`
   (+ parent dirs). Same asset path/name → `XServerDisplayActivity:1069`
   unchanged. Record new SHA-256/size/entry-count in SBOM; component becomes
   verified OFL-1.1 instead of partial (warns −1) — or rename component to
   `rootfs_patches (Liberation fonts only)`.
2. For each dropped payload, either (a) evidence/rebuild it into its own
   archive+SBOM component, or (b) de-wire in the same commit:
   - wfm: fallback at `XServerDisplayActivity:979` → `winefile.exe`;
     remove/repoint startmenu "Computer" (`wine_startmenu.json:44-47`).
   - winhandler: remove `WineUtils:114` WineBrowser registration (or point
     to evidenced handler); check `XServerDisplayActivity:985` caller path.
   - 7-Zip: remove `WineUtils:100-103` context-menu registration and
     startmenu entry; archive extraction feature is lost until evidenced
     7-Zip (LGPL+unRAR restriction needs its own audit) is vendored.
   - winpreexec: remove 3 `WINPREEXEC` lines in `default.box64rc` — first
     confirm what it does at runtime (no source in tree; behaviour change
     risk is unquantified, flag for device test).
   - dmz: change `DesktopHelper:68` theme to an evidenced cursor theme or
     vendor dmz licence (X11/MIT-style, needs in-archive licence file).
   - GPUInfo/TestD3D/winaddons: remove 3 startmenu entries; winaddons
     removal also removes the in-app Steam (Legacy) installer entry —
     product decision, surface to Nero. **Landed for winaddons only
     2026-12-31** (app `bcd40a6f`): Steam (Legacy) startmenu entry
     removed and `rootfs_patches.tzst` repacked 60 -> 59 entries
     dropping only `./opt/apps/winaddons.exe`, all remaining members
     byte-identical (3,314,553 -> 3,289,229 bytes, SHA-256
     `7080c4582726fbed5131093d78a3fd316ec60e6612821ea626ba102e0fd07905`);
     GPUInfo/TestD3D and the rest of the split remain open, component
     stays partial/exclude-from-release, SBOM warns unchanged at 15.
     Measurements above are the pre-removal record.
   - libcdio/ALSA module: do not drop on grep evidence alone; runtime-load
     test first (below), or evidence them (libcdio GPL-3.0, ALSA LGPL —
     both need source/licence vendoring).
3. Update SBOM component (hash/size/name) + `docs/THIRD_PARTY_NOTICES.md:331`,
   `docs/REBUILD-MERGE-L.md:11,26` references.

What breaks if done naively (asset deleted, no de-wiring): silent loss of
file manager default, browser handler, 7-Zip menus, cursor theme, fonts;
dead startmenu/registry entries pointing at missing exes; `/opt/apps`
wiped on upgrade with nothing restored. No crash — which makes it easy to
ship broken unnoticed.

Test to prove: `tar --zstd -tf` listing diff (60 → fonts-only count) +
licence-file grep ≥1 covering every remaining file; build green; fresh
container + upgraded container (version-bump trigger) both reach desktop;
file-manager/browser/archive/cursor/font checks on device (NOT TESTED here);
`check_sbom.py` warns −1 and hash matches new archive.

## 13. container_pattern.tzst — regenerate, keep filename

Measured:
- File: `app/app/src/main/assets/container_pattern.tzst`, 7,399,363 bytes,
  SHA-256 `8ae3a4fee33e86da26826395650bb07c6f49ce94629ea4b9442bc633b6b8ca33`,
  447 entries, 0 licence/copying/notice files (re-measured).
- Consumers: `ContainerManager.java:249` `extractContainerPatternFile()`
  (main Wine version branch) → on failure `createContainer():113-116`
  deletes the container dir and returns `null`: **new-container creation
  totally breaks** if the asset is missing. After extract it copies common
  DLLs per `assets/common_dlls.json` (`copyCommonDlls:236-245`), so pattern
  and `common_dlls.json` are a matched pair (`tools/dreamplay-gates/RUNBOOK.md:59`
  already says regenerate both together).
- Second extract: `RootFSInstaller.java:126` `generateCompactContainerPattern()`
  — no caller found in tree (dev/maintenance utility, currently dead).
- Existing generation flow for user-installed Wine: `WineInstaller.java:66`
  compresses a generated `.wine` prefix to
  `container-pattern-<version>.tzst` — the machinery to regenerate a pattern
  from a real Wine run already exists in-tree.

Exact patch steps (recommended option A — regenerate, zero code change):
1. Generate a fresh prefix from the pinned main Wine build (wineboot via the
   `WineInstaller.generateWineprefix` path or equivalent), with
   Gecko/Mono disabled (`WINEDLLOVERRIDES=mscoree,mshtml=d`, cf.
   `WineUtils:192`) so no unevidenced payload enters the template.
2. Compact it exactly as `RootFSInstaller.generateCompactContainerPattern`
   does: remove DLLs byte-identical to `/opt/wine/lib/wine/{x86_64,i386}-windows`
   into a regenerated `common_dlls.json`; compress `.wine` at level 22.
3. Add licence bundle inside the archive (Wine LGPL-2.1-or-later grant text
   for the pinned build + manifest listing every remaining file with its
   origin: generated registry/config vs Wine-built DLL) — this is what
   converts the component from partial to verified.
4. Replace asset + `common_dlls.json` together; update SBOM hash/size;
   record generation record (Wine pin, date, command) in
   `docs/REBUILD-MERGE-L.md` or successor.
Option B (generate prefix on first container creation, ship no template):
reuses `WineInstaller` flow for main Wine too, but is a real code patch to
`ContainerManager:247-268`, makes first container creation slow/fragile,
and still needs the licence story for generated files. Not recommended
while option A is available.

What breaks: naive deletion → `createContainer` returns null, no new
containers (existing/duplicate containers unaffected). Regeneration risk:
registry/prefix drift vs old template (settings, drive mappings, user
dirs) — must diff entry lists old vs new and account for every delta.

Test to prove: entry-list diff 447 vs new count, every delta explained;
licence grep inside archive ≥1 and manifest covers 100% of files; fresh
install → create container succeeds, `common_dlls.json` copy step finds
every listed DLL in `/opt/wine/...` (no missing-file copies), container
launches to desktop/winecfg on device (NOT TESTED here);
`check_sbom.py` warns −1, hash matches.

## 14. libfluidsynth-assetloader.so — delete, dead link

Measured:
- File: `app/app/src/main/jniLibs/arm64-v8a/libfluidsynth-assetloader.so`,
  8,320 bytes, SHA-256
  `f3c3c5d214e0ecdfbefee85f22a02609529261977dd7f2e4cc6ff4286bf0fbd0`.
- Build consumer: `app/app/src/main/cpp/midihandler/CMakeLists.txt:16-17`
  (IMPORTED) and `:70` (linked into `midihandler`).
- **Zero functional consumers**: `midihandler.c` (163 lines, the only source
  in the target) contains 0 references to assetloader symbols
  (`grep -E 'asset|sfloader|NativeHandler|setAsset'` → only fluidsynth API).
  The JNI entry it exports,
  `Java_fluidsynth_androidextensions_NativeHandler_setAssetManagerContext`,
  has no Java class in tree (`NativeHandler`/`setAssetManagerContext`:
  2 hits each, both in docs/SBOM).
- Soundfonts don't need it: loaded by filesystem path —
  `fluid_synth_sfload(synth, path, 0)` (`midihandler.c:101`), path from
  `GeneralComponents.getDefinitivePath()` which copies the builtin `.sf2`
  from assets to cache dir first; `MIDIHandler.java:57` loads only
  `midihandler`, `WinHandler.java:374-375` / `SoundFontTestDialog.java:24`
  pass file paths.
- Exported symbols (for the record, `nm -D --defined-only`):
  `asset_open/read/seek/tell/close`, `new_fluid_android_asset_sfloader`,
  `fluid_android_asset_manager`, the JNI setter above. NEEDED:
  libfluidsynth/libandroid/liblog/libm/libdl/libc.

Exact patch steps:
1. `git -C app rm app/src/main/jniLibs/arm64-v8a/libfluidsynth-assetloader.so`
2. `CMakeLists.txt`: delete lines 16-17 (imported target) and line 70
   (`libfluidsynth-assetloader` in `target_link_libraries(midihandler …)`).
3. SBOM: delete component `jnilib:libfluidsynth-assetloader.so`
   (`docs/sbom-dreamplay-1.2.0.cdx.json:1794`, `sbom-rebuild.cdx.json:1731`);
   drop mention in `docs/REBUILD-MERGE-L.md:30`.
4. No Java/C change needed. (Replacement own-implementation is unnecessary
   unless asset-direct soundfont loading is wanted later; if so, implement
   the 7 symbols above from the FluidSynth sfloader callback API under a
   stated licence — a new lane, not a blocker.)

What breaks: nothing functional found. Only risk is link-time: if the
current build records `DT_NEEDED libfluidsynth-assetloader.so` in
`libmidihandler.so` (no `--as-needed` dropping), step 2 is exactly what
removes that dependency; skipping step 2 while deleting the .so would
break the native build/load.

Test to prove: `assembleDebug` green; `readelf -d` on built
`libmidihandler.so` shows no `NEEDED libfluidsynth-assetloader.so`;
APK `unzip -l` has no assetloader entry; MIDI/soundfont smoke (SoundFont
test dialog plays, WinHandler loads default soundfont) on device
(NOT TESTED here); `check_sbom.py` warns −1.

---

## Cross-cutting patch order

1. **11 + 14 first** (pure deletions, no behaviour change): SBOM 44 → 42,
   warns 17 → 15. One commit each, submodule commit for 14 + gitlink bump.
2. **12 split** (archive rebuild + de-wiring decisions; winaddons/Steam and
   winpreexec need owner/product call): warns → 14, component verified.
3. **13 regenerate** (needs pinned-Wine generation run + manifest): warns
   → 13, component verified. Largest effort, do last.
4. After each: `python3 docs/check_sbom.py` (and `--strict` fail count
   drops by the same delta), build green, update
   `docs/THIRD_PARTY_NOTICES.md` + SBOM hashes in the same commit.
   Note rootfs.tzst (§4 of SBOM-CLOSURE) remains a separate blocker —
   none of these 4 fixes it.

## NOT TESTED / limits

- No build, emulator, or device run in this lane (staging/read-only);
  all "what breaks" claims are from code-path reading + grep, device
  behaviour NOT TESTED. Acceptance 38.3%, 0/10, unchanged.
- Runtime-by-name loading (libcdio, ALSA module, fonts, winpreexec) cannot
  be excluded by grep; flagged per-component above.
- Out-of-tree release scripts referencing `wine_addons/` cannot be seen
  from the repo; none found in-tree.
