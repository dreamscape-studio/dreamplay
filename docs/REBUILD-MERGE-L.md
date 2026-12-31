# DreamPlay L — rebuild + H merge record (2026-12-30)

Merged into the repo (local commit, no push). Rootfs is another path and
was **not** touched here; gradle-lock likewise stays with its lane.

## Rebuild deletions (proprietary / dropped)

- 11 blocked-proprietary assets deleted per
  `rebuild/assets/DELETE-FROM-REPO.txt`: 9 Microsoft wincomponent archives
  (direct3d/directmusic/directplay/directshow/directsound/vcrun2005/
  vcrun2010/wmdecoder/xaudio), SONiVOX soundfont; `rootfs_patches.tzst`
  replaced by the clean build (Liberation OFL-1.1 fonts, mfc42 removed).
  Patch 0001 applied: wincomponents default to Wine builtin,
  `SOUNDFONT=TimGM6mb`, `BOX64=0.4.5`.
- PulseAudio dropped (lane J, patch 0002): `pulseaudio.tzst`, 7 jniLibs
  (libpulse×4, libltdl, libpcre, libpcreposix), `PulseAudioComponent`
  deleted, saved containers migrate to ALSA.
- Unverified graphics/dx prebuilts dropped (lane F decisions):
  turnip-26.2.0, zink-22.2.5, virgl-23.1.9, d7vk-1.11, d8vk-1.0.
  `GraphicsDrivers` offers only rebuilt Vortek/Gladio and migrates saved
  turnip→vortek, zink/virgl→gladio; D7VK removed from wrapper entries
  (saved values already migrate to DXVK). Fallbacks: WineD3D/cnc-ddraw.

## Rebuild assets merged

- `TimGM6mb.sf2` (GPL-2), clean `rootfs_patches.tzst`,
  `box64-0.4.5.tzst` (rebuilt, MIT; 0.4.4 deleted),
  rebuilt `vortek-2.1.tzst` / `gladio-1.1.tzst` (LGPL-2.1, licence inside).
- 17 jniLibs replaced with rebuilt counterparts (ogg/opus/vorbis×3/flac/
  oboe lane F; glib×5/fluidsynth/assetloader/instpatch/sndfile lane J;
  libc++_shared from pinned NDK). Extra `libFLAC++.so` not shipped.

## H Java

`core/GameNativeLayer.java` is the original Java port of the H staging
model (12 areas, 14 ideas, 10 exclusions enforced); the 14 staging tests
are translated in `GameNativeTests`. No GameNative code/assets/data copied.
Audit: `docs/GAMENATIVE-LICENCE-AUDIT-H.md`; SBOM fragment:
`docs/sbom-gamenative-h.cdx.json` (candidates not bundled).

## SBOM / notices

`docs/sbom-rebuild.cdx.json`: 84 components — resolved 19, rebuilt 20,
replaced 5, removed 9, dropped 22, unverified 8 (Gradle/Maven deps,
gradle-lock lane pending), excluded 1 (rootfs, its own lane),
blocked-proprietary 0. Notices appended in `docs/THIRD_PARTY_NOTICES.md`.

## NOT TESTED

Device behaviour of every replaced binary (OPPO A74 / Dino Storm gate is
last); font substitution visuals; MIDI with TimGM6mb; ALSA migration of a
saved PulseAudio container on device; Vortek/Gladio rebuilt drivers on
device. Static gates and the release build are measured in the L report.
