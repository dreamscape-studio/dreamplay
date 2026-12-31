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
`wine-tkg-git/wine-tkg-patches/proton/esync/legacy/esync-unix-mainline-991bf42f.patch`
(note the leading `wine-tkg-git/` — the path without it 404s at the
pinned commit; Q02 measured). 276,355 bytes, 57 patches, SHA-256
`3e76e6009b30e2c4af17134672f332e7ae29b6e6861628da98868df621132269`,
fetched at the pinned commit and measured 2026-12-31 (Q02; identical
to the 2025-05-22 version measured in Phase A2). Authors: Zebediah
Figura (55), Mathieu Comandon (1), Elizabeth Figura (1) — ordered
subject list in staging `lane-q02-wine-patches/patch-list.tsv`.
Applicability to Wine 10.10 exact by ancestry window (anchors
58fbaf92 / 991bf42f). Licence LGPL-2.1-or-later from in-file headers;
take only the patch series, never wine-tkg scripts (repo has no
top-level licence). Not yet vendored or applied; `wine/PATCHES.txt`
stays missing and the licence bundle stays fail-closed (11 missing)
until the Actions apply run proves 57/57 and a non-executor reviews.

WineHQ PGP pinned and wired 2026-12-31 (Q02): release signing key
Alexandre Julliard `DA23579A74D4AD9AF9D3F945CEFAC8EAAF17519D` from
official `https://gitlab.winehq.org/julliard.gpg`, vendored
`tools/rootfs/keys/wine.asc`, pinned in `tools/rootfs/fetch-keys.json`
(`wine` entry), manifest `signature_url` set to the detached
`wine-10.10.tar.xz.sign`. Fetch gate measured: `wine 10.10:
sha256=ok pgp=ok VALIDSIG …DA23579A…F17519D`, 1/1 pass; planted
wrong-fingerprint pin fails closed (exit 3). The WineHQ packages key
`D43F640145369C51D786DDEA76F1A20FF987672F`
(`dl.winehq.org/wine-builds/winehq.key`) signs binary packages, not
source releases — rejected for this component, do not pin it. This
authenticates the upstream 10.10 base only, not the shipped custom
build.

NOT TESTED: sequential `git am` clean apply, autoconf regeneration,
Android glibc eventfd/ppoll/shm_open, nofile limits, build, device.
Prefix keep/re-point decision owed. Device/Dino test last per Nero.
