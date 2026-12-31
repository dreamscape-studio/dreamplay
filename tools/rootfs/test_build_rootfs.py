#!/usr/bin/env python3
"""Planted tests for build_rootfs.py. Run: python3 -m unittest -v test_build_rootfs
(or python3 test_build_rootfs.py). Synthetic archives only; nothing is
downloaded and no shipped binary is executed."""

import hashlib
import io
import json
import subprocess
import sys
import tarfile
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import build_rootfs as br  # noqa: E402

TOOL = HERE / "build_rootfs.py"


def make_tzst(path: Path, files: dict[str, bytes]) -> None:
    buf = io.BytesIO()
    with tarfile.open(fileobj=buf, mode="w") as tar:
        for name, data in sorted(files.items()):
            info = tarfile.TarInfo(name)
            info.size = len(data)
            info.mtime = 0
            tar.addfile(info, io.BytesIO(data))
    proc = subprocess.run(["zstd", "-q", "-f", "-o", str(path)],
                          input=buf.getvalue(), capture_output=True)
    assert proc.returncode == 0, proc.stderr


def component(cid, paths, pinned=False):
    return {
        "id": cid, "name": cid, "categories": ["TEST"], "paths": paths,
        "version": "1.0" if pinned else "UNPINNED",
        "version_status": "pinned" if pinned else "unpinned",
        "version_evidence": "planted test",
        "source": {"url": "https://example.invalid/x.tar" if pinned else "UNPINNED",
                   "commit": "0" * 40 if pinned else "UNPINNED",
                   "sha256": "a" * 64 if pinned else "UNPINNED"},
        "licence_spdx_candidate": "MIT",
        "licence_spdx_verified": "MIT" if pinned else "UNPINNED",
        "licence_files": [f"{cid}/LICENSE"],
        "notes": "",
    }


def run_tool(*argv):
    return subprocess.run([sys.executable, str(TOOL), *argv],
                          capture_output=True, text=True)


class RootfsToolTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self.tmp.name)
        self.archive = self.dir / "rootfs.tzst"
        make_tzst(self.archive, {
            "./usr/lib/libfoo.so.1": b"foo",
            "./opt/wine/bin/wine": b"wine",
        })
        self.manifest_path = self.dir / "rootfs-manifest.json"

    def tearDown(self):
        self.tmp.cleanup()

    def write_manifest(self, components):
        self.manifest_path.write_text(
            json.dumps({"schema_version": 1, "components": components}),
            encoding="utf-8")

    def test_covered_archive_passes(self):
        self.write_manifest([component("foo", ["usr/lib/libfoo.so*"]),
                             component("wine", ["opt/wine/**"])])
        proc = run_tool("check", "--manifest", str(self.manifest_path),
                        "--archive", str(self.archive))
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertIn("covered: 2", proc.stdout)

    def test_uncovered_file_fails_closed_and_is_listed(self):
        # Planted uncovered file: only foo is in the manifest, wine is not.
        self.write_manifest([component("foo", ["usr/lib/libfoo.so*"])])
        proc = run_tool("check", "--manifest", str(self.manifest_path),
                        "--archive", str(self.archive))
        self.assertEqual(proc.returncode, 2, proc.stdout + proc.stderr)
        self.assertIn("UNCOVERED: opt/wine/bin/wine", proc.stdout)

    def test_ambiguous_coverage_fails(self):
        self.write_manifest([component("a", ["usr/lib/**"]),
                             component("b", ["usr/lib/libfoo.so*"]),
                             component("wine", ["opt/wine/**"])])
        proc = run_tool("check", "--manifest", str(self.manifest_path),
                        "--archive", str(self.archive))
        self.assertEqual(proc.returncode, 2, proc.stdout + proc.stderr)
        self.assertIn("AMBIGUOUS: usr/lib/libfoo.so.1", proc.stdout)

    def test_require_pinned_fails_on_unpinned_and_passes_when_pinned(self):
        self.write_manifest([component("foo", ["usr/lib/libfoo.so*"]),
                             component("wine", ["opt/wine/**"])])
        proc = run_tool("check", "--require-pinned",
                        "--manifest", str(self.manifest_path),
                        "--archive", str(self.archive))
        self.assertEqual(proc.returncode, 3, proc.stdout + proc.stderr)
        self.assertIn("UNPINNED: foo: version is UNPINNED", proc.stdout)

        self.write_manifest([component("foo", ["usr/lib/libfoo.so*"], pinned=True),
                             component("wine", ["opt/wine/**"], pinned=True)])
        proc = run_tool("check", "--require-pinned",
                        "--manifest", str(self.manifest_path),
                        "--archive", str(self.archive))
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)

    def test_bundle_generated_and_deterministic(self):
        self.write_manifest([component("foo", ["usr/lib/libfoo.so*"]),
                             component("wine", ["opt/wine/**"])])
        licence_dir = self.dir / "licences"
        for cid in ("foo", "wine"):
            (licence_dir / cid).mkdir(parents=True)
            (licence_dir / cid / "LICENSE").write_text(
                f"planted licence text for {cid}\n", encoding="utf-8")

        digests = []
        for i in (1, 2):
            out = self.dir / f"bundle{i}"
            proc = run_tool("bundle", "--manifest", str(self.manifest_path),
                            "--licence-dir", str(licence_dir), "--out", str(out))
            self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
            self.assertTrue((out / "ROOTFS-NOTICES.txt").is_file())
            self.assertTrue((out / "ROOTFS-MANIFEST.json").is_file())
            self.assertEqual((out / "foo" / "LICENSE").read_text(),
                             "planted licence text for foo\n")
            notices = (out / "ROOTFS-NOTICES.txt").read_text()
            self.assertIn("foo: foo", notices)
            self.assertIn("UNPINNED", notices)  # honesty survives into the bundle
            digests.append({str(p.relative_to(out)):
                            hashlib.sha256(p.read_bytes()).hexdigest()
                            for p in sorted(out.rglob("*")) if p.is_file()})
        self.assertEqual(digests[0], digests[1], "bundle must be deterministic")

    def test_bundle_missing_licence_fails_closed_writing_nothing(self):
        self.write_manifest([component("foo", ["usr/lib/libfoo.so*"]),
                             component("wine", ["opt/wine/**"])])
        licence_dir = self.dir / "licences"
        (licence_dir / "foo").mkdir(parents=True)
        (licence_dir / "foo" / "LICENSE").write_text("x\n", encoding="utf-8")
        out = self.dir / "bundle"
        proc = run_tool("bundle", "--manifest", str(self.manifest_path),
                        "--licence-dir", str(licence_dir), "--out", str(out))
        self.assertEqual(proc.returncode, 4, proc.stdout + proc.stderr)
        self.assertIn("missing licence file: wine/LICENSE", proc.stderr)
        self.assertFalse(out.exists(), "failed bundle must write nothing")

    def test_drop_component_present_fails_absent_passes(self):
        drop = component("dropme", ["usr/lib/libdrop.so*"])
        drop["disposition"] = "drop-in-rebuild"
        # Present in archive: require-pinned must fail naming it present,
        # even though its pin fields are UNPINNED (drop != ship unpinned).
        make_tzst(self.archive, {"./usr/lib/libfoo.so.1": b"foo",
                                 "./usr/lib/libdrop.so.1": b"drop"})
        self.write_manifest([component("foo", ["usr/lib/libfoo.so*"],
                                       pinned=True), drop])
        proc = run_tool("check", "--require-pinned",
                        "--manifest", str(self.manifest_path),
                        "--archive", str(self.archive))
        self.assertEqual(proc.returncode, 3, proc.stdout + proc.stderr)
        self.assertIn("dropme: drop-in-rebuild component still present",
                      proc.stdout)
        # Absent from archive: no pin problem, no licence file owed.
        make_tzst(self.archive, {"./usr/lib/libfoo.so.1": b"foo"})
        proc = run_tool("check", "--require-pinned",
                        "--manifest", str(self.manifest_path),
                        "--archive", str(self.archive))
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        licence_dir = self.dir / "licences"
        (licence_dir / "foo").mkdir(parents=True)
        (licence_dir / "foo" / "LICENSE").write_text("x\n", encoding="utf-8")
        out = self.dir / "bundle-drop"
        proc = run_tool("bundle", "--manifest", str(self.manifest_path),
                        "--licence-dir", str(licence_dir), "--out", str(out))
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertIn("drop-in-rebuild",
                      (out / "ROOTFS-NOTICES.txt").read_text())

    def test_inventory_counts_without_extracting(self):
        proc = run_tool("inventory", "--json", str(self.archive))
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        data = json.loads(proc.stdout)
        self.assertEqual(data["entries"], 2)
        self.assertEqual(data["bytes_uncompressed"], 7)

    def test_pattern_semantics(self):
        self.assertTrue(br.pattern_regex("opt/wine/**").match("opt/wine"))
        self.assertTrue(br.pattern_regex("opt/wine/**").match("opt/wine/bin/wine"))
        self.assertFalse(br.pattern_regex("usr/lib/libfoo.so*").match(
            "usr/lib/sub/libfoo.so.1"))
        self.assertTrue(br.pattern_regex("").match(""))


class ShippedManifestTest(unittest.TestCase):
    """Schema/honesty checks on the real rootfs-manifest.json beside this file."""

    def test_manifest_fields_and_no_invented_pins(self):
        manifest = br.load_manifest(HERE / "rootfs-manifest.json")
        self.assertGreaterEqual(len(manifest["components"]), 30)
        for comp in manifest["components"]:
            for field in ("version", "version_status", "version_evidence",
                          "licence_spdx_candidate", "licence_spdx_verified",
                          "licence_files", "paths", "categories"):
                self.assertIn(field, comp, f"{comp['id']} missing {field}")
            for field in ("url", "commit", "sha256"):
                value = comp["source"][field]
                self.assertTrue(
                    value == "UNPINNED" or len(value) >= 7,
                    f"{comp['id']}.{field} looks invented: {value!r}")
            sha = comp["source"]["sha256"]
            if sha != "UNPINNED":
                self.assertRegex(sha, r"^[0-9a-f]{64}$")


if __name__ == "__main__":
    unittest.main(verbosity=2)
