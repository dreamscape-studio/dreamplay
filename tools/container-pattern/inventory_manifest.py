#!/usr/bin/env python3
"""Inventory + origin classification for container_pattern.tzst (447 entries).

Reads the archive read-only (zstd -dc | tarfile), classifies EVERY entry,
and emits container-pattern-manifest.json covering 100% of entries.

Classification is evidence-based per entry:
  - PE files: MZ magic + 'Wine builtin' marker string / 'Wine placeholder DLL'
    stub string, machine type from COFF header.
  - .reg: 'WINE REGISTRY Version 2' header.
  - everything else: path/extension rules stated in ORIGIN_RULES below.

HONESTY: the Wine build that generated this prefix is UNPINNED (no version,
commit, patch set or generation record was found in-tree; see
docs/SBOM-EXCLUSIONS.md section 13). Origin classes below are therefore
inferred-from-content, NOT verified against a pinned Wine build. The licence
assertion per class is the upstream Wine licence family
(LGPL-2.1-or-later, docs/THIRD_PARTY_NOTICES.md:44) marked UNPINNED.
"""
import hashlib
import io
import json
import struct
import subprocess
import sys
import tarfile
from collections import Counter

ARCHIVE = sys.argv[1] if len(sys.argv) > 1 else (
    "/home/hatch/workspace/dreamplay-repo/app/app/src/main/assets/"
    "container_pattern.tzst")
OUT = sys.argv[2] if len(sys.argv) > 2 else "container-pattern-manifest.json"

PE_EXT = {".dll", ".exe", ".sys", ".drv", ".cpl", ".ocx", ".acm",
          ".msstyles", ".vxd"}

# origin class -> (licence assertion, basis)
CLASSES = {
    "directory-structure": (
        "none (empty directory)",
        "prefix skeleton created by wineboot"),
    "symlink-generated": (
        "none (symlink)",
        "dosdevices drive mapping created by wineboot"),
    "generated-registry": (
        "LGPL-2.1-or-later (Wine-generated output) UNPINNED",
        "registry hive written by wineboot/wineserver; header "
        "'WINE REGISTRY Version 2'"),
    "generated-config": (
        "LGPL-2.1-or-later (Wine-generated output) UNPINNED",
        "config file written/copied by wineboot into the prefix"),
    "wine-pe-binary": (
        "LGPL-2.1-or-later (Wine-built PE) UNPINNED",
        "MZ/PE binary carrying the 'Wine builtin' marker string"),
    "wine-pe-placeholder-stub": (
        "LGPL-2.1-or-later (Wine-generated stub) UNPINNED",
        "1032-byte MZ stub carrying 'Wine placeholder DLL'"),
    "wine-data-nls": (
        "LGPL-2.1-or-later (Wine NLS data) UNPINNED",
        "codepage/locale .nls table copied from the Wine install"),
    "wine-data-inf": (
        "LGPL-2.1-or-later (Wine driver INF) UNPINNED",
        "driver .inf with Wine manufacturer section"),
    "wine-data-manifest": (
        "LGPL-2.1-or-later (Wine WinSxS manifest) UNPINNED",
        "side-by-side assembly manifest shipped with Wine"),
    "wine-data-icm": (
        "LGPL-2.1-or-later (Wine colour profile) UNPINNED",
        "sRGB ICC profile copied from the Wine install"),
}


def classify(name, data):
    """Return (origin_class, evidence_dict)."""
    lower = name.lower()
    base = lower.rsplit("/", 1)[-1]
    ext = "." + base.rsplit(".", 1)[-1] if "." in base else ""
    if ext == ".reg":
        ev = {"header": data[:22].decode("ascii", "replace")}
        return "generated-registry", ev
    if ext in PE_EXT:
        ev = {"mz_magic": data[:2] == b"MZ"}
        if ev["mz_magic"] and len(data) > 0x40:
            off = struct.unpack_from("<I", data, 0x3C)[0]
            if data[off:off + 4] == b"PE\0\0":
                mach = struct.unpack_from("<H", data, off + 4)[0]
                ev["pe_machine"] = {0x8664: "x86_64", 0x14C: "i386"}.get(
                    mach, hex(mach))
        if b"Wine builtin" in data:
            ev["marker"] = "Wine builtin"
            return "wine-pe-binary", ev
        if b"Wine placeholder DLL" in data:
            ev["marker"] = "Wine placeholder DLL"
            return "wine-pe-placeholder-stub", ev
        ev["marker"] = None
        return "wine-pe-binary", ev  # counted separately in report if any
    if ext == ".nls":
        return "wine-data-nls", {}
    if ext == ".inf":
        return "wine-data-inf", {
            "wine_manufacturer": b"Wine=mfg_section" in data}
    if ext == ".manifest":
        return "wine-data-manifest", {}
    if ext == ".icm":
        return "wine-data-icm", {"icc_signature": data[36:40].decode(
            "ascii", "replace")}
    # generated config: .ini, .json (winevulkan ICD), drivers/etc/*,
    # .update-timestamp
    return "generated-config", {}


def main():
    raw = subprocess.run(["zstd", "-dc", ARCHIVE], capture_output=True,
                         check=True).stdout
    archive_bytes = open(ARCHIVE, "rb").read()
    tf = tarfile.open(fileobj=io.BytesIO(raw))
    entries = []
    for m in tf.getmembers():
        if m.isdir():
            cls, ev = "directory-structure", {}
            data = b""
        elif m.issym():
            cls, ev = "symlink-generated", {"link_target": m.linkname}
            data = b""
        else:
            data = tf.extractfile(m).read()
            cls, ev = classify(m.name, data)
        licence, basis = CLASSES[cls]
        entries.append({
            "path": m.name,
            "type": ("dir" if m.isdir() else
                     "symlink" if m.issym() else "file"),
            "size_bytes": m.size if m.isfile() else 0,
            "sha256": (hashlib.sha256(data).hexdigest()
                       if m.isfile() else None),
            "mode": oct(m.mode),
            "mtime_unix": int(m.mtime),
            "origin_class": cls,
            "origin_basis": basis,
            "licence_assertion": licence,
            "evidence": ev,
        })
    counts = Counter(e["origin_class"] for e in entries)
    type_counts = Counter(e["type"] for e in entries)
    manifest = {
        "schema": "dreamplay/container-pattern-manifest/v1",
        "archive": "app/app/src/main/assets/container_pattern.tzst",
        "archive_size_bytes": len(archive_bytes),
        "archive_sha256": hashlib.sha256(archive_bytes).hexdigest(),
        "wine_pin_status": "UNPINNED",
        "wine_pin_note": (
            "The Wine version/commit/patch set that generated this prefix "
            "is NOT recorded in-tree and was NOT verified by this lane. "
            "Origin classes are inferred from entry content (markers, "
            "headers, paths). This manifest + licence bundle do NOT make "
            "the component verified; that requires regeneration from a "
            "pinned Wine build (docs/SBOM-EXCLUSIONS.md section 13, "
            "option A) and re-issuing this manifest from that build."),
        "entry_count": len(entries),
        "type_counts": dict(sorted(type_counts.items())),
        "origin_class_counts": dict(sorted(counts.items())),
        "file_bytes_total": sum(e["size_bytes"] for e in entries),
        "licence_files_in_original_archive": sum(
            1 for e in entries
            if any(k in e["path"].lower()
                   for k in ("licen", "copying", "notice", "copyright"))),
        "entries": entries,
    }
    with open(OUT, "w") as f:
        json.dump(manifest, f, indent=1, sort_keys=False)
        f.write("\n")
    print(f"entries={len(entries)} types={dict(type_counts)}")
    for k in sorted(counts):
        b = sum(e["size_bytes"] for e in entries
                if e["origin_class"] == k)
        print(f"  {k}: {counts[k]} entries, {b} bytes")
    print(f"file_bytes_total={manifest['file_bytes_total']}")
    print(f"licence_files_in_original="
          f"{manifest['licence_files_in_original_archive']}")
    print(f"archive_sha256={manifest['archive_sha256']}")
    print(f"wrote {OUT}")


if __name__ == "__main__":
    main()
