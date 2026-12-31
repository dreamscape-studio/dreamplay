#!/usr/bin/env python3
"""IO2 suite copied into QQQ1, run against the unified script.
Assertions unchanged; evidence builder additionally writes the
IO1-required settings-<v>.png (and a MODE line in the one-version
x86_64 plant) so core evidence is complete under IO1 hardening, and
results go to results-io2.json. No device/adb: fake-adb logger
proves refusals pre-adb."""
import subprocess, os, json, pathlib, shutil

LANE = pathlib.Path(__file__).resolve().parent
SH = str(LANE / "device-gate-d3d8.sh")
fake = LANE / "fake-adb"; log = LANE / "adb-invocations.log"
fake.write_text(f'#!/bin/sh\necho "$@" >> {log}\nexit 99\n'); fake.chmod(0o755)
if log.exists(): log.unlink()
base = {k: v for k, v in os.environ.items()
        if k not in ("SERIAL", "CONFIRM_D3D8_GATE", "CONFIRM_REAL_DEVICE", "PROBE_DIR")}
base["ADB"] = str(fake)

def run(args, env=None):
    e = dict(base); e.update(env or {})
    p = subprocess.run(args, env=e, capture_output=True, text=True, cwd=LANE)
    return p.returncode, (p.stdout + p.stderr).strip().splitlines()

def evidence(name, x64=True):
    ev = LANE / "evidence-synth" / name
    if ev.exists(): shutil.rmtree(ev)
    ev.mkdir(parents=True)
    for v in ("1.10.3", "2.4.1"):
        for a in (("i386", "x86_64") if x64 else ("i386",)):
            (ev / f"probe-{v}-{a}.log").write_text(
                f"PROBE:START arch={a} frames=120\nPROBE:CREATE8 ok\nPROBE:MODE 800x600\n"
                f"PROBE:DEVICE ok vp=hardware\nPROBE:FRAMES presented=120 seconds=2 fps=60 input=0\nPROBE:PASS\n")
            (ev / f"probe-{v}-{a}.exit").write_text("0\n")
            (ev / f"probe-{v}-{a}.png").write_bytes(b"\x89PNGsynth")
        (ev / f"planted-{v}-i386.log").write_text(
            "PROBE:START planted=missing-dll\nPROBE:FAIL stage=Direct3DCreate8 planted=missing-dll err=126\n")
        (ev / f"planted-{v}-i386.exit").write_text("10\n")
        (ev / f"settings-{v}.png").write_bytes(b"\x89PNGsynth")
    (ev / "logcat-1.10.3.txt").write_text(
        "I DreamPlay: DXVK 1.10.3 has no d3d8.dll; restoring Wine built-in d3d8.dll (Direct3D 8 fallback, not DXVK/D8VK).\n")
    (ev / "logcat-2.4.1.txt").write_text("I DreamPlay: dxwrapper ready\n")
    (ev / "wrong-bitness.log").write_text("loader error\n")
    (ev / "wrong-bitness.exit").write_text("1\n")
    return ev

full = evidence("full", x64=True)
i386only = evidence("i386-only", x64=False)
empty = LANE / "evidence-synth" / "empty"
if empty.exists(): shutil.rmtree(empty)
empty.mkdir(parents=True)
FLAG = "--x86_64-not-tested=32-bit-only container, no x86_64 support"

tests = []
def T(name, args, want_exit, want_substr=None, env=None, forbid_substr=None):
    rc, out = run(args, env)
    joined = "\n".join(out)
    ok = rc == want_exit and (want_substr is None or want_substr in joined) \
        and (forbid_substr is None or forbid_substr not in joined)
    tests.append({"name": name, "cmd": " ".join(args), "env": env or {},
                  "exit": rc, "want_exit": want_exit, "want_substr": want_substr,
                  "forbid_substr": forbid_substr, "ok": ok, "out": out})

T("1 bash-n", ["bash", "-n", SH], 0)
# static: record ALL output; IJ1 cosmetic gap was ID2 results.json listing
# only 2 of 4 pin-OK lines. Assert 4 here so the record cannot trim again.
rc, out = run([SH, "static"])
pins = [l for l in out if "pin OK" in l]
tests.append({"name": "2 static PASS, 4 pin-OK lines recorded", "cmd": f"{SH} static",
              "env": {}, "exit": rc, "want_exit": 0, "pin_ok_lines": len(pins),
              "ok": rc == 0 and len(pins) == 4, "out": out})
T("3 verdict PASS (full i386+x86_64)", [SH, "verify-evidence", str(full)], 0, "VERDICT: PASS")
T("4 verdict PASS-i386-only explicit flag", [SH, "verify-evidence", str(i386only), FLAG], 3,
  "VERDICT: PASS (i386) / x86_64 NOT TESTED (reason: 32-bit-only container")
T("5 PLANTED partial-without-flag FAIL", [SH, "verify-evidence", str(i386only)], 1,
  "silent partial pass refused", forbid_substr="VERDICT: PASS")
T("6 verdict NOT TESTED empty dir", [SH, "verify-evidence", str(empty)], 4, "VERDICT: NOT TESTED")
# FAIL variants (mutate copies, restore after)
p = i386only / "probe-1.10.3-i386.log"; orig = p.read_text()
p.write_text(orig.replace("PROBE:PASS\n", ""))
T("7 FAIL i386 broken even with flag", [SH, "verify-evidence", str(i386only), FLAG], 1, "VERDICT: FAIL")
p.write_text(orig)
q = full / "probe-2.4.1-x86_64.exit"; q.write_text("12\n")
T("8 FAIL flag cannot excuse present failing x86_64", [SH, "verify-evidence", str(full), FLAG], 1, "VERDICT: FAIL")
q.write_text("0\n")
T("9 FAIL flag contradicts present passing x86_64", [SH, "verify-evidence", str(full), FLAG], 1,
  "contradictory declaration refused")
T("10 FAIL flag with empty reason", [SH, "verify-evidence", str(i386only), "--x86_64-not-tested="], 1,
  "non-empty =<reason>")
T("11 FAIL unknown verify arg", [SH, "verify-evidence", str(full), "--whatever"], 1, "refusing to guess")
r = full / "planted-2.4.1-i386.exit"; r.write_text("0\n")
T("12 FAIL planted exit 10->0 (ID2 regression)", [SH, "verify-evidence", str(full)], 1, "got '0' want '10'")
r.write_text("10\n")
# one-version-only x86_64 = present => checked both => FAIL, flag or not
partial = evidence("x64-one-version", x64=False)
for ext, data in (("log", "PROBE:START arch=x86_64 frames=120\nPROBE:CREATE8 ok\nPROBE:MODE 800x600\nPROBE:DEVICE ok\nPROBE:FRAMES presented=120\nPROBE:PASS\n"),
                  ("exit", "0\n"), ("png", "x")):
    (partial / f"probe-1.10.3-x86_64.{ext}").write_text(data)
T("13 FAIL x86_64 one version only, with flag", [SH, "verify-evidence", str(partial), FLAG], 1, "VERDICT: FAIL")
T("14 refusal no-mode unchanged", [SH], 1, "refusing to guess")
T("15 refusal device no SERIAL unchanged", [SH, "device"], 1, "SERIAL not set")
T("16 refusal real serial no CONFIRM_REAL unchanged", [SH, "device"], 1, "not an emulator",
  env={"SERIAL": "FAKE123", "CONFIRM_D3D8_GATE": "1"})

adb_calls = log.read_text().splitlines() if log.exists() else []
res = {"lane": "QQQ1/IO2-suite-vs-unified", "date": "2026-12-30", "tests": tests,
       "passed": sum(t["ok"] for t in tests), "total": len(tests),
       "adb_invocations": adb_calls,
       "static_pin_ok_lines_recorded": len(pins),
       "device_emulator": "NOT RUN", "repo_apply": "none, staging variant only"}
(LANE / "results-io2.json").write_text(json.dumps(res, indent=1))
for t in tests:
    print(t["name"], "exit", t["exit"], "want", t["want_exit"], "OK" if t["ok"] else "MISMATCH",
          "|", t["out"][-1] if t["out"] else "")
print("adb_invocations:", adb_calls)
print(f"{res['passed']}/{res['total']}")
raise SystemExit(0 if res["passed"] == res["total"] and not adb_calls else 1)
