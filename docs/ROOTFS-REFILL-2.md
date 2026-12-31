# Rootfs refill 2 — Wine / X11 / mesa-bionic-config (2026-12-31)

Nero explicit approval to process repo. Acceptance unchanged until rescore measured; device NOT TESTED.

## Wine patch recovery
Base Wine 10.10 tarball hash pinned and re-measured; LICENSE/COPYING.LIB vendored LGPL-2.1-or-later.
Custom patch set NOT recovered: esync present in shipped binaries, hardcoded Winlator prefix, stock rebuild has no esync.c.
Gaps: esync series+licence, prefix patch decision, unknown patches, build flags, PATCHES.txt, WineHQ PGP key.
Route: obtain exact Winlator Wine recipe/patch series, vendor numbered patches, fingerprint-verify; else labelled new Wine rebuild.
Report: dreamplay-staging/lane-wine-patch-recovery/REPORT.md

## X11 symbol-diff
11 components, 1 pinned (libx11 1.8.10 PGP), 10 unpinned.
Symbol-diff bounds version range only (ABI frozen); disposition rebuild-replace all 10 with pinned upstream tarballs + COPYING, symbol-diff as ABI superset gate.
Report: dreamplay-staging/lane-x11-symbol-diff/REPORT.md

## mesa / bionic / config
- mesa-glapi: REMOVE libglapi (0 references in 2881 files), KEEP libGL symlink (gladio-supplied); inspect Zink/VirGL archives first.
- android-bionic-bits: RECLASSIFY+REMOVE — it is glibc malloc-debug, not bionic.
- dreamplay-config: KEEP+VENDOR both conf files from repo; Google DNS hardcoded is Nero product/privacy call.
Net if landed: unpinned 17->14, missing licences 17->14 (re-measure).
Report: dreamplay-staging/lane-mesa-bionic-config/REPORT.md
