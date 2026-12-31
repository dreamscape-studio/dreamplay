# Q35 mono native-dep pin — FAudio 25.04 + FNA3D 25.04, both zlib (2026-12-31)

Method: pin chain from the exact wine-mono tag already recorded in
the SBOM (`wine-mono-10.1.0`, GitHub mirror `wine-mono/wine-mono`
commit `6b762029248bdcebf998b9d57d4014cd2661e812`; `COPYING` there
byte-identical to vendored, SHA-256 `16c16ab3...`, the Q31 anchor).
FAudio/FNA3D are not in the wine-mono tree directly: `faudio.make`
(blob `088be964f85c7e0902e29114286f87991574345f`, 1233 bytes,
SHA-256 `24232c23...`) and `fna3d.make` (blob
`05eb8c5c2bf00968aa65d55b506c8e2c4ebcb4b7`, 2065 bytes, SHA-256
`fc83782b...`) build `FNA/lib/FAudio` and `FNA/lib/FNA3D` with CMake
and install `FAudio.dll` / `FNA3D.dll` as `lib/$(1)/` for each arch —
the shipped DLLs in the MSI inventory
(`docs/licences/MSI-INVENTORY-Q20.md`). FNA is pinned in the tag tree
at `ff4b9c46a81e6dc00c7c41f4374f05c129aea1eb` (already in the SBOM);
at that commit `lib/FAudio` is gitlink
`091c6b4693ce507ac48037836a5a884e35cd2860` (FNA-XNA/FAudio) and
`lib/FNA3D` is gitlink `3c24e5efe9a6d87439143366db1b3c933f9b1976`
(FNA-XNA/FNA3D), per FNA `.gitmodules` at the pin. All files below
were read at those exact gitlinks. No component is upgraded:
wine-mono stays `partial-not-verified`, strict stays 13 (see
`docs/SBOM-CLOSURE.md` §14).

## FAudio (shipped `FAudio.dll` x86 + x86_64) — version 25.04, zlib

- Version: `include/FAudio.h` at `091c6b46` (40467 bytes, SHA-256
  `cb023713...`) defines `FAUDIO_MAJOR_VERSION 25`,
  `FAUDIO_MINOR_VERSION 4`, `FAUDIO_PATCH_VERSION 0`;
  `CMakeLists.txt` at the pin (11964 bytes, SHA-256 `f047bf0a...`)
  sets `LIB_MINOR_VERSION "25"`, `LIB_REVISION "04"` →
  **FAudio 25.04**.
- Licence: `LICENSE` at the pin (blob
  `e7b10fba79fa18140ceb8e19d8fa8419961b70c6`), vendored at
  `docs/licences/wine-mono-10.1.0/FAudio-LICENSE` (1054 bytes,
  SHA-256
  `18325126e220d6898c4a8d1e3896a7b8c0e10e15b9d08bc6630f403bf4981215`):
  the standard zlib grant ("provided 'as-is' ... Permission is
  granted to anyone to use this software for any purpose, including
  commercial applications, and to alter it and redistribute it
  freely", origin / altered-version / notice restrictions),
  copyright Ethan Lee, Luigi Auriemma, MonoGame Team → **zlib**.
- Bundled parts compiled in by `CMakeLists.txt` source list:
  `src/stb.h` v2.32 (15918 bytes, SHA-256 `dce68170...`) and
  `src/stb_vorbis.h` v1.20 (192162 bytes, SHA-256 `4aeab3fc...`),
  each dual-licensed **MIT OR Unlicense** ("available under 2
  licenses -- choose whichever you prefer", ALTERNATIVE A MIT /
  ALTERNATIVE B Public Domain); no election is stated upstream, none
  is claimed. `src/qoa_decoder.h` (18112 bytes, SHA-256
  `367460a9...`) carries the same zlib grant in its header
  (copyright Ethan Lee). Utils/tests (imgui etc.) are
  `BUILD_UTILS`/`BUILD_TESTS` OFF by default and `faudio.make`
  passes only `-DPLATFORM_WIN32=ON`, so they do not ship;
  `PLATFORM_WIN32=ON` also forces `XNASONG OFF` and links only
  Win32 system libs (dxguid/winmm/ole32/mfplat/...), no SDL.

So shipped `FAudio.dll` (both arches) = **FAudio 25.04, zlib AND
(MIT OR Unlicense for bundled stb/stb_vorbis)**.

## FNA3D (shipped `FNA3D.dll` x86 + x86_64) — version 25.04, zlib

- Version: `include/FNA3D.h` at `3c24e5ef` (47589 bytes, SHA-256
  `1a61cfa8...`) defines `FNA3D_MAJOR_VERSION 25`,
  `FNA3D_MINOR_VERSION 4`, `FNA3D_PATCH_VERSION 0`;
  `CMakeLists.txt` at the pin (9075 bytes, SHA-256 `a4fe4b68...`)
  sets `LIB_MINOR_VERSION "25"`, `LIB_REVISION "04"` →
  **FNA3D 25.04**.
- Licence: `LICENSE` at the pin (blob
  `811493ad565bbb41281581b15a5728d2c4fc70df`), vendored at
  `docs/licences/wine-mono-10.1.0/FNA3D-LICENSE` (1010 bytes,
  SHA-256
  `d195f90751650bd0d789df9b0dcf7a389fe8b8fd90c751bd3852c6a2265ee84a`):
  the standard zlib grant, copyright Ethan Lee → **zlib**.
- Bundled MojoShader: `MojoShader` submodule in FNA3D at the pin is
  gitlink `6c90330d9ee034fd2dc957e8b805809eaddf774e`
  (icculus/mojoshader); `CMakeLists.txt` compiles it as a static
  lib into FNA3D (`MOJOSHADER_STATIC_SPIRVCROSS` OFF by default, not
  enabled by `fna3d.make`, so no SPIRV-Cross). `LICENSE.txt` at that
  gitlink (blob `b98115c901d4320c85090961ae238d5f1a402b3f`),
  vendored at `docs/licences/wine-mono-10.1.0/FNA3D-MojoShader-LICENSE.txt`
  (886 bytes, SHA-256
  `5ed333fa2c0bcfa3e593b69545998426cdf5ba3d100892b1387206e0565dae27`):
  the standard zlib grant, copyright Ryan C. Gordon → **zlib**.
  MojoShader's own version number was not pinned (no version header
  at that path in the pinned tree); the gitlink is the pin.
- SDL linkage: wine-mono `GNUmakefile` at the tag (12229 bytes,
  SHA-256 `f6491166...`) sets `ENABLE_SDL3=1`, so `fna3d.make`
  takes the SDL3 branch (`-DBUILD_SDL3:BOOL=ON`, SDL3 include/lib
  from the Q31-pinned SDL 3.2.10 build), not SDL2. This also
  corroborates Q31: COPYING's SDL2 line is stale for this build.

So shipped `FNA3D.dll` (both arches) = **FNA3D 25.04, zlib AND
zlib (bundled MojoShader at gitlink `6c90330d...`)**, linked against
the Q31-pinned SDL3.

## Remaining blockers after Q35

- wine-mono: native deps FNAMF/libmono-btls-shared/
  PresentationNative_cor3/wpfgfx_cor3/wmwpfdwhelper (x86+x86_64)
  licence/version evidence, then combine into one SPDX expression.
  SDL3 pinned Q31; FAudio/FNA3D pinned above; SharpZipLib and
  LzxDecoder pinned Q27.
- wine-gecko x86+x86_64: per-DLL assortment for the other 14 DLLs +
  omni.ja/xpi/dictionary, unchanged (`lgpllibs.dll` pinned Q27).

Device NOT TESTED; no build run; shipped-DLL symbols/exports were
not extracted — pinning rests on upstream build definitions +
licence/version files at the exact pins.
