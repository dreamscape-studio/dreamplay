#!/usr/bin/env python3
"""Verify the repack on a copy: entry diff = bundle additions only,
original entry hashes unchanged, deterministic output, manifest cover."""
import hashlib
import io
import json
import os
import subprocess
import sys
import tarfile

HERE = os.path.dirname(os.path.abspath(__file__))
ORIG = ("/home/hatch/workspace/dreamplay-repo/app/app/src/main/assets/"
        "container_pattern.tzst")
OUT1 = os.path.join(HERE, "container_pattern.repacked.tzst")
OUT2 = os.path.join(HERE, "container_pattern.repacked.run2.tzst")
fails = []


def check(name, ok, detail=""):
    print(f"{'PASS' if ok else 'FAIL'} {name} {detail}")
    if not ok:
        fails.append(name)


def entries(path):
    raw = subprocess.run(["zstd", "-dc", path], capture_output=True,
                         check=True).stdout
    tf = tarfile.open(fileobj=io.BytesIO(raw))
    out = []
    for m in tf.getmembers():
        data = tf.extractfile(m).read() if m.isfile() else b""
        out.append((m.name, m.type, m.size, m.mode, int(m.mtime),
                    m.linkname,
                    hashlib.sha256(data).hexdigest() if m.isfile()
                    else None))
    return out, raw


for out in (OUT1, OUT2):
    subprocess.run([sys.executable,
                    os.path.join(HERE, "repack_container_pattern.py"),
                    ORIG, out], check=True, capture_output=True, text=True)

orig, orig_raw = entries(ORIG)
new, new_raw = entries(OUT1)
check("original entry count 447", len(orig) == 447, f"({len(orig)})")
added = new[len(orig):]
check("entry diff = additions only (prefix identical)",
      new[:len(orig)] == orig)
check("original hashes unchanged",
      [e[6] for e in new[:len(orig)]] == [e[6] for e in orig])
check("added entries all under usr/share/licenses/dreamplay/",
      all(e[0].startswith("usr/share/licenses/dreamplay")
          or e[0] in ("usr", "usr/share", "usr/share/licenses")
          for e in added),
      f"({len(added)} added)")
for e in added:
    print(f"   added {e[0]} size={e[2]} sha256={e[6]}")
lic = [e for e in new if any(k in e[0].lower() for k in
       ("licen", "copying", "notice", "copyright"))]
check("licence-file grep in repacked >= 1", len(lic) >= 1,
      f"({len(lic)} hits, was 0)")

h1 = hashlib.sha256(open(OUT1, "rb").read()).hexdigest()
h2 = hashlib.sha256(open(OUT2, "rb").read()).hexdigest()
check("deterministic: two runs byte-identical", h1 == h2, h1)
print(f"repacked size={os.path.getsize(OUT1)} sha256={h1}")
print(f"original size={os.path.getsize(ORIG)} "
      f"sha256={hashlib.sha256(open(ORIG,'rb').read()).hexdigest()}")

# raw-prefix identity: original tar entry bytes literally preserved
check("raw tar prefix byte-identical",
      new_raw[:len(orig_raw) - 1024] == orig_raw[:len(orig_raw) - 1024]
      or new_raw.startswith(orig_raw.rstrip(b"\0")))

# manifest coverage: 100% of original entries, hashes match archive
man = json.load(open(os.path.join(HERE,
                                  "container-pattern-manifest.json")))
check("manifest covers 447/447", len(man["entries"]) == 447
      and man["entry_count"] == 447)
by_path = {e[0]: e for e in orig}
mismatch = [e["path"] for e in man["entries"]
            if e["type"] == "file"
            and by_path[e["path"]][6] != e["sha256"]]
check("manifest file hashes match archive", not mismatch,
      f"({len(mismatch)} mismatches)")
check("manifest marked UNPINNED", man["wine_pin_status"] == "UNPINNED")

# bundle manifest inside archive == lane manifest
tf = tarfile.open(fileobj=io.BytesIO(new_raw))
inner = tf.extractfile(
    "usr/share/licenses/dreamplay/CONTAINER-PATTERN-MANIFEST.json").read()
check("in-archive manifest == lane manifest",
      inner == open(os.path.join(
          HERE, "container-pattern-manifest.json"), "rb").read())
notices = tf.extractfile(
    "usr/share/licenses/dreamplay/CONTAINER-PATTERN-NOTICES.txt"
).read().decode()
check("notices marked UNPINNED / not verified",
      "UNPINNED" in notices and "NOT VERIFIED" in notices)

# double-append refused
r = subprocess.run([sys.executable,
                    os.path.join(HERE, "repack_container_pattern.py"),
                    OUT1, os.path.join(HERE, "should-not-exist.tzst")],
                   capture_output=True, text=True)
check("double-append refused", r.returncode != 0
      and not os.path.exists(os.path.join(HERE,
                                          "should-not-exist.tzst")))

print("RESULT", "FAIL" if fails else "PASS", f"fails={len(fails)}")
sys.exit(1 if fails else 0)
