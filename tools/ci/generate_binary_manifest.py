#!/usr/bin/env python3
"""Owner of tools/ci/binary-manifest.json (A262; landed in A272 bundle).

Layout decision: generator lives beside its output and its consumer
(tools/ci/); the single enforcement copy stays in docs/ beside the
checker (Q206) and is loaded by repo-relative path -- never forked.
Fail closed: missing enforcement, duplicate paths, invalid member
records, or base/union overlap abort before any write. Output is
deterministic: base order preserved, member records appended sorted
by path, keys sorted, atomic replace.
"""
import importlib.util
import json
import os
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))


def load_enforcement(root=ROOT):
    path = os.path.join(root, "docs", "duplicate_path_enforcement.py")
    if not os.path.isfile(path):
        raise SystemExit(f"FAIL enforcement missing: {path}")
    spec = importlib.util.spec_from_file_location("enforcement", path)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def merge(base, union, validate):
    if not base:
        raise SystemExit("FAIL empty base manifest")
    paths = [r["path"] for r in base]
    if len(paths) != len(set(paths)):
        raise SystemExit("FAIL duplicate path in base manifest")
    overlap = sorted(set(paths) & {r["path"] for r in union})
    if overlap:
        raise SystemExit(f"FAIL base/union overlap: {overlap}")
    merged = list(base) + sorted(union, key=lambda r: r["path"])
    validate(merged)  # raises EnforcementError, fail closed
    return merged


def main(base_path, union_path, out_path):
    enf = load_enforcement()
    base = json.load(open(base_path))
    union = json.load(open(union_path))
    merged = merge(base, union, enf.validate_records)
    tmp = out_path + ".tmp"
    with open(tmp, "w") as f:
        json.dump(merged, f, indent=1, sort_keys=True)
        f.write("\n")
    os.replace(tmp, out_path)
    print(f"wrote {len(merged)} records -> {out_path}")


if __name__ == "__main__":
    if len(sys.argv) != 4:
        raise SystemExit("usage: generate_binary_manifest.py BASE_JSON UNION_JSON OUT_JSON")
    main(sys.argv[1], sys.argv[2], sys.argv[3])
