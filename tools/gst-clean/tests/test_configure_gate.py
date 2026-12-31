#!/usr/bin/env python3
"""Planted tests for the configure gate + manifest validator.

Every PLANTED_* line is a deliberately dirty configure line that MUST be
rejected; the clean line MUST pass. If a planted case ever passes, the
gate has a hole and CI must go red. Stdlib unittest only.
Run: python3 -m unittest discover -s tests -v
"""
import copy
import json
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "tools"))
from check_configure_line import check_text, load_policy  # noqa: E402
from validate_manifest import validate  # noqa: E402

POLICY = load_policy(ROOT / "decoder-allowlist.json")
CLEAN = (ROOT / "examples" / "clean-configure.txt").read_text(encoding="utf-8")
BASE = ("./configure --disable-decoders --disable-encoders "
        "--disable-muxers --disable-programs --enable-decoder=h264,aac")


def rejected(line):
    return bool(check_text(line, POLICY))


class CleanLinesPass(unittest.TestCase):
    def test_example_clean_line_passes(self):
        self.assertEqual(check_text(CLEAN, POLICY), [])

    def test_minimal_clean_line_passes(self):
        self.assertEqual(check_text(BASE, POLICY), [])

    def test_explicit_disables_pass(self):
        self.assertEqual(check_text(
            BASE + " --disable-gpl --disable-nonfree --disable-version3",
            POLICY), [])

    def test_enable_gpl_no_is_not_enabling(self):
        self.assertEqual(check_text(BASE + " --enable-gpl=no", POLICY), [])

    def test_meson_disabled_options_pass(self):
        self.assertEqual(check_text(
            BASE + "\nmeson setup build -Dgpl=disabled -Dnonfree=false",
            POLICY), [])


class PlantedDirtyLinesRejected(unittest.TestCase):
    PLANTED = {
        "gpl": BASE + " --enable-gpl",
        "gpl_equals_yes": BASE + " --enable-gpl=yes",
        "gpl_underscore": BASE + " --enable_gpl",
        "gpl_uppercase": BASE + " --ENABLE-GPL",
        "nonfree": BASE + " --enable-nonfree",
        "nonfree_equals_true": BASE + " --enable-nonfree=true",
        "version3": BASE + " --enable-version3",
        "fdkaac_lib": BASE + " --enable-libfdk-aac",
        "fdkaac_bare": BASE + " --enable-fdkaac",
        "fdkaac_extra_libs": BASE + " --extra-libs=-lfdk-aac",
        "fdkaac_quoted": BASE + ' --extra-cflags="-I/opt/fdkaac/include"',
        "x264": BASE + " --enable-libx264",
        "x265_in_ldflags": BASE + " --extra-ldflags=-lx265",
        "encoders_wholesale": BASE + " --enable-encoders",
        "decoders_wholesale": BASE + " --enable-decoders",
        "decoder_wildcard": BASE.replace("h264,aac", "*"),
        "decoder_not_allowlisted": BASE.replace("h264,aac", "h264,libdav1d"),
        "decoder_unknown": BASE + " --enable-decoder=some_future_codec",
        "meson_gpl_enabled": BASE + "\nmeson setup build -Dgpl=enabled",
        "meson_gpl_auto": BASE + "\nmeson setup build -Dgpl=auto",
        "meson_nonfree_true": BASE + "\nmeson setup build -Dnonfree=true",
        "meson_fdk": BASE + "\nmeson setup build -Dfdk-aac=enabled",
        "missing_required": "./configure --enable-decoder=h264",
        "no_decoder_enabled": ("./configure --disable-decoders "
                               "--disable-encoders --disable-muxers "
                               "--disable-programs"),
        "dirty_on_continuation_line": BASE + " \\\n  --enable-gpl",
        "dirty_after_env_assignment": "CFLAGS=-O2 " + BASE + " --enable-nonfree",
    }

    def test_each_planted_line_is_rejected(self):
        for name, line in self.PLANTED.items():
            with self.subTest(planted=name):
                self.assertTrue(rejected(line),
                                f"planted dirty line passed the gate: {name}")

    def test_violation_names_the_component(self):
        v = check_text(BASE + " --enable-libfdk-aac", POLICY)
        self.assertTrue(any("fdk" in s for s in v), v)


class ManifestValidator(unittest.TestCase):
    def filled(self):
        m = json.loads((ROOT / "templates" /
                        "corresponding-source-manifest.template.json")
                       .read_text(encoding="utf-8"))
        m.pop("_instructions", None)
        sha = "a" * 64

        def fill(obj, key=""):
            if isinstance(obj, dict):
                return {k: fill(v, k) for k, v in obj.items()}
            if isinstance(obj, list):
                return [fill(v, key) for v in obj]
            if isinstance(obj, str) and "REPLACE_ME" in obj:
                return sha if key.endswith("sha256") else "filled"
            return obj

        m = fill(m)
        m["build"]["configure_line_verbatim"] = BASE
        m["build"]["decoder_allowlist_sha256"] = sha
        return m

    def test_filled_manifest_valid(self):
        self.assertEqual(validate(self.filled(), POLICY), [])

    def test_template_itself_invalid_placeholders(self):
        m = json.loads((ROOT / "templates" /
                        "corresponding-source-manifest.template.json")
                       .read_text(encoding="utf-8"))
        self.assertTrue(validate(m, POLICY))

    def test_dirty_configure_line_in_manifest_rejected(self):
        m = self.filled()
        m["build"]["configure_line_verbatim"] = BASE + " --enable-gpl"
        self.assertTrue(validate(m, POLICY))

    def test_bad_hash_rejected(self):
        m = copy.deepcopy(self.filled())
        m["artifacts"][0]["sha256"] = "not-a-hash"
        self.assertTrue(validate(m, POLICY))


if __name__ == "__main__":
    unittest.main()
