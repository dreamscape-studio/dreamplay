# gst-libav clean rebuild — plan as tooling (lane-gst-clean)

Staging only. No repo edits, no downloads, no external code run in this lane.
Context from prior lanes: `libgstfdkaac.so` must never return (Fraunhofer
fdk-aac redistribution restriction); restoring `libgstlibav.so` is what
functionally replaces it (AAC via native `avdec_aac`, MPEG-2 via
`avdec_mpeg2video`); ASF demux remains a named residual gap that a decoder
allow-list does **not** fix.

## Goal posture

FFmpeg (feeding gst-libav) built **LGPL-2.1-or-later, playback-only**:

- no `--enable-gpl`, no `--enable-version3`, no `--enable-nonfree`
- no libfdk-aac (native `aac` decoder instead), no GPL encoders
  (x264/x265/xvid), no encoders/muxers/programs at all
- decoders default-deny: `--disable-decoders`, then explicit
  `--enable-decoder=<name>` only from `decoder-allowlist.json`
  (30 decoders: 12 video, 17 audio, 1 subtitle; patent-flagged ones
  marked `patent_review: true` — licence-clean ≠ patent-clean)

## Tooling in this lane

| File | What it does |
|---|---|
| `decoder-allowlist.json` | Policy v1: decoder allow-list + rationale, required/forbidden configure tokens, explicit not-covered list |
| `tools/check_configure_line.py` | CI gate. Parses recorded FFmpeg `./configure` and meson `-Dopt=value` lines (continuations, comments, env assignments, quoting, `=yes/true/auto`, underscore/uppercase variants). Exit 0 pass / 1 violations / 2 error. `--json` for CI. |
| `tools/validate_manifest.py` | Rejects manifests with placeholders left, malformed sha256, missing components/artifacts, stale policy version, or a recorded configure line that fails the gate |
| `templates/corresponding-source-manifest.template.json` | Per-release corresponding-source bundle manifest (components, patches, verbatim build lines, artifacts+hashes, bundle contents checklist, source offer, verification block) |
| `examples/clean-configure.txt` | Example clean configure line enabling exactly the allow-list; gate PASS |
| `tests/test_configure_gate.py` | Planted tests: 26 dirty lines that must be rejected, clean lines that must pass, manifest cases |

## Rebuild procedure (executor, later lane)

1. Pin gst-libav + FFmpeg versions; record source URLs + sha256 in a copy
   of the manifest template **before** building.
2. Configure FFmpeg from the allow-list (generate the
   `--enable-decoder=` list from `decoder-allowlist.json`, never by hand).
   Record the verbatim configure line; run the gate on it — red = stop.
3. Build gst-libav against that FFmpeg; record the verbatim meson line;
   gate it too (meson `-Dgpl=auto` is rejected: auto can silently enable).
4. Inventory the built plugin (`avdec_*` elements registered) and diff
   against the allow-list; scan the shipped tree for fdk/x264/x265 —
   must be absent. Record both results in the manifest.
5. Assemble the corresponding-source bundle per the manifest checklist
   (sources as built, patches in order, build scripts + recorded lines,
   allow-list at the recorded policy version, LGPL-2.1 text, NOTICES).
   Fill every hash; `validate_manifest.py` must pass before packaging.
6. Ship binary + source bundle (or LGPL written offer) together; keep the
   offer valid at least as long as the binary is distributed.

## CI wiring (snippet for the integrator; not applied here)

```sh
python3 tools/check_configure_line.py build/configure-line.txt --json
python3 tools/validate_manifest.py release/corresponding-source-manifest.json
python3 -m unittest discover -s tests   # planted tests keep the gate honest
```

A gate that cannot fail is not a gate: the planted tests exist so that
weakening the checker turns CI red. Do not weaken a planted case to make
a build pass; change the policy (version bump + rationale) instead.

## Known gaps / NOT DONE

- Demuxer/parser/bitstream-filter allow-list (gst-libav also exposes
  libavformat demuxers; ASF gap lives there) — follow-up lane.
- Patent review for `patent_review: true` decoders (h264, hevc, aac, …).
- Licence-compatible external libs (libdav1d, libvpx, libopus) not yet
  allow-listed; adding one = policy bump + manifest entry.
- No real build, no device playback test in this lane (NOT RUN by design:
  staging tooling only, no downloads/external code).
- Upstream option names must be re-verified against the pinned
  FFmpeg/gst-libav versions at build time.
