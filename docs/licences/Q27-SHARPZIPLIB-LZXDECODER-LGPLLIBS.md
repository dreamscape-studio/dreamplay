# Q27 licence-version pinning — SharpZipLib / LzxDecoder / gecko lgpllibs (2026-12-31)

Method: upstream files fetched at the exact pinned commits/tags already
recorded in the SBOM (wine-mono tag `wine-mono-10.1.0` commit
`6315586d79e0ad7381ecd8f96b12ab736e2bdc1d`, mono submodule
`c9082e42bd6a32eb7cd791ecc3c4e3ee39c6aae9`, FNA submodule
`ff4b9c46a81e6dc00c7c41f4374f05c129aea1eb`; wine-gecko tag
`wine-gecko-2.47.4` commit `557ea0c2e9f9ebd621323b3dbfbdd18c2528759c`).
Every compiled source named by the upstream build lists was fetched and
its licence header read; counts below are measured this lane. No
component is upgraded: wine-mono and both wine-gecko MSIs stay
`partial-not-verified`, strict stays 13 (see `docs/SBOM-CLOSURE.md` §12).

## SharpZipLib (shipped `ICSharpCode.SharpZipLib.dll` x9) — GPL-2.0-or-later + linking exception

- Build list at pinned mono commit:
  `mcs/class/ICSharpCode.SharpZipLib/ICSharpCode.SharpZipLib.dll.sources`
  (2463 bytes, SHA-256
  `b3271dadfc7b4fa92ebc7d6983958b2a76d6a307fec56e152a16cfdbcfba3433`)
  names 50 compiled `.cs` files.
- All 50/50 headers grant: "modify it under the terms of the GNU
  General Public License as published by the Free Software Foundation;
  either version 2 of the License, or (at your option) any later
  version", followed by the linking exception ("As a special
  exception, the copyright holders of this library give you permission
  to link this library with independent modules to produce an
  executable, regardless of the license terms of these independent
  modules..."). This is the exception already quoted in the vendored
  `submodules/mono-SharpZipLib-README`; the headers supply the missing
  version: **GPL-2.0-or-later WITH linking exception** (exception text
  is not the standard SPDX Classpath text, so no SPDX exception id is
  claimed).
- One extra grant: `BZip2/BZip2.cs` (4011 bytes, SHA-256
  `59529b8816c9477ea17c9d83e40ecbe5ed77dd7dc29cdb8daf2fbd4a3da19a0e`)
  ends with a derived-from block (Keiron Liddle) under
  **LGPL-2.1-or-later** ("either version 2.1 of the License, or (at
  your option) any later version").
- Sample full file: `Zip/ZipFile.cs` 31103 bytes, SHA-256
  `b6a8eff025f49e7571821f91fd7c381a02afbd42183ed8cde49896a8b2c9deee`.

## LzxDecoder (inside shipped `WineMono.FNA.dll`) — LGPL-2.1-only OR Ms-PL

- The FNA README pointer resolves at the pinned FNA commit to
  `licenses/lzxdecoder.LICENSE`, vendored at
  `docs/licences/wine-mono-10.1.0/submodules/FNA-lzxdecoder.LICENSE`
  (1111 bytes, SHA-256
  `7a53e82fccc27ee1934bcb009b0b2df01c43e42dc948a358023fdc754b907d9b`):
  "may redistribute/modify it under the LGPL 2.1 or MS-PL licenses",
  headed "GNU Lesser General Public License, Version 2.1". No
  or-later wording anywhere in the file, so it is recorded
  **LGPL-2.1-only OR Ms-PL** (version pinned; or-later is not granted
  by the text and is not claimed).
- Source header agrees: `src/Content/LzxDecoder.cs` (23232 bytes,
  SHA-256
  `31a4f3a70644b8997fbded9f4bbb2676279866432adb206b5bd1db3640599b31`)
  "Released under a dual MSPL/LGPL license. See lzxdecoder.LICENSE
  for details." Derived from libmspack `lzxd.c` per the licence file.

## wine-gecko `lgpllibs.dll` (both arches) — LGPL-2.1-or-later + MPL-2.0 factory

Build definition at tag `wine-gecko-2.47.4` (vendored under
`docs/licences/wine-gecko-2.47.4/`):

- `config/external/lgpllibs/moz.build` (757 bytes, SHA-256
  `7fdc210ea730c5395d4e3d4b5f1cb367044aae64bc744e03440b54a3a25fd222`):
  "The lgpllibs library stores symbols from third-party LGPL licensed
  libraries, such as libav and libsoundtouch"; libav added when
  `MOZ_LIBAV_FFT`, with `lgpllibs.def` (292 bytes, SHA-256
  `332ed83cda2cb6d387a5890d9c42528f9bfcaa8037ddde21a34709af76396802`)
  exporting only `av_rdft_init/calc/end`.
- `old-configure.in` at the tag sets `MOZ_LIBAV_FFT=1` for
  `WINNT:x86` and `*:x86_64` — both shipped arches — and
  `wine/mozconfig-common` does not disable it. So libav FFT is in
  both shipped `lgpllibs.dll` builds by upstream build definition
  (shipped-DLL export table itself was not extracted this lane).
- SoundTouch: `media/libsoundtouch/src/moz.build` (1605 bytes,
  SHA-256
  `7cdb2964dc8541f771aca48f32e498b8d926273f1fb27d46f488b9c212ad8cd7`)
  sets `FINAL_LIBRARY = 'lgpllibs'`, 11 unified sources + sse/mmx
  optimized. 12 of the 13 compiled `.cpp` headers grant
  **LGPL-2.1-or-later** ("either version 2.1 of the License, or (at
  your option) any later version"); the 13th,
  `SoundTouchFactory.cpp` (765 bytes), is Mozilla's wrapper under
  MPL-2.0. `media/libsoundtouch/LICENSE` vendored (24388 bytes,
  SHA-256
  `9c6a15d7433078e4c0d3cb9820f172bbf0bf829e7648d719dc85c1429815519b`,
  bare LGPL-2.1 text) with `libsoundtouch-README_MOZILLA` (452
  bytes, SoundTouch svn r222).
- libav FFT: `media/libav/moz.build` (2051 bytes, SHA-256
  `f4dc34987d8b123e9df4311e33b1e2c553e91ac6d91e078b506db361ebb9930b`)
  compiles 25 sources (avfft/fft_fixed/fft_float/rdft/fft_init +
  libavutil subset + x86 asm/cpu). All 25/25 headers grant
  **LGPL-2.1-or-later**, as does textually included
  `libavcodec/fft_template.c` (9133 bytes, SHA-256
  `61e1a6e5bf156fb591f50d7165ce34c7b2fe0f5632b0e74fda19235d653fa003`).
  `media/libav/LICENSE` vendored (2767 bytes, SHA-256
  `70b93f82d019173100374ecc7a14d8d90be5d1330d15a8f0c0f4cdcb95bc5f41`):
  "Most files in Libav are under the GNU Lesser General Public
  License version 2.1 or later (LGPL v2.1+)... In combination the
  LGPL v2.1+ applies to Libav"; its GPL-optional parts are none of
  the compiled FFT subset. `libav-README_MOZILLA` (1025 bytes):
  libav v11.3, "only use the fft portion".

So `lgpllibs.dll` = **LGPL-2.1-or-later** (SoundTouch + libav FFT)
**AND MPL-2.0** (SoundTouchFactory wrapper + moz.build/def glue).
The remaining wine-gecko blocker is the per-DLL assortment for the
other 14 DLLs + omni.ja/xpi/dictionary, unchanged.

## Remaining blockers after Q27

- wine-mono: only native deps FAudio/FNA3D/FNAMF/SDL3/
  libmono-btls-shared/PresentationNative_cor3/wpfgfx_cor3/
  wmwpfdwhelper (x86+x86_64) licence/version evidence, then combine
  into one SPDX expression. SharpZipLib and LzxDecoder versions are
  pinned above.
- wine-gecko x86+x86_64: per-DLL assortment for xul/mozglue/NSS/
  libEGL/libGLESv2/mozavcodec/mozavutil/browsercomps/
  AccessibleMarshal/clearkey + omni.ja/xpi/dictionary.
  `lgpllibs.dll` is pinned above.

Device NOT TESTED; no build run.
