#!/usr/bin/env python3
"""Checker for the shipped-only DreamPlay 1.2.0 SBOM.

Accuracy gate (default): FAIL if the SBOM is not shipped-only, a measured
hash does not match current repo bytes, a shipped file is missing, licence
status is absent/inconsistent, bom-refs duplicate, or metadata is wrong.
Licence partial-not-verified and source-only no-hash entries are WARN
(accurately recorded, release-blocking per SBOM-template hard rules);
--strict turns those WARNs into FAIL for a release gate.
Usage: check_sbom.py [sbom.json] [--strict] [--repo PATH]
"""
import hashlib, json, os, sys

SHIPPED = {"resolved", "rebuilt", "replaced"}
STATUSES = {"verified-spdx", "partial-not-verified"}


def props(c):
    return {x["name"]: x["value"] for x in c.get("properties", [])}


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def check(sbom_path, repo):
    fails, warns = [], []
    try:
        d = json.load(open(sbom_path))
    except Exception as e:
        return ["unparseable SBOM: %s" % e], []
    if d.get("bomFormat") != "CycloneDX":
        fails.append("bomFormat != CycloneDX")
    meta = d.get("metadata", {}).get("component", {})
    if meta.get("name") != "DreamPlay" or meta.get("version") != "1.2.0":
        fails.append("metadata component != DreamPlay 1.2.0: %r" % meta)
    comps = d.get("components", [])
    # 42 since 2026-12-31 Phase A: wine-mono 9.0.0 duplicate and
    # libfluidsynth-assetloader.so excluded-from-release and removed.
    if len(comps) != 42:
        fails.append("component count %d != 42 shipped" % len(comps))
    refs = [c.get("bom-ref") for c in comps]
    if len(set(refs)) != len(refs) or None in refs:
        fails.append("bom-ref missing or duplicated")
    for c in comps:
        p, name = props(c), c.get("name", "?")
        if p.get("dreamplay:verdict") not in SHIPPED:
            fails.append("%s: non-shipped verdict %r" % (
                name, p.get("dreamplay:verdict")))
        status = p.get("dreamplay:licence-status")
        if status not in STATUSES:
            fails.append("%s: licence-status missing/invalid %r"
                         % (name, status))
        lic = c.get("licenses", [{}])[0]
        lic_text = lic.get("expression") or lic.get("license", {}).get("name", "")
        if not lic_text:
            fails.append("%s: no licence recorded" % name)
        if status == "verified-spdx" and (
                "expression" not in lic or "NOT VERIFIED" in lic_text):
            fails.append("%s: claims verified-spdx but licence is %r"
                         % (name, lic_text))
        if status == "partial-not-verified":
            warns.append("%s: licence partial-not-verified (%s)"
                         % (name, lic_text))
        path = p.get("dreamplay:path", "")
        if path:
            full = os.path.join(repo, path)
            if not os.path.isfile(full):
                fails.append("%s: shipped path missing %s" % (name, path))
                continue
            hashes = c.get("hashes", [])
            if len(hashes) != 1 or hashes[0].get("alg") != "SHA-256":
                fails.append("%s: expected exactly one SHA-256 hash" % name)
            elif hashes[0]["content"] != sha256_file(full):
                fails.append("%s: STALE hash for %s" % (name, path))
            if p.get("dreamplay:hash-status") != "measured-current":
                fails.append("%s: hash-status != measured-current" % name)
        else:
            if c.get("hashes"):
                fails.append("%s: hash present but no path to measure" % name)
            warns.append("%s: source-only, no binary hash measurable" % name)
    # Metadata count gate: stored counts must equal recomputed counts.
    from collections import Counter
    mp = props(d.get("metadata", {}))
    for key, field in (("dreamplay:verdict-counts", "dreamplay:verdict"),
                       ("dreamplay:scope-counts", "dreamplay:scope"),
                       ("dreamplay:licence-status-counts",
                        "dreamplay:licence-status")):
        actual = dict(Counter(props(c).get(field) for c in comps))
        try:
            stored = json.loads(mp.get(key, ""))
        except Exception:
            stored = None
        if stored != actual:
            fails.append("metadata %s stale: stored=%r actual=%r"
                         % (key, stored, actual))
    return fails, warns


def main(argv):
    strict = "--strict" in argv
    repo = os.path.expanduser("~/workspace/dreamplay-repo")
    args = [a for a in argv if not a.startswith("--")]
    if "--repo" in argv:
        repo = argv[argv.index("--repo") + 1]
        args = [a for a in args if a != repo]
    sbom = args[0] if args else os.path.join(
        os.path.dirname(os.path.abspath(__file__)),
        "sbom-dreamplay-1.2.0.cdx.json")
    fails, warns = check(sbom, repo)
    for w in warns:
        print("WARN", w)
    for f in fails:
        print("FAIL", f)
    if strict and warns:
        print("FAIL strict: %d licence/no-hash warnings are "
              "release-blocking" % len(warns))
        fails = fails + warns
    print("%s fails=%d warns=%d sbom=%s" % (
        "FAIL" if fails else "PASS", len(fails), len(warns), sbom))
    return 1 if fails else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
