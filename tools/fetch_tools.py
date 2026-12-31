#!/usr/bin/env python3
"""Fetch pinned DreamPlay helper tools into tools/bin/ (gitignored).

No curl|sh, no system install, no PATH/global config change. Every archive
must match the SHA-256 in tools.json before extraction. Mergiraf's release
API exposed no digest when checked, so its pinned hash is trust-on-first-use
recorded in tools.json and labelled as such there.
"""
import argparse
import gzip
import hashlib
import json
import os
import tarfile
import urllib.request
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--only", action="append", default=[])
    args = ap.parse_args()
    manifest = json.load(open(os.path.join(HERE, "tools.json")))
    downloads = os.path.join(HERE, "downloads")
    bin_dir = os.path.join(HERE, "bin")
    os.makedirs(downloads, exist_ok=True)
    os.makedirs(bin_dir, exist_ok=True)
    for tool in manifest["tools"]:
        if args.only and tool["name"] not in args.only:
            continue
        archive = os.path.join(downloads, tool["archive"])
        if not os.path.exists(archive):
            req = urllib.request.Request(
                tool["url"], headers={"User-Agent": "DreamPlay-tool-fetch"})
            with urllib.request.urlopen(req, timeout=180) as resp, \
                    open(archive + ".part", "wb") as out:
                while True:
                    chunk = resp.read(1 << 20)
                    if not chunk:
                        break
                    out.write(chunk)
            os.replace(archive + ".part", archive)
        digest = sha256(archive)
        if digest != tool["sha256"]:
            raise SystemExit(
                f"SHA-256 mismatch for {tool['name']}: {digest} != "
                f"{tool['sha256']}; refusing to extract")
        target = os.path.join(bin_dir, tool["binary"])
        if archive.endswith(".zip"):
            with zipfile.ZipFile(archive) as zf:
                data = zf.read(tool["member"])
        elif archive.endswith(".gz") and not archive.endswith(".tar.gz"):
            with gzip.open(archive, "rb") as gz:
                data = gz.read()
        else:
            with tarfile.open(archive) as tf:
                member = tf.getmember(tool["member"])
                if not member.isfile():
                    raise SystemExit(f"not a file: {tool['member']}")
                data = tf.extractfile(member).read()
        with open(target, "wb") as out:
            out.write(data)
        os.chmod(target, 0o755)
        print(f"OK {tool['name']} {tool['version']} {tool['licence']} "
              f"sha256={digest}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
