#!/usr/bin/env python3
"""IO1 suite copied into QQQ1, run against the unified script
(assertions unchanged; only results filename differs to avoid
colliding with the IO2 suite). Synthetic PASS + each planted IJ1 gap
FAIL (hardened), old ID2 script shown PASSing each gap, refusals
pre-adb via fake-adb logger. No device / real adb."""
import json, os, shutil, subprocess, tempfile
from pathlib import Path

LANE = Path(__file__).resolve().parent
NEW = LANE / "device-gate-d3d8.sh"
OLD = LANE / "fixtures" / "id2-old" / "device-gate-d3d8.sh"
RESTORE = ("I DreamPlay: DXVK 1.10.3 has no d3d8.dll; restoring Wine "
           "built-in d3d8.dll (Direct3D 8 fallback, not DXVK/D8VK).\n")

def probe_log(arch, mode=True, order=True, dup_pass=False, input_line=False):
    lines = [f"PROBE:START arch={arch} frames=120", "PROBE:CREATE8 ok"]
    if mode:
        lines.append("PROBE:MODE 800x600 refresh=60")
    lines.append("PROBE:DEVICE ok vp=hardware")
    if input_line:
        lines.append("PROBE:INPUT key=space")
    if not order:  # PASS before FRAMES
        lines += ["PROBE:PASS",
                  "PROBE:FRAMES presented=120 seconds=2 fps=60 input=0"]
    else:
        lines += ["PROBE:FRAMES presented=120 seconds=2 fps=60 input=0",
                  "PROBE:PASS"]
    if dup_pass:
        lines.append("PROBE:PASS")
    return "\n".join(lines) + "\n"

def build_evidence(root: Path, **kw):
    root.mkdir(parents=True)
    for v in ("1.10.3", "2.4.1"):
        for a in ("i386", "x86_64"):
            bad = kw.get("bad_probe") == (v, a)
            (root / f"probe-{v}-{a}.log").write_text(probe_log(
                a, mode=not (bad and kw.get("gap") == "mode"),
                order=not (bad and kw.get("gap") == "order"),
                dup_pass=bool(bad and kw.get("gap") == "dup"),
                input_line=bool(kw.get("input_line"))))
            (root / f"probe-{v}-{a}.exit").write_text("0\n")
            (root / f"probe-{v}-{a}.png").write_bytes(b"\x89PNG-synth")
        (root / f"planted-{v}-i386.log").write_text(
            "PROBE:START planted=missing-dll\n"
            "PROBE:FAIL stage=Direct3DCreate8 planted=missing-dll err=126\n")
        (root / f"planted-{v}-i386.exit").write_text(
            "0\n" if kw.get("gap") == "planted-exit" else "10\n")
        if not (kw.get("gap") == "settings" and v == "2.4.1"):
            data = b"" if (kw.get("gap") == "settings-empty" and v == "1.10.3") else b"\x89PNG-synth"
            (root / f"settings-{v}.png").write_bytes(data)
    n = kw.get("restore_n", 1)
    (root / "logcat-1.10.3.txt").write_text(RESTORE * n or "I DreamPlay: ready\n")
    (root / "logcat-2.4.1.txt").write_text(
        RESTORE if kw.get("gap") == "restore-241" else "I DreamPlay: dxwrapper ready\n")
    if kw.get("gap") != "wb-absent":
        (root / "wrong-bitness.log").write_text(
            "" if kw.get("gap") == "wb-empty" else "loader error: bad exe format\n")
    (root / "wrong-bitness.exit").write_text("1\n")
    return root

def run(script, args, env_extra=None):
    env = dict(os.environ)
    env.pop("EXPECTED_RESTORE_LINES_1_10_3", None)
    if env_extra:
        env.update(env_extra)
    p = subprocess.run(["bash", str(script), *args], capture_output=True,
                       text=True, env=env)
    return p.returncode, (p.stdout + p.stderr).strip()

results = []
def check(name, got, want, detail=""):
    ok = got == want
    results.append({"name": name, "got": got, "want": want, "ok": ok,
                    "detail": detail[-400:]})
    print(f"{'PASS' if ok else 'FAIL'} {name}: exit={got} want={want} {detail.splitlines()[-1] if detail else ''}")
    return ok

with tempfile.TemporaryDirectory(prefix="io1-") as td:
    td = Path(td)
    # 1 synthetic complete PASS (incl. PROBE:INPUT between DEVICE/FRAMES)
    ev = build_evidence(td / "good", input_line=True)
    rc, out = run(NEW, ["verify-evidence", str(ev)])
    check("synthetic-complete", rc, 0, out)
    # 2-5 each IJ1 gap: hardened FAILs, old ID2 PASSes (gap demonstrated)
    gaps = [
        ("gap1a-mode-missing", dict(gap="mode", bad_probe=("1.10.3", "i386")), None, "PROBE:MODE count=0"),
        ("gap1b-marker-order", dict(gap="order", bad_probe=("2.4.1", "x86_64")), None, "ORDER"),
        ("gap1c-duplicate-marker", dict(gap="dup", bad_probe=("1.10.3", "x86_64")), None, "PROBE:PASS count=2"),
        ("gap2a-restore-duplicate", dict(restore_n=2), None, "RESTORE logcat-1.10.3.txt count=2 want exactly 1"),
        ("gap2b-restore-missing", dict(restore_n=0), None, "RESTORE logcat-1.10.3.txt count=0"),
        ("gap3a-settings-missing-2.4.1", dict(gap="settings"), None, "settings-2.4.1.png"),
        ("gap3b-settings-empty-1.10.3", dict(gap="settings-empty"), None, "settings-1.10.3.png"),
        ("gap4a-wrong-bitness-log-absent", dict(gap="wb-absent"), None, "wrong-bitness.log"),
        ("gap4b-wrong-bitness-log-empty", dict(gap="wb-empty"), None, "wrong-bitness.log"),
    ]
    for name, kw, env, needle in gaps:
        ev = build_evidence(td / name, **kw)
        rc, out = run(NEW, ["verify-evidence", str(ev)], env)
        check(name + " hardened-fails", rc, 1, out)
        assert needle in out, f"{name}: reason {needle!r} not in {out!r}"
        rc_old, _ = run(OLD, ["verify-evidence", str(ev)], env)
        check(name + " old-id2-" + ("already-failed" if name.startswith("gap2b") else "passed-gap"), rc_old, 1 if name.startswith("gap2b") else 0)
    # restore count exactly per cache change: declared 2 passes, wrong decl fails
    ev = build_evidence(td / "restore2", restore_n=2)
    rc, out = run(NEW, ["verify-evidence", str(ev)],
                  {"EXPECTED_RESTORE_LINES_1_10_3": "2"})
    check("restore-2-declared-2-cache-changes", rc, 0, out)
    rc, out = run(NEW, ["verify-evidence", str(ev)],
                  {"EXPECTED_RESTORE_LINES_1_10_3": "3"})
    check("restore-2-declared-3", rc, 1, out)
    ev1 = build_evidence(td / "restore1", restore_n=1)
    for bad in ("0", "x", "-1"):
        rc, out = run(NEW, ["verify-evidence", str(ev1)],
                      {"EXPECTED_RESTORE_LINES_1_10_3": bad})
        check(f"restore-expected-invalid-{bad}", rc, 1, out)
    # regressions from ID2/IJ1 still fail
    ev = build_evidence(td / "restore241", gap="restore-241")
    rc, out = run(NEW, ["verify-evidence", str(ev)])
    check("regression-restore-on-2.4.1", rc, 1, out)
    ev = build_evidence(td / "plantedexit", gap="planted-exit")
    rc, out = run(NEW, ["verify-evidence", str(ev)])
    check("regression-planted-exit-0", rc, 1, out)
    # refusals unchanged, pre-adb (fake-adb logger must stay empty)
    fake = td / "fake-adb"; log = td / "adb.log"
    fake.write_text(f'#!/bin/bash\necho "$@" >> {log}\nexit 99\n')
    fake.chmod(0o755)
    refusals = [
        ("refuse-no-mode", [], {}),
        ("refuse-device-no-serial", ["device"], {}),
        ("refuse-serial-no-confirm", ["device"], {"SERIAL": "emulator-5554"}),
        ("refuse-confirm-no-serial", ["device"], {"CONFIRM_D3D8_GATE": "1"}),
        ("refuse-real-serial", ["device"],
         {"SERIAL": "R5CX123", "CONFIRM_D3D8_GATE": "1"}),
        ("refuse-bogus-mode", ["bogus"], {}),
        ("refuse-missing-probe-dir", ["static"], {"PROBE_DIR": str(td / "nope")}),
    ]
    for name, args, extra in refusals:
        env = {"ADB": str(fake)}
        for k in ("SERIAL", "CONFIRM_D3D8_GATE", "CONFIRM_REAL_DEVICE"):
            env[k] = extra.get(k, "")
        env.update({k: v for k, v in extra.items() if k not in env or v})
        rc, out = run(NEW, args, env)
        check(name, rc, 1, out)
    adb_calls = log.read_text() if log.exists() else ""
    check("fake-adb-zero-invocations", 0 if adb_calls == "" else 1, 0,
          repr(adb_calls))
    # static pins (read-only probe dir) still pass
    rc, out = run(NEW, ["static"])
    check("static-pins", rc, 0, out)

passed = sum(r["ok"] for r in results)
print(f"{passed}/{len(results)} checks as expected")
(LANE / "results-io1.json").write_text(json.dumps(
    {"lane": "QQQ1/IO1-suite-vs-unified", "passed": passed, "total": len(results),
     "checks": results,
     "not_run": ["device/emulator", "real adb", "device mode beyond guards",
                 "probe execution", "screenshot content review"]},
    indent=2) + "\n")
raise SystemExit(0 if passed == len(results) else 1)
