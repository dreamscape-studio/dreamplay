# DreamPlay Phase A — rootfs A-only execution + remaining SBOM exclusions

Date: 2026-12-31. A-only (rebuild pinned + licence bundle in-APK); no
publishing, device NOT TESTED (phone test last).

## Landed this batch

- `tools/rootfs/` — manifest + builder + planted tests (9/9 OK).
  Manifest: 37 components, coverage vs shipped `rootfs.tzst`
  **3,309/3,309 entries, 0 uncovered, 0 ambiguous** (412,624,766 B).
  Honest state: every source url/commit/sha256 and licence grant is
  `UNPINNED`; `--require-pinned` fails with 154 problems. Coverage is
  not a licence. 21/37 versions evidenced from binary strings
  (Wine 10.10 custom, glibc 2.39, GStreamer 1.25.1, GLib 2.82.2,
  GnuTLS 3.8.5, krb5 1.21.3, PulseAudio 17.0, nettle 3.10, …).
  New risk: `libgstlibav.so` Meson config has `gpl=enabled` +
  fdkaac/mpeg2dec, FFmpeg statically linked — GPL-contaminated until
  pinned source proves otherwise; fdk-aac unversioned, Fraunhofer
  terms unchecked. Bundle emitter fails closed (38 licence files
  missing, nothing written).
- `tools/container-pattern/` — 447/447-entry manifest with origin
  classes + SHA-256, deterministic repack adding 9 bundle entries
  (`usr/share/licenses/dreamplay/…`, UNPINNED notices), tests prove
  original entries byte-identical. Asset **not swapped**: extra `usr/`
  tree at extract time is device-untested and Wine pin is UNPINNED,
  so SBOM stays `partial-not-verified` honestly.

## Staged, not landed (named blockers)

- `rootfs_patches` fonts-only archive built in staging
  (1,603,231 B, SHA-256 `5f39d777…134b`, 24 entries, OFL-1.1
  verified, SBOM warns 15→14 simulated) with 7 apply-verified
  de-wiring patches. **Not swapped**: dropping payloads removes
  winhandler (in-Wine process agent, HIGH), winpreexec workarounds,
  winaddons = Steam (Legacy) installer (Nero product call), and
  runtime-loaded libcdio/ALSA module with no device test. Evidence/
  rebuild of those payloads is the honest path, not silent removal.
- Rootfs rebuild itself: Phase 1 provenance remains — pin 35
  non-exempt components' source archives + hashes, vendor 38 licence
  files, Wine custom patch set, fdk-aac keep/replace, gst-libav
  flags/drop. No source downloads were made in this batch.

## SBOM state

`docs/check_sbom.py`: PASS fails=0 warns=15; `--strict` FAIL 15
(release-blocking, unchanged). Acceptance re-measured after build;
see commit message. Device NOT TESTED.
