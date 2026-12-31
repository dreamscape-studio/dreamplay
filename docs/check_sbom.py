#!/usr/bin/env python3
"""Checker for the shipped-only DreamPlay 1.2.0 SBOM.

Accuracy gate (default): FAIL if the SBOM is not shipped-only, a measured
hash does not match current repo bytes, a shipped file is missing, licence
status is absent/inconsistent, bom-refs duplicate, or metadata is wrong.
Licence partial-not-verified and source-only no-hash entries are WARN
(accurately recorded, release-blocking per SBOM-template hard rules);
--strict turns those WARNs into FAIL for a release gate.

Pin/inventory gate (2026-12-31, SBOM strict closure; 15->14 after
libinstpatch LGPL-2.1-only, 14->13 after TimGM6mb GPL-2.0-only,
both 2026-12-31):
- Source-only pins (winlator-app/vortek/gladio) must equal the HEAD
  gitlink for app/vortek/gladio; a stale pin FAILs instead of silently
  describing an older tree than the one that ships. This caught
  winlator-app ab8231b0... vs HEAD gitlink 0fc570c3... on first run.
- Every partial-not-verified component must carry a closure-verdict
  (stays-partial / exclude-from-release), closure-evidence and
  missing-evidence, so the strict closure record cannot be dropped
  by an edit that keeps the licence status.
- dreamplay:size-bytes is required for every shipped path and must
  equal the measured size (hash alone does not catch a truncated
  size record).
- Inventory (reverse direction): every binary payload (.tzst/.msi/.so/
  .sf2/.dll/.exe/.zip/.7z/.tar/.xz/.gz/.zst/.apk/.dex/.jar/.aar) under
  wine_addons/, installable_components/, app assets or jniLibs must be
  listed in the SBOM. Known exceptions are pinned by SHA-256 + size and
  reported as INFO so the strict WARN count stays exactly the
  10 partial licences + 3 source-only entries; any *new* unlisted
  binary, or a known exception whose bytes changed, FAILs:
  rootfs.tzst (physically in APK assets, excluded from the licence
  record, see docs/SBOM-CLOSURE.md section 4) and the superseded
  installable_components/box64/box64-0.4.5.tzst (ba9e8acb..., no licence
  inside; SBOM box64 evidence says it must be removed/replaced, not
  shipped -- removal is a merge decision, this gate keeps it visible
  and byte-pinned until then).
- A source pin that cannot be read (no .git / no gitlink) FAILs; the
  gate never silently skips pin verification.

Snapshot/CI mode (--binary-manifest tools/ci/binary-manifest.json
[--source-pins tools/ci/source-pins.json]): the GitHub snapshot tree
excludes binary payloads (UTF-8 push; CI restores approximations from
pinned upstream), so shipped paths are absent on disk and submodules
are vendored without gitlinks. A missing shipped path then verifies
against the pinned binary manifest instead: SBOM hash and size must
equal the manifest record exactly, else FAIL; entries whose CI restore
is an upstream approximation (status diff-upstream/new) are reported
as INFO, never claimed byte-equal to the shipped file. A missing path
with no manifest record still FAILs. Source pins verify against the
recorded source-pins file (INFO: not git-verified in snapshot mode).
On-disk bytes, when present, always win over the manifest record.
Usage: check_sbom.py [sbom.json] [--strict] [--repo PATH]
       [--binary-manifest PATH] [--source-pins PATH]
"""
import hashlib, json, os, subprocess, sys

SHIPPED = {"resolved", "rebuilt", "replaced"}
STATUSES = {"verified-spdx", "partial-not-verified"}
CLOSURE_VERDICTS = {"stays-partial", "exclude-from-release"}
# Source-only component name -> submodule path whose HEAD gitlink is its pin.
SOURCE_PINS = {"winlator-app": "app", "vortek": "vortek", "gladio": "gladio"}
INVENTORY_ROOTS = ("wine_addons", "installable_components",
                   "app/app/src/main/assets",
                   "app/app/src/main/jniLibs")
BINARY_EXTS = {".tzst", ".msi", ".so", ".sf2", ".dll", ".exe", ".zip",
               ".7z", ".tar", ".xz", ".gz", ".zst", ".apk", ".dex",
               ".jar", ".aar"}
# Known shipped-but-unlisted binaries, pinned by measured identity:
# path -> (sha256, size-bytes, why). Anything else, or changed bytes, FAILs.
KNOWN_UNLISTED = {
    "app/app/src/main/assets/rootfs.tzst": (
        "aeea2938cc63b0708cb2da999b5a0e3915229b6ab4eac13de061c87f34ffc1dc",
        65254618,
        "known blocker, excluded from licence record only "
        "(docs/SBOM-CLOSURE.md section 4); not counted in strict warns"),
    "installable_components/box64/box64-0.4.5.tzst": (
        "ba9e8acb06b9d8a33b8c8fadda6b2790b313ee38659232b59c0752ae00209911",
        4589488,
        "superseded installable box64 copy, no licence inside; SBOM "
        "box64 evidence: must be removed/replaced, not shipped; "
        "removal pending merge decision, not counted in strict warns"),
}


def props(c):
    return {x["name"]: x["value"] for x in c.get("properties", [])}


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def gitlink(repo, path):
    """HEAD gitlink commit for a submodule path, or None if unreadable."""
    try:
        out = subprocess.run(
            ["git", "-C", repo, "ls-tree", "HEAD", path],
            capture_output=True, text=True, timeout=30)
    except Exception:
        return None
    parts = out.stdout.split()
    if out.returncode != 0 or len(parts) < 3 or parts[1] != "commit":
        return None
    return parts[2]


def load_binary_manifest(path):
    """tools/ci/binary-manifest.json (list) -> {path: entry} or None."""
    if not path:
        return None
    with open(path) as f:
        return {m["path"]: m for m in json.load(f)}


def check(sbom_path, repo, binary_manifest=None, source_pins=None):
    fails, warns, infos = [], [], []
    try:
        d = json.load(open(sbom_path))
    except Exception as e:
        return ["unparseable SBOM: %s" % e], [], []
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
    listed_paths = []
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
            if p.get("dreamplay:closure-verdict") not in CLOSURE_VERDICTS:
                fails.append("%s: partial without closure-verdict in %r"
                             % (name, sorted(CLOSURE_VERDICTS)))
            for key in ("dreamplay:closure-evidence",
                        "dreamplay:missing-evidence"):
                if not p.get(key, "").strip():
                    fails.append("%s: partial without %s" % (name, key))
        path = p.get("dreamplay:path", "")
        if path:
            listed_paths.append(path)
            full = os.path.join(repo, path)
            if not os.path.isfile(full):
                entry = (binary_manifest or {}).get(path)
                if entry is None:
                    fails.append("%s: shipped path missing %s"
                                 % (name, path))
                    continue
                hashes = c.get("hashes", [])
                if len(hashes) != 1 or hashes[0].get("alg") != "SHA-256":
                    fails.append("%s: expected exactly one SHA-256 hash"
                                 % name)
                elif hashes[0]["content"] != entry.get("sha256"):
                    fails.append(
                        "%s: SBOM hash != binary-manifest record for %s"
                        % (name, path))
                try:
                    recorded = int(p.get("dreamplay:size-bytes", ""))
                except ValueError:
                    recorded = None
                if recorded != entry.get("bytes"):
                    fails.append(
                        "%s: size-bytes %r != binary-manifest %r for %s"
                        % (name, p.get("dreamplay:size-bytes"),
                           entry.get("bytes"), path))
                infos.append(
                    "%s: bytes absent from snapshot tree; verified "
                    "against binary manifest (status=%s%s)"
                    % (path, entry.get("status"),
                       "; CI restore is an upstream approximation, "
                       "not byte-equal to shipped file"
                       if entry.get("status") != "same-upstream"
                       else ""))
                continue
            hashes = c.get("hashes", [])
            if len(hashes) != 1 or hashes[0].get("alg") != "SHA-256":
                fails.append("%s: expected exactly one SHA-256 hash" % name)
            elif hashes[0]["content"] != sha256_file(full):
                fails.append("%s: STALE hash for %s" % (name, path))
            if p.get("dreamplay:hash-status") != "measured-current":
                fails.append("%s: hash-status != measured-current" % name)
            try:
                recorded = int(p.get("dreamplay:size-bytes", ""))
            except ValueError:
                recorded = None
            if recorded != os.path.getsize(full):
                fails.append("%s: size-bytes %r != measured %d for %s"
                             % (name, p.get("dreamplay:size-bytes"),
                                os.path.getsize(full), path))
        else:
            if c.get("hashes"):
                fails.append("%s: hash present but no path to measure" % name)
            warns.append("%s: source-only, no binary hash measurable" % name)
            pin_path = SOURCE_PINS.get(name)
            if pin_path is None:
                fails.append("%s: source-only component with no pin rule"
                             % name)
            else:
                pin = gitlink(repo, pin_path)
                if pin is None and source_pins and pin_path in source_pins:
                    pin = source_pins[pin_path]
                    infos.append(
                        "%s: pin verified against recorded source-pins "
                        "(snapshot tree has no gitlink; not git-verified)"
                        % name)
                if pin is None:
                    fails.append("%s: cannot read HEAD gitlink for %s"
                                 % (name, pin_path))
                elif c.get("version") != pin or pin not in (c.get("bom-ref") or ""):
                    fails.append(
                        "%s: STALE pin version=%r bom-ref=%r, HEAD gitlink "
                        "for %s is %s" % (name, c.get("version"),
                                           c.get("bom-ref"), pin_path, pin))
    if len(set(listed_paths)) != len(listed_paths):
        fails.append("duplicate dreamplay:path in SBOM")
    # Inventory: binary payloads in the tree must be listed (or known).
    listed = set(listed_paths)
    for root in INVENTORY_ROOTS:
        for dirpath, _dirnames, filenames in os.walk(os.path.join(repo, root)):
            for fn in filenames:
                if os.path.splitext(fn)[1].lower() not in BINARY_EXTS:
                    continue
                rel = os.path.relpath(os.path.join(dirpath, fn), repo)
                if rel in listed:
                    continue
                if rel in KNOWN_UNLISTED:
                    want_hash, want_size, why = KNOWN_UNLISTED[rel]
                    full = os.path.join(dirpath, fn)
                    if (os.path.getsize(full) != want_size
                            or sha256_file(full) != want_hash):
                        entry = (binary_manifest or {}).get(rel)
                        if (entry and entry.get("sha256") == want_hash
                                and entry.get("bytes") == want_size):
                            infos.append(
                                "known unlisted binary %s: on-disk bytes "
                                "are the CI upstream approximation; "
                                "pinned identity verified against binary "
                                "manifest: %s" % (rel, why))
                        else:
                            fails.append(
                                "known unlisted binary changed bytes: %s "
                                "(pinned sha256=%s size=%d)" % (
                                    rel, want_hash, want_size))
                    else:
                        infos.append("known unlisted binary %s: %s"
                                     % (rel, why))
                else:
                    fails.append("unlisted binary payload in tree: %s" % rel)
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
    return fails, warns, infos


def main(argv):
    strict = "--strict" in argv
    repo = os.path.expanduser("~/workspace/dreamplay-repo")
    args = [a for a in argv if not a.startswith("--")]
    opts = {}
    for flag in ("--repo", "--binary-manifest", "--source-pins"):
        if flag in argv:
            opts[flag] = argv[argv.index(flag) + 1]
            args = [a for a in args if a != opts[flag]]
    repo = opts.get("--repo", repo)
    sbom = args[0] if args else os.path.join(
        os.path.dirname(os.path.abspath(__file__)),
        "sbom-dreamplay-1.2.0.cdx.json")
    manifest = load_binary_manifest(opts.get("--binary-manifest"))
    pins = None
    if opts.get("--source-pins"):
        with open(opts["--source-pins"]) as f:
            pins = json.load(f)
    fails, warns, infos = check(sbom, repo, manifest, pins)
    for i in infos:
        print("INFO", i)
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
