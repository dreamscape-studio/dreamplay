#!/usr/bin/env python3
"""DreamPlay rootfs licence/coverage tool (original code, stdlib only).

Subcommands
-----------
inventory ARCHIVE.tzst
    Stream-list a .tzst (via the system `zstd` binary; nothing is extracted
    or executed) and print entry counts. `--json` for machine output,
    `--paths` to also print every normalised path, sorted.

check --manifest rootfs-manifest.json --archive ARCHIVE.tzst [--require-pinned]
    Fail closed: every archive entry must be covered by exactly one manifest
    component's `paths` patterns. Uncovered and ambiguously-covered entries
    are listed and the exit code is 2. With --require-pinned, any component
    whose version/commit/url/sha256/licence is still UNPINNED (or whose
    licence is unverified) also fails, exit code 3. This is the release
    gate: coverage alone never proves a licence.

bundle --manifest rootfs-manifest.json --licence-dir DIR --out DIR
    Emit a deterministic licence bundle: ROOTFS-NOTICES.txt,
    ROOTFS-MANIFEST.json (canonical copy with per-licence-file SHA-256),
    and one subdirectory per component holding its licence file(s) copied
    from --licence-dir/<component-id>/<file>. Fails closed (exit 4, nothing
    written) if any component's licence file is missing. No timestamps are
    embedded, so identical inputs give byte-identical outputs.

Manifest pattern syntax: `*` matches within one path component, `**`
matches across components; a trailing `/**` also matches the directory
itself. Patterns of different components must be disjoint -- overlap is an
error, not a precedence rule, so ownership is never ambiguous.

Exit codes: 0 ok, 1 usage/IO error, 2 coverage failure, 3 pin failure,
4 bundle failure.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import shutil
import subprocess
import sys
import tarfile
from pathlib import Path

UNPINNED = "UNPINNED"
PIN_FIELDS = ("version", "commit", "url", "sha256")


# --------------------------------------------------------------------------
# Archive inventory (streaming, no extraction)
# --------------------------------------------------------------------------

def normalise(name: str) -> str:
    """`./usr/lib/` -> `usr/lib`; `./` and `.` -> `` (archive root)."""
    name = name.strip()
    while name.startswith("./"):
        name = name[2:]
    name = name.rstrip("/")
    return "" if name == "." else name


def inventory_archive(path: Path) -> list[dict]:
    """List entries of a .tzst/.tar.zst without extracting anything."""
    if not path.is_file():
        raise SystemExit(f"error: archive not found: {path}")
    zstd = shutil.which("zstd")
    if zstd is None:
        raise SystemExit("error: `zstd` binary not found on PATH (needed to stream .tzst)")
    proc = subprocess.Popen([zstd, "-dc", "--", str(path)], stdout=subprocess.PIPE)
    entries: list[dict] = []
    try:
        with tarfile.open(fileobj=proc.stdout, mode="r|") as tar:
            for member in tar:
                kind = ("dir" if member.isdir() else
                        "symlink" if member.issym() else
                        "hardlink" if member.islnk() else
                        "file" if member.isfile() else "other")
                entries.append({
                    "path": normalise(member.name),
                    "kind": kind,
                    "size": member.size if member.isfile() else 0,
                    "link_target": member.linkname if (member.issym() or member.islnk()) else "",
                })
    finally:
        if proc.stdout is not None:
            proc.stdout.close()
        rc = proc.wait()
    if rc != 0:
        raise SystemExit(f"error: zstd failed (exit {rc}) reading {path}")
    return entries


# --------------------------------------------------------------------------
# Manifest handling
# --------------------------------------------------------------------------

def load_manifest(path: Path) -> dict:
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise SystemExit(f"error: cannot read manifest {path}: {exc}")
    if not isinstance(data, dict) or not isinstance(data.get("components"), list):
        raise SystemExit("error: manifest must be an object with a `components` list")
    seen: set[str] = set()
    for comp in data["components"]:
        cid = comp.get("id")
        if not cid or cid in seen:
            raise SystemExit(f"error: duplicate or missing component id: {cid!r}")
        seen.add(cid)
        if not comp.get("paths"):
            raise SystemExit(f"error: component {cid} has no `paths` patterns")
    return data


def pattern_regex(pattern: str) -> re.Pattern:
    """Translate a manifest path pattern to a regex (see module docstring)."""
    pattern = normalise(pattern)
    if pattern == "":
        return re.compile(r"^$")
    out: list[str] = []
    i = 0
    while i < len(pattern):
        if pattern.startswith("/**", i) and i + 3 == len(pattern):
            out.append(r"(?:/.*)?")          # dir itself and everything below
            i += 3
        elif pattern.startswith("**", i):
            out.append(r".*")
            i += 2
        elif pattern[i] == "*":
            out.append(r"[^/]*")
            i += 1
        elif pattern[i] == "?":
            out.append(r"[^/]")
            i += 1
        else:
            out.append(re.escape(pattern[i]))
            i += 1
    return re.compile("^" + "".join(out) + "$")


def compile_components(manifest: dict) -> list[tuple[dict, list[re.Pattern]]]:
    return [(c, [pattern_regex(p) for p in c["paths"]])
            for c in manifest["components"]]


def check_coverage(manifest: dict, entries: list[dict]) -> dict:
    compiled = compile_components(manifest)
    per_component: dict[str, dict] = {
        c["id"]: {"entries": 0, "bytes": 0} for c in manifest["components"]}
    uncovered: list[str] = []
    ambiguous: list[dict] = []
    for entry in entries:
        owners = [c["id"] for c, regexes in compiled
                  if any(r.match(entry["path"]) for r in regexes)]
        if not owners:
            uncovered.append(entry["path"] or ".")
        elif len(owners) > 1:
            ambiguous.append({"path": entry["path"] or ".", "owners": sorted(owners)})
        else:
            per_component[owners[0]]["entries"] += 1
            per_component[owners[0]]["bytes"] += entry["size"]
    return {
        "total_entries": len(entries),
        "total_bytes": sum(e["size"] for e in entries),
        "covered_entries": len(entries) - len(uncovered) - len(ambiguous),
        "uncovered": sorted(uncovered),
        "ambiguous": sorted(ambiguous, key=lambda a: a["path"]),
        "per_component": per_component,
        "empty_components": sorted(cid for cid, v in per_component.items()
                                   if v["entries"] == 0),
    }


def is_drop(comp: dict) -> bool:
    """Component decided drop-in-rebuild: must be ABSENT from the archive
    being checked, never merely unpinned-but-shipped."""
    return comp.get("disposition") == "drop-in-rebuild"


def pin_problems(manifest: dict, per_component: dict | None = None) -> list[str]:
    """Every reason the manifest is not yet release-grade. Never guesses.

    A drop-in-rebuild component is exempt from pinning only when coverage
    proves it absent from the checked archive; while it is still present
    it is a release problem (one line, not a pile of UNPINNED fields).
    Without coverage, absence is unproven and it still counts.
    """
    problems: list[str] = []
    for comp in manifest["components"]:
        cid = comp["id"]
        if is_drop(comp):
            entries = (per_component or {}).get(cid, {}).get("entries")
            if entries is None:
                problems.append(
                    f"{cid}: drop-in-rebuild, absence from archive not proven")
            elif entries > 0:
                problems.append(
                    f"{cid}: drop-in-rebuild component still present in "
                    f"archive ({entries} entries); remove it or pin it")
            continue
        if comp.get("pin_exempt"):
            continue  # e.g. structural skeleton / generated file, with reason recorded
        src = comp.get("source") or {}
        values = {"version": comp.get("version"),
                  "commit": src.get("commit"), "url": src.get("url"),
                  "sha256": src.get("sha256")}
        for field in PIN_FIELDS:
            if not values.get(field) or values[field] == UNPINNED:
                problems.append(f"{cid}: {field} is UNPINNED")
        if comp.get("licence_spdx_verified") in (None, "", UNPINNED):
            problems.append(f"{cid}: licence SPDX not verified from pinned source")
        if not comp.get("licence_files"):
            problems.append(f"{cid}: no licence file declared for the bundle")
    return problems


# --------------------------------------------------------------------------
# Licence bundle (deterministic)
# --------------------------------------------------------------------------

def canonical_json(data: dict) -> str:
    return json.dumps(data, indent=2, sort_keys=True, ensure_ascii=False) + "\n"


def build_bundle(manifest: dict, licence_dir: Path, out_dir: Path) -> dict:
    components = sorted(manifest["components"], key=lambda c: c["id"])
    # Fail closed before writing anything: every declared licence file must exist.
    missing: list[str] = []
    plan: list[tuple[dict, str, Path]] = []  # component, bundle rel path, source file
    for comp in components:
        if is_drop(comp):
            continue  # not shipped in the rebuild; no licence file owed.
            # check --require-pinned still fails while it is in an archive.
        for rel in comp.get("licence_files") or []:
            src = licence_dir / rel
            if not src.is_file():
                missing.append(rel)
            else:
                plan.append((comp, rel, src))
        if not comp.get("licence_files") and not comp.get("pin_exempt"):
            missing.append(f"{comp['id']}/<no licence file declared>")
    if missing:
        for rel in sorted(missing):
            print(f"missing licence file: {rel}", file=sys.stderr)
        raise SystemExit(4)

    out_dir.mkdir(parents=True, exist_ok=True)
    hashes: dict[str, str] = {}
    for comp, rel, src in plan:
        data = src.read_bytes()
        hashes[rel] = hashlib.sha256(data).hexdigest()
        dest = out_dir / rel
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(data)

    bundle_manifest = json.loads(canonical_json(manifest))  # deep copy
    bundle_manifest["components"] = components
    bundle_manifest["licence_file_sha256"] = dict(sorted(hashes.items()))
    (out_dir / "ROOTFS-MANIFEST.json").write_text(
        canonical_json(bundle_manifest), encoding="utf-8")

    lines = [
        "DreamPlay rootfs third-party notices",
        "====================================",
        "",
        "Generated by tools/rootfs/build_rootfs.py from rootfs-manifest.json.",
        "Do not hand-edit; regenerate. Licence texts are in the per-component",
        "subdirectories beside this file. UNPINNED means the exact source has",
        "not been pinned yet -- such a build must not be released.",
        "",
    ]
    for comp in components:
        src = comp.get("source") or {}
        lines += [
            "-" * 72,
            f"{comp['id']}: {comp.get('name', comp['id'])}",
            f"  version: {comp.get('version', UNPINNED)}"
            f" ({comp.get('version_status', 'unknown')})",
            f"  source:  {src.get('url', UNPINNED)}",
            f"  commit:  {src.get('commit', UNPINNED)}",
            f"  sha256:  {src.get('sha256', UNPINNED)}",
            f"  licence (verified SPDX): {comp.get('licence_spdx_verified', UNPINNED)}",
            f"  licence (candidate, unverified): "
            f"{comp.get('licence_spdx_candidate', UNPINNED)}",
        ]
        if is_drop(comp):
            lines.append("  disposition: drop-in-rebuild "
                         "(not shipped in the rebuilt rootfs)")
        else:
            for rel in comp.get("licence_files") or []:
                lines.append(f"  licence file: {rel} (sha256 {hashes[rel]})")
        if comp.get("notes"):
            lines.append(f"  notes: {comp['notes']}")
        lines.append("")
    (out_dir / "ROOTFS-NOTICES.txt").write_text("\n".join(lines), encoding="utf-8")
    return {"components": len(components), "licence_files": len(plan),
            "out": str(out_dir)}


# --------------------------------------------------------------------------
# CLI
# --------------------------------------------------------------------------

def cmd_inventory(args: argparse.Namespace) -> int:
    entries = inventory_archive(Path(args.archive))
    kinds: dict[str, int] = {}
    for e in entries:
        kinds[e["kind"]] = kinds.get(e["kind"], 0) + 1
    summary = {"archive": args.archive, "entries": len(entries),
               "bytes_uncompressed": sum(e["size"] for e in entries),
               "kinds": dict(sorted(kinds.items()))}
    if args.json:
        if args.paths:
            summary["paths"] = sorted(e["path"] or "." for e in entries)
        print(canonical_json(summary), end="")
    else:
        print(f"{args.archive}: {summary['entries']} entries, "
              f"{summary['bytes_uncompressed']} bytes uncompressed, {summary['kinds']}")
        if args.paths:
            for p in sorted(e["path"] or "." for e in entries):
                print(p)
    return 0


def cmd_check(args: argparse.Namespace) -> int:
    manifest = load_manifest(Path(args.manifest))
    entries = inventory_archive(Path(args.archive))
    report = check_coverage(manifest, entries)
    problems = pin_problems(manifest, report["per_component"])
    if args.json:
        print(canonical_json({**report, "pin_problems": problems}), end="")
    else:
        print(f"entries: {report['total_entries']}  covered: "
              f"{report['covered_entries']}  uncovered: {len(report['uncovered'])}  "
              f"ambiguous: {len(report['ambiguous'])}")
        for cid in sorted(report["per_component"]):
            v = report["per_component"][cid]
            print(f"  {cid}: {v['entries']} entries, {v['bytes']} bytes")
        for p in report["uncovered"]:
            print(f"UNCOVERED: {p}")
        for a in report["ambiguous"]:
            print(f"AMBIGUOUS: {a['path']} matched by {', '.join(a['owners'])}")
        for cid in report["empty_components"]:
            print(f"EMPTY (no archive entries): {cid}")
        if args.require_pinned:
            for p in problems:
                print(f"UNPINNED: {p}")
    if report["uncovered"] or report["ambiguous"]:
        return 2
    if args.require_pinned and problems:
        return 3
    return 0


def cmd_bundle(args: argparse.Namespace) -> int:
    manifest = load_manifest(Path(args.manifest))
    result = build_bundle(manifest, Path(args.licence_dir), Path(args.out))
    print(f"bundle written to {result['out']}: {result['components']} components, "
          f"{result['licence_files']} licence files")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    sub = parser.add_subparsers(dest="command", required=True)

    p = sub.add_parser("inventory", help="list a .tzst without extracting it")
    p.add_argument("archive")
    p.add_argument("--json", action="store_true")
    p.add_argument("--paths", action="store_true")
    p.set_defaults(func=cmd_inventory)

    p = sub.add_parser("check", help="fail closed on uncovered/ambiguous entries")
    p.add_argument("--manifest", required=True)
    p.add_argument("--archive", required=True)
    p.add_argument("--require-pinned", action="store_true",
                   help="also fail while any component is UNPINNED/unverified")
    p.add_argument("--json", action="store_true")
    p.set_defaults(func=cmd_check)

    p = sub.add_parser("bundle", help="emit deterministic licence bundle + notices")
    p.add_argument("--manifest", required=True)
    p.add_argument("--licence-dir", required=True,
                   help="dir holding <component-id>/<licence file> texts")
    p.add_argument("--out", required=True)
    p.set_defaults(func=cmd_bundle)

    args = parser.parse_args(argv)
    return args.func(args)


if __name__ == "__main__":
    raise SystemExit(main())
