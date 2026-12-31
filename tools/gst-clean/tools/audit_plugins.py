#!/usr/bin/env python3
"""Per-plugin licence audit of the shipped GStreamer set, measured.

Streams rootfs.tzst (nothing extracted to disk except a temp copy for
readelf, nothing executed) and records per plugin: size, SHA-256,
standalone licence-field string embedded in the binary (LGPL / GPL /
unknown), DT_NEEDED libraries, and module assignment parsed from the
embedded Meson configure line in libgstlibav.so. Verdicts are policy,
applied by the explicit rules below; the measurements are not opinions.

Usage: audit_plugins.py --archive app/app/src/main/assets/rootfs.tzst \
           --out tools/gst-clean/plugin-audit.json
Exit 0 ok, 2 usage/IO, 3 audit found a plugin with no verdict rule.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import subprocess
import sys
import tarfile
import tempfile
from pathlib import Path

# plugin file stem -> configure option name where they differ
CONFIG_NAME = {
    "typefindfunctions": "typefind",
    "videoparsersbad": "videoparsers",
    "mpegpsdemux": "mpegdemux",
    "asf": "asfdemux",
}
LICENCE_TOKENS = {"LGPL", "GPL", "MIT", "BSD", "unknown"}


def licence_field(data: bytes) -> str:
    standalone = {s.decode("ascii", "ignore")
                  for s in data.split(b"\x00") if 2 < len(s) < 16}
    found = standalone & LICENCE_TOKENS
    if "LGPL" in found:
        return "LGPL"
    if "GPL" in found:
        return "GPL"
    if "unknown" in found:
        return "unknown"
    return "NOT-FOUND"


def dt_needed(data: bytes) -> list[str]:
    with tempfile.NamedTemporaryFile(suffix=".so") as fh:
        fh.write(data)
        fh.flush()
        out = subprocess.run(["readelf", "-d", fh.name],
                             capture_output=True, text=True,
                             timeout=60).stdout
    return sorted(re.findall(r"\(NEEDED\)\s+Shared library: \[([^\]]+)\]", out))


def module_map(configure_line: str) -> dict[str, str]:
    """configure option name -> gst-plugins module, from embedded line."""
    out = {}
    for mod, opt in re.findall(
            r"-Dgst-plugins-(base|good|bad|ugly):([a-z0-9]+)=enabled",
            configure_line):
        out[opt] = f"gst-plugins-{mod}"
    return out


def verdict(plugin: str, licence: str, needed: list[str]) -> tuple[str, str]:
    if plugin == "fdkaac":
        return ("DROP", "plugin field LGPL but links libfdk_aac "
                "(Fraunhofer FDK, no patent grant, GPL-incompatible); "
                "replace with native avdec_aac in clean rebuild")
    if plugin == "mpeg2dec":
        return ("DROP", "licence field GPL, links libmpeg2 (GPL-2.0-or-"
                "later); replace with avdec_mpeg2video in clean rebuild")
    if plugin == "mpegpsdemux":
        # Resolved 2026-12-31 from pinned gst-plugins-bad 1.25.1 source:
        # gst/mpegdemux/{plugin.c,gstmpegdemux.c} dual MPL-1.1 OR
        # LGPL-2.0-or-later; GST_LICENSE_UNKNOWN explains the binary field.
        return ("KEEP", "licence field 'unknown' in binary "
                "(GST_LICENSE_UNKNOWN) but pinned source header is dual "
                "MPL-1.1 OR LGPL-2.0-or-later (Fluendo); KEEP under LGPL")
    if plugin == "libav":
        return ("REBUILD-CLEAN", "licence field LGPL and embedded "
                "'libavcodec license: LGPL version 2.1 or later'; "
                "-Dgpl=enabled is the GStreamer option gating GPL "
                "plugins, not FFmpeg --enable-gpl. Corresponding "
                "FFmpeg source pinned 2026-12-31 (meson-ports commit "
                "09b72853350894a490466b8809e3ab8713357024, RELEASE 7.1.1); "
                "rebuild-clean still required (decoder allow-list)")
    if licence == "LGPL":
        ext = [n for n in needed if not n.startswith(("libgst", "libglib",
               "libgobject", "libc.", "libm.", "libz."))]
        note = "LGPL field, no external codec library" if not ext else \
            f"LGPL field, links {', '.join(ext)} (see that component)"
        return ("KEEP", note)
    return ("NO-RULE", f"licence field {licence!r} has no verdict rule")


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--archive", required=True)
    ap.add_argument("--out", required=True)
    args = ap.parse_args(argv)
    archive = Path(args.archive)
    if not archive.is_file():
        print(f"audit error: archive not found: {archive}", file=sys.stderr)
        return 2
    proc = subprocess.Popen(["zstd", "-dc", "--", str(archive)],
                            stdout=subprocess.PIPE)
    plugins, configure_line = [], ""
    try:
        with tarfile.open(fileobj=proc.stdout, mode="r|") as tar:
            for member in tar:
                if "/gstreamer-1.0/libgst" not in member.name \
                        or not member.isfile():
                    continue
                data = tar.extractfile(member).read()
                stem = member.name.rsplit("/", 1)[-1][6:-3]  # libgst<X>.so
                if stem == "libav":
                    for s in re.findall(rb"[ -~]{4,}", data):
                        if s.startswith(b"-Dprefix="):
                            configure_line = s.decode()
                plugins.append({
                    "plugin": stem,
                    "file": member.name.rsplit("/", 1)[-1],
                    "bytes": len(data),
                    "sha256": hashlib.sha256(data).hexdigest(),
                    "licence_field": licence_field(data),
                    "dt_needed": dt_needed(data),
                })
    finally:
        if proc.stdout:
            proc.stdout.close()
        proc.wait()
    modules = module_map(configure_line)
    failures = []
    for p in plugins:
        opt = CONFIG_NAME.get(p["plugin"], p["plugin"])
        p["module"] = modules.get(opt) or (
            "gstreamer-core" if p["plugin"] == "coreelements" else
            "gst-libav" if p["plugin"] == "libav" else "UNMAPPED")
        if p["module"] == "UNMAPPED":
            failures.append(f"{p['plugin']}: not in embedded configure line")
        p["verdict"], p["verdict_reason"] = verdict(
            p["plugin"], p["licence_field"], p["dt_needed"])
        if p["verdict"] == "NO-RULE":
            failures.append(f"{p['plugin']}: {p['verdict_reason']}")
    plugins.sort(key=lambda p: p["plugin"])
    summary = {}
    for p in plugins:
        summary[p["verdict"]] = summary.get(p["verdict"], 0) + 1
    report = {
        "archive": archive.name,
        "archive_sha256": hashlib.sha256(archive.read_bytes()).hexdigest(),
        "embedded_configure_line": configure_line,
        "plugins": plugins,
        "summary_by_verdict": dict(sorted(summary.items())),
        "plugin_count": len(plugins),
    }
    Path(args.out).write_text(json.dumps(report, indent=2, sort_keys=True)
                              + "\n", encoding="utf-8")
    for p in plugins:
        print(f"{p['plugin']}: {p['module']} licence={p['licence_field']} "
              f"verdict={p['verdict']}")
    print(f"{len(plugins)} plugins, verdicts {summary}")
    for f in failures:
        print(f"FAIL: {f}", file=sys.stderr)
    return 3 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
