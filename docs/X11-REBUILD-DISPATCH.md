# X11 rebuild — exact Actions dispatch packet (2026-12-31)

State measured this lane: repo HEAD `fa6b429` (packet `e6cbd3d`);
`x11-stack.env` lane re-measured at HEAD `d98f3eb` (see below); licence bundle missing
was exactly **11** (10 X11 `COPYING` + `wine/PATCHES.txt`) at packet
time; `wine/PATCHES.txt` landed (11 -> 10) and the 10 X11 `COPYING`
files were vendored byte-identical from hash+PGP-verified candidate
tarballs 2026-12-31 (bundle missing **10 -> 0**, bundle writes OK).
Pin-flip landed 2026-12-31 (Q67) after x11-rebuild Actions run
52990451682 GREEN (symbol-gate 10/10): pins/env status
candidate-not-pinned -> pinned, manifest_status pinned-source 10/10,
verified SPDX 10/10 (libxext/libxi block-exact LicenseRef forms;
Q01 candidate NOT claimed exact for those two). rootfs-manifest.json
components and shipped binaries NOT yet swapped (B3 repack owed);
no release/repack from the flip alone. Q01 inventory: 10/10
COPYING inventoried/PGP-verified, exact SPDX expressions recorded. SBOM PASS fails=0
warns=15, strict-15 (per context; not re-measured this lane).
Device NOT TESTED. No release.

## Packet now in repo (this lane)

| File | Role |
|---|---|
| `tools/rootfs/x11-rebuild-pins.json` | Manifest fragment: 10 candidates (version/url/size/SHA-256/signer/COPYING bytes+SHA-256/`licence_files`) merged with Q01 exact SPDX candidate expressions; cross-checked COPYING bytes+SHA-256 vs Q01 inventory 10/10, 30,389 COPYING bytes, 3,063,728 tarball bytes, 3 signers. Status `pinned` (flipped 2026-12-31, run 52990451682 GREEN), verified SPDX 10/10. |
| `tools/rootfs/build_x11.sh` | Fetch-verify (size/SHA-256/PGP VALIDSIG/COPYING SHA-256, fail closed) + build 10 libs in dependency order + symbol gate. Heavy: refuses to run without `DP_X11_ACTIONS=1`; `--pins`/`--check-env` are the light local modes, both env-validating. |
| `tools/rootfs/symbol_gate.py` | Symbol-superset + SONAME gate vs shipped rootfs libs; `--self-test` planted-missing check. |
| `tools/rootfs/x11-stack.env` | Shell-sourceable mirror of the pins JSON (10 libs, 146 fields: version/url/size/SHA-256/signer/COPYING bytes+SHA-256/exact Q01 SPDX candidate, verified SPDX pinned 10/10). **Was missing**: the `e6cbd3d` packet never created or referenced it (signers were hardcoded in `build_x11.sh`), so nothing consumed it and its absence failed nothing. Now generated from the pins; `build_x11.sh` validates it field-by-field on every run (`--check-env` light mode) and fails closed (exit 3) on missing/mismatched/extra fields before any fetch/build; signer set is sourced from it. |
| `tools/rootfs/x11-rebuild.yml` | Paste-source workflow (not active at this path); now runs `--check-env` first and uploads `x11-stack.env` + pins as evidence. Browser paste of the updated contents to `.github/workflows/x11-rebuild.yml` still owed. |
| `.github/workflows/x11-rebuild.yml` | **Absent on purpose**: workflow push is 403 with the current App permission; do not push it. |

Exact Q01 SPDX candidates (manifest candidate `MIT` is wrong as a sole
expression for 10/10; pure MIT-only 0/10): libxau `MIT-open-group`;
libxcomposite `HPND-sell-variant AND MIT`; libxcursor
`HPND-sell-variant`; libxdmcp `MIT-open-group`; libxext
`MIT-open-group AND HPND AND HPND-sell-variant AND X11 AND MIT AND
HPND-doc AND HPND-doc-sell AND ISC` (+1 DEC X11-form variant block, no
exact template claimed); libxfixes `HPND-sell-variant AND MIT`; libxi
`MIT-open-group AND HPND AND MIT`; libxrandr `HPND-sell-variant`;
libxrender `HPND-sell-variant`; libxxf86vm `X11`.

## Dispatch (owner: Leader, browser/GitHub web UI)

1. Ensure this packet commit is on the pushed snapshot branch.
2. In the GitHub web UI create `.github/workflows/x11-rebuild.yml`
   with the exact contents of `tools/rootfs/x11-rebuild.yml`, commit.
3. Actions → "DreamPlay X11 rebuild evidence" → Run workflow
   (`workflow_dispatch` only; no inputs).
4. Download artifact `x11-rebuild-evidence`; a non-executor reviewer
   checks `symbol-gate.txt`: 10/10 `missing=[]`, `soname_ok=True`,
   DT_NEEDED deltas listed and explained. Any failure = evidence of a
   blocker, not a pin.

## Blockers after a green run (owners)

- **B1 build-dep provenance** (Leader/next rootfs lane): pin
  xorgproto/xtrans via fetch-gate and rebuild against pinned libX11
  1.8.10 / libxcb headers; apt headers in this run are recorded in
  `apt-deps.txt` and are evidence, not provenance.
- **B2 licence/key vendoring** (licence lane, only with the rebuild
  swap): COPYING 10/10 vendored 2026-12-31 byte-identical to packet
  hashes (done); `licence_spdx_verified` set in pins/env 2026-12-31
  Q67 (LicenseRef forms for libxext/libxi); remaining at swap: vendor signer keys `3AB28523…` + `19882D92…`
  (`4A193C06…` already present) into `keys/` + `fetch-keys.json`,
  corroborate TOFU fingerprints via an upstream channel.
- **B3 repack + re-measure** (rootfs lane): replace shipped libs,
  update manifest version/url/sha256/signature_url/licence fields in
  the same commit, re-run coverage + `--require-pinned` + bundle
  (bundle missing already 0) + SBOM strict, record measured counts.
- Device NOT TESTED until Nero's phone test; no release before that.
