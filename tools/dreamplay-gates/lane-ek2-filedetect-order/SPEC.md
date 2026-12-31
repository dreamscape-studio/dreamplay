# EK2 spec — FileDetect merge-order guard (AV3 → CT1 → EA1)

Sources read: EA2 `lane-ea2-ct1-bundle/{REPORT,README}.md`, DT1
`lane-dt1-ct1-verify/REPORT.md`, CT1 `lane-ct1-filedetect-fix/REPORT.md`
(+ AV3 report for the pre-AV3 hash), EA1
`lane-ea1-filedetect-tail/{REPORT.md,results/source-sha256.txt}`
(EA1 pin below, SSSS34 follow-up; EK2 post-land ba8e25e gate only,
FileDetect merge has NOT happened).

## Pinned states (SHA-256 of compat2 `FileDetect.java`)
| State | Hash |
|---|---|
| pre-AV3 (repo HEAD today, EA2) | `3dca6a412f289bae15468937eeec6c69396e4b78a4c9c814d9fa273ce62f0fe1` |
| AV3 fuzzfix base | `d5c6fdce3653d4266512fe35e682ea42da96d3a7dd8742ac2a528d303d38025a` |
| CT1 patched | `9cf90779bb369f625c5aba38dfcd062deafcab09dfb837543518dc497d1c8b2b` |
| EA1 tail fix | `cd908e8ac790f6ad976407532451b2f598de8ff291fbc06ac763e8e891a19c1e` (955 lines, 48572 bytes; EA1 REPORT + `results/source-sha256.txt`, re-hashed SSSS34). EA1 step must declare exactly this `result_hash` + a `result_file` hashing to it. Checker bytes are unchanged by this pin and do not themselves enforce it: checker verifies declared hash matches `result_file`, differs from all known states, and Marker stays append-only, so the merge owner MUST compare the declared EA1 `result_hash` against this pin manually and STOP on any mismatch. `--require-ea1` is mandatory at the final merge. |

Target (only): `app/src/main/java/com/dreamscape/dreamplay/compat2/FileDetect.java`
(submodule-relative; superproject `app/` prefix also accepted).
The `core/FileDetect.java` twin is a hard STOP, in `target` or any patch header.

## Rules enforced by `check_order.py PLAN.json [--require-ea1]`
1. **Order**: steps are a duplicate-free subsequence of `AV3 → CT1 → EA1`.
   Already-landed steps may be omitted only if `current_hash` proves that state
   (e.g. current=AV3 ⇒ plan may start at CT1; current=CT1 ⇒ start at EA1).
2. **Hash state machine**: each step's base must equal the current state
   (AV3: pre-AV3→AV3, CT1: AV3→CT1, EA1: CT1→declared). Unknown
   `current_hash`, wrong declared base/result, or result_file hash mismatch ⇒ STOP (rc=1).
   Explicit STOP if target is pre-AV3 and next step is not AV3.
3. **Target**: exact compat2 path; core twin / any other file / multi-file patch ⇒ STOP.
4. **Final-state gate (G1, Leader-signed Option A)**: `--require-ea1` is the
   final-merge gate: the plan's final state must be EA1. A plan ending at AV3
   or CT1 (or with no steps past the current state) fails rc=1 under
   `--require-ea1`, naming the ending state. Without the flag, ending at CT1
   prints `WARN CT1 alone leaves >4 MiB appended text unflagged …` (DT1:
   6,292,784 B jar + 43 B text = JVM-corrupt but JAR/JAVA32, no marker) and
   still exits 0; ending at AV3 prints
   `WARN staged plan ends at AV3 (CT1+EA1 still owed)` rc=0.
   Strict argv (D2): any argument other than `--require-ea1` is refused, never
   silently ignored — an unknown flag (e.g. a `--require-ea2` typo) FAILs
   rc=1 (FH1 `ct1-alone-typo-flag` want_rc=1); a malformed
   `--require-ea1=<value>` is bad input rc=2. Note: SSSSSSS24 FIX-PACKET D2
   text said unknown flags return 2, which contradicts FH1's want_rc=1 for
   the typo flag while the packet also requires FH1 28/28 and a new
   `--require-ea1=x` rc=2 plant; this split preserves all three measured
   gates and is flagged for Leader/non-executor ratification.
5. **Marker API (stage-aware, G2)**: AV3 values `ANTI_CHEAT, DRM,
   KERNEL_DRIVER, NATIVE_64, NATIVE_32, PATH_TRAVERSAL_ENTRY` preserved in
   order; CT1 appends exactly `TRAILING_DATA_AFTER_EOCD,
   SIGNATURE_ENTRIES_PRESENT`; `has(Marker)` and `detect(byte[],…)` retained
   in the after-file **and** in the EA1 result file (D7; EA1 `result_hash` +
   `result_file` are both mandatory, D1); EA1 Marker append-only over CT1.
   Marker expectations follow the plan's final step. AV3-only plan: after-set
   must equal the AV3 6 values exactly, and the exhaustive-switch consumer
   scan does not run (no new values are introduced). CT1/EA1 plan: after-set
   = AV3 6 + CT1 2, consumer scan runs. `marker_after_file` defaults to the
   EA2 CT1 copy only when CT1/EA1 is in the plan (or current state is CT1);
   for AV3-only it defaults to the EA2 AV3-base copy. An explicitly declared
   after-file is always validated against the stage expectation — declaring
   the AV3 file on a CT1 plan still FAILs. Declared `marker_consumers`
   (files/dirs) are scanned (CT1/EA1 plans): a `switch` over Marker missing
   the new values with no `default` ⇒ FAIL (EA2 found none in repo main;
   recheck at merge by passing the real source dirs). The scan is a heuristic,
   not a Java parser: comments and string/char literals are stripped,
   selector/body are parsed with balanced parens/braces, coverage comes from
   parsed `case`/`default` labels only, Marker-switch evidence is selector
   naming Marker, a `Marker <var>` declaration, or all labels being Marker
   values; a switch over another enum (e.g. `Kind`) whose labels are not
   Marker values is not flagged. A switch nested inside another switch's
   case block is not scanned separately.
6. **Bad input (D4-D6)**: schema is validated before any logic — plan must be
   a JSON object; `target`/`current_hash`/`marker_*` strings when present;
   `steps` a list of strings or objects with a string `id` (step
   `base_hash`/`result_hash`/`patch_file`/`result_file` strings when
   present); `marker_consumers` a list of strings. Schema violations and
   unreadable patch/marker/consumer files are bad input rc=2 with the field
   or path named, never a traceback. A missing EA1/other `result_file` and a
   nonexistent `marker_consumers` path stay plan-content FAILs rc=1.
   Patch headers (D3): tab-separated unified-diff timestamps are stripped; a
   `/dev/null` header FAILs rc=1 (create/delete is not a single-file modify);
   a space-separated timestamp stays rejected rc=1 (ambiguous with spaces in
   paths).

## Plan format
```json
{"target":"app/src/main/java/com/dreamscape/dreamplay/compat2/FileDetect.java",
 "current_hash":"<sha256 of target right now>",
 "steps":["AV3",
          {"id":"CT1","patch_file":"…/ct1-filedetect.patch","result_file":"…/FileDetect.java.ct1-patched"},
          {"id":"EA1","result_hash":"cd908e8ac790f6ad976407532451b2f598de8ff291fbc06ac763e8e891a19c1e","result_file":"…/FileDetect.java.ea1"}],
 "marker_consumers":["<repo main source dir>"]}
```
`marker_before_file` defaults to the EA2 AV3-base copy; `marker_after_file`
defaults stage-aware per rule 5.
Checker is read-only, stdlib-only, exit 0/1/2 (pass/fail/bad input).
