# AMENDMENT — wiring-cap freshness sunset (dedupe commit 2)

Status: sunset applied in commit 2 only, in the same commit as
the updated checker, its re-pinned hashes and the PACKAGES
change. This file is the exact commit-2 copy; landing it
without the checker (or the checker without it) is a stale-pin
failure, not a partial sunset.
Supersedes the former cap-held wording wherever older lane text is
quoted as current; that wording is superseded, not deleted from
history.

## Freshness reconcile (measured from hashed inputs)

- Then-current, now stale: HHH0001 seam stub-compile FAIL (javac
  rc=1, 13 errors, 0 classes) and GGGG0003 stubfix pending (gate
  1,379 < 1,400 MB, recompile NOT RUN, derived 127/431 unconfirmed),
  as accurately folded by LLLLL0003 and RRRRR0006 at their time.
  DDDDDDD3 later still recorded seam compile pending.
- Now current: RRRRRRR5 seam compile PASS — sources=130,
  classes=438 actual (derived 437, delta +1), javac rc=0, 0
  errors/warnings. The stale HHH0001 FAIL / GGGG0003 pending state
  is superseded as current seam state; it remains the historical
  record of that closure, not the present verdict.
- Final tree compile: final4600 stub 139 sources / 474 classes /
  0 errors (LLLLLLL2 independent rerun; DDDDDDD3 update).
- Suites: reviewer DDDDDDD4 PASS (narrow, record-level) over
  KKKKKKK2 — 7/7 suites, 321 passed / 0 failed. Suite execution
  itself NOT RUN by the reviewer.
- Dedupe archive: dedupe archived in commit 1, app `afbc75c`,
  parent `1ef21c7`; the 5 duplicate classes are gone from the tree
  (recoverable from history), unique PerfHud relocated to core,
  dex inventory 84 to 79 descriptors. Leader-measured F1 gate at
  that pin: assembleDebug PASS in 50s, dex gate 79 PASS fail 0,
  unit runners Core 609/0, Compat 51/0, Diag 46/0, Input 75/1
  (known BZ1, named not hidden), Stream 78/0, Mods 71/0,
  ModsFix 62/0. Build/unit/dex evidence only; it is
  not functional/device evidence.
- Brief token J21/P22: not located in the human-read inputs above;
  not relied on, no meaning invented.

## Cap verdict — wiring cap no longer binds via dedupe; ceiling remains

- Layer A acceptance: 0/41 boxes, 0/10 bullets.
- Layer B: 38.3% beside 0/10 only, never quoted alone. No other
  percentage; no % invented, and the measured re-score is
  unchanged because the human subscores unchanged in
  `subscores-am2.json` (sha256
  3d585a76d13d0755aa135414c1b3239f2c12bbad9d40b654ed3e243ceaca63b0).
- Wiring measurement at parent `1ef21c7` / app `afbc75c` with
  PACKAGES compat2, diag, input, stream, mods (dedupe removed in
  commit 2, after the archive landed): imports compat2 1, diag 2,
  input 1, stream 2, mods 1, LinuxSurfacePolicy 1, total 162,
  dreamscape 58, unwired=[], wiring_cap_binds=false. So the
  wiring cap no longer binds via dedupe — the sole unwired
  package was archived, not wired, and no second user path was
  created for it.
- That sentence is the whole change. The rubric ceiling ≤0.50
  per subscore remains until a bullet is demonstrated as written
  and device-proven; acceptance therefore stays 38.3% beside
  0/10, with 0/41 boxes. Import counts are structural evidence,
  not functional/device evidence, and no functional claim is
  made for the wired packages from them.
- Device status: device NOT TESTED. Real-device, emulator,
  TalkBack and screenshot evidence remain NOT RUN in these
  inputs. Any future acceptance move still requires a landed
  pin, per-bullet functional/device artifact, a human subscore
  change in the same commit, and non-executor review; any such
  change must update these frozen strings, re-pin and re-verify
  in that same commit.

## Replacement wording for stale quotes

"Seam stub-compile: PASS (RRRRRRR5, 130 sources / 438 classes,
rc=0), superseding the historical HHH0001 FAIL and GGGG0003
pending gate. Dedupe archived (app afbc75c, parent 1ef21c7);
wiring cap no longer binds via dedupe, unwired=[],
wiring_cap_binds=false; rubric ceiling ≤0.50 per subscore
remains, acceptance Layer A 0/41, 0/10, Layer B 38.3% beside
0/10, subscores unchanged, device NOT TESTED, and no
functional/device evidence yet."
