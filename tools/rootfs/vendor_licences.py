#!/usr/bin/env python3
"""Vendor licence texts for pinned rootfs components, verified first.

For every pinned-source component, the archive in --cache must pass the
fetch gate (SHA-256 pin, plus PGP VALIDSIG against the pinned key where
upstream signs) before any licence member is extracted. Members are an
explicit map below: a missing/renamed member fails closed, nothing is
guessed. Output: licences/<component>/<file> exactly as declared in the
manifest licence_files, plus licences/PROVENANCE.json recording archive
hash, member name, licence-file hash and verification level per file.

Components not pinned-source are never vendored from an unverified
archive; their licence files stay missing and the bundle gate keeps
failing closed for them.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import sys
import tarfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
from fetch_gate import load_json, verify_component  # noqa: E402

# component id -> [(archive member, vendored path relative to licences/)]
MEMBERS = {
    "glibc": [("glibc-2.39/COPYING", "glibc/COPYING"),
              ("glibc-2.39/COPYING.LIB", "glibc/COPYING.LIB")],
    "gcc-runtime": [("gcc-13.2.0/COPYING.RUNTIME",
                     "gcc-runtime/COPYING.RUNTIME")],
    "glib": [("glib-2.82.2/COPYING", "glib/COPYING")],
    "gnutls": [("gnutls-3.8.5/LICENSE", "gnutls/LICENSE"),
               ("gnutls-3.8.5/doc/COPYING", "gnutls/COPYING"),
               ("gnutls-3.8.5/doc/COPYING.LESSER", "gnutls/COPYING.LESSER")],
    "nettle": [("nettle-3.10/COPYINGv2", "nettle/COPYINGv2"),
               ("nettle-3.10/COPYINGv3", "nettle/COPYINGv3"),
               ("nettle-3.10/COPYING.LESSERv3", "nettle/COPYING.LESSERv3")],
    "krb5": [("krb5-1.21.3/NOTICE", "krb5/NOTICE")],
    "xcb": [("libxcb-1.16.1/COPYING", "xcb/COPYING")],
    "alsa": [("alsa-lib-1.2.13/COPYING", "alsa/COPYING")],
    "pulseaudio": [("pulseaudio-17.0/LICENSE", "pulseaudio/LICENSE")],
    "freetype": [("freetype-2.13.3/LICENSE.TXT", "freetype/LICENSE.TXT"),
                 ("freetype-2.13.3/docs/FTL.TXT", "freetype/FTL.TXT"),
                 ("freetype-2.13.3/docs/GPLv2.TXT", "freetype/GPLv2.TXT")],
    "fontconfig": [("fontconfig-2.15.0/COPYING", "fontconfig/COPYING")],
    "expat": [("expat-2.2.6/COPYING", "expat/COPYING")],
    "libpng": [("libpng-1.6.44/LICENSE", "libpng/LICENSE")],
    "mpg123": [("mpg123-1.32.7/COPYING", "mpg123/COPYING")],
    "libsndfile": [("libsndfile-1.2.2/COPYING", "libsndfile/COPYING")],
    "libogg": [("libogg-1.3.5/COPYING", "libogg/COPYING")],
    "zlib": [("zlib-1.3.1/LICENSE", "zlib/LICENSE")],
    "zstd": [("zstd-1.5.6/LICENSE", "zstd/LICENSE"),
             ("zstd-1.5.6/COPYING", "zstd/COPYING")],
    "bzip2": [("bzip2-1.0.8/LICENSE", "bzip2/LICENSE")],
    "brotli": [("brotli-1.1.0/LICENSE", "brotli/LICENSE")],
    "libffi": [("libffi-3.3/LICENSE", "libffi/LICENSE")],
    "libdrm": [("libdrm-2.4.123/xf86drm.h", "libdrm/xf86drm.h")],
    "libjpeg": [("libjpeg-turbo-3.0.4/LICENSE.md", "libjpeg/LICENSE.md")],
    "vulkan-loader": [("Vulkan-Loader-1.3.301/LICENSE.txt",
                       "vulkan-loader/LICENSE.txt")],
    "com-err": [("krb5-1.21.3/NOTICE", "com-err/NOTICE")],
    "verto": [("krb5-1.21.3/NOTICE", "verto/NOTICE")],
    "wine": [("wine-10.10/LICENSE", "wine/LICENSE"),
             ("wine-10.10/COPYING.LIB", "wine/COPYING.LIB")],
    "gstreamer": [("gstreamer-1.25.1/COPYING", "gstreamer/COPYING")],
    "gst-plugins-base": [("gst-plugins-base-1.25.1/COPYING",
                          "gst-plugins-base/COPYING")],
    "gst-plugins-good": [("gst-plugins-good-1.25.1/COPYING",
                          "gst-plugins-good/COPYING")],
    "gst-plugins-bad": [("gst-plugins-bad-1.25.1/COPYING",
                         "gst-plugins-bad/COPYING")],
    "gst-plugins-ugly": [("gst-plugins-ugly-1.25.1/COPYING",
                          "gst-plugins-ugly/COPYING")],
    # 3-tuples: (additional-pin id, member, dest) -- licence text lives in
    # the additional pin's verified archive, not the component archive.
    "gst-libav": [("gst-libav-1.25.1/COPYING", "gst-libav/COPYING"),
                  ("ffmpeg",
                   "ffmpeg-09b72853350894a490466b8809e3ab8713357024/LICENSE.md",
                   "gst-libav/FFmpeg-LICENSE.md")],
    "libx11": [("libX11-1.8.10/COPYING", "libx11/COPYING")],
}

# Licence packets authored in-repo from audited provenance, not extracted
# from a pinned archive (lane-cd-rootfs-licences audit, 2026-12-31).
# Regeneration must preserve these entries; a missing file fails closed
# instead of silently dropping the packet from PROVENANCE.json.
MANUAL = [
    {"component": "glibc", "version": "2.39",
     "archive": "in-repo glibc_patches/ (verbatim Winlator "
                "brunodev85/winlator main "
                "@21fb449e9792825dfbaa220c307c0da7f18d074d)",
     "archive_sha256": "UNPINNED",
     "verification": "manual-audit 2026-12-31: 6 files git-blob-identical "
                     "to Winlator; LGPL-2.1 as-is + BSD-3-Clause "
                     "(pelya/android-shmem) attribution; shipped-binary "
                     "equivalence NOT proven until rebuild",
     "member": "glibc_patches/sysdeps/unix/sysv/linux/{android_sysvshm.c,"
               "android_sysvshm.h,shmat.c,shmctl.c,shmdt.c,shmget.c}",
     "vendored_as": "glibc/PATCHES.txt"},
    {"component": "dreamplay-config", "version": "UNPINNED",
     "archive": "in-repo android_alsa/ (verbatim Winlator "
                "brunodev85/winlator main "
                "@21fb449e9792825dfbaa220c307c0da7f18d074d) + "
                "DreamPlay-generated etc/resolv.conf",
     "archive_sha256": "UNPINNED",
     "verification": "manual-audit 2026-12-31: alsa conf LGPL-2.1 as-is; "
                     "resolv.conf generated config, DNS values pending "
                     "owner decision",
     "member": "android_alsa/{alsa.conf,android_aserver.conf} + "
               "etc/resolv.conf",
     "vendored_as": "dreamplay-config/LICENSE"},
    # Debian noble .deb copyright packets for the 5 entering
    # components (A254 repack / A255 manifest / A256 copies,
    # 2027-01-01). Package identity pinned by .deb sha256;
    # upstream source still UNPINNED -- not pinned-source,
    # never extracted from an unverified archive here.
    {'component': 'libglvnd0',
     'version': '1.7.0-1build1',
     'archive': 'libglvnd0_1.7.0-1build1_arm64.deb',
     'archive_sha256': '3d0c30187bb5f0993b42cc9af94abfc42098451503fbde23d51fd152c4b7ff7e',
     'verification': 'sha256 vs A255 manifest measured_2027_01_01 + A254 PATCH-MANIFEST payload; .deb sha256 from noble MANIFEST.tsv via A255 (package identity, upstream source UNPINNED)',
     'member': 'usr/share/licenses/libglvnd0.copyright (as carried in A254 repack candidate; .deb-internal member path not re-measured this lane)',
     'vendored_as': 'libglvnd0/libglvnd0.copyright'},
    {'component': 'libglx0',
     'version': '1.7.0-1build1',
     'archive': 'libglx0_1.7.0-1build1_arm64.deb',
     'archive_sha256': '830625e5a00b176afcc47742cd2b123c74555afd58da91f6bc7e68f0781b684a',
     'verification': 'sha256 vs A255 manifest measured_2027_01_01 + A254 PATCH-MANIFEST payload; .deb sha256 from noble MANIFEST.tsv via A255 (package identity, upstream source UNPINNED)',
     'member': 'usr/share/licenses/libglx0.copyright (as carried in A254 repack candidate; .deb-internal member path not re-measured this lane)',
     'vendored_as': 'libglx0/libglx0.copyright'},
    {'component': 'libidn2-0',
     'version': '2.3.7-2build1',
     'archive': 'libidn2-0_2.3.7-2build1_arm64.deb',
     'archive_sha256': '2f0dad97c31c7e59d51f65b0591ca3e9a7a794081f5b965640f14e17b2fa2d8f',
     'verification': 'sha256 vs A255 manifest measured_2027_01_01 + A254 PATCH-MANIFEST payload; .deb sha256 from noble MANIFEST.tsv via A255 (package identity, upstream source UNPINNED)',
     'member': 'usr/share/licenses/libidn2-0.copyright (as carried in A254 repack candidate; .deb-internal member path not re-measured this lane)',
     'vendored_as': 'libidn2-0/libidn2-0.copyright'},
    {'component': 'libp11-kit0',
     'version': '0.25.3-4ubuntu2',
     'archive': 'libp11-kit0_0.25.3-4ubuntu2_arm64.deb',
     'archive_sha256': '9307130913c6173ddb03bdb3493807c19aac38ccadf612dfe98d074b3746ebc9',
     'verification': 'sha256 vs A255 manifest measured_2027_01_01 + A254 PATCH-MANIFEST payload; .deb sha256 from noble MANIFEST.tsv via A255 (package identity, upstream source UNPINNED)',
     'member': 'usr/share/licenses/libp11-kit0.copyright (as carried in A254 repack candidate; .deb-internal member path not re-measured this lane)',
     'vendored_as': 'libp11-kit0/libp11-kit0.copyright'},
    {'component': 'libblkid1',
     'version': '2.39.3-9ubuntu6',
     'archive': 'libblkid1_2.39.3-9ubuntu6_arm64.deb',
     'archive_sha256': '274fa3f3fce678479ad85e834ef99247c0874fe56c6c4a76f086a1110614ffef',
     'verification': 'sha256 vs A255 manifest measured_2027_01_01 + A254 PATCH-MANIFEST payload; .deb sha256 from noble MANIFEST.tsv via A255 (package identity, upstream source UNPINNED)',
     'member': 'usr/share/licenses/libblkid1.copyright (as carried in A254 repack candidate; .deb-internal member path not re-measured this lane)',
     'vendored_as': 'libblkid1/libblkid1.copyright'},
]


def x11_candidate_provenance(out: Path) -> tuple[list[dict], list[str]]:
    """Provenance rows for the 10 X11 candidate COPYING files.

    Vendored 2026-12-31 byte-identical from the hash+PGP-verified
    candidate tarballs in x11-rebuild-pins.json. This is licence-text
    vendoring only: components stay UNPINNED / candidate-not-pinned and
    shipped-binary equivalence is NOT proven until the rebuild swap.
    A missing or hash-mismatched file fails closed.
    """
    pins = load_json(HERE / "x11-rebuild-pins.json")["components"]
    rows, failures = [], []
    for comp in pins:
        dest = comp["licence_files"][0]
        target = out / dest
        if not target.is_file():
            failures.append(f"{comp['id']}: X11 COPYING {dest} missing "
                            f"from {out}")
            continue
        data = target.read_bytes()
        digest = hashlib.sha256(data).hexdigest()
        if (len(data) != comp["copying"]["bytes"]
                or digest != comp["copying"]["sha256"]):
            failures.append(f"{comp['id']}: X11 COPYING {dest} does not "
                            f"match pin bytes/sha256")
            continue
        rows.append({
            "component": comp["id"],
            "version": comp["version_candidate"],
            "archive": comp["url"].rsplit("/", 1)[-1],
            "archive_sha256": comp["sha256"],
            "verification": "sha256+pgp (candidate-not-pinned; "
                            "shipped-binary equivalence NOT proven "
                            "until rebuild swap)",
            "member": comp["copying"]["member"],
            "vendored_as": dest,
            "bytes": len(data),
            "sha256": digest,
        })
    return rows, failures


def manual_provenance(out: Path) -> tuple[list[dict], list[str]]:
    """Provenance rows for MANUAL packets; missing file is a failure."""
    rows, failures = [], []
    for entry in MANUAL:
        target = out / entry["vendored_as"]
        if not target.is_file():
            failures.append(
                f"{entry['component']}: manual licence packet "
                f"{entry['vendored_as']} missing from {out}")
            continue
        data = target.read_bytes()
        rows.append({**entry, "bytes": len(data),
                     "sha256": hashlib.sha256(data).hexdigest()})
    return rows, failures


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--manifest", default=str(HERE / "rootfs-manifest.json"))
    ap.add_argument("--keys", default=str(HERE / "fetch-keys.json"))
    ap.add_argument("--cache", required=True,
                    help="fetch cache holding the pinned archives")
    ap.add_argument("--out", default=str(HERE / "licences"))
    ap.add_argument("--offline", action="store_true")
    args = ap.parse_args(argv)
    manifest = load_json(Path(args.manifest))
    keys = load_json(Path(args.keys)).get("keys", {})
    out = Path(args.out)
    provenance, failures = [], []
    pinned = [c for c in manifest["components"]
              if c.get("version_status") == "pinned-source"]
    for comp in pinned:
        cid = comp["id"]
        if cid not in MEMBERS:
            failures.append(f"{cid}: pinned but no licence member map")
            continue
        declared = set(comp.get("licence_files") or [])
        mapped = {entry[-1] for entry in MEMBERS[cid]}
        # PATCHES.txt-style declarations stay unvendored on purpose.
        extra = {d for d in mapped if d not in declared}
        if extra:
            failures.append(f"{cid}: mapped licence files not declared "
                            f"in manifest: {sorted(extra)}")
            continue
        result = verify_component(comp, keys, Path(args.cache), args.offline)
        if result["failures"]:
            failures.extend(result["failures"])
            continue
        archives = {None: (Path(result["archive"]),
                           comp["source"]["sha256"], result["pgp"])}
        pins = {p["id"]: p for p in
                comp["source"].get("additional_pins") or []}
        for sub in result.get("additional") or []:
            pin_id = sub["id"].split("+", 1)[1]
            archives[pin_id] = (Path(sub["archive"]),
                                pins[pin_id]["sha256"], sub["pgp"])
        for entry in MEMBERS[cid]:
            pin_id, member, dest = ((None, entry[0], entry[1])
                                    if len(entry) == 2 else entry)
            if pin_id not in archives:
                failures.append(f"{cid}: licence member {member} names "
                                f"unknown additional pin {pin_id!r}")
                continue
            archive, archive_sha, pgp = archives[pin_id]
            with tarfile.open(archive) as tf:
                if member not in set(tf.getnames()):
                    failures.append(f"{cid}: member {member} absent from "
                                    f"verified archive {archive.name}")
                    continue
                data = tf.extractfile(member).read()
            target = out / dest
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(data)
            provenance.append({
                "component": cid, "version": comp["version"],
                "archive": archive.name,
                "archive_sha256": archive_sha,
                "verification": ("sha256+pgp" if pgp.startswith("ok")
                                 else "sha256-only (no signature pinned)"),
                "member": member, "vendored_as": dest,
                "bytes": len(data),
                "sha256": hashlib.sha256(data).hexdigest(),
            })
    manual_rows, manual_failures = manual_provenance(out)
    provenance.extend(manual_rows)
    failures.extend(manual_failures)
    x11_rows, x11_failures = x11_candidate_provenance(out)
    provenance.extend(x11_rows)
    failures.extend(x11_failures)
    if failures:
        for f in failures:
            print(f"FAIL: {f}", file=sys.stderr)
        return 3
    out.mkdir(parents=True, exist_ok=True)
    (out / "PROVENANCE.json").write_text(
        json.dumps({"generated_by": "tools/rootfs/vendor_licences.py",
                    "files": sorted(provenance,
                                    key=lambda r: r["vendored_as"])},
                   indent=2, sort_keys=True) + "\n", encoding="utf-8")
    print(f"vendored {len(provenance)} licence files for "
          f"{len(pinned)} pinned components into {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
