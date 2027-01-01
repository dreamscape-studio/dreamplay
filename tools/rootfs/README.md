# tools/rootfs — rootfs manifest, coverage gate, licence bundle

Phase A option A tooling for `rootfs.tzst` (see `docs/ROOTFS-REBUILD-PLAN.md`
and `docs/SBOM-CLOSURE.md` §4). Original code, Python 3 stdlib only; the
system `zstd` binary is used to stream-list `.tzst` archives. Nothing here
extracts or executes archive contents, and nothing downloads binaries.

## Files

- `rootfs-manifest.json` — every archive entry category/component (C1–C11)
  as 51 components. Each component records `version` (+ evidence),
  `source.url/commit/sha256`, `licence_spdx_candidate`,
  `licence_spdx_verified`, `licence_files` (bundle paths), and disjoint
  `paths` patterns covering its files. Unknowns are `UNPINNED`, never
  invented. Measured entry/byte counts per component are dated
  `measured_2026_12_31`.
- `build_rootfs.py` — `inventory` / `check` / `bundle` subcommands.
- `test_build_rootfs.py` — planted tests (uncovered fails, covered passes,
  ambiguous fails, bundle generated + deterministic, missing licence fails
  closed, `--require-pinned` gate, shipped-manifest honesty).
- `fetch_gate.py` + `fetch-keys.json` + `keys/` — fetch verification:
  SHA-256 pin for every pinned component, PGP VALIDSIG against the pinned
  fingerprint where upstream signs; signed-but-unpinned-key fails closed.
- `vendor_licences.py` + `licences/` — licence texts extracted only
  from fetch-gate-verified archives (44 pinned-source files), plus
  2 manual in-repo packets and 10 X11 candidate `COPYING` files;
  `licences/PROVENANCE.json` records archive/member/file hashes and
  verification level for all 56 files.
- `test_fetch_gate.py` — planted tests (tamper/wrong-fingerprint/
  missing-key/UNPINNED/http fail; vendored keys and licences match pins).

## Commands

```bash
python3 tools/rootfs/build_rootfs.py inventory app/app/src/main/assets/rootfs.tzst
python3 tools/rootfs/build_rootfs.py check \
    --manifest tools/rootfs/rootfs-manifest.json \
    --archive app/app/src/main/assets/rootfs.tzst
# Release gate (must pass before any rebuilt rootfs ships):
python3 tools/rootfs/build_rootfs.py check --require-pinned \
    --manifest tools/rootfs/rootfs-manifest.json \
    --archive build/rootfs.tzst
# Licence bundle for usr/share/licenses/dreamplay/ inside the rebuilt archive:
python3 tools/rootfs/build_rootfs.py bundle \
    --manifest tools/rootfs/rootfs-manifest.json \
    --licence-dir tools/rootfs/licences \
    --out build/licence-bundle
python3 tools/rootfs/test_build_rootfs.py
```

Exit codes: 0 ok, 2 coverage failure (uncovered/ambiguous entries listed),
3 pin failure under `--require-pinned`, 4 bundle failure (missing licence
file; nothing is written).

## Gate semantics (fail closed, by design)

- Coverage: every archive entry must match **exactly one** component.
  Overlap is an error, not a precedence rule.
- `--require-pinned`: any `UNPINNED` version/commit/url/sha256, unverified
  licence SPDX, or missing licence-file declaration fails. Two components
  are `pin_exempt` with recorded reasons (`skeleton`,
  `generated-ldso-cache`); everything else must be pinned.
- Bundle: deterministic (sorted, no timestamps, per-file SHA-256 recorded
  in `ROOTFS-MANIFEST.json`); refuses to emit while any declared licence
  file is absent from `--licence-dir`.

## Current state (2026-12-31, measured)

- Coverage vs shipped `rootfs.tzst`: **3,309/3,309 entries, 0 uncovered,
  0 ambiguous**, 51 components, 412,624,766 bytes uncompressed.
- 34/51 components pinned-source (GStreamer split per-module x6, x11
  split per-library x11 with libX11 pinned, Wine base + FFmpeg
  meson-ports commit pinned 2026-12-31); licence files vendored for
  all 34 (44 files; `PROVENANCE.json` 56 incl. 2 manual packets +
  10 X11 candidate `COPYING`). Fetch gate measured 34/34 pass: 10 PGP-verified
  (glibc/gcc-runtime/gnutls/nettle/alsa/freetype/expat/libdrm/libx11
  TOFU-pinned, plus wine Alexandre Julliard
  DA23579A74D4AD9AF9D3F945CEFAC8EAAF17519D from official
  gitlab.winehq.org/julliard.gpg, wired 2026-12-31 Q02), 24 hash-only
  incl. the FFmpeg additional
  pin. Two repack-hash pin defects (gcc, brotli) found by fetching
  and corrected.
- Bundle missing licence files: **0** (10 X11 `COPYING` vendored
  byte-identical from hash+PGP-verified candidate tarballs
  2026-12-31, bundle 10 -> 0 measured; pins/env flipped to pinned /
  pinned-source 2026-12-31 Q67 after x11-rebuild run 52990451682
  GREEN symbol-gate 10/10, verified SPDX 10/10 with LicenseRef forms
  for libxext/libxi; rootfs-manifest components + shipped binaries
  not yet swapped, B3 repack owed); `--require-pinned` still fails on the unpinned
  components. X11 rebuild packet in-repo: `build_x11.sh`,
  `x11-rebuild-pins.json`, `symbol_gate.py`, `x11-rebuild.yml`
  (paste source; workflow push 403) — see
  `docs/X11-REBUILD-DISPATCH.md`. `x11-stack.env` (shell mirror of the
  pins, 10 libs/146 fields) was missing from that packet — nothing
  referenced it; now created from the pins and validated fail-closed
  by `build_x11.sh --check-env` on every run.
  fdk-aac/mpeg2dec/mesa-glapi/android-bionic-bits are
  `drop-in-rebuild`: no bundle licence owed, but the gate fails
  while they are present in the checked archive (planted test).
  Wine esync apply packet: `wine-esync-apply.yml` (paste source;
  esync SHA-256 3e76e6009b30e2c4af17134672f332e7ae29b6e6861628da98868df621132269
  at wine-tkg-git 1213b9c9, 57 patches, PGP step included) — see
  `docs/WINE-ROUTE.md`; apply/build/device NOT TESTED.
  X11 candidates fetch-verified 10/10 hash+PGP in staging; pins/env
  pin-flip done Q67, manifest swap waits for the B3 repack. Coverage is not a licence;
  device NOT TESTED.

## Landing / next steps

1. Copy this directory to repo `tools/rootfs/` (no other repo change needed
   for the gate to run in CI).
2. Phase 1 provenance: pin each component's exact source archive
   (url+commit+sha256), vendor its licence text under
   `tools/rootfs/licences/<component-id>/`, set `licence_spdx_verified`
   from that text. Decide fdk-aac (terms vs replace) and gst-libav/FFmpeg
   (flags vs drop). Recover/vendor the Wine custom patch set.
3. Rebuild, bundle licences into `usr/share/licenses/dreamplay/`, add the
   SBOM row, bump `RootFSInstaller.LATEST_VERSION`. Device NOT TESTED
   until Nero's phone test.
