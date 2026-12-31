#!/usr/bin/env python3
"""Validate a filled corresponding-source manifest against the template
contract: no placeholders left, hashes well-formed, and the recorded
configure line passes the configure gate. Original code, stdlib only.

Usage: validate_manifest.py MANIFEST.json [--policy POLICY.json]
Exit codes: 0 = valid, 1 = violations, 2 = usage/IO error.
"""
import argparse
import json
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from check_configure_line import check_text, load_policy  # noqa: E402

SHA256 = re.compile(r"^[0-9a-f]{64}$")


def walk(obj, path="$"):
    if isinstance(obj, dict):
        for k, v in obj.items():
            yield from walk(v, f"{path}.{k}")
    elif isinstance(obj, list):
        for i, v in enumerate(obj):
            yield from walk(v, f"{path}[{i}]")
    else:
        yield path, obj


def validate(manifest, policy):
    problems = []
    for path, value in walk(manifest):
        if isinstance(value, str) and "REPLACE_ME" in value:
            problems.append(f"{path}: placeholder not replaced")
        if isinstance(value, str) and path.endswith("sha256") and value != "NONE":
            if not SHA256.match(value):
                problems.append(f"{path}: not a 64-hex sha256: {value!r}")

    names = {c.get("name") for c in manifest.get("components", [])}
    for needed in ("gst-libav", "ffmpeg"):
        if needed not in names:
            problems.append(f"components: missing {needed!r}")
    if not manifest.get("artifacts"):
        problems.append("artifacts: empty")

    build = manifest.get("build", {})
    configure = build.get("configure_line_verbatim", "")
    if configure and "REPLACE_ME" not in configure:
        for v in check_text(configure, policy):
            problems.append(f"build.configure_line_verbatim: {v}")
    if build.get("decoder_allowlist_policy_version") != policy["policy_version"]:
        problems.append(
            "build.decoder_allowlist_policy_version "
            f"{build.get('decoder_allowlist_policy_version')!r} != policy "
            f"{policy['policy_version']!r} (stale manifest or bump policy)")
    checklist = (manifest.get("corresponding_source_bundle", {})
                 .get("contents_checklist") or [])
    if len(checklist) < 5:
        problems.append("corresponding_source_bundle.contents_checklist: "
                        "suspiciously short")
    return problems


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("manifest")
    ap.add_argument("--policy", default=str(
        Path(__file__).resolve().parent.parent / "decoder-allowlist.json"))
    args = ap.parse_args(argv)
    try:
        manifest = json.loads(Path(args.manifest).read_text(encoding="utf-8"))
        policy = load_policy(args.policy)
    except (OSError, ValueError, KeyError) as exc:
        print(f"validator error: {exc}", file=sys.stderr)
        return 2
    problems = validate(manifest, policy)
    if problems:
        print("MANIFEST: INVALID")
        for p in problems:
            print(f"  - {p}")
        return 1
    print("MANIFEST: VALID")
    return 0


if __name__ == "__main__":
    sys.exit(main())
