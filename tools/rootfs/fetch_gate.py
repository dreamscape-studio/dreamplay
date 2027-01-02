#!/usr/bin/env python3
"""Fetch gate for pinned rootfs sources: SHA-256 + PGP, fail closed.

A component may be fetched for a rootfs rebuild only when:
  * source.url is https and source.sha256 is a pinned 64-hex digest, and
    the downloaded (or cached) archive matches it exactly;
  * if source.signature_url is present, a detached PGP signature MUST
    verify (gpgv, isolated keyring built from the one vendored key in
    keys/) against the fingerprint pinned in fetch-keys.json. A signed
    upstream with no pinned key is a failure, never a silent downgrade
    to hash-only. Hash-only is reported as such for unsigned upstreams;
    it is never relabelled as signature-verified.

Nothing is extracted or executed here. Downloads land in --cache
(default: build/fetch-cache, outside the repo tree in normal use).

Exit codes: 0 all selected components pass, 2 usage/IO, 3 verification
failure (every failure is named; the gate cannot pass silently).
"""
from __future__ import annotations

import argparse
import hashlib
import json
import lzma
import re
import shutil
import subprocess
import sys
import tempfile
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
SHA256_RE = re.compile(r"^[0-9a-f]{64}$")
FPR_RE = re.compile(r"^[0-9A-F]{40}$")
# Cap for signature_over=decompressed-xz temp expansion (A264 note:
# uncapped). Largest pinned archive decompresses far below this;
# exceeding it is a named verification failure, never a disk fill.
MAX_DECOMPRESSED_BYTES = 1 << 30  # 1 GiB


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def download(url: str, dest: Path) -> None:
    if not url.startswith("https://"):
        raise ValueError(f"refusing non-https URL: {url}")
    req = urllib.request.Request(url, headers={"User-Agent": "DreamPlay-fetch-gate"})
    with urllib.request.urlopen(req, timeout=300) as resp:
        if not resp.geturl().startswith("https://"):
            raise ValueError(f"redirect left https: {resp.geturl()}")
        part = dest.with_suffix(dest.suffix + ".part")
        with open(part, "wb") as out:
            shutil.copyfileobj(resp, out, 1 << 20)
    part.replace(dest)


def gpgv_verify(sig: Path, archive: Path, key_file: Path,
                pinned_fpr: str) -> tuple[bool, str]:
    """Verify detached sig with an isolated keyring holding only key_file.

    Returns (ok, detail). ok requires a VALIDSIG whose primary-key
    fingerprint equals the pinned fingerprint exactly.
    """
    if shutil.which("gpgv") is None or shutil.which("gpg") is None:
        return False, "gpg/gpgv not on PATH"
    with tempfile.TemporaryDirectory() as td:
        keyring = Path(td) / "keyring.gpg"
        dearmor = subprocess.run(
            ["gpg", "--batch", "--yes", "--dearmor",
             "-o", str(keyring), str(key_file)],
            capture_output=True, text=True, timeout=60)
        if dearmor.returncode != 0:
            return False, f"key dearmor failed: {dearmor.stderr.strip()[:200]}"
        proc = subprocess.run(
            ["gpgv", "--keyring", str(keyring), "--status-fd", "1",
             str(sig), str(archive)],
            capture_output=True, text=True, timeout=120)
    validsig = None
    for line in proc.stdout.splitlines():
        if line.startswith("[GNUPG:] VALIDSIG "):
            validsig = line.split()
        if line.startswith("[GNUPG:] BADSIG"):
            return False, "BADSIG"
    if validsig is None:
        return False, f"no VALIDSIG (gpgv exit {proc.returncode})"
    signing_fpr, primary_fpr = validsig[2], validsig[-1]
    if primary_fpr != pinned_fpr:
        return False, (f"VALIDSIG primary {primary_fpr} != pinned {pinned_fpr}")
    return True, f"VALIDSIG signing={signing_fpr} primary={primary_fpr}"


def verify_component(comp: dict, keys: dict, cache: Path,
                     offline: bool = False) -> dict:
    """Verify a component plus any source.additional_pins, fail closed.

    additional_pins covers one shipped file built from two pinned sources
    (e.g. libgstlibav.so = gst-libav tarball + FFmpeg meson-ports commit).
    Each additional pin is verified exactly like a component source; any
    failure fails the whole component, never a silent skip.
    """
    result = _verify_one(comp, keys, cache, offline)
    result["additional"] = []
    for pin in (comp.get("source") or {}).get("additional_pins") or []:
        sub = {"id": f"{comp['id']}+{pin.get('id', '?')}",
               "key_id": pin.get("id"),
               "version": pin.get("version"), "source": pin}
        sub_result = _verify_one(sub, keys, cache, offline)
        result["additional"].append(sub_result)
        result["failures"].extend(sub_result["failures"])
    return result


def _verify_one(comp: dict, keys: dict, cache: Path,
                offline: bool = False) -> dict:
    cid = comp["id"]
    src = comp.get("source") or {}
    url, want_sha = src.get("url"), src.get("sha256")
    result = {"id": cid, "version": comp.get("version"),
              "sha256": "not-checked", "pgp": "not-checked",
              "archive": None, "failures": []}

    def fail(msg: str) -> dict:
        result["failures"].append(msg)
        return result

    if not isinstance(url, str) or not url or url == "UNPINNED" \
            or not url.startswith("https://"):
        return fail(f"{cid}: source url not pinned https ({url!r})")
    if not want_sha or not SHA256_RE.match(str(want_sha)):
        return fail(f"{cid}: sha256 not pinned ({want_sha!r})")

    cache.mkdir(parents=True, exist_ok=True)
    archive = cache / url.rsplit("/", 1)[-1]
    result["archive"] = str(archive)
    if not archive.is_file():
        if offline:
            return fail(f"{cid}: archive missing from cache (offline)")
        try:
            download(url, archive)
        except Exception as exc:  # network/IO: named, not swallowed
            return fail(f"{cid}: download failed: {exc}")
    got_sha = sha256_file(archive)
    if got_sha != want_sha:
        result["sha256"] = f"MISMATCH got {got_sha}"
        return fail(f"{cid}: sha256 mismatch got {got_sha} want {want_sha}")
    result["sha256"] = "ok"

    sig_over = src.get("signature_over")
    if sig_over is not None and sig_over not in ("archive",
                                                  "decompressed-xz"):
        return fail(f"{cid}: unknown signature_over {sig_over!r}")
    deb_url, deb_sha = src.get("debian_tar_url"), src.get("debian_tar_sha256")
    if deb_url or deb_sha:
        if not deb_url or not deb_sha:
            return fail(f"{cid}: debian_tar url/sha must be pinned as a pair")
        if not isinstance(deb_url, str) \
                or not deb_url.startswith("https://"):
            return fail(f"{cid}: debian_tar url not https ({deb_url!r})")
        if not SHA256_RE.match(str(deb_sha)):
            return fail(f"{cid}: debian_tar sha256 not pinned ({deb_sha!r})")
        deb = cache / deb_url.rsplit("/", 1)[-1]
        if not deb.is_file():
            if offline:
                return fail(f"{cid}: debian.tar missing from cache (offline)")
            try:
                download(deb_url, deb)
            except Exception as exc:
                return fail(f"{cid}: debian.tar download failed: {exc}")
        got = sha256_file(deb)
        if got != deb_sha:
            result["debian_tar"] = f"MISMATCH got {got}"
            return fail(f"{cid}: debian.tar sha256 mismatch got {got} "
                        f"want {deb_sha}")
        result["debian_tar"] = "ok"
    else:
        result["debian_tar"] = "not-pinned"

    sig_url = src.get("signature_url")
    if sig_url is not None and not isinstance(sig_url, str):
        return fail(f"{cid}: signature_url not a string ({sig_url!r})")
    if not sig_url:
        result["pgp"] = "no-signature-pinned (hash-only)"
        return result
    key_entry = keys.get(cid) or keys.get(comp.get("key_id") or "")
    if not key_entry:
        result["pgp"] = "FAIL signed upstream, no pinned key"
        return fail(f"{cid}: signature_url present but no pinned key in "
                    f"fetch-keys.json (refusing hash-only downgrade)")
    pinned_fpr = str(key_entry.get("fingerprint", "")).replace(" ", "").upper()
    if not FPR_RE.match(pinned_fpr):
        return fail(f"{cid}: pinned fingerprint malformed ({pinned_fpr!r})")
    key_file = HERE / key_entry.get("key_file", "")
    if not key_file.is_file():
        return fail(f"{cid}: vendored key file missing: {key_file}")
    sig = cache / sig_url.rsplit("/", 1)[-1]
    if not sig.is_file():
        if offline:
            return fail(f"{cid}: signature missing from cache (offline)")
        try:
            download(sig_url, sig)
        except Exception as exc:
            return fail(f"{cid}: signature download failed: {exc}")
    if (sig_over or "archive") == "archive":
        ok, detail = gpgv_verify(sig, archive, key_file, pinned_fpr)
    elif sig_over == "decompressed-xz":
        # e.g. kernel.org util-linux .tar.sign signs the uncompressed tar.
        with tempfile.TemporaryDirectory() as td:
            plain = Path(td) / "archive.tar"
            try:
                total = 0
                with lzma.open(archive, "rb") as fin, open(plain, "wb") as out:
                    for chunk in iter(lambda: fin.read(1 << 20), b""):
                        total += len(chunk)
                        if total > MAX_DECOMPRESSED_BYTES:
                            return fail(
                                f"{cid}: decompressed archive exceeds "
                                f"{MAX_DECOMPRESSED_BYTES} byte cap")
                        out.write(chunk)
            except (OSError, lzma.LZMAError) as exc:
                return fail(f"{cid}: xz decompress for signature failed: {exc}")
            ok, detail = gpgv_verify(sig, plain, key_file, pinned_fpr)
    result["pgp"] = ("ok " + detail) if ok else f"FAIL {detail}"
    if not ok:
        return fail(f"{cid}: PGP verification failed: {detail}")
    return result


def load_json(path: Path) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--manifest", default=str(HERE / "rootfs-manifest.json"))
    ap.add_argument("--keys", default=str(HERE / "fetch-keys.json"))
    ap.add_argument("--cache", default="build/fetch-cache")
    ap.add_argument("--only", action="append", default=[],
                    help="component id (repeatable); default: pinned-source + "
                         "pinned-deb-package")
    ap.add_argument("--offline", action="store_true",
                    help="verify cache only, download nothing")
    ap.add_argument("--json", action="store_true")
    args = ap.parse_args(argv)
    try:
        manifest = load_json(Path(args.manifest))
        keys = load_json(Path(args.keys)).get("keys", {})
    except (OSError, ValueError) as exc:
        print(f"fetch-gate error: {exc}", file=sys.stderr)
        return 2
    comps = manifest["components"]
    if args.only:
        wanted = set(args.only)
        comps = [c for c in comps if c["id"] in wanted]
        missing = wanted - {c["id"] for c in comps}
        if missing:
            print(f"fetch-gate error: unknown component(s) {sorted(missing)}",
                  file=sys.stderr)
            return 2
    else:
        comps = [c for c in comps if c.get("version_status") in
                 ("pinned-source", "pinned-deb-package")]
    results = [verify_component(c, keys, Path(args.cache), args.offline)
               for c in comps]
    failures = [f for r in results for f in r["failures"]]
    if args.json:
        print(json.dumps({"results": results, "failures": failures},
                         indent=2, sort_keys=True))
    else:
        for r in results:
            print(f"{r['id']} {r['version']}: sha256={r['sha256']} "
                  f"debian_tar={r.get('debian_tar', 'not-checked')} "
                  f"pgp={r['pgp']}")
        for f in failures:
            print(f"FAIL: {f}")
        passed = sum(1 for r in results if not r["failures"])
        print(f"fetch gate: {passed}/{len(results)} components pass")
    return 3 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
