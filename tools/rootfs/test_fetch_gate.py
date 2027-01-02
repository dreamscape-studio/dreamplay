#!/usr/bin/env python3
"""Planted tests: the fetch gate must fail on tampering, not just pass.

Generates a throwaway signing key, signs a fixture archive, then checks
pass + every refusal shape. Run: python3 tools/rootfs/test_fetch_gate.py
"""
import hashlib
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import fetch_gate  # noqa: E402
import vendor_licences  # noqa: E402


class FetchGateTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.td = tempfile.TemporaryDirectory()
        root = Path(cls.td.name)
        cls.cache = root / "cache"
        cls.cache.mkdir()
        cls.archive = cls.cache / "fixture-1.0.tar.gz"
        cls.archive.write_bytes(b"fixture archive bytes\n")
        cls.sha = hashlib.sha256(cls.archive.read_bytes()).hexdigest()
        gnupg = root / "gnupg"
        gnupg.mkdir(mode=0o700)
        env = {**os.environ, "GNUPGHOME": str(gnupg)}
        subprocess.run(
            ["gpg", "--batch", "--pinentry-mode", "loopback",
             "--passphrase", "", "--quick-generate-key",
             "DreamPlay Fetch Gate Test <test@example.invalid>",
             "ed25519", "sign", "never"],
            env=env, check=True, capture_output=True)
        out = subprocess.run(
            ["gpg", "--batch", "--with-colons", "--list-keys"],
            env=env, check=True, capture_output=True, text=True).stdout
        cls.fpr = [l.split(":")[9] for l in out.splitlines()
                   if l.startswith("fpr:")][0]
        cls.key_file = root / "test.asc"
        cls.key_file.write_bytes(subprocess.run(
            ["gpg", "--batch", "--armor", "--export", cls.fpr],
            env=env, check=True, capture_output=True).stdout)
        subprocess.run(
            ["gpg", "--batch", "--pinentry-mode", "loopback",
             "--passphrase", "", "--detach-sign", "--armor",
             "-o", str(cls.cache / "fixture-1.0.tar.gz.asc"),
             str(cls.archive)],
            env=env, check=True, capture_output=True)
        # fetch_gate resolves key_file relative to tools/rootfs; point the
        # test key there via a relative path back to the temp dir.
        cls.key_rel = os.path.relpath(cls.key_file, HERE)
        cls.gnupg_env = env

    @classmethod
    def tearDownClass(cls):
        cls.td.cleanup()

    def comp(self, **src_over):
        src = {"url": "https://example.invalid/fixture-1.0.tar.gz",
               "sha256": self.sha,
               "signature_url":
                   "https://example.invalid/fixture-1.0.tar.gz.asc"}
        src.update(src_over)
        return {"id": "fixture", "version": "1.0", "source": src}

    def keys(self, fpr=None):
        return {"fixture": {"fingerprint": fpr or self.fpr,
                            "key_file": self.key_rel}}

    def verify(self, comp, keys):
        return fetch_gate.verify_component(comp, keys, self.cache,
                                           offline=True)

    def test_signed_fixture_passes(self):
        r = self.verify(self.comp(), self.keys())
        self.assertEqual(r["failures"], [], r)
        self.assertTrue(r["pgp"].startswith("ok"), r)

    def test_tampered_archive_fails_sha(self):
        bad = self.comp(sha256="0" * 64)
        r = self.verify(bad, self.keys())
        self.assertTrue(any("sha256 mismatch" in f for f in r["failures"]), r)

    def test_wrong_pinned_fingerprint_fails(self):
        r = self.verify(self.comp(), self.keys(fpr="A" * 40))
        self.assertTrue(any("PGP verification failed" in f
                            for f in r["failures"]), r)

    def test_signed_upstream_without_pinned_key_fails_closed(self):
        r = self.verify(self.comp(), {})
        self.assertTrue(any("no pinned key" in f for f in r["failures"]), r)

    def test_unpinned_sha_fails(self):
        r = self.verify(self.comp(sha256="UNPINNED"), self.keys())
        self.assertTrue(any("sha256 not pinned" in f for f in r["failures"]), r)

    def test_http_url_fails(self):
        r = self.verify(self.comp(url="http://example.invalid/x.tar.gz"),
                        self.keys())
        self.assertTrue(any("not pinned https" in f for f in r["failures"]), r)

    def test_unsigned_is_hash_only_never_pgp(self):
        r = self.verify(self.comp(signature_url=None), {})
        self.assertEqual(r["failures"], [], r)
        self.assertIn("hash-only", r["pgp"])

    def test_additional_pin_tamper_fails_component(self):
        # One file, two pinned sources: a bad additional pin must fail
        # the whole component, never be skipped.
        comp = self.comp(signature_url=None)
        comp["source"]["additional_pins"] = [{
            "id": "second", "version": "1.0",
            "url": "https://example.invalid/fixture-1.0.tar.gz",
            "sha256": "0" * 64, "signature_url": None}]
        r = self.verify(comp, {})
        self.assertTrue(any("fixture+second" in f and "mismatch" in f
                            for f in r["failures"]), r)
        comp["source"]["additional_pins"][0]["sha256"] = self.sha
        r = self.verify(comp, {})
        self.assertEqual(r["failures"], [], r)
        self.assertEqual(len(r["additional"]), 1)

    def test_shipped_keys_match_pinned_fingerprints(self):
        # Every vendored key must actually be the pinned fingerprint.
        keys = fetch_gate.load_json(HERE / "fetch-keys.json")["keys"]
        self.assertEqual(len(keys), 26)  # A264 candidate: 23 Q153 + libidn2-0/libp11-kit0/libblkid1
        for cid, entry in keys.items():
            out = subprocess.run(
                ["gpg", "--batch", "--with-colons", "--show-keys",
                 str(HERE / entry["key_file"])],
                check=True, capture_output=True, text=True).stdout
            fprs = [l.split(":")[9] for l in out.splitlines()
                    if l.startswith("fpr:")]
            self.assertIn(entry["fingerprint"], fprs, cid)

    def expected_licence_files(self):
        # PROVENANCE.json is generated by vendor_licences.main() from
        # exactly three declarations: MEMBERS (pinned-source archives),
        # MANUAL (in-repo packets) and the X11 candidate pins. Derive
        # the expected set from them instead of a hard-coded count:
        # 44 + 7 + 10 = 61 files after A257 MANUAL declarations land
        # (56 measured 2027-01-01 pre-landing). A provenance row
        # added/removed/renamed without a matching declaration change
        # fails; a legitimate new licence updates declaration and
        # provenance together and needs no count edit here.
        expected = {entry[-1] for entries in vendor_licences.MEMBERS.values()
                    for entry in entries}
        expected |= {entry["vendored_as"]
                     for entry in vendor_licences.MANUAL}
        pins = fetch_gate.load_json(HERE / "x11-rebuild-pins.json")
        expected |= {comp["licence_files"][0]
                     for comp in pins["components"]}
        return expected

    def provenance_problems(self, files):
        vendored = [rec["vendored_as"] for rec in files]
        expected = self.expected_licence_files()
        problems = []
        if len(vendored) != len(set(vendored)):
            problems.append("duplicate vendored_as rows: "
                            f"{sorted({v for v in vendored if vendored.count(v) > 1})}")
        if set(vendored) - expected:
            problems.append("unexpected licence rows not declared in "
                            "vendor_licences MEMBERS/MANUAL or "
                            f"x11-rebuild-pins.json: {sorted(set(vendored) - expected)}")
        if expected - set(vendored):
            problems.append("declared licence files missing from "
                            f"PROVENANCE.json: {sorted(expected - set(vendored))}")
        return problems

    def test_vendored_licences_match_provenance(self):
        prov = fetch_gate.load_json(HERE / "licences" / "PROVENANCE.json")
        self.assertEqual(self.provenance_problems(prov["files"]), [])
        for rec in prov["files"]:
            data = (HERE / "licences" / rec["vendored_as"]).read_bytes()
            self.assertEqual(hashlib.sha256(data).hexdigest(),
                             rec["sha256"], rec["vendored_as"])
            self.assertEqual(len(data), rec["bytes"], rec["vendored_as"])

    def test_provenance_gate_fails_on_planted_row_changes(self):
        # Planted: the provenance check must fail on an unexpected
        # removal, addition, duplication or same-count rename -- a
        # count-only check would miss the rename. In-memory copies
        # only; the shipped PROVENANCE.json is never touched.
        prov = fetch_gate.load_json(HERE / "licences" / "PROVENANCE.json")
        files = prov["files"]
        self.assertEqual(self.provenance_problems(files), [])
        removed = files[1:]
        self.assertTrue(any("missing" in p
                            for p in self.provenance_problems(removed)))
        added = files + [dict(files[0], vendored_as="planted/LICENSE")]
        self.assertTrue(any("unexpected" in p
                            for p in self.provenance_problems(added)))
        duplicated = files + [files[0]]
        self.assertTrue(any("duplicate" in p
                            for p in self.provenance_problems(duplicated)))
        renamed = [dict(files[0], vendored_as="planted/LICENSE")] + files[1:]
        self.assertEqual(len(renamed), len(files))
        problems = self.provenance_problems(renamed)
        self.assertTrue(any("unexpected" in p for p in problems), problems)
        self.assertTrue(any("missing" in p for p in problems), problems)

    # --- A265 additions: debian.tar + signature_over (A264 gate) ---
    def debian_fixture(self):
        deb = self.cache / "fixture_1.0.debian.tar.xz"
        deb.write_bytes(b"debian tar fixture\n")
        return deb, hashlib.sha256(deb.read_bytes()).hexdigest()

    def test_debian_tar_ok_and_not_pinned(self):
        _, deb_sha = self.debian_fixture()
        r = self.verify(self.comp(signature_url=None,
            debian_tar_url="https://example.invalid/fixture_1.0.debian.tar.xz",
            debian_tar_sha256=deb_sha), {})
        self.assertEqual(r["failures"], [], r)
        self.assertEqual(r["debian_tar"], "ok")
        r = self.verify(self.comp(signature_url=None), {})
        self.assertEqual(r["debian_tar"], "not-pinned")

    def test_debian_tar_pair_http_and_sha_fail_closed(self):
        _, deb_sha = self.debian_fixture()
        for over, needle in [
            ({"debian_tar_url": "https://example.invalid/fixture_1.0.debian.tar.xz"}, "pair"),
            ({"debian_tar_sha256": deb_sha}, "pair"),
            ({"debian_tar_url": "http://example.invalid/fixture_1.0.debian.tar.xz",
              "debian_tar_sha256": deb_sha}, "not https"),
            ({"debian_tar_url": "https://example.invalid/fixture_1.0.debian.tar.xz",
              "debian_tar_sha256": "UNPINNED"}, "not pinned"),
            ({"debian_tar_url": "https://example.invalid/fixture_1.0.debian.tar.xz",
              "debian_tar_sha256": "0" * 64}, "mismatch"),
            ({"debian_tar_url": "https://example.invalid/absent.debian.tar.xz",
              "debian_tar_sha256": deb_sha}, "missing from cache"),
        ]:
            r = self.verify(self.comp(signature_url=None, **over), {})
            self.assertTrue(any(needle in f for f in r["failures"]), (over, r))

    def test_unknown_signature_over_fails(self):
        r = self.verify(self.comp(signature_over="sideways"), self.keys())
        self.assertTrue(any("unknown signature_over" in f
                            for f in r["failures"]), r)

    def test_signature_over_decompressed_xz(self):
        import lzma
        plain = b"plain tar bytes for xz fixture\n"
        xz = self.cache / "fixture-2.0.tar.xz"
        xz.write_bytes(lzma.compress(plain))
        plain_file = self.cache / "fixture-2.0.tar"
        plain_file.write_bytes(plain)
        subprocess.run(
            ["gpg", "--batch", "--pinentry-mode", "loopback",
             "--passphrase", "", "--detach-sign", "--armor",
             "-o", str(self.cache / "fixture-2.0.tar.sign"),
             str(plain_file)],
            env=self.gnupg_env, check=True, capture_output=True)
        comp = {"id": "fixture", "version": "2.0", "source": {
            "url": "https://example.invalid/fixture-2.0.tar.xz",
            "sha256": hashlib.sha256(xz.read_bytes()).hexdigest(),
            "signature_url": "https://example.invalid/fixture-2.0.tar.sign",
            "signature_over": "decompressed-xz"}}
        r = self.verify(comp, self.keys())
        self.assertEqual(r["failures"], [], r)
        # Same sig claimed over archive bytes must fail: convention is
        # load-bearing, never interchangeable.
        comp["source"]["signature_over"] = "archive"
        r = self.verify(comp, self.keys())
        self.assertTrue(any("PGP verification failed" in f
                            for f in r["failures"]), r)


if __name__ == "__main__":
    unittest.main()
