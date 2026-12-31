# DreamPlay Phase A — ROOTFS-PLAN (rebuild / remove plan)

Date: 2026-12-31. Staging only: `~/workspace/dreamplay-staging/lane-phasea-rootfs-plan/`.
No repo edits, no downloads, no publishing, no full extract, nothing executed from the archive.
Inputs read: `dreamplay-repo/docs/SBOM-CLOSURE.md` §4 (+§3 for the two sibling archives),
`RootFSInstaller.java`, `RootFS.java`, `WineInfo.java` (main Wine version), `glibc_patches/` listing,
assets listing, and `tar --zstd -tf/-tvf` listings of `rootfs.tzst` (head + full listing parsed for
counts/sizes only). Companion file: `rootfs-inventory.tsv` (all 3,309 entries: mode, size, path, link target).

## 0. Verdict in one paragraph

`rootfs.tzst` is not a data blob that can be papered over: it is a complete aarch64 glibc userland
plus a full Wine 10.10 (custom) install, it is the single largest thing in the APK, and it carries
**zero** licence files. There are exactly two honest exits, matching SBOM-CLOSURE §4: **(A) rebuild it
from pinned sources with a licence bundle inside and add it to the SBOM**, or **(B) remove it from the
APK and deliver the same rebuilt artefact through a pinned, hash-verified first-run download**.
"Generate it on first run" is **not** a third exit for the binaries (a phone cannot compile Wine/glibc);
first-run generation only works for the Wine *prefix* (`container_pattern.tzst`), caches and symlinks.
Keeping the current archive while excluding it from the SBOM is the one option that must not ship.
Recommended: **A first (rebuild + bundle, still in-APK), then optionally B as a size optimisation**
once A exists — B without A just moves an unevidenced binary from the APK to a server.

## 1. Measured facts (this lane, 2026-12-31)

| Fact | Measured value |
|---|---|
| Archive | `app/app/src/main/assets/rootfs.tzst`, 65,254,618 bytes (62.23 MiB) |
| SHA-256 | `aeea2938cc63b0708cb2da999b5a0e3915229b6ab4eac13de061c87f34ffc1dc` (matches SBOM-CLOSURE §4) |
| Entries | 3,309 = 2,899 regular files + 252 symlinks + 158 directories; 505 executable regular files |
| Uncompressed total | 412,624,766 bytes (393.51 MiB); compression ratio 15.8% |
| Licence/copying/notice/copyright/authors/changelog filenames inside | **0** |
| Assets dir total | 98,978,911 bytes; rootfs alone is 65.9% of it |
| In DreamPlay-1.3.0.apk (106,349,641 bytes) | `assets/rootfs.tzst` stored deflated at 64,944,030 bytes = **61.1% of the APK** |
| Code consumer | `RootFSInstaller.FILENAME="rootfs.tzst"`, `LATEST_VERSION=23`, `UPDATE_WINEPREFIX_VERSION=16`; `installIfNeeded()` extracts to `filesDir/rootfs`, preserving `home/` and `opt/installed-wine`, clearing the rest of `opt/` |
| Layout contract | `RootFS.java`: wine at `/opt/wine`, libs at `/usr/lib`, home `/home/xuser`, prefix `/home/xuser/.wine`, tmp `/tmp`, version file `.winlator/.rfs_version` |
| Main Wine identity | `WineInfo.MAIN_WINE_VERSION="10.10"`, identifier `wine-10.10-custom` — i.e. a **patched/custom** Wine, not stock |
| In-tree patches that must be in the build | `glibc_patches/sysdeps/unix/sysv/linux/{android_sysvshm.c,.h,shmat,shmctl,shmdt,shmget}.c` (6 files) |

### 1.1 Inventory by top directory (entries / uncompressed bytes)

| Path | Entries | Bytes | MiB | Share |
|---|---:|---:|---:|---:|
| `opt/wine` | 1,687 | 317,056,762 | 302.37 | 76.8% |
| `usr/lib` | 705 | 77,846,480 | 74.24 | 18.9% |
| `usr/share` | 866 | 17,258,751 | 16.46 | 4.2% |
| `usr/bin` | 3 | 445,720 | 0.43 | 0.1% |
| `etc` | 34 | 11,078 | 0.01 | ~0 |
| `var` | 3 | 5,975 | 0.01 | ~0 |
| `bin`→`usr/bin`, `lib`, `home/`, `tmp/` | 4 | 0 | 0 | 0 |

### 1.2 Inventory categories (the rebuild units)

| # | Category | Path | Entries | MiB | What it is |
|---|---|---|---:|---:|---|
| C1 | Wine PE DLLs/EXEs, 32-bit | `opt/wine/lib/wine/i386-windows` | 738 | 141.71 | WoW64 half of Wine |
| C2 | Wine PE DLLs/EXEs, 64-bit | `opt/wine/lib/wine/x86_64-windows` | 751 | 141.57 | native-arch PE half |
| C3 | Wine unix `.so` drivers | `opt/wine/lib/wine/x86_64-unix` | 33 | 5.73 | win32u, opengl32.so, etc. |
| C4 | Wine data | `opt/wine/share/wine` | 136 | 10.95 | nls (76 files, 9.83 MiB incl. `sortdefault.nls` 3.22 MiB), fonts, themes (`light.msstyles` ×2 = 14.47 MiB, largest single files) |
| C5 | Wine launchers | `opt/wine/bin` | 25 | 2.41 | `wine`, `wineserver`, rest mostly symlinks to `wine` |
| C6 | glibc core + gconv + locale | `usr/lib/libc.so.6,libm,libpthread,…`, `usr/lib/gconv` (257, 19.41 MiB), `usr/lib/locale` (43, 8.45 MiB), `usr/share/i18n` (602, 14.96 MiB), `usr/bin/{localedef,locale}`, `etc/ld.so.cache`, `var/db/Makefile` | ~950 | ~44 | aarch64 glibc with Android SysV-shm patches; `ld-linux-aarch64.so.1` present |
| C7 | Runtime libraries | `usr/lib/lib*.so*` top level | 126 real `.so` files (+~200 soname symlinks) | 35.72 | see §2.2 list |
| C8 | GStreamer plugins | `usr/lib/gstreamer-1.0` | 35 | 8.95 | incl. `libgstlibav.so` 3.76 MiB (FFmpeg-backed — licence config unknown) |
| C9 | Other lib subdirs | `usr/lib/{pulseaudio,krb5,getconf,mpg123,audit,x86_64-linux-gnu}` | ~26 | ~1.6 | plugin/config dirs |
| C10 | Shared data | `usr/share/{X11,locale,alsa,fontconfig,cmake,et,xml,gettext,examples}` | 264 | 1.50 | X11/ALSA/fontconfig data, gettext `.mo` |
| C11 | Config skeleton | `etc/{fonts,alsa,pulse,resolv.conf,rpc,ld.so.cache}` | 34 | 0.01 | incl. `android_aserver.conf`, fontconfig conf.d symlinks (21) |

Extension census (bytes): `.dll` 1,184 files / 227.32 MiB; `.so*` 669 / 71.24 MiB; `.exe` 207 / 30.42 MiB;
no-extension 595 / 24.03 MiB; `.msstyles` 2 / 14.47 MiB; `.nls` 76 / 9.83 MiB; `.gz` 233 / 2.92 MiB
(mostly i18n charmaps); `.tlb` 8, `.cpl` 12, `.sys` 36, `.drv` 12, `.ocx` 10, `.acm` 10, `.ttf` 6, `.fon` 50.

Sibling archives measured for context (same assets dir): `rootfs_patches.tzst` 3,314,553 bytes,
60 entries, 7,719,596 uncompressed (SBOM-CLOSURE §3 #12, exclude-as-is);
`container_pattern.tzst` 7,399,363 bytes, 447 entries, 55,885,924 uncompressed (§3 #13, exclude-as-is).
Any rootfs decision that ignores these two leaves two more unevidenced archives shipping.

## 2. Pinned sources needed for a rebuild

Rule for every row: exact upstream version + commit/tag + source-archive SHA-256 + the licence file
from that exact source, recorded in `rootfs-manifest.json` (§3) **before** the build is trusted.
Filename-derived version hints below are hints only (soname ≠ release); each must be confirmed from
the pinned source, never asserted from the filename.

### 2.1 Wine (C1–C5, 302.37 MiB — the bulk)

- Wine **10.10** source at the exact tag/commit, **plus the complete custom patch set** that makes it
  `wine-10.10-custom`. The patch set is the critical unknown: it is not in this repo. Without it the
  rebuild is a different Wine and game-compat behaviour will drift. First task of the rebuild lane:
  locate/reconstruct the patch list (Winlator upstream is the obvious provenance) and vendor it as
  numbered patches with per-patch licence (Wine is LGPL-2.1-or-later upstream; patches inherit it).
- Cross toolchains pinned: mingw-w64 (i386 + x86_64 PE halves), aarch64 gcc/clang for unix `.so`s,
  with versions + hashes recorded; build flags (`--enable-archs=i386,x86_64` style WoW64 config,
  disabled/enabled drivers) written into the manifest.
- Wine's own data (nls/fonts/themes) comes from the same source tree — no separate pin, but the
  licence bundle must include Wine's `LICENSE`/`COPYING.LIB` and the font licences inside `share/wine/fonts`.

### 2.2 Runtime libraries (C7–C9) — one pin per upstream

From the 126 real top-level `.so` files, grouped by upstream (soname hints in brackets):

| Upstream | Files in archive | Licence family to verify from source |
|---|---|---|
| glibc (+ in-tree `glibc_patches`) | libc/libm/libpthread/libdl/librt/libresolv/libnss_*/ld-linux/gconv/locale/i18n/localedef | LGPL-2.1-or-later + per-file exceptions; data files have own notices |
| GCC runtime | libstdc++.so.6.0.32, libgcc_s.so.1 | GPL-3.0-or-later WITH GCC-exception-3.1 |
| GStreamer core/base/good/bad/ugly + gst-libav | ~30 `libgst*.so.0.2501.0` + 35 plugins | LGPL-2.1-or-later; **gst-libav pulls FFmpeg — its configure flags decide LGPL vs GPL vs nonfree; unknown today = highest-risk item after fdk-aac** |
| fdk-aac | libfdk_aac.so (1.64 MiB, unversioned soname) | **Fraunhofer FDK licence — not a standard free licence; redistribution terms must be checked explicitly, replacement (e.g. native AAC) may be required** |
| GLib/GIO/GObject/GModule/GThread/GIRepository | `*.so.0.8200.2` (glib 2.82 hint) | LGPL-2.1-or-later |
| GnuTLS + Nettle/Hogweed | libgnutls.so.30.39.0, libnettle.so.8.9, libhogweed.so.6.9 | LGPL-2.1-or-later / LGPL-3.0-or-later-or-GPL-2.0-or-later (verify per lib) |
| MIT Kerberos | libkrb5/libk5crypto/libgssapi_krb5/libkdb5/… | MIT-style (verify exact text) |
| X11/xcb stack | libX11.so.6.4.0, libXext/Xfixes/Xrandr/Xrender/Xcursor/Xi/Xcomposite/Xau/Xdmcp/Xxf86vm, libxcb + 7 xcb-* | MIT/X11-style per lib |
| Mesa loader pieces | libglapi, libdrm.so.2.123.0, libvulkan.so.1.3.301 | MIT |
| ALSA + PulseAudio | libasound.so.2.0.0, libatopology, libpulse*.so.0.24.3 | LGPL-2.1-or-later |
| FreeType + Fontconfig + Expat | libfreetype.so.6.20.2, libfontconfig.so.1.14.0, libexpat.so.1.6.8 | FTL/GPL-2.0-or-later dual; MIT-style; MIT |
| Image/codec misc | libjpeg.so.8.3.2, libpng16.so.16.44.0, libmpg123/libsyn123/libout123, libsndfile.so.1.0.37, libogg, libmpeg2/libmpeg2convert | IJG/BSD-style; libpng; LGPL-2.1-or-later; LGPL-2.1-or-later; BSD-3; GPL-2.0-or-later (mpeg2 — verify) |
| Compression/misc | libz.so.1.3.1, libzstd.so.1.5.6, libbz2.so.1.0.8, libbrotli{common,dec,enc}.so.1.1.0, libffi.so.7.1.0, libcom_err, libverto | Zlib; BSD-3/GPL-2.0 dual; bzip2; MIT; MIT; MIT-style |

That is roughly **30 upstream pins**. This is why "just add a licence file" cannot work: the bundle
needs ~30 grants, and at least two components (fdk-aac, gst-libav/FFmpeg) may need replacement or a
configure-flag change rather than paperwork.

### 2.3 Data/config (C6 data, C10, C11)

- glibc `i18n`/locale/gconv data: same glibc pin, but keep the data-file notices; consider pruning (§5).
- ALSA/X11/fontconfig data: same pins as their libs; fontconfig `conf.avail` targets of the
  `etc/fonts/conf.d` symlinks must exist in the rebuilt tree or the symlinks dangle.
- Hand-written config (`etc/alsa/conf.d/android_aserver.conf`, `etc/pulse/client.conf`,
  `etc/resolv.conf`, `etc/rpc`): DreamPlay/Winlator-authored — state licence in the manifest;
  `etc/ld.so.cache` is **generated**, never shipped from a stale build (§4).

## 3. Licence bundle design (inside the archive + in the repo)

Layout inside the rebuilt `rootfs.tzst` (mirrors the existing `rootfs_patches` precedent
`usr/share/licenses/dreamplay/LiberationFonts.copyright`):

```
usr/share/licenses/dreamplay/
  ROOTFS-MANIFEST.json        # machine-readable: every component, version, source URL+SHA-256,
                              # patch list, build flags, SPDX expression, licence file path
  ROOTFS-NOTICES.txt          # human-readable concatenation, generated from the manifest
  wine/LICENSE  wine/COPYING.LIB  wine/PATCHES.txt
  glibc/COPYING  glibc/LICENSES/…  glibc/PATCHES.txt   (android_sysvshm et al.)
  gcc-runtime/COPYING.RUNTIME
  gstreamer/…  ffmpeg/… (or gst-libav removal note)  fdk-aac/… (or replacement note)
  glib/… gnutls/… nettle/… krb5/… x11/… xcb/… mesa/… alsa/… pulseaudio/…
  freetype/… fontconfig/… expat/… jpeg/… png/… mpg123/… sndfile/… ogg/… mpeg2/…
  zlib/… zstd/… bzip2/… brotli/… libffi/… com_err/… verto/…
```

Rules that make it a gate, not decoration:

1. **Generated, never hand-edited**: `tools/rootfs/build_rootfs.py` (new, repo-side) emits the bundle
   from `rootfs-manifest.json`; CI fails if a shipped `.so`/DLL has no manifest row or a manifest row
   has no licence file in the archive (the exact inverse of today's 0-licence-file state).
2. **SBOM row**: rootfs becomes the 45th SBOM component with hash = rebuilt archive SHA-256 and an
   SPDX expression that is the conjunction of the manifest rows; `docs/check_sbom.py --strict` must
   pass for this row (no `partial-not-verified`).
3. **Corresponding source**: LGPL/GPL components require source availability — archive the exact
   pinned source tarballs + patches beside the release (release asset `rootfs-sources.tar.zst` with
   its own SHA-256 in the manifest), not just "available upstream" links that can rot.
4. **In-app surface**: Settings → About → Third-party notices reads `ROOTFS-NOTICES.txt` from the
   installed rootfs, so the notices the user sees are the notices that shipped.
5. Bundle size estimate (not measured): ~30 licence texts + manifest ≈ 0.3–1.0 MiB uncompressed,
   well under 1% of the archive. Negligible against 62.23 MiB.

## 4. First-run generation alternative — what it can and cannot do

| Piece | Generate on first run? | How / why not |
|---|---|---|
| Wine prefix (`container_pattern.tzst`, 7.10 MiB in APK) | **Yes — recommended** | Run `wineboot --init` from the installed Wine on first container creation, then apply the evidenced extras (fonts from split `rootfs_patches`). Deletes a 447-entry, 0-licence archive and the `generateCompactContainerPattern` dedup hack becomes unnecessary. Cost: first-container creation takes longer (measure on device; NOT TESTED here) and `common_dlls.json` logic must be retired carefully. |
| `etc/ld.so.cache`, fontconfig cache, locale archive | **Yes** | Regenerate with the shipped `ldconfig`-equivalent/localedef on first install; never ship a cache built on another machine. Saves only KBs but removes a staleness class. |
| Symlinks (252), config skeleton (C11), `home/xuser` tree | **Yes** | Create from a manifest list in `RootFSInstaller` instead of shipping them; trivial size, better auditability. |
| Wine binaries (C1–C5, 302 MiB) | **No** | Compiling Wine on-device is infeasible (toolchain, hours, RAM). Must ship or download prebuilt. |
| glibc + runtime libs (C6–C9, ~91 MiB) | **No** | Same reason. Prebuilt, pinned, bundled — or downloaded pinned. |
| Download-on-first-run instead of in-APK | **Yes, as delivery, not as licence fix** | APK drops by 64,944,030 bytes (measured, §5); first run needs network + ~62 MiB download, hash-pinned in code, resumable, with offline failure state. The downloaded artefact still needs the full §2/§3 treatment — distribution is distribution. |

## 5. Size impact (measured where stated)

| Option | APK size | First-run cost | Notes |
|---|---:|---|---|
| Today (1.3.0 measured) | 106,349,641 B | extract 393.51 MiB | rootfs = 61.1% of APK |
| A. Rebuilt rootfs in-APK (+ licence bundle) | ≈ today + <1 MiB (estimate) | same | licence-clean, offline-safe; pruning below can offset the bundle |
| B. Remove from APK, pinned download | **≈ 41,405,611 B** (106,349,641 − 64,944,030, before downloader code) | +62.23 MiB download, then extract | needs hosting decision (owner), update channel, hash pinning, failure UX |
| B + prefix generation (§4) | further −7,335,168 B (container_pattern in-APK size, measured) → ≈ 34.1 MB | + wineboot time | also removes an exclude-from-release archive |
| Prune candidates inside A (uncompressed, measured; compressed saving will be smaller and must be re-measured) | gconv 19.41 MiB, i18n 14.96, locale 8.45, `light.msstyles` ×2 14.47, winedbg.exe ×2 8.62, GStreamer plugins 8.95 | — | **Do not prune blind**: gconv/locale/i18n break non-English games; msstyles/winedbg removal changes Wine behaviour. Each prune needs a compat test row. Listed as candidates only. |

Installed footprint today: 393.51 MiB rootfs + 53.29 MiB container pattern per the listings,
before containers/games. Option B does not reduce installed size, only APK/download-at-install size.

## 6. Exact steps / commands

Phase 0 — freeze evidence (no build): 
```bash
cd ~/workspace/dreamplay-repo
sha256sum app/app/src/main/assets/rootfs.tzst   # expect aeea2938…c1dc
tar --zstd -tf app/app/src/main/assets/rootfs.tzst | wc -l   # expect 3309
tar --zstd -tf app/app/src/main/assets/rootfs.tzst | grep -ciE 'licen[cs]e|copying|notice'  # expect 0
```

Phase 1 — provenance (the long pole): for each §2 row, record version+source+SHA-256+licence in
`tools/rootfs/rootfs-manifest.json`; locate the Wine custom patch set and the glibc patch provenance;
decide fdk-aac (keep-with-terms vs replace) and gst-libav/FFmpeg (flags vs drop plugin).
Gate: manifest covers 100% of the 126 top-level `.so`s, C1–C5, and every `usr/share` subtree;
anything uncovered is removed from the build, not waved through.

Phase 2 — reproducible build (new `tools/rootfs/`, owner-approved lane):
```bash
tools/rootfs/fetch_sources.sh        # pinned URLs only, verifies SHA-256, fails closed
tools/rootfs/build_rootfs.py --manifest tools/rootfs/rootfs-manifest.json \
    --out build/rootfs.tzst --licence-bundle --source-archive build/rootfs-sources.tar.zst
tar --zstd -tf build/rootfs.tzst | grep -c 'usr/share/licenses/dreamplay/'   # must be > 30
python3 docs/check_sbom.py docs/sbom-dreamplay-1.2.0.cdx.json --repo . --strict  # rootfs row must pass
```
Deterministic archive: sorted entries, fixed mtime/uid/gid, `zstd -19` (match current ratio class),
so the SHA-256 in the SBOM is reproducible from the manifest.

Phase 3 — swap + version bump (repo edit, separate approved lane):
replace `app/app/src/main/assets/rootfs.tzst`, bump `RootFSInstaller.LATEST_VERSION` 23 → 24
(and `UPDATE_WINEPREFIX_VERSION` only if Wine version changes), regenerate prefix on first run
(delete `container_pattern.tzst` + `common_dlls.json` path), split `rootfs_patches.tzst` to
evidenced files only (Liberation fonts ship; the rest per SBOM-CLOSURE §3 #12).
Verify: `./gradlew assembleDebug`, install on device/emulator, first-run extract, create container,
launch a known game, check Settings→notices renders `ROOTFS-NOTICES.txt`. Device = NOT TESTED until then.

Phase 4 (optional, after A ships) — delivery split: move the rebuilt archive to a pinned release
asset; `RootFSInstaller` downloads with SHA-256 check + resume + offline error; keep an
"offline/full" APK flavour if owner wants no-network installs. Never ship B before A.

Removal-only path (if owner chooses to drop the feature instead): delete `rootfs.tzst` from assets,
make `installIfNeeded()` a no-op with a clear "runtime not included" state, remove/guard every
`opt/wine` consumer — this guts the app's core purpose and is listed only for completeness.

## 7. Risks

| Risk | Severity | Mitigation |
|---|---|---|
| Wine custom patch set unrecoverable → rebuilt Wine ≠ shipped Wine, compat regressions | High | Phase 1 provenance first; diff rebuilt vs current archive file-by-file (names/sizes from `rootfs-inventory.tsv`); keep current archive until parity test passes |
| fdk-aac licence forbids this redistribution | High | Explicit terms check in Phase 1; budget a replacement AAC path |
| gst-libav/FFmpeg built with GPL/nonfree flags | High | Recover flags or drop `libgstlibav.so` + dependent plugins; test media playback in games |
| ~30 pins drift (soname hint ≠ version) | Medium | Manifest-first; build fails on uncovered file |
| Prefix generation slower / wineboot differences vs shipped pattern | Medium | Measure on device; keep pattern archive until generation passes container-creation tests |
| Download path (B): hosting, bandwidth cost, offline users, update integrity | Medium | Owner decision; hash pin + signed manifest; full-APK flavour |
| Pruning breaks locales/codecs for real games | Medium | No prune without a compat test row; default = ship everything current |
| Rebuild toolchain (mingw/aarch64) not present in this environment | Medium | CI/containerised toolchain with pinned versions; not attempted in this lane |
| Legal conclusions here are evidence audits, not legal advice | — | Same caveat as SBOM-CLOSURE §7 |

## 8. Decision matrix

| Option | Licence-clean? | APK | Offline first run | Effort | Risk | Verdict |
|---|---|---:|---|---|---|---|
| Keep as-is, excluded from SBOM | No | 106.3 MB | Yes | none | release blocker (§4) | **Reject** |
| A. Rebuild pinned + licence bundle, in-APK | Yes | ~106–107 MB | Yes | high (30 pins + Wine patches) | patch-set recovery | **Recommended first** |
| B. A + first-run pinned download | Yes | ~41.4 MB | No (62 MiB download) | A + downloader/hosting | hosting/offline UX | Recommended second, owner call |
| Prefix generation (with A or B) | Yes (removes pattern archive) | −7.3 MB | Yes | medium | wineboot parity | **Recommended with A** |
| Generate everything on first run | n/a | small | — | infeasible on-device | — | Reject (binaries can't be generated) |
| Remove rootfs, drop Wine feature | Yes | ~41.4 MB | Yes | low | guts the product | Reject unless owner pivots |

## 9. NOT TESTED / limits

- No extraction, execution, build, download, or device test in this lane; listings + code/doc reading only.
- Upstream versions beyond Wine 10.10 (from `WineInfo.java`) are filename/soname hints, explicitly unverified.
- Licence families in §2.2 are the families to verify from pinned sources, not verified grants.
- Acceptance unchanged, not re-measured: 38.3%, 0/10 bullets, device NOT TESTED (per brief).
- Owner decisions needed: A-then-B vs A-only; fdk-aac keep/replace; hosting for B; prune policy.
