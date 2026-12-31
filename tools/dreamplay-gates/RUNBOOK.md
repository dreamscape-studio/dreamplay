# DreamPlay ID2 — D3D8 probe device-gate integration draft (2026-12-30)

Staging draft only. Repo/rootfs read-only, nothing applied, no device or
emulator touched by this lane. Sources: HM2 probe REPORT/runbook, GG3
checklist (items 1–6), FW2 `device-gate.sh`/`CHECKLIST.md` safety pattern,
BT2/GG2 classification. Companion: `device-gate-d3d8.sh` (fail-closed
draft) + `CHECKLIST.md` (per-line PASS/FAIL/NOT TESTED record).

## Classification being gated (BT2/GG2, exact-match only)

- DXVK **absent** (no `d3d8.dll` in the DXVK pack → Wine builtin fallback
  required): 0.96 / 1.4.2 / 1.7.2 / **1.10.3 (MINOR default)** / 2.2 / 2.3.1
- DXVK **present** (DXVK/D8VK `d3d8.dll`): **2.4.1 (MAJOR default)** / 2.5.2 / 2.6.1
- Anything else (custom/unlisted, e.g. `1.10.3-async`, `2.4`) = UNKNOWN:
  no claim, STOP — do not run this gate as evidence for that version.
- Device matrix therefore uses exactly **1.10.3 (absent path)** and
  **2.4.1 (present path)**, both arches each: 4 probe runs + 2 planted
  runs (one per DXVK version, i386) + wrong-bitness control.

## Hash pins — probe executables (HM2 builds, re-measured this lane)

Pins bind these exact files. PE timestamps make rebuilds
non-reproducible: any rebuild = new pins recorded before the device run,
never silently substituted.

| File (in `lane-hm2-gg3-probe/probe/`) | Bytes | SHA-256 |
|---|---:|---|
| `probe-i386.exe` | 244,943 | `48a155eace8711fc810d4d20664817b789e0aa61cd043b2c0928bce64aafc619` |
| `probe-x86_64.exe` | 258,789 | `ca3e3e40d4cc97e53ef53bcffccb8e8eb469337733da3ec6aa095ac6faa0e7c9` |
| `planted-i386.exe` | 247,069 | `fc9829cf8e8bc9cd37c5c8da65f5ff716bf4eb1209dfd9402f980a504523055d` |
| `planted-x86_64.exe` | 261,156 | `193a85b3f51f5d0d9178ba7b961c21f5d70c5b71dc358ff2209b668d701522f6` |

Builtin d3d8 build-tree reference (GG3/HM2, unstripped — NOT the shipped
pin): x86_64 1,355,163 B `05614a91…bbdaf` PE 0x8664; i386 1,101,185 B
`4679b5a5…2b8f` PE 0x14c; 5 exports incl. `Direct3DCreate8`; imports
kernel32/ntdll/ucrtbase/wined3d (WineD3D front-end). The device gate
compares against the **post-strip record from step 1**, not these.

## Exact sequence — GG3 items 1–4 must all pass before any probe run

Do not reorder: each step's evidence is the next step's precondition.
Any STOP below ends the gate as FAIL/NOT RUN with evidence kept.

### Step 1 — GG3 item 1: rebuilt rootfs packed, d3d8 both arches
1. Wine build completes (the `libgcc.a` link failure in
   `wine-make-resume.log` — msxml3 both arches + oleacc — is gone; a
   d3d8-only link is not a build).
2. Staged tree that will be packed contains
   `opt/wine/lib/wine/x86_64-windows/d3d8.dll` (PE 0x8664) and
   `opt/wine/lib/wine/i386-windows/d3d8.dll` (PE 0x14c), post-strip.
3. Record post-strip bytes + SHA-256 for both (this becomes the device
   comparison pin). Run GG3 `gate.py <staged-rootfs> <common_dlls.json>`
   on that staged tree (not the build tree): must print `GATE: PASS`.
4. Pack `rootfs.tzst` from that exact staged tree; record archive
   bytes + SHA-256. STOP if: no `opt/`, either d3d8 missing/wrong PE,
   gate FAIL, or archive packed from a different tree than gated.

### Step 2 — GG3 item 2: common_dlls regeneration (703 / 691)
1. Regenerate `common_dlls.json` + compacted `container_pattern.tzst`
   from the **rebuilt** rootfs via
   `RootFSInstaller.generateCompactContainerPattern` (BT1 mechanism).
   The old shipped json (21,049 B, `0aca152f…`) must not be reused.
2. Re-run the BT1 fingerprint against the rebuilt lib dirs. Expected
   baseline: **703 system32 / 691 syswow64** listed names, every listed
   name present in the rebuilt lib, **0** listed names left in the
   pattern, **0** identical-but-unlisted, `d3d8.dll` listed in **both**.
3. STOP if: counts differ from 703/691 without an itemised, explained
   delta (name-by-name), any listed name missing, d3d8 unlisted in
   either list, or pattern still carries a listed name. An unexplained
   count change is a FAIL, not a rounding difference.

### Step 3 — GG3 item 3: exactly one restore hunk
1. In the APK source being gated, count in the dxwrapper/XServer path:
   `d8vk-1.0.tzst` extract = **0**, `restoreBuiltinDllFiles("d3d8.dll")`
   = **exactly 1**. Either BT2's patch alone, or AL1 0002 + GG2's
   BT2-rebased patch — never both full patches (GG2 S3/S4: second apply
   fails / double restore).
2. Classification table in code matches BT2/GG2 exactly (6 absent incl.
   1.10.3, 3 present incl. 2.4.1, else UNKNOWN).
3. STOP if: extract count ≥1, restore count ≠1, or classification
   drifted. Note: as of GG2, repo had extract=1/restore=0 — i.e. this
   step is currently NOT DONE in repo; the gate runs only on a build
   where it is done.

### Step 4 — GG3 item 4: settings note + logcat line (wired, not yet seen)
1. Settings note exists under the DXVK version spinner, shown **only**
   for known-absent builds, exact text (with `%1$s` = version):
   *"DXVK %1$s does not include d3d8.dll. Direct3D 8 games will use
   Wine's built-in d3d8.dll instead (not DXVK/D8VK), so D3D8 performance
   and compatibility may differ."*
2. Logcat on dxwrapper cache change, exact line:
   `Log.i("DreamPlay", "DXVK <version> has no d3d8.dll; restoring Wine built-in d3d8.dll (Direct3D 8 fallback, not DXVK/D8VK).")`
   ("restoring", not "restored" — landing is verified in step 5, not
   asserted by the log.)
3. STOP if: note/log missing, note shown for a present/UNKNOWN version,
   or note shipped without step 3's restore hunk (false otherwise).
   Rendering/firing itself is verified on device in step 5.

### Step 5 — Device runs (GG3 items 5–6; owner: device lane, Nero's word)
Preconditions: steps 1–4 evidence complete; APK under test built from
that source + packed rebuilt rootfs, hash-pinned FW2-style;
`device-gate-d3d8.sh static` PASS (probe pins); explicit
`SERIAL` + `CONFIRM_D3D8_GATE=1` (+ `CONFIRM_REAL_DEVICE=1` for any
non-emulator serial; never Nero's phone without his word). Emulator
evidence = install/UI only, never native D3D8 performance.

Per DXVK version, in order **1.10.3 first, then 2.4.1** (absent path is
the risk; do not let a present-path PASS mask it):
1. Fresh container on the rebuilt rootfs; set DXVK version; screenshot
   the settings screen (note visible for 1.10.3, absent for 2.4.1).
2. `adb -s $SERIAL logcat -c` before first launch of the container;
   after launch capture `logcat -d` to `evidence/logcat-<version>.txt`.
   1.10.3: exactly one restore line per dxwrapper cache change.
   2.4.1: **zero** restore lines and no settings note.
3. Verify landed `d3d8.dll` in container `system32` (x86_64) and
   `syswow64` (i386): bytes + SHA-256 recorded.
   - 1.10.3: both must equal the step-1 post-strip builtin pins.
   - 2.4.1: both must be the DXVK/D8VK files (record pins; must differ
     from builtin pins — equality here means restore overwrote DXVK).
4. Copy hash-pinned probe exes in; run each, capturing exit code +
   `d3d8_probe.log` + screenshot mid-run (gold triangle on navy
   `0xFF0A1F44`):
   - `probe-i386.exe` and `probe-x86_64.exe` (x86_64 only where the
     container supports it; else NOT TESTED with reason, never PASS).
   - `planted-i386.exe` (missing-DLL variant).
   - Wrong-bitness control once: `probe-x86_64.exe` in a 32-bit-only
     container (or builtin d3d8 renamed away in a throwaway container).
5. One input (key/click) during one probe run per version: clear flips
   navy↔gold, `PROBE:INPUT` logged. Input proof is recorded, not
   required for PASS (HM2 contract).

## Expected markers / exit codes (HM2 probe contract)

Real probe PASS run — exit **0**, log contains in order:
`PROBE:START arch=<i386|x86_64> frames=120` → `PROBE:CREATE8 ok` →
`PROBE:MODE <w>x<h> …` → `PROBE:DEVICE ok vp=<hardware|software>` →
`PROBE:FRAMES presented=120 seconds=<s> fps=<f> input=<0|1>` →
`PROBE:PASS`. (`PROBE:INPUT` may appear between DEVICE and FRAMES.)
Record `fps` + `vp` verbatim; no FPS threshold is claimed by this gate.

Failure exits (any of these = that run FAILs, keep log+screenshot):
10 `PROBE:FAIL stage=Direct3DCreate8`, 11 `stage=GetAdapterDisplayMode`,
12 `stage=CreateDevice`, 13 `stage=Present`, 14 `stage=window`.
Hang/no-auto-exit = FAIL (probe must self-exit after 120 frames).

Planted run — exit **10** exactly, log:
`PROBE:START planted=missing-dll` then
`PROBE:FAIL stage=Direct3DCreate8 planted=missing-dll err=<nonzero>`.
Exit 0, exit 99 (`planted-unexpectedly-loaded`), or hang = harness/
diagnostics broken = whole gate FAIL, even if real probes passed.
Wrong-bitness control must fail visibly (nonzero exit / loader error
captured), never `PROBE:PASS`.

## Pass / fail criteria (all required; no partial PASS)

PASS only if every line holds: steps 1–4 evidence complete (gate.py
PASS, 703/691 or itemised delta, restore count 1 / extract 0, note+log
wired); 1.10.3 note shown + restore line fired once per cache change +
landed d3d8 = builtin pins both dirs; 2.4.1 note absent + zero restore
lines + landed d3d8 ≠ builtin pins; 4/4 real probe runs exit 0 with
full marker sequence + gold-on-navy screenshot each (or x86_64 marked
NOT TESTED with container-support reason — then verdict is
"PASS (i386) / x86_64 NOT TESTED", never plain PASS); 2/2 planted runs
exit 10 with planted marker; wrong-bitness fails visibly; logcat free
of `FATAL EXCEPTION` / ANR for the package during all runs.
A PASS without screenshot + probe log + logcat per run is not a PASS.

FAIL if any criterion misses. NOT TESTED (recorded separately, never
collapsed into PASS): FPS/thermals beyond the logged `fps=` value,
real D3D8 game compatibility, other DXVK versions (absent 0.96/1.4.2/
1.7.2/2.2/2.3.1 and present 2.5.2/2.6.1 inherit classification only),
UNKNOWN/custom versions, TalkBack/rotation (FW2 checklist owns those).

## Stop conditions (abort, keep evidence, report — do not retry-blind)

- Any step 1–4 STOP above; probe/APK/rootfs hash ≠ pin.
- `SERIAL` unset, or non-emulator serial without
  `CONFIRM_REAL_DEVICE=1`, or device not in `device` state, or serial
  is Nero's phone without his explicit word for this run.
- Landed d3d8 hash matches neither builtin pin (1.10.3) nor a recorded
  DXVK pin (2.4.1); restore line fires on 2.4.1 or not on 1.10.3.
- Planted probe exits 0/99/hangs (diagnostics untrustworthy — further
  PASSes are meaningless until fixed).
- Crash/ANR in logcat, container fails to start, thermal/battery
  distress, or storage exhaustion. Record, stop, hand back.

## Evidence layout (per run, `evidence/<timestamp>/`)

`gate.log`, `device.txt`, `adb-devices.txt`, `settings-<version>.png`,
`logcat-<version>.txt`, `landed-d3d8-<version>.txt` (bytes+sha256 both
dirs), `probe-<version>-<arch>.log` + `.exit` + `.png`,
`planted-<version>-i386.log` + `.exit`, `wrong-bitness.log` + `.exit`.
`device-gate-d3d8.sh verify-evidence <dir>` checks markers/exit codes/
logcat lines mechanically; screenshots and landed-hash comparison stay
human-reviewed against step-1 pins.
