# DreamPlay helper tools

Original project tooling (no third-party code copied; Python stdlib only),
versioned here so every clone measures the same way. Covered by the repo
licence (see ../LICENSE) unless a file says otherwise.

## Fetch the pinned binaries (never committed)

    python3 tools/fetch_tools.py            # all tools in tools.json
    python3 tools/fetch_tools.py --only ast-grep

Downloads land in `tools/downloads/`, binaries in `tools/bin/`; both are
gitignored. Every archive must match the SHA-256 pinned in `tools.json`
before extraction (no curl|sh, no system install). Mergiraf's pin is
trust-on-first-use (its release API exposed no digest) and is labelled
as such in `tools.json`; all other pins matched upstream digests.

## What is here

- `tools.json` — pinned versions, URLs, SHA-256, licences. Fetched, not
  vendored: Mergiraf 0.20.0 (GPL-3.0-only, separate unmodified
  merge-driver binary only — never link or vendor it into DreamPlay),
  ast-grep 0.51.4 (MIT), fd 10.5.2 (MIT OR Apache-2.0),
  hyperfine 2.0.0 (MIT OR Apache-2.0), just 1.60.0 (CC0-1.0),
  lefthook 2.3.3 (MIT), sccache 0.23.0 (Apache-2.0),
  Difftastic 0.72.0 (MIT, reserve/review only). Syft is recorded under
  `rejected_after_trial` and is not fetched.
- `wiring_check.py` — ast-grep structural import check (comments/strings
  do not count as wiring). Needs `tools/bin/ast-grep`. PACKAGES is
  compat2/diag/input/stream/mods; dedupe was removed in commit 2,
  after the dedupe archive landed in commit 1 (app `afbc75c`,
  parent `1ef21c7`), never before it.
- `wiring_gate.py` — reachability wiring gate (stdlib only): BFS from
  the entrypoint over class references actually used outside
  comments/strings; an unused import does not count. Required packages
  are a CLI decision, not hardcoded: compat2/diag/input/stream/mods
  (prefix `com.dreamscape.dreamplay.`, same list as `wiring_check.py`).
  Scoped run PASS, classes 271, reachable 193, unwired [] (app
  `afbc75c`): `tools/bin/just -f tools/justfile wiring-gate`. Pin:
  sha256 0fa3412be3d3268c3de06b58f3f33bfbb49f960923cb60bc994021733d1e3761.
  Do not require the root package or the removed `dedupe` package.
- `rescore.py` + `subscores-am2.json` — mechanical acceptance rescore
  under the frozen AM2/JJ12 rubric; judgement sub-scores stay human in
  the JSON, everything else is recomputed. Update the JSON in the same
  commit as any judgement change, or the number is stale. Last
  remeasured 2026-12-31 at parent `2d868ed` / app `0fc570c`:
  acceptance 38.7% beside 0/10, 0/41, subscores reviewed and
  unchanged, wiring_cap_binds=false, SBOM 42 (30 verified-spdx /
  12 partial-not-verified), device NOT TESTED.
- `wiring_freshness_check.py` + `wiring_freshness_g_source.py` +
  `wiring_freshness_amendment.md` + `plants_frozen.py` — lexical
  freshness gate over the wiring-cap amendment. Dedupe commit-2
  sunset applied in that commit: wiring cap no longer binds via
  dedupe (unwired=[], wiring_cap_binds=false), rubric ceiling
  ≤0.50 per subscore remains, acceptance 38.7% beside 0/10,
  0/41, subscores unchanged, device NOT TESTED. Pins:
  checker sha256
  9c9fb67205f51a7dbb78ede70f0ff844e26ba952ddccf516f06525bce3e871f5,
  amendment sha256
  2b8c5791bc32e539df52838dd61919dbfc187fa3259726a886b72c7cdc2a952e,
  plants sha256
  33917b68c1cea8eddb1c42b660077ede215c4ebd668b49399cf9e88cf247976d
  (amendment/plants pins are also enforced inside the checker).
  Run: `tools/bin/just -f tools/justfile wiring-freshness`. The
  g_source file is a hash-pinned inventory copy, never run
  standalone. Next sunset: any acceptance/subscore/device claim
  change must update its frozen strings, re-pin and re-verify in
  the same commit.
- **EK2 FileDetect merge-order guard (landed gate)** —
  `dreamplay-gates/lane-ek2-filedetect-order/check_order.py` guards the
  AV3 → CT1 → EA1 merge order for compat2 `FileDetect.java` (core twin
  = STOP). Run before any AV3/CT1/EA1 merge:
  `python3 tools/dreamplay-gates/lane-ek2-filedetect-order/check_order.py PLAN.json [--require-ea1]`
  (`--require-ea1` mandatory at the final merge). Suite:
  `bash tools/dreamplay-gates/lane-ek2-filedetect-order/test.sh`
  (18/18; generates fixtures/results — delete them after, they are not
  landed). EA1 result hash is pinned in SPEC.md
  (`cd908e8ac790f6ad976407532451b2f598de8ff291fbc06ac763e8e891a19c1e`,
  955 lines); the merge owner MUST compare the declared EA1
  `result_hash` against that pin manually and STOP on any mismatch —
  the checker bytes do not themselves pin EA1.
  Marker consumer scan is a heuristic, not a Java parser.
- `justfile` — `tools/bin/just -f tools/justfile checks`.

`lane_index.py` deliberately stays in staging: it indexes staging lane
reports, which do not exist in a repo clone. `tools/lane-index.json` is
gitignored so a stray run can never be committed.

## Mergiraf merge driver (opt-in, local config only)

`.gitattributes` already routes *.java/json/yaml/yml/xml to the
`mergiraf` driver; without local config Git falls back to line merge:

    git config merge.mergiraf.name "Mergiraf"
    git config merge.mergiraf.driver "$PWD/tools/bin/mergiraf merge --git %O %A %B -s %S -x %X -y %Y -p %P -l %L"

Kill switch for one command: `mergiraf=0 git merge ...`.
Compile/test after every auto-resolved merge; structural-clean is not
semantic proof.
