#!/usr/bin/env python3
"""Deterministically add the licence bundle to container_pattern.tzst.

Method: raw tar append. The original archive is decompressed, its
end-of-archive zero blocks are located by walking tar headers, and the
bundle entries are appended as new ustar entries. Original entry bytes
(headers + content, in original order) are copied literally -- nothing
is re-encoded, reordered, or touched. The result is recompressed with
zstd single-threaded at a fixed level.

Determinism: bundle entries are sorted by path, uid/gid 0, uname/gname
empty, mode 0755 (dirs) / 0644 (files), mtime from SOURCE_DATE_EPOCH
(default 0). Same input archive + same bundle + same zstd version =>
byte-identical output (verified by double-run in test_repack.py).

Honesty guard: this script refuses to run if the bundle prefix already
exists in the input (no double-append), and it does NOT verify any
Wine pin. The bundle itself is marked UNPINNED. Adding notices does
not make the component licence-verified; see
bundle/.../CONTAINER-PATTERN-NOTICES.txt.

Usage:
  repack_container_pattern.py INPUT.tzst OUTPUT.tzst [--bundle DIR]
                              [--level 22]
Bundle DIR defaults to ./bundle beside this script; its contents are
added at the archive root (so bundle/usr/share/licenses/dreamplay/...
lands at usr/share/licenses/dreamplay/...).
"""
import argparse
import io
import os
import subprocess
import sys
import tarfile

BUNDLE_PREFIX = "usr/share/licenses/dreamplay/"


def tar_entries_end(raw: bytes) -> int:
    """Offset of the first end-of-archive zero block, by header walk."""
    off = 0
    while True:
        block = raw[off:off + 512]
        if len(block) < 512:
            raise ValueError("truncated tar stream")
        if block == b"\0" * 512:
            # everything from here must be zero padding
            if any(raw[off:]):
                raise ValueError("non-zero data after end-of-archive")
            return off
        size_field = block[124:136].split(b"\0")[0].strip()
        size = int(size_field, 8) if size_field else 0
        off += 512 + ((size + 511) // 512) * 512


def existing_names(raw: bytes):
    tf = tarfile.open(fileobj=io.BytesIO(raw))
    return [m.name for m in tf.getmembers()]


def bundle_segment(bundle_dir: str, mtime: int) -> bytes:
    paths = []
    for dp, dn, fn in os.walk(bundle_dir):
        dn.sort()
        for n in sorted(dn + fn):
            full = os.path.join(dp, n)
            rel = os.path.relpath(full, bundle_dir)
            paths.append((rel, full, os.path.isdir(full)))
    paths.sort(key=lambda p: p[0])
    buf = io.BytesIO()
    with tarfile.open(fileobj=buf, mode="w",
                      format=tarfile.USTAR_FORMAT) as tf:
        for rel, full, is_dir in paths:
            name = rel + "/" if is_dir else rel
            if len(name) > 100:
                raise ValueError(f"bundle path too long for ustar: {name}")
            ti = tarfile.TarInfo(name)
            ti.mtime = mtime
            ti.uid = ti.gid = 0
            ti.uname = ti.gname = ""
            if is_dir:
                ti.type = tarfile.DIRTYPE
                ti.mode = 0o755
                ti.size = 0
                tf.addfile(ti)
            else:
                data = open(full, "rb").read()
                ti.type = tarfile.REGTYPE
                ti.mode = 0o644
                ti.size = len(data)
                tf.addfile(ti, io.BytesIO(data))
    seg = buf.getvalue()
    # strip tarfile's own end blocks/padding; caller adds final zeros
    return seg[:tar_entries_end(seg)]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("input")
    ap.add_argument("output")
    ap.add_argument("--bundle", default=os.path.join(
        os.path.dirname(os.path.abspath(__file__)), "bundle"))
    ap.add_argument("--level", type=int, default=22)
    args = ap.parse_args()

    mtime = int(os.environ.get("SOURCE_DATE_EPOCH", "0"))
    raw = subprocess.run(["zstd", "-dc", args.input],
                         capture_output=True, check=True).stdout
    names = existing_names(raw)
    clash = [n for n in names if n.startswith(BUNDLE_PREFIX)]
    if clash:
        sys.exit(f"refusing: bundle already present in input: {clash}")
    end = tar_entries_end(raw)
    seg = bundle_segment(args.bundle, mtime)
    new_raw = raw[:end] + seg + b"\0" * 1024
    # zstd caps at level 19 unless --ultra is given; the original
    # archive's size matches --ultra -22 (measured: 7,397,137 B for the
    # original tar vs 8,087,751 B at plain -19/-22), and SBOM-EXCLUSIONS
    # section 13 specifies level 22 for the regenerated pattern.
    cmd = ["zstd", f"-{args.level}", "-T1", "--no-check", "-c"]
    if args.level >= 20:
        cmd.insert(1, "--ultra")
    proc = subprocess.run(cmd, input=new_raw, capture_output=True,
                          check=True)
    with open(args.output, "wb") as f:
        f.write(proc.stdout)
    added = existing_names(new_raw)[len(names):]
    print(f"input entries={len(names)} added={len(added)} "
          f"output entries={len(names) + len(added)}")
    for n in added:
        print(f"  + {n}")
    print(f"output bytes={len(proc.stdout)} level={args.level} "
          f"bundle_mtime={mtime}")


if __name__ == "__main__":
    main()
