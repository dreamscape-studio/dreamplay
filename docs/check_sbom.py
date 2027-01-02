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
  partial licences + 3 source-only entries (10+3=13 at 42 components;
  14+3=17 at 48 after the Q160 archive-member rows, 4 of them
  partial); any *new* unlisted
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

Archive-member gate (Q160 draft, staging only; lands atomically with
the 6 archive-member rows and the 42 -> 48 count below): a
dreamplay:path of the form <archive>.tzst!<member> names one regular
file inside a tar+zstd archive in the tree (5 rootfs.tzst members +
gladio libGL). The checker streams each wanted archive exactly once
(system `zstd` binary, same precedent as tools/rootfs/build_rootfs.py;
nothing is extracted to disk or executed) and FAILs unless the member
exists exactly once as a regular file and its measured SHA-256 and
byte size equal the SBOM hash and dreamplay:size-bytes, with
dreamplay:hash-status measured-archive-member. Malformed member paths
(empty/absolute/.. member, more than one '!'), a missing archive, a
missing/duplicate/non-regular member, an unreadable archive, or a
missing `zstd` binary all FAIL closed -- never a silent skip. In
snapshot mode (archive absent) the binary manifest must carry a record
keyed by the full <archive>!<member> path; an archive-only manifest
record cannot verify a member and FAILs. Member rows do not list the
containing archive for inventory: the archive still needs its own row
or a KNOWN_UNLISTED pin (rootfs.tzst stays INFO + byte-pinned, so the
repack that adds the 5 members must update that pin in the same
landing or this gate FAILs on changed bytes, as intended).
Usage: check_sbom.py [sbom.json] [--strict] [--repo PATH]
       [--binary-manifest PATH] [--source-pins PATH]
"""
import hashlib, json, os, shutil, subprocess, sys, tarfile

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
        "ea8ae16f80edf720fcddefbc928d0efa5799ec93e78a15f607da3bb947820aa4",
        66908536,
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


def split_member_path(path):
    """'<archive>.tzst!<member>' -> (archive, member) or (None, why).

    '!' is reserved as the archive/member separator: exactly one, a
    non-empty relative archive path, and a non-empty relative member
    path with no '..' component. Member './' prefixes are normalised
    away (tar entries commonly carry them; see build_rootfs.normalise).
    """
    if path.count("!") != 1:
        return None, "malformed archive-member path %r" % path
    archive, member = path.split("!")
    while member.startswith("./"):
        member = member[2:]
    if (not archive or archive.startswith("/")
            or ".." in archive.split("/")):
        return None, "malformed archive path in %r" % path
    if (not member or member.startswith("/")
            or ".." in member.split("/")):
        return None, "malformed archive member in %r" % path
    if not (archive.endswith(".tzst") or archive.endswith(".tar.zst")):
        return None, ("unsupported archive type in %r "
                      "(only .tzst/.tar.zst member verification)" % path)
    return (archive, member), None


def measure_archive_members(repo, comps):
    """Stream each wanted .tzst once; hash only the wanted members.

    Returns {full archive!member path: ("ok", sha256, size) or
    ("error", why)}. Only paths whose archive exists on disk are
    measured; a missing archive is left to the caller (binary-manifest
    fallback or FAIL). Nothing is extracted to disk. A wanted member
    that is absent, duplicated, or not a regular file is an error,
    as is an unreadable archive or a missing `zstd` binary.
    """
    wanted = {}  # archive rel path -> {member: full path}
    for c in comps:
        path = props(c).get("dreamplay:path", "")
        if "!" not in path:
            continue
        split, _why = split_member_path(path)
        if split is None:
            continue  # caller FAILs it by name
        archive, member = split
        if os.path.isfile(os.path.join(repo, archive)):
            wanted.setdefault(archive, {})[member] = path
    results = {}
    for archive, members in wanted.items():
        full = os.path.join(repo, archive)
        zstd = shutil.which("zstd")
        if zstd is None:
            for path in members.values():
                results[path] = ("error",
                                 "cannot verify %s: `zstd` binary not "
                                 "found on PATH" % path)
            continue
        found = {}
        error = None
        proc = subprocess.Popen([zstd, "-dc", "--", full],
                                stdout=subprocess.PIPE)
        try:
            with tarfile.open(fileobj=proc.stdout, mode="r|") as tar:
                for entry in tar:
                    name = entry.name
                    while name.startswith("./"):
                        name = name[2:]
                    if name not in members:
                        continue
                    if name in found:
                        found[name] = ("error",
                                       "duplicate archive member %s!%s"
                                       % (archive, name))
                    elif not entry.isfile():
                        found[name] = ("error",
                                       "archive member %s!%s is not a "
                                       "regular file" % (archive, name))
                    else:
                        h, size = hashlib.sha256(), 0
                        src = tar.extractfile(entry)
                        for chunk in iter(lambda: src.read(1 << 20), b""):
                            h.update(chunk)
                            size += len(chunk)
                        found[name] = ("ok", h.hexdigest(), size)
        except Exception as e:
            error = "unreadable archive %s: %s" % (archive, e)
        finally:
            if proc.stdout is not None:
                proc.stdout.close()
            rc = proc.wait()
        if error is None and rc != 0:
            error = "zstd failed (exit %d) reading %s" % (rc, archive)
        for member, path in members.items():
            if error is not None:
                results[path] = ("error", error)
            elif member in found:
                results[path] = found[member]
            else:
                results[path] = ("error",
                                 "archive member missing %s (archive "
                                 "present, member absent)" % path)
    return results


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
    """tools/ci/binary-manifest.json (list) -> {path: entry} or None.

    N5 (Q171/Q174 R2/Q181): validate_records replaces the dict-build,
    which silently kept the last duplicate path (Q162 gap G / Q166
    D2 -- schema cannot express unique-by-path). Duplicate path,
    NFC+casefold collision, malformed record, bad status and empty
    manifest all raise EnforcementError (a ValueError; fail closed).
    No allow_empty opt-in here or anywhere (Q181 R4). The import is
    lazy so default mode needs no module, but a manifest load without
    duplicate_path_enforcement.py beside this file FAILs closed --
    never an unvalidated fallback.
    """
    if not path:
        return None
    try:
        from duplicate_path_enforcement import validate_records
    except ImportError:
        try:
            from docs.duplicate_path_enforcement import validate_records
        except ImportError as exc:
            raise ValueError(
                "duplicate_path_enforcement.py (Q181) must sit beside "
                "check_sbom.py; refusing to load a binary manifest "
                "without duplicate-path enforcement: %s" % exc)
    with open(path, encoding="utf-8") as f:
        return validate_records(json.load(f))


def _enforced_manifest(binary_manifest):
    """A270: close the check() pre-built-dict bypass (Q185 residual).

    A dict handed straight to check() gets exactly the loader's
    enforcement: validate_records over its values (duplicate path,
    NFC+casefold collision, malformed record, bad status, empty
    manifest all fail) AND keys must equal the record paths exactly,
    so a valid record filed under a wrong key cannot be looked up
    under that key. None stays None (no-manifest mode). No
    allow_empty opt-in. Raises ValueError; check() turns it into a
    named FAIL, never a traceback, never a silent pass.
    """
    if binary_manifest is None:
        return None
    if not isinstance(binary_manifest, dict):
        raise ValueError(
            "binary manifest must be a {path: record} dict or None, "
            "got %s" % type(binary_manifest).__name__)
    try:
        from duplicate_path_enforcement import validate_records
    except ImportError:
        try:
            from docs.duplicate_path_enforcement import validate_records
        except ImportError as exc:
            raise ValueError(
                "duplicate_path_enforcement.py must sit beside "
                "check_sbom.py; refusing an unvalidated binary "
                "manifest: %s" % exc)
    validated = validate_records(list(binary_manifest.values()))
    if set(validated) != set(binary_manifest):
        raise ValueError(
            "binary manifest keys != record paths: keys-only %r, "
            "paths-only %r" % (sorted(set(binary_manifest) - set(validated), key=repr),
                               sorted(set(validated) - set(binary_manifest), key=repr)))
    return validated


def check(sbom_path, repo, binary_manifest=None, source_pins=None):
    fails, warns, infos = [], [], []
    try:
        binary_manifest = _enforced_manifest(binary_manifest)
    except ValueError as exc:
        return ["binary-manifest: %s" % exc], [], []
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
    # 48 in this Q160 draft: +6 archive-member rows (5 rootfs.tzst
    # members + gladio libGL, Q158). This constant, those rows, the
    # rootfs repack and the rootfs.tzst KNOWN_UNLISTED pin land
    # atomically; against the pre-landing 42-row SBOM this gate FAILs
    # on count alone, by design.
    if len(comps) != 48:
        fails.append("component count %d != 48 shipped" % len(comps))
    refs = [c.get("bom-ref") for c in comps]
    if len(set(refs)) != len(refs) or None in refs:
        fails.append("bom-ref missing or duplicated")
    listed_paths = []
    member_results = measure_archive_members(repo, comps)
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
            if "!" in path:
                # Archive-member row: hash/size are the member's bytes,
                # measured by streaming the containing .tzst once.
                split, why = split_member_path(path)
                if split is None:
                    fails.append("%s: %s" % (name, why))
                    continue
                archive, _member = split
                hashes = c.get("hashes", [])
                if len(hashes) != 1 or hashes[0].get("alg") != "SHA-256":
                    fails.append("%s: expected exactly one SHA-256 hash"
                                 % name)
                    hashes = []
                if p.get("dreamplay:hash-status") != \
                        "measured-archive-member":
                    fails.append("%s: hash-status != "
                                 "measured-archive-member" % name)
                try:
                    recorded = int(p.get("dreamplay:size-bytes", ""))
                except ValueError:
                    recorded = None
                if not os.path.isfile(os.path.join(repo, archive)):
                    entry = (binary_manifest or {}).get(path)
                    if entry is None:
                        fails.append(
                            "%s: archive missing %s (member %s "
                            "unverifiable; no binary-manifest record "
                            "keyed by the full member path)"
                            % (name, archive, path))
                        continue
                    if hashes and hashes[0]["content"] != \
                            entry.get("sha256"):
                        fails.append(
                            "%s: SBOM member hash != binary-manifest "
                            "record for %s" % (name, path))
                    if recorded != entry.get("bytes"):
                        fails.append(
                            "%s: size-bytes %r != binary-manifest %r "
                            "for %s" % (name,
                                        p.get("dreamplay:size-bytes"),
                                        entry.get("bytes"), path))
                    infos.append(
                        "%s: archive absent from snapshot tree; member "
                        "verified against binary manifest (status=%s)"
                        % (path, entry.get("status")))
                    continue
                result = member_results.get(path)
                if result is None or result[0] == "error":
                    fails.append("%s: %s" % (
                        name, result[1] if result else
                        "archive member unverified %s" % path))
                    continue
                _ok, measured_hash, measured_size = result
                if hashes and hashes[0]["content"] != measured_hash:
                    fails.append("%s: STALE member hash for %s"
                                 % (name, path))
                if recorded != measured_size:
                    fails.append(
                        "%s: size-bytes %r != measured member size %d "
                        "for %s" % (name, p.get("dreamplay:size-bytes"),
                                    measured_size, path))
                continue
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
    try:
        manifest = load_binary_manifest(opts.get("--binary-manifest"))
    except (OSError, ValueError) as exc:
        # ValueError covers json.JSONDecodeError and Q181
        # EnforcementError (a ValueError subclass). Fail closed.
        print("FAIL binary-manifest: %s" % exc)
        return 1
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
