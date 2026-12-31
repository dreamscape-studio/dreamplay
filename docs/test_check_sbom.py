#!/usr/bin/env python3
"""Planted-bug tests for the SBOM pin/inventory gate in check_sbom.py.

Each test mutates a copy of the real SBOM (or a temp tree) and asserts
the gate FAILs for the planted reason; the unmutated SBOM must PASS
with exactly the strict-14 warns (11 partial + 3 source-only;
libinstpatch resolved LGPL-2.1-only 2026-12-31, strict 15->14).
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
    def test_real_sbom_passes_strict14(self):
        fails, warns, infos = run()
        self.assertEqual(fails, [])
        self.assertEqual(len(warns), 14)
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
            set_prop(comp(d, "TimGM6mb.sf2 (replaces sonivox-soundfont)"),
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
                man[p["dreamplay:path"]] = {
                    "sha256": c["hashes"][0]["content"],
                    "bytes": int(p["dreamplay:size-bytes"]),
                    "status": "diff-upstream"}
        pins = {check_sbom.SOURCE_PINS[c["name"]]: c["version"]
                for c in d["components"]
                if c["name"] in check_sbom.SOURCE_PINS}
        return man, pins

    def test_snapshot_manifest_mode_passes_without_binaries(self):
        # GitHub snapshot tree: no binaries, no gitlinks (fails=42
        # without manifest mode). Manifest + recorded pins must pass
        # with the same strict-14 warns, approximations as INFO.
        d = json.load(open(SBOM))
        man, pins = self._manifest(d)
        with tempfile.TemporaryDirectory() as repo:
            fails, warns, infos = check_sbom.check(SBOM, repo, man, pins)
        self.assertEqual(fails, [])
        self.assertEqual(len(warns), 14)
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


if __name__ == "__main__":
    unittest.main(verbosity=2)
