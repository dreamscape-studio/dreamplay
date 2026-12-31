# DreamPlay Wine route decision — Phase A2, 2026-12-31

Decision: **Route 2 — stock Wine 10.10 + vendored pinned esync series,
labelled as new DreamPlay Wine.** Plain stock is explicit fallback only.
Exact Winlator recipe (Route 1) has no public artefact.

Evidence: shipped Wine is not stock (esync fingerprints `WINEESYNC`,
`esync.c`, hardcoded `/data/data/com.winlator/...` prefix; app sets
`WINEESYNC=0` workaround). Dropping esync changes shipped behaviour
with zero device evidence.

Pinned esync series: Frogging-Family/wine-tkg-git
`1213b9c9c81f2fd7e66cc2c47f879fc7e54ea2ae`,
`wine-tkg-patches/proton/esync/legacy/esync-unix-mainline-991bf42f.patch`
(276,355 bytes, 57 patches, SHA-256 `3e76e600…2269` on identical
2025-05-22 version). Applicability to Wine 10.10 exact by ancestry
window (anchors 58fbaf92 / 991bf42f). Licence LGPL-2.1-or-later from
in-file headers (Zebediah Figura); take only the patch series, never
wine-tkg scripts (repo has no top-level licence).

NOT TESTED: sequential `git am` clean apply, autoconf regeneration,
Android glibc eventfd/ppoll/shm_open, nofile limits, build, device.
WineHQ PGP NOT VERIFIED (hash-only; candidates recorded in staging,
apt repo key must be rejected). Prefix keep/re-point decision owed.
Device/Dino test last per Nero.
