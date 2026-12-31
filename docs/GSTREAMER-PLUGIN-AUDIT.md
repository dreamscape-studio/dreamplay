# GStreamer per-plugin licence audit — shipped rootfs set

Date: 2026-12-31. Measured, not assumed: `tools/gst-clean/tools/audit_plugins.py`
streams `rootfs.tzst` (sha256 in `tools/gst-clean/plugin-audit.json`),
records each plugin's embedded licence-field string, DT_NEEDED libraries,
size and SHA-256, and parses module assignment from the Meson configure
line embedded in `libgstlibav.so`. Nothing was executed; device NOT TESTED.

## Result: 34 plugins — KEEP 31, DROP 2, REBUILD-CLEAN 1 (mpegpsdemux resolved 2026-12-31, was UNVERIFIED 1)

Module split (embedded configure line): core 1, base 13, good 14, bad 3,
ugly 2, gst-libav 1. Licence fields measured in the binaries: 32 LGPL,
1 GPL, 1 `unknown`.

| Plugin | Module | Licence field | Verdict |
|---|---|---|---|
| coreelements | core | LGPL | KEEP |
| app, audioconvert, audiomixer, audioresample, compositor, encoding, ogg, playback, rawparse, typefindfunctions, videoconvertscale, videorate, volume | base (13) | LGPL | KEEP (ogg links libogg BSD-3-Clause) |
| apetag, audiofx, audioparsers, avi, deinterlace, id3demux, isomp4, matroska, mpg123, videobox, videocrop, videofilter, videomixer, wavparse | good (14) | LGPL | KEEP (mpg123 links libmpg123 LGPL-2.1-only; matroska/isomp4 link zlib) |
| videoparsersbad | bad | LGPL | KEEP |
| fdkaac | bad | LGPL | **DROP** — links `libfdk_aac.so` (Fraunhofer FDK: no patent grant, GPL-incompatible). Plugin field being LGPL does not clean the linked library. Replace with native `avdec_aac`. |
| mpegpsdemux | bad | `unknown` | **KEEP** — resolved 2026-12-31 from pinned gst-plugins-bad 1.25.1 source: `gst/mpegdemux/{plugin.c,gstmpegdemux.c}` dual **MPL-1.1 OR LGPL-2.0-or-later** (Fluendo); `GST_PLUGIN_DEFINE` uses `GST_LICENSE_UNKNOWN`, hence the binary field. Keep under LGPL. |
| asf | ugly | LGPL | KEEP — ugly is a patent/quality category, not a licence; no external codec library linked. Patent note stands. |
| mpeg2dec | ugly | **GPL** | **DROP** — links `libmpeg2.so.0` (GPL-2.0-or-later). Replace with `avdec_mpeg2video` in the clean rebuild. This is the one GPL plugin `-Dgpl=enabled` actually gated in. |
| libav | gst-libav | LGPL | **REBUILD-CLEAN** — see correction below. |

## Correction: FFmpeg in libgstlibav is LGPL as shipped, not GPL

Earlier lanes recorded `ffmpeg-gstlibav` as GPL-2.0-or-later, inferred
from `-Dgpl=enabled` in the embedded Meson line. That inference was
wrong: `-Dgpl` is the GStreamer monorepo option that gates GPL plugins
(here: mpeg2dec); it is not FFmpeg's `--enable-gpl`. Measured evidence
in the shipped binary: plugin licence field `LGPL`, embedded string
`libavcodec license: LGPL version 2.1 or later` (FFmpeg generates this
from its build configuration; a GPL build reports GPL), and the enabled
FFmpeg decoder/demuxer/parser list in the embedded line contains no
GPL-only component. Manifest corrected accordingly.

REBUILD-CLEAN still stands, for the right reason: the exact
corresponding source (GStreamer meson-ports FFmpeg commit behind
`09b7285`) is unpinned, so the binary cannot ship with a source offer
until rebuilt from pinned source per `tools/gst-clean/PLAN.md`
(`-Dgpl=disabled`, decoder allow-list, no fdkaac/mpeg2dec). Patent
review for h264/hevc/aac/WMV-class decoders remains open:
copyright-clean is not patent-clean.

## What this closes / leaves open

- Closed: per-plugin licence fields and module assignment for all 34
  shipped plugins; the GPL surface is exactly mpeg2dec (+libmpeg2),
  not the whole bad/ugly set and not libav.
- Closed 2026-12-31: mpegpsdemux licence (above); per-module GStreamer
  1.25.1 tarball pins (6 modules, upstream .sha256sum matched); FFmpeg
  meson-ports commit 09b72853350894a490466b8809e3ab8713357024 (7.1.1).
- Open: clean rebuild itself (NOT RUN); device playback NOT TESTED.
