#!/usr/bin/env python3
"""QQQ1 cross plants: IO1 evidence gaps x IO2 verdict mechanics against
the unified script. Key interactions: partial-without-flag still FAILs
with a hardened-complete core; the --x86_64-not-tested flag never
excuses a core gap (settings/MODE/restore/wrong-bitness) and never
yields exit 3 / plain PASS when core evidence is bad. Fake-adb only;
no device / real adb. Writes results-unified.json beside this file."""
import json, os, subprocess, tempfile
from pathlib import Path

LANE = Path(__file__).resolve().parent
SH = LANE / "device-gate-d3d8.sh"
RESTORE = ("I DreamPlay: DXVK 1.10.3 has no d3d8.dll; restoring Wine "
           "built-in d3d8.dll (Direct3D 8 fallback, not DXVK/D8VK).\n")
FLAG = "--x86_64-not-tested=32-bit-only container, no x86_64 support"

def probe_log(arch, mode=True, order=True, dup_pass=False):
    lines = [f"PROBE:START arch={arch} frames=120", "PROBE:CREATE8 ok"]
    if mode:
        lines.append("PROBE:MODE 800x600 refresh=60")
    lines.append("PROBE:DEVICE ok vp=hardware")
    lines += (["PROBE:FRAMES presented=120 seconds=2 fps=60 input=0",
               "PROBE:PASS"] if order else
              ["PROBE:PASS",
               "PROBE:FRAMES presented=120 seconds=2 fps=60 input=0"])
    if dup_pass:
        lines.append("PROBE:PASS")
    return "\n".join(lines) + "\n"

def build(root: Path, x64=True, gap=None, restore_n=1):
    root.mkdir(parents=True)
    for v in ("1.10.3", "2.4.1"):
        for a in (("i386", "x86_64") if x64 else ("i386",)):
            bad = gap in (f"mode-{a}", f"order-{a}", f"dup-{a}") and v == "1.10.3"
            (root / f"probe-{v}-{a}.log").write_text(probe_log(
                a, mode=not (bad and gap.startswith("mode")),
                order=not (bad and gap.startswith("order")),
                dup_pass=bool(bad and gap.startswith("dup"))))
            (root / f"probe-{v}-{a}.exit").write_text("0\n")
            (root / f"probe-{v}-{a}.png").write_bytes(b"\x89PNG-synth")
        (root / f"planted-{v}-i386.log").write_text(
            "PROBE:START planted=missing-dll\n"
            "PROBE:FAIL stage=Direct3DCreate8 planted=missing-dll err=126\n")
        (root / f"planted-{v}-i386.exit").write_text("10\n")
        if not (gap == "settings-missing" and v == "2.4.1"):
            data = b"" if (gap == "settings-empty" and v == "1.10.3") else b"\x89PNG-synth"
            (root / f"settings-{v}.png").write_bytes(data)
    (root / "logcat-1.10.3.txt").write_text(RESTORE * restore_n or "I DreamPlay: ready\n")
    (root / "logcat-2.4.1.txt").write_text("I DreamPlay: dxwrapper ready\n")
    if gap != "wb-absent":
        (root / "wrong-bitness.log").write_text("loader error: bad exe format\n")
    (root / "wrong-bitness.exit").write_text("1\n")
    return root

results = []
def run(args, env_extra=None):
    env = dict(os.environ)
    for k in ("SERIAL", "CONFIRM_D3D8_GATE", "CONFIRM_REAL_DEVICE",
              "EXPECTED_RESTORE_LINES_1_10_3"):
        env.pop(k, None)
    env["ADB"] = str(FAKE_ADB)
    if env_extra:
        env.update(env_extra)
    p = subprocess.run(["bash", str(SH), *args], capture_output=True,
                       text=True, env=env)
    return p.returncode, (p.stdout + p.stderr).strip()

def check(name, args, want_exit, needle=None, forbid=None, env=None):
    rc, out = run(args, env)
    ok = rc == want_exit and (needle is None or needle in out) \
        and (forbid is None or forbid not in out)
    results.append({"name": name, "exit": rc, "want_exit": want_exit,
                    "needle": needle, "forbid": forbid, "ok": ok,
                    "detail": out[-400:]})
    print(f"{'PASS' if ok else 'FAIL'} {name}: exit={rc} want={want_exit} "
          f"{out.splitlines()[-1] if out else ''}")
    return ok

with tempfile.TemporaryDirectory(prefix="qqq1-") as td:
    td = Path(td)
    FAKE_ADB = td / "fake-adb"; adb_log = td / "adb.log"
    FAKE_ADB.write_text(f'#!/bin/bash\necho "$@" >> {adb_log}\nexit 99\n')
    FAKE_ADB.chmod(0o755)

    full = build(td / "full")
    check("full-complete-plain-pass", ["verify-evidence", str(full)], 0,
          "VERDICT: PASS", forbid="NOT TESTED")
    i386 = build(td / "i386-only", x64=False)
    check("i386-only-flag-partial-exit3", ["verify-evidence", str(i386), FLAG], 3,
          "VERDICT: PASS (i386) / x86_64 NOT TESTED (reason: 32-bit-only container",
          forbid="\nVERDICT: PASS\n")
    # PLANT: partial without flag, core hardened-complete -> FAIL, no PASS
    check("PLANT-partial-without-flag", ["verify-evidence", str(i386)], 1,
          "silent partial pass refused", forbid="VERDICT: PASS")
    # Flag never excuses a core IO1 gap: FAIL exit 1, never exit 3
    for name, kw, needle in [
        ("flag+settings-missing", dict(gap="settings-missing"), "settings-2.4.1.png"),
        ("flag+settings-empty", dict(gap="settings-empty"), "settings-1.10.3.png"),
        ("flag+mode-missing-i386", dict(gap="mode-i386"), "PROBE:MODE count=0"),
        ("flag+order-i386", dict(gap="order-i386"), "ORDER"),
        ("flag+dup-pass-i386", dict(gap="dup-i386"), "PROBE:PASS count=2"),
        ("flag+restore-duplicate", dict(restore_n=2), "RESTORE logcat-1.10.3.txt count=2"),
        ("flag+wb-log-absent", dict(gap="wb-absent"), "wrong-bitness.log"),
    ]:
        ev = build(td / name, x64=False, **kw)
        check(name, ["verify-evidence", str(ev), FLAG], 1, needle,
              forbid="VERDICT: PASS")
    # Restore declaration interacts with partial verdict both ways
    ev = build(td / "i386-restore2", x64=False, restore_n=2)
    check("flag+restore-2-declared-2-exit3", ["verify-evidence", str(ev), FLAG], 3,
          "x86_64 NOT TESTED", env={"EXPECTED_RESTORE_LINES_1_10_3": "2"})
    check("flag+restore-declared-invalid", ["verify-evidence", str(i386), FLAG], 1,
          "must be a positive integer", forbid="VERDICT: PASS",
          env={"EXPECTED_RESTORE_LINES_1_10_3": "0"})
    # Present x86_64 with an IO1 gap: flag cannot excuse, FAIL either way
    ev = build(td / "full-x64-mode-gap", gap="mode-x86_64")
    check("flag+x64-mode-gap-present", ["verify-evidence", str(ev), FLAG], 1,
          "cannot excuse present evidence", forbid="VERDICT: PASS")
    check("x64-mode-gap-no-flag", ["verify-evidence", str(ev)], 1,
          "PROBE:MODE count=0", forbid="VERDICT: PASS")
    ev = build(td / "full-x64-order-gap", gap="order-x86_64")
    check("x64-order-gap-verdict-fail", ["verify-evidence", str(ev)], 1,
          "VERDICT: FAIL", forbid="VERDICT: PASS")
    # One-version x86_64 present, no flag: checked in full -> FAIL
    ev = build(td / "x64-one-version", x64=False)
    (ev / "probe-1.10.3-x86_64.log").write_text(probe_log("x86_64"))
    (ev / "probe-1.10.3-x86_64.exit").write_text("0\n")
    (ev / "probe-1.10.3-x86_64.png").write_bytes(b"\x89PNG-synth")
    check("x64-one-version-no-flag", ["verify-evidence", str(ev)], 1,
          "VERDICT: FAIL", forbid="VERDICT: PASS")
    # Empty dir: NOT TESTED exit 4 even with the flag (no run attempted)
    empty = td / "empty"; empty.mkdir()
    check("empty-dir-with-flag-not-tested", ["verify-evidence", str(empty), FLAG], 4,
          "VERDICT: NOT TESTED", forbid="VERDICT: PASS")
    # Core gap takes precedence over contradictory-flag message
    ev = build(td / "full-flag-settings-gap", gap="settings-missing")
    check("flag+full+settings-gap-core-fail-first",
          ["verify-evidence", str(ev), FLAG], 1, "settings-2.4.1.png",
          forbid="VERDICT: PASS")
    adb_calls = adb_log.read_text() if adb_log.exists() else ""
    results.append({"name": "fake-adb-zero-invocations",
                    "exit": 0 if adb_calls == "" else 1, "want_exit": 0,
                    "ok": adb_calls == "", "detail": repr(adb_calls)})
    print(f"{'PASS' if adb_calls == '' else 'FAIL'} fake-adb-zero-invocations")

passed = sum(r["ok"] for r in results)
print(f"{passed}/{len(results)} checks as expected")
(LANE / "results-unified.json").write_text(json.dumps(
    {"lane": "QQQ1-cross-plants", "passed": passed, "total": len(results),
     "checks": results,
     "not_run": ["device/emulator", "real adb", "device mode beyond guards",
                 "probe execution", "screenshot content review"]},
    indent=2) + "\n")
raise SystemExit(0 if passed == len(results) else 1)
