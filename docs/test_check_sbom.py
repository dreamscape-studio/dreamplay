#!/usr/bin/env python3
"""Planted-bug tests for the SBOM pin/inventory gate in check_sbom.py.

Each test mutates a copy of the real SBOM (or a temp tree) and asserts
the gate FAILs for the planted reason; the unmutated SBOM must PASS
with exactly the strict-16 warns (13 partial + 3 source-only;
10+3=13 at 42 components, +4 partial archive-member rows at 48;
libglvnd0/libglx0 member rows are verified-spdx and add no warn).
Run: python3 -m unittest docs.test_check_sbom  (from repo root)
 or: python3 docs/test_check_sbom.py
"""
import copy, json, os, sys, tempfile, unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import check_sbom

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SBOM = os.path.join(REPO, "docs", "sbom-dreamplay-1.2.0.cdx.json")


def run(mutator=None, repo=REPO):
    d = json.load(open(SBOM))
    if mutator:
        mutator(d)
    with tempfile.NamedTemporaryFile(
            "w", suffix=".json", delete=False) as f:
        json.dump(d, f)
        path = f.name
    try:
        return check_sbom.check(path, repo)
    finally:
        os.unlink(path)


def comp(d, name):
    return next(c for c in d["components"] if c["name"] == name)


def set_prop(c, key, value):
    for x in c["properties"]:
        if x["name"] == key:
            x["value"] = value
            return
    c["properties"].append({"name": key, "value": value})


class PinInventoryGate(unittest.TestCase):
    def test_real_sbom_passes_strict16(self):
        fails, warns, infos = run()
        self.assertEqual(fails, [])
        self.assertEqual(len(warns), 16)
        self.assertTrue(any("rootfs.tzst" in i for i in infos))
        self.assertTrue(any("installable_components/box64" in i
                            for i in infos), infos)

    def test_stale_source_pin_fails(self):
        def mut(d):
            c = comp(d, "winlator-app")
            c["version"] = "0" * 40
            c["bom-ref"] = "pkg:generic/winlator-app-%s@%s" % (("0" * 40,) * 2)
        fails, _, _ = run(mut)
        self.assertTrue(any("STALE pin" in f for f in fails), fails)

    def test_partial_without_closure_record_fails(self):
        def mut(d):
            set_prop(comp(d, "wine-mono"),
                     "dreamplay:missing-evidence", "")
        fails, _, _ = run(mut)
        self.assertTrue(any("missing-evidence" in f for f in fails), fails)

    def test_stale_size_fails(self):
        def mut(d):
            set_prop(comp(d, "wine-mono"), "dreamplay:size-bytes", "1")
        fails, _, _ = run(mut)
        self.assertTrue(any("size-bytes" in f for f in fails), fails)

    def test_unlisted_binary_in_tree_fails(self):
        with tempfile.TemporaryDirectory() as repo:
            os.makedirs(os.path.join(repo, "wine_addons"))
            with open(os.path.join(repo, "wine_addons", "planted.dll"),
                      "wb") as f:
                f.write(b"MZ")
            fails, _, _ = run(repo=repo)
        self.assertTrue(any("unlisted binary" in f and "planted.dll" in f
                            for f in fails), fails)

    def test_unlisted_binary_in_installable_components_fails(self):
        with tempfile.TemporaryDirectory() as repo:
            os.makedirs(os.path.join(repo, "installable_components",
                                     "box64"))
            with open(os.path.join(repo, "installable_components",
                                   "box64", "planted.tzst"), "wb") as f:
                f.write(b"planted")
            fails, _, _ = run(repo=repo)
        self.assertTrue(any("unlisted binary" in f and "planted.tzst" in f
                            for f in fails), fails)

    def test_known_unlisted_changed_bytes_fails(self):
        with tempfile.TemporaryDirectory() as repo:
            path = os.path.join(repo, "installable_components", "box64")
            os.makedirs(path)
            with open(os.path.join(path, "box64-0.4.5.tzst"), "wb") as f:
                f.write(b"not the pinned superseded copy")
            fails, _, infos = run(repo=repo)
        self.assertTrue(any("known unlisted binary changed bytes" in f
                            for f in fails), fails)
        self.assertFalse(any("installable_components/box64" in i
                             for i in infos), infos)

    def test_pin_unverifiable_without_git_fails(self):
        with tempfile.TemporaryDirectory() as repo:
            fails, _, _ = run(repo=repo)
        self.assertTrue(any("cannot read HEAD gitlink" in f
                            for f in fails), fails)

    def _manifest(self, d):
        man = {}
        for c in d["components"]:
            p = {x["name"]: x["value"] for x in c.get("properties", [])}
            if p.get("dreamplay:path") and c.get("hashes"):
                # Full exact-6 record: check() re-validates any
                # pre-built dict (A270 bypass closure), so the old
                # minimal {bytes,sha256,status} shape fails closed.
                # Provenance here is a synthetic test fixture only,
                # never shipped; hash/size/status are the measured
                # SBOM values the gate actually compares.
                man[p["dreamplay:path"]] = {
                    "path": p["dreamplay:path"],
                    "sha256": c["hashes"][0]["content"],
                    "bytes": int(p["dreamplay:size-bytes"]),
                    "source_commit": "0" * 40,
                    "source_repo": ("https://github.com/"
                                    "dreamscape-studio/dreamplay"),
                    "status": "diff-upstream"}
        pins = {check_sbom.SOURCE_PINS[c["name"]]: c["version"]
                for c in d["components"]
                if c["name"] in check_sbom.SOURCE_PINS}
        return man, pins

    def test_snapshot_manifest_mode_passes_without_binaries(self):
        # GitHub snapshot tree: no binaries, no gitlinks (fails=48
        # without manifest mode: 45 path-bearing + 3 source-only pins).
        # Manifest + recorded pins must pass with the same strict-16
        # warns, approximations as INFO. Member rows verify only
        # against records keyed by the full archive!member path.
        d = json.load(open(SBOM))
        man, pins = self._manifest(d)
        with tempfile.TemporaryDirectory() as repo:
            fails, warns, infos = check_sbom.check(SBOM, repo, man, pins)
        self.assertEqual(fails, [])
        self.assertEqual(len(warns), 16)
        self.assertTrue(any("upstream approximation" in i
                            for i in infos), infos)

    def test_snapshot_manifest_hash_mismatch_fails(self):
        d = json.load(open(SBOM))
        man, pins = self._manifest(d)
        key = next(k for k in man if "jniLibs" in k)
        man[key]["sha256"] = "0" * 64
        with tempfile.TemporaryDirectory() as repo:
            fails, _, _ = check_sbom.check(SBOM, repo, man, pins)
        self.assertTrue(any("binary-manifest" in f for f in fails),
                        fails)

    def test_snapshot_missing_manifest_entry_still_fails(self):
        d = json.load(open(SBOM))
        man, pins = self._manifest(d)
        del man[next(k for k in man if "jniLibs" in k)]
        with tempfile.TemporaryDirectory() as repo:
            fails, _, _ = check_sbom.check(SBOM, repo, man, pins)
        self.assertTrue(any("shipped path missing" in f
                            for f in fails), fails)

    # --- Q209 landing-gap tests: count 48 / member rows / duplicate
    # manifest paths. Snapshot-safe by construction (manifest mode or
    # temp files only), so payload-rootfs CI can run them by name in
    # the snapshot tree where the live-tree tests above cannot run.
    LIBGL_PATH = ("app/app/src/main/assets/graphics_driver/"
                  "gladio-1.1.tzst!usr/lib/libGL.so.1.7.0")

    def test_count_47_member_row_removed_fails(self):
        def mut(d):
            d["components"] = [c for c in d["components"]
                               if c["name"] != "libGL"]
        fails, _, _ = run(mut)
        self.assertTrue(any("component count 47 != 48 shipped" in f
                            for f in fails), fails)

    def test_member_hash_mismatch_manifest_fails(self):
        d = json.load(open(SBOM))
        man, pins = self._manifest(d)
        man[self.LIBGL_PATH]["sha256"] = "0" * 64
        with tempfile.TemporaryDirectory() as repo:
            fails, _, _ = check_sbom.check(SBOM, repo, man, pins)
        self.assertTrue(any("SBOM member hash != binary-manifest" in f
                            for f in fails), fails)

    def test_member_size_mismatch_manifest_fails(self):
        d = json.load(open(SBOM))
        man, pins = self._manifest(d)
        man[self.LIBGL_PATH]["bytes"] += 1
        with tempfile.TemporaryDirectory() as repo:
            fails, _, _ = check_sbom.check(SBOM, repo, man, pins)
        self.assertTrue(any("size-bytes" in f
                            and "binary-manifest" in f
                            for f in fails), fails)

    def test_member_archive_only_manifest_record_fails(self):
        # An archive-only record must not verify a member row.
        d = json.load(open(SBOM))
        man, pins = self._manifest(d)
        archive = self.LIBGL_PATH.split("!")[0]
        man[archive] = man.pop(self.LIBGL_PATH)
        man[archive]["path"] = archive  # keys must equal record paths
        with tempfile.TemporaryDirectory() as repo:
            fails, _, _ = check_sbom.check(SBOM, repo, man, pins)
        self.assertTrue(any("no binary-manifest record keyed by the "
                            "full member path" in f for f in fails),
                        fails)

    def test_member_malformed_path_fails(self):
        def mut(d):
            set_prop(comp(d, "libGL"), "dreamplay:path",
                     self.LIBGL_PATH.replace("usr/lib", "../usr/lib"))
        fails, _, _ = run(mut)
        self.assertTrue(any("malformed archive member" in f
                            for f in fails), fails)

    def _load_manifest_records(self, records):
        with tempfile.NamedTemporaryFile(
                "w", suffix=".json", delete=False) as f:
            json.dump(records, f)
            path = f.name
        try:
            return check_sbom.load_binary_manifest(path)
        finally:
            os.unlink(path)

    # Exact-6 github-branch record (member-records union, libGL row);
    # validate_records rejects any other field set, so a stub record
    # would fail for the wrong reason and prove nothing about
    # duplicate-path enforcement.
    LIBGL_RECORD = {
        "path": LIBGL_PATH, "bytes": 530904,
        "sha256": ("a7c8a3145cb83ecf4838e2bdaf4fa9fa9591c44c09f661ecc"
                   "4f1e8b632ee7fb0"),
        "source_commit": "116c0d14dedbea3bd057f98f1db138bb1efe225e",
        "source_repo": "https://github.com/brunodev85/gladio",
        "status": "diff-upstream"}

    def test_duplicate_manifest_path_loader_fails(self):
        # Pre-Q185 loader silently kept the last duplicate (dict
        # build); the wired loader must fail closed. A single record
        # loads first, so the failure is the duplicate, not the shape.
        loaded = self._load_manifest_records([dict(self.LIBGL_RECORD)])
        self.assertEqual(list(loaded), [self.LIBGL_PATH])
        with self.assertRaises(ValueError):
            self._load_manifest_records(
                [dict(self.LIBGL_RECORD), dict(self.LIBGL_RECORD)])

    def test_duplicate_manifest_casefold_collision_loader_fails(self):
        twin = dict(self.LIBGL_RECORD)
        twin["path"] = self.LIBGL_PATH.replace("libGL", "LIBGL")
        with self.assertRaises(ValueError):
            self._load_manifest_records(
                [dict(self.LIBGL_RECORD), twin])

    def test_duplicate_manifest_nfc_collision_loader_fails(self):
        # NFC twin: composed U+00E9 vs e + combining U+0301 are
        # different strings, same NFC+casefold key; loader must fail
        # closed. A single non-NFC path still loads unrewritten --
        # collision rejection only, never silent normalization.
        composed = dict(self.LIBGL_RECORD)
        composed["path"] = self.LIBGL_PATH.replace(
            "libGL", "libcaf\u00e9")
        decomposed = dict(self.LIBGL_RECORD)
        decomposed["path"] = self.LIBGL_PATH.replace(
            "libGL", "libcafe\u0301")
        self.assertNotEqual(composed["path"], decomposed["path"])
        loaded = self._load_manifest_records([dict(decomposed)])
        self.assertEqual(list(loaded), [decomposed["path"]])
        with self.assertRaises(ValueError):
            self._load_manifest_records([composed, decomposed])

    def test_empty_manifest_loader_fails(self):
        with self.assertRaises(ValueError):
            self._load_manifest_records([])


if __name__ == "__main__":
    unittest.main(verbosity=2)
