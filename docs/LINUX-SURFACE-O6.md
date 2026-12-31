# O6 — Linux program surface, separated from games (lane-linux)

Exclusive lane files (nothing else touched by this lane):

- `app/app/src/main/java/com/dreamscape/dreamplay/core/LinuxSurfacePolicy.java`
- `app/app/src/test/java/com/dreamscape/dreamplay/core/LinuxSurfaceTests.java`
- this document

## Why

The Linux screen listed programs and games in one mixed list and the core
had no proot policy at all. Acceptance (legendary study) requires: native
ARM64 first, then x86 by translation via proot/Box64/FEX according to the
device, with the game mode separated from the program surface so neither
weighs the other down.

## Separation (structural, not a label)

| Aspect | Program surface | Game surface |
|---|---|---|
| Session | Desktop | Single fullscreen app |
| Storage root | `linux-programs/<id>` | `linux-games/<id>` |
| Cache root | under its own root | under its own root, never shared |
| FPS cap | none | weak 960x544@30, strong Linux Light caps |
| Concurrency | two programs OK; desktop+game strong-only | two games never |

Deleting/resetting one surface cannot touch the other: roots are disjoint
namespaces, proven by `rootsDisjoint` tests including a planted nested-root
case that must report *not* disjoint.

## proot / Box64 / FEX policy

- **ARM64**: native, no translation. proot only supplies a distro rootfs
  when needed. proot is ptrace-based, slower at file I/O, its fake root is
  not real root, and it is **not a sandbox** — the plan says so.
- **x86-64 weak tier** (A74 class): Box64. FEX there is NOT VERIFIED, same
  rule as SmartSetup Linux Light; even explicit FEX opt-in is downgraded
  to Box64 with a warning.
- **x86-64 strong tier**: games default to FEX (Linux Light preset);
  programs default to Box64, FEX only on explicit user opt-in.
- **x86-32**: Box86.
- **Refused with a plain reason**: Windows binary (route to Wine surface),
  real-root requirement, kernel-module requirement, unknown architecture
  (never guessed), runtime component not pinned + hash-verified, invalid /
  traversal id. No field carries a shell command, URL or credential.
- **Licences**: Box64/Box86 and FEX recorded MIT in project research;
  proot is GPL-2.0 family — exact terms must be re-verified at the pinned
  version before any bundling. `licenceOf()` carries that gate reminder.

## Tests (measured this run)

JDK 17 (`~/tools/jdk-17.0.21.1+2`), pure-Java core compile of all core +
test sources:

- `LinuxSurfaceTests`: **37 passed, 0 failed** (includes 7 planted
  refusals + planted surface-mixing cases).
- Existing `CoreTests` regression: **558 passed, 0 failed** (unchanged;
  this lane is not wired into it yet).

## For the Leader (merge step, outside this exclusive lane)

1. Wire into `CoreTests.main`: `int[] linux = LinuxSurfaceTests.run();`
   and add to passed/failed; update the test count in `DREAMPLAY.md`
   (558 -> 595).
2. UI: split `linuxScreen()` into two sections driven by
   `LinuxSurfacePolicy.decide(...)` (Programs desktop vs Games), instead
   of one mixed list. Not done here to keep the lane exclusive.
3. NOT TESTED: real proot/Box64/FEX execution, rootfs size/perf, and
   desktop session behaviour on OPPO A74 — no device claim is made.
   Component pinning/hashing of actual proot/Box64/FEX builds is a
   supply-chain lane input; policy refuses unpinned components meanwhile.
