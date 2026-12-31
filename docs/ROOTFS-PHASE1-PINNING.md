# DreamPlay rootfs Phase 1 — pinning, payload evidence, media licence

Date: 2026-12-31. No publishing, device NOT TESTED (phone test last).

## Source/licence pinning (18 known-version components)

Merged into `tools/rootfs/rootfs-manifest.json` from upstream/distro
evidence (staging: `lane-rootfs-pin-a/`): 18/18 official archive URL +
SPDX expression with scope; 15/18 SHA-256 recorded; 3 hashes explicitly
unresolved (GStreamer 1.25.1 monorepo, Vulkan-Loader 1.3.301,
libjpeg-turbo 3.0.4) — none fabricated. Only 1/18 hash is
upstream-published (fontconfig); 6 are signature-only-upstream +
distro-corroborated, 8 secondary-only. Fetch gate must verify PGP
signatures where they exist, not just compare secondary hashes.
Risks: GnuTLS OpenSSL-compat lib is GPL-3.0-or-later; GStreamer
`gpl=enabled` bad/ugly may include GPL-2.0-or-later plugins (per-plugin
audit required); mpg123 LGPL-2.1-only; glibc Android SysV-shm patches
unpinned; expat 2.2.6 CVE-old (pin ≠ endorsement).

## rootfs_patches payload evidence (staging: lane-payload-evidence/)

None ship as-is. winhandler.exe: keep function, clean-room rebuild from
Java protocol (load-bearing launch agent). winpreexec: trivial clean-room
rewrite (~60 lines). winaddons.exe: remove (unpinned Steam download,
no hash) unless Nero product call. **Removed 2026-12-31** (app
`bcd40a6f`, Steam (Legacy) startmenu entry + archive entry dropped,
remaining members byte-identical). libcdio 2.2.0 GPL-3.0-or-later:
pinned rebuild + source bundle or remove after runtime test. ALSA
module: source in-tree, keep + rebuild, licence header owed.

## gst-libav / fdk-aac (staging: lane-gstlibav/)

Fail closed: do not ship current libgstlibav.so + libfdk_aac.so.
Rebuild clean: `-Dgpl=disabled`, no fdkaac/mpeg2dec/faad/x264-class,
pinned FFmpeg without `--enable-gpl`/`--enable-nonfree`, native
avdec_aac/avdec_mpeg2video, decoder allow-list, corresponding source,
CI gate on configure line. FDK-AAC grants no patent licence and is
GPL-incompatible. Dropping instead kills WMV/WMA/VC-1 + most MP4
cutscenes. Copyright-clean ≠ patent-clean (H.264/AAC/WMV), recorded.

## Remaining Phase 1

Pin remaining components (Wine patch set, gcc-runtime, x11, mesa,
libdrm, freetype, libogg, bzip2, brotli, libffi, ffmpeg, fdk-aac
replacement), vendor licence files, per-plugin GStreamer audit,
payload rebuilds above, then rootfs rebuild + bundle.

## Update 2026-12-31 (pin-b + clean-room + gst-clean landed)

11 more components pinned into manifest (wine esync fingerprint, gcc
13.2.0, libX11 1.8.10, freetype 2.13.3, libdrm 2.4.123, libogg/bzip2/
brotli/libffi; mesa-glapi unresolved; FFmpeg 7.1 GPL-2.0-or-later as
shipped). Payload clean-room in `tools/payload-cleanroom/` (winpreexec
63 lines, winhandler core+Win32, tests 62+8 pass, device NOT TESTED).
Gst clean tooling in `tools/gst-clean/` (allow-list 30 decoders,
configure gate planted 26, tests 11 OK; real rebuild NOT RUN).

## Update 2026-12-31 (licence vendoring + fetch gate + plugin audit)

Licence files vendored for all 21 pinned-source components: 29 files
under `tools/rootfs/licences/` extracted only from fetch-gate-verified
archives, with `licences/PROVENANCE.json` (archive/member/file hashes,
verification level). Fetch gate `tools/rootfs/fetch_gate.py`: SHA-256
pin for every component, plus PGP VALIDSIG against pinned fingerprints
(`tools/rootfs/fetch-keys.json`, vendored keys in `tools/rootfs/keys/`)
where upstream signs — signed upstream with no pinned key fails closed,
never downgrades to hash-only. Measured run: 21/21 pass, 7 PGP-verified
(glibc, gcc-runtime, gnutls, nettle, alsa, freetype, expat), 14 hash-only
(no signature pinned in manifest). Key trust is TOFU: fingerprint from
signature issuer + keyserver key + maintainer UID; corroborate each
fingerprint via an independent upstream channel before first release.
Planted tests `tools/rootfs/test_fetch_gate.py` 9/9 (tamper, wrong
fingerprint, missing key, UNPINNED, http all fail).

Two pin defects found by actually fetching and corrected in the
manifest: gcc-runtime and brotli hashes were Ubuntu `.orig` repack
hashes paired with upstream URLs (gcc upstream tarball PGP-verified,
hash re-measured; brotli GitHub archive hash re-measured, drift fails
closed). Licence bundle still correctly fails closed: 17 missing files,
all from unpinned components plus `glibc/PATCHES.txt` (Android SysV-shm
patches unpinned). `--require-pinned` reports 69 problems: 48 real
unpinned fields + 21 commit-field-only for tarball-pinned components
(gate semantics decision owed: pin git commits or amend gate with
rationale + planted test; not weakened silently).

Per-plugin GStreamer audit landed: `docs/GSTREAMER-PLUGIN-AUDIT.md`,
`tools/gst-clean/plugin-audit.json`, tool
`tools/gst-clean/tools/audit_plugins.py`. 34 plugins measured:
KEEP 30, DROP 2 (fdkaac, mpeg2dec), REBUILD-CLEAN 1 (libav),
UNVERIFIED 1 (mpegpsdemux licence field `unknown`). FFmpeg verdict
corrected GPL -> LGPL-2.1-or-later on measured binary evidence
(`-Dgpl=enabled` gates GPL plugins, not FFmpeg); rebuild-clean stands
because corresponding source is unpinned. Device NOT TESTED.

## Refill 2026-12-31 (5 more pinned: 26/37)

libdrm 2.4.123 (SHA-512 matches Arch record, PGP VALIDSIG Matt Turner,
8th pinned key), libjpeg-turbo 3.0.4 and Vulkan-Loader 1.3.301
(measured upstream hashes), com-err/verto (krb5 tree, same pinned
archive) moved to pinned-source. Fetch gate 26/26 (8 PGP, 18 hash-only),
34 licence files vendored, bundle missing down 17 -> 12 (wine x3,
gstreamer, ffmpeg-gstlibav, fdk-aac, mpeg2dec, mesa-glapi, x11,
android-bionic-bits, dreamplay-config, glibc/PATCHES.txt).

## Refill 2026-12-31 (gst per-module + ffmpeg + wine hash + x11 split: 34/51)

GStreamer split into 6 per-module components (core/base/good/bad/ugly/
libav), each 1.25.1 tarball SHA-256 matching upstream `.sha256sum`;
shared-lib ownership from tarball gst-libs layout, plugins from audit.
mpegpsdemux resolved: dual MPL-1.1 OR LGPL-2.0-or-later in pinned
bad source (`GST_LICENSE_UNKNOWN` explains binary field) — KEEP.
FFmpeg: monorepo 1.25.1 wrap = meson-ports branch meson-7.1 (moved);
embedded `09b7285` is meson-ports commit
09b72853350894a490466b8809e3ab8713357024, RELEASE 7.1.1 (version
corrected); pinned as `gst-libav` source.additional_pins[ffmpeg]
(fetch gate verifies additional pins fail-closed, planted tamper test).
Wine 10.10 base hash pinned: SHA-512 matches WineHQ clearsigned
sha512sums.asc (its PGP not verified, no key pinned); custom patch
set still NOT recovered — PATCHES.txt missing, bundle fails closed.
x11 split into 11 per-library components; libX11 1.8.10 pinned +
PGP VALIDSIG Alan Coopersmith (9th key), other 10 versions unresolved.
Fetch gate 34/34 (9 PGP, 25 hash-only incl. additional pin), 44 licence
files vendored, coverage 3309/3309 exact, bundle missing 17,
--require-pinned 108 problems (split exposes per-lib unknowns +
commit-field-only tarball pins). Device NOT TESTED.

## Next batch 2026-12-31 (drop gate + X11 fetch-verify; light, no build)

Drop-in-rebuild disposition landed in manifest + gate
(`tools/rootfs/build_rootfs.py`, planted test): fdk-aac, mpeg2dec,
mesa-glapi (libGL.so.1 symlink reclassified to skeleton),
android-bionic-bits. A drop component owes no licence file in the
bundle, but `check --require-pinned` FAILS while it is still present
in the checked archive -- drop is not a pin exemption for shipping.
Measured this batch: coverage 3,309/3,309, tests 10/10,
`--require-pinned` problems 108 -> 93 (4 drop-present lines),
bundle missing licence files 17 -> 13 (wine/PATCHES.txt,
glibc/PATCHES.txt, dreamplay-config, 10 X11 COPYING). SBOM strict
unchanged FAIL 15; rootfs still absent from SBOM and present in APK.

X11 fetch-verify (staging `lane-rootfs-nextbatch-x11-fetch/`): all 10
rebuild-replace candidate tarballs downloaded, size+SHA-256 measured
locally 10/10 match the secondary FreshPorts pins, detached `.sig`
present 10/10, PGP VALIDSIG 10/10 (Alan Coopersmith old key
4A193C06...2D130E: libXau, libXdmcp; Coopersmith new key
3AB28523...E2D2: libXext, libXrender, libXrandr, libXi, libXfixes,
libXcomposite, libXxf86vm; Thomas E. Dickey 19882D92...BE03:
libXcursor; keys fetched by full fingerprint, TOFU class as existing
fetch keys, corroborate upstream before release). COPYING extracted
10/10 in staging. Manifest fields deliberately NOT written yet:
candidate pins become provenance only with the rebuild that replaces
the shipped binaries + symbol-superset gate (prior lane rule).
Exact per-library SPDX from COPYING still owed at landing (X11/HPND
variants; do not copy candidate MIT).

SBOM row plan (not landed, would be false today): at rootfs swap,
add rootfs as 43rd SBOM component (42 -> 43, checker count updated
in same commit) with rebuilt archive SHA-256/size, path
`app/app/src/main/assets/rootfs.tzst`, licence expression = verified
conjunction of manifest rows (drop components absent, X11 exact
SPDX, wine/glibc PATCHES.txt present), evidence = manifest +
fetch-gate + bundle-inside-archive listing; remove
`dreamplay:sbom-closure-rootfs` blocker metadata only then.
Strict order unchanged: G1 LGPL grants -> G4 -> G3 -> G5 swaps
(rootfs_patches payload swap needs mingw clean-room build on
Actions/heavy lane; winaddons/Steam removed 2026-12-31; container_pattern
regeneration needs rebuilt Wine) -> strict 0. Device NOT TESTED.

## Rebuild packet 2026-12-31 (Actions payload lane, light local)

Winaddons removal re-verified at HEAD `1d2caad` / app `bcd40a6f`:
`rootfs_patches.tzst` 3,289,229 bytes, SHA-256
`7080c4582726fbed5131093d78a3fd316ec60e6612821ea626ba102e0fd07905`,
59 entries, no winaddons/Steam member, no startmenu reference.
SBOM re-measured: PASS fails=0 warns=15; `--strict` FAIL 15
(12 partial licences + 3 source-only no-hash). Rootfs bundle still
fails closed, 13 missing: 10 X11 COPYING (fetch-verified candidates,
provenance only at rebuild swap), `wine/PATCHES.txt` +
`glibc/PATCHES.txt` (patch sets unrecovered), `dreamplay-config/LICENSE`
(owner licence statement owed for 2 hand-written config files,
434 bytes -- smallest honest closure, 13 -> 12, once stated; not
invented here).

Payload swap packet landed as tooling, not as a swap:
`tools/payload-cleanroom/build_payload.sh` (fail-closed mingw-w64
x86_64 `winhandler.exe` PE32+ + aarch64 static `winpreexec`, format
assertions, measured `SHA256SUMS`) and
`.github/workflows/payload-rootfs.yml` (workflow_dispatch + path-scoped
push; host clean-room tests, cross-build, artifact upload only, plus
SBOM/rootfs coverage/bundle-fail-closed/gate-test job). No release, no
archive edit: the swap commit must carry the Actions-measured hashes,
repack `rootfs_patches.tzst` dropping only the two replaced members,
and update the SBOM component hash/size in the same commit; the
component stays partial until wfm/7-Zip/GPUInfo/TestD3D/libcdio/ALSA/dmz
are evidenced or de-wired. Local evidence this lane: YAML parses,
shell syntax OK; cross-build itself NOT RUN locally (RAM gate, no
mingw) -- first Actions run is the evidence. Push is batched-approval
only (origin here is upstream winlator; DreamPlay remote is
dreamscape-studio/dreamplay via snapshot). Device NOT TESTED, last.

## C+D licence packets landed 2026-12-31 (bundle missing 13 -> 11)

From staging audit `lane-cd-rootfs-licences/AUDIT-C-D.md`:
`tools/rootfs/licences/glibc/PATCHES.txt` (6 Android SysV-shm files
verbatim Winlator main @21fb449e, LGPL-2.1 as-is + BSD-3-Clause
pelya/android-shmem attribution with full text and verbatim
{organization} placeholder; shipped-binary equivalence NOT proven
until the glibc 2.39 rebuild) and
`tools/rootfs/licences/dreamplay-config/LICENSE` (alsa conf verbatim
Winlator, LGPL-2.1 as-is; resolv.conf DreamPlay-generated config,
DNS values still owner decision). `vendor_licences.py` MANUAL
provenance preserves both on regeneration (missing packet fails
closed); PROVENANCE 44 -> 46 entries. Measured: bundle exit 4 with
exactly 11 missing (10 X11 COPYING + wine/PATCHES.txt),
test_build_rootfs 10/10, SBOM strict unchanged FAIL 15,
--require-pinned unchanged (manifest pins untouched; config SPDX
still UNPINNED). Device NOT TESTED.

## Q01 X11 COPYING inventory 2026-12-31 (10/10 inventoried, not vendored)

Staging packet `lane-q01-x11-copying/INVENTORY.md`: all 10 candidate
COPYING files measured (path/bytes/SHA-256 match fetch-results 10/10,
30,389 bytes total, 28 licence blocks, 8 distinct SPDX ids) and read
block-by-block. Exact candidate expressions: libxau `MIT-open-group`;
libxcomposite `HPND-sell-variant AND MIT`; libxcursor
`HPND-sell-variant`; libxdmcp `MIT-open-group`; libxext
`MIT-open-group AND HPND AND HPND-sell-variant AND X11 AND MIT AND
HPND-doc AND HPND-doc-sell AND ISC` (plus 1 DEC X11-form variant block,
no exact template claimed); libxfixes `HPND-sell-variant AND MIT`;
libxi `MIT-open-group AND HPND AND MIT`; libxrandr
`HPND-sell-variant`; libxrender `HPND-sell-variant`; libxxf86vm `X11`.
Pure MIT-only 0/10 (MIT block in 4/10, always one conjunct), so the
manifest candidate `MIT` is wrong as a sole expression for 10/10.
Manifest cross-check 10/10: rows present, `licence_files`
`<id>/COPYING` matches staging layout, version/verified SPDX still
UNPINNED. Deliberately NOT vendored into `tools/rootfs/licences/` and
manifest untouched: candidate pins become provenance only with the
rebuild + symbol-superset gate, vendoring early would falsely claim
coverage. Bundle missing stays 11 (10 X11 COPYING + wine/PATCHES.txt)
until that rebuild. Device NOT TESTED.

## WineHQ release key pinned 2026-12-31 (sha512sums.asc PGP-verified)

Closes the "PGP signature NOT verified -- no WineHQ key pinned" gap on
the Wine 10.10 base hash. The source-release signer is not the
WineHQ packages key: `dl.winehq.org/wine-builds/winehq.key`
(WineHQ packages <wine-devel@winehq.org>,
`D43F640145369C51D786DDEA76F1A20FF987672F`) signs binary packages and
cannot check `sha512sums.asc` (measured: NO_PUBKEY). The clearsigned
`https://dl.winehq.org/wine/source/10.x/sha512sums.asc` (signature
made 2025-11-28) issuer fingerprint is
`DA23579A74D4AD9AF9D3F945CEFAC8EAAF17519D` -- Alexandre Julliard
<julliard@winehq.org>, rsa4096 2015-11-03. Key fetched 2026-12-31
from the official WineHQ source
`https://gitlab.winehq.org/julliard.gpg`; fetched fingerprint matches
the signature issuer subpacket exactly. Vendored export-minimal as
`tools/rootfs/keys/wine.asc` (3,082 bytes, SHA-256
`5a089944d06785a4d6a97a61d2fb6b7ec94bf55daaecbeec05c364b4639f646e`),
same form as the 9 existing fetch keys. Verification in an isolated
keyring holding only the vendored key: GOODSIG + VALIDSIG
`DA23579A74D4AD9AF9D3F945CEFAC8EAAF17519D`, exit 0; planted negative
(one hex digit flipped in the wine-10.10.tar.xz SHA-512 line) gives
BADSIG, exit 1. The verified sums entry for wine-10.10.tar.xz is the
SHA-512 already recorded in the manifest, so the upstream 10.10 base
hash is now PGP-authenticated, not just hash-matched.

Fetch-gate wiring landed 2026-12-31 (Q02): `wine` entry in
`tools/rootfs/fetch-keys.json` (fingerprint above, key_file
`keys/wine.asc`) plus manifest `signature_url` set to the detached
`https://dl.winehq.org/wine/source/10.x/wine-10.10.tar.xz.sign`, so
the gate PGP-verifies the tarball itself at fetch. Measured:
`fetch_gate.py --only wine` = sha256=ok, pgp=ok VALIDSIG
`DA23579A74D4AD9AF9D3F945CEFAC8EAAF17519D`, 1/1 pass; planted
wrong-fingerprint pin fails closed (exit 3, named). Shipped-keys
test count 9 -> 10. Esync candidate full SHA-256 pinned the same
day (see `docs/WINE-ROUTE.md`): `3e76e6009b30e2c4af17134672f332e7ae29b6e6861628da98868df621132269`
at wine-tkg-git `1213b9c9c81f2fd7e66cc2c47f879fc7e54ea2ae`, path
`wine-tkg-git/wine-tkg-patches/proton/esync/legacy/esync-unix-mainline-991bf42f.patch`
(276,355 bytes, 57 patches; path without the leading
`wine-tkg-git/` 404s). This authenticates the upstream base only: the
custom patch set is still NOT recovered, `wine/PATCHES.txt` stays
missing, bundle still fails closed missing 11, stock 10.10 is not
claimed equal to the shipped custom build. Device NOT TESTED.
