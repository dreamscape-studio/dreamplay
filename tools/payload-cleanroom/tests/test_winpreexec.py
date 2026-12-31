#!/usr/bin/env python3
"""winpreexec tests against a mock Java server (SPEC.md PRE_EXEC).

The staging sandbox forbids UDP sendto (EPERM, probed below), so the
server is simulated with an LD_PRELOAD shim (udp_shim.c) that captures
datagrams and returns a verdict byte. On a host where UDP loopback
works, the same framing is what the real Java server receives.
"""
import os
import socket
import struct
import subprocess
import sys
import tempfile

BIN, SHIM = sys.argv[1], sys.argv[2]
failures = []


def check(name, cond):
    print(("PASS " if cond else "FAIL ") + name)
    if not cond:
        failures.append(name)


# Environment probe: report, don't fail, if real UDP is blocked here.
probe = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
try:
    probe.sendto(b"x", ("127.0.0.1", 7947))
    print("NOTE real UDP loopback send permitted")
except PermissionError:
    print("NOTE real UDP loopback send blocked in this sandbox (EPERM);"
          " using LD_PRELOAD server double")
probe.close()


def run(verdict, *args):
    with tempfile.NamedTemporaryFile(delete=False) as capture:
        capture_path = capture.name
    env = dict(os.environ, LD_PRELOAD=SHIM, WINPREEXEC_CAPTURE=capture_path)
    if verdict is not None:
        env["WINPREEXEC_VERDICT"] = str(verdict)
    result = subprocess.run([BIN, *args], env=env, timeout=10)
    datagrams = []
    with open(capture_path, "rb") as fh:
        blob = fh.read()
    os.unlink(capture_path)
    while blob:
        (length,) = struct.unpack("<I", blob[:4])
        datagrams.append(blob[4:4 + length])
        blob = blob[4 + length:]
    return result.returncode, datagrams


path = r"C:\Games\Launcher.exe"
code, dgrams = run(0, path)
check("verdict 0 -> exit 0", code == 0)
check("two datagrams sent", len(dgrams) == 2)
check("header is [22][int32 LE length]",
      len(dgrams) == 2 and dgrams[0] == bytes([22]) + struct.pack("<i", len(path)))
check("payload is UTF-8 DOS path",
      len(dgrams) == 2 and dgrams[1] == path.encode())

code, _ = run(1, r"C:\Games\CNC3.exe")
check("verdict 1 -> exit 1 (should-exit)", code == 1)

code, _ = run(None, path)  # shim simulates receive timeout
check("no reply -> exit 0 (fail open)", code == 0)
code, dgrams = run(1)  # no argument: must not even ask
check("no argument -> exit 0, nothing sent", code == 0 and dgrams == [])
code, dgrams = run(1, "")
check("empty argument -> exit 0, nothing sent", code == 0 and dgrams == [])

# Without the shim and without a server, real binary must fail open
# (send error or 2s timeout in this sandbox; either way exit 0).
result = subprocess.run([BIN, path], timeout=10)
check("real sockets, no server -> exit 0", result.returncode == 0)

print("FAILED: " + ", ".join(failures) if failures
      else "all winpreexec checks passed")
sys.exit(1 if failures else 0)
