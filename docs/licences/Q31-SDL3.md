# Q31 mono native-dep pin — SDL3 3.2.10, zlib + hidapi OR-choice (2026-12-31)

Method: upstream files read at the exact wine-mono tag already recorded
in the SBOM (`wine-mono-10.1.0`) via the GitHub mirror
`wine-mono/wine-mono`, which resolves the tag to commit
`6b762029248bdcebf998b9d57d4014cd2661e812`. Cross-check that this is the
same tree the SBOM evidence rests on: `COPYING` at that commit is
2356 bytes, SHA-256
`16c16ab3546f79efc33d86129d85584b2a7e26afa1c2724a31e1e95f54fe8859`,
byte-identical to the vendored `docs/licences/wine-mono-10.1.0/COPYING`.
(The SBOM also records a GitLab-side commit `6315586d...` for the tag;
that discrepancy is not resolved here and no claim rests on it — the
COPYING identity is the anchor.) No component is upgraded: wine-mono
stays `partial-not-verified`, strict stays 13 (see
`docs/SBOM-CLOSURE.md` §13).

## SDL3 (shipped `SDL3.dll` x86 + x86_64) — version 3.2.10

SDL3 is vendored in-tree in wine-mono (not a submodule), so the tag
itself is the pin:

- `SDL3/include/SDL3/SDL_version.h` at the tag (5273 bytes, SHA-256
  `6750c0a1ebba8c92786480dd0106abf973a40b74bb86e0af5dd93767dff2089b`):
  `SDL_MAJOR_VERSION 3`, `SDL_MINOR_VERSION 2`, `SDL_MICRO_VERSION 10`
  → **SDL 3.2.10**. Agrees with the upstream 10.1.0 release notes
  ("Changes since 10.0.0: ... SDL updated to 3.2.10").
- `SDL3/.git-hash` at the tag (41 bytes, SHA-256
  `01f131457a2d4a2cafc90fc42d59c867139b23733b4734cc244deaf820bc255e`)
  records the imported upstream SDL commit
  `877399b2b2cf21e67554ed9046410f268ce1d1b2`.
- `sdl3.make` at the tag (1167 bytes, SHA-256
  `26d21f0d61eab554878cbd8179672cbcf7dc732feae8601043c08c8a0cfcd24f`)
  builds `SDL3/` with CMake and installs the result as
  `lib/$(1)/SDL3.dll` for each arch — the shipped DLLs in the MSI
  inventory (`docs/licences/MSI-INVENTORY-Q20.md`). It passes no
  licence-relevant `-D` options.

## Licence — zlib (SDL proper) AND hidapi OR-choice

- SDL proper: `SDL3/LICENSE.txt` at the tag (blob
  `23abb73f2b67d1f5b5b9b4d6c949654d525173bb`), vendored at
  `docs/licences/wine-mono-10.1.0/SDL3-LICENSE.txt` (884 bytes,
  SHA-256
  `97f35b302b361680ec1e891e95d2d52097bb95abff361434916d99dc1305f127`):
  the standard zlib grant ("provided 'as-is' ... Permission is granted
  to anyone to use this software for any purpose, including commercial
  applications, and to alter it and redistribute it freely", origin /
  altered-version / notice restrictions) → **zlib**.
- Bundled HIDAPI part: `SDL3/CMakeLists.txt` at the tag (130946 bytes,
  SHA-256
  `769a28660e0a31aba8e8a6d9ea26c156b8f5f239e400a9210550ab01ae3ae4e0`)
  defaults `dep_option(SDL_HIDAPI ... ON "NOT VISIONOS" OFF)` and
  `sdl3.make` does not disable it, so the Windows builds include the
  HIDAPI subsystem by upstream build definition (shipped-DLL symbols
  were not extracted this lane). `SDL3/src/hidapi/LICENSE.txt` at the
  tag (blob `e1676d4c42d6d58af863c64fbe02e88186f6cae3`), vendored at
  `docs/licences/wine-mono-10.1.0/SDL3-hidapi-LICENSE.txt` (530 bytes,
  SHA-256
  `7d3b087c34f35d4d538e3bcddd1ff8f66e92f9ef336881999482800ddf840913`):
  "HIDAPI can be used under one of three licenses" — GPL-3.0, a
  BSD-style licence, or the original HIDAPI licence, "at the
  discretion of the user of HIDAPI". No election is stated anywhere in
  the pinned tree, so none is claimed: the hidapi part is recorded
  **(GPL-3.0 OR BSD-style OR HIDAPI-original)** as offered. The
  BSD-style and original texts themselves
  (`LICENSE-bsd.txt` / `LICENSE-orig.txt` beside it) were not vendored
  this lane; that is a named remainder if an election is ever made.

So shipped `SDL3.dll` (both arches) = **SDL 3.2.10, zlib AND
(GPL-3.0 OR BSD-style OR HIDAPI-original for the bundled hidapi
part)**. This replaces the stale COPYING line naming SDL2 among
"zlib-licensed" FNA deps for this one DLL; COPYING itself is unchanged
upstream and remains stale for the rest.

## Remaining blockers after Q31

- wine-mono: native deps FAudio/FNA3D/FNAMF/libmono-btls-shared/
  PresentationNative_cor3/wpfgfx_cor3/wmwpfdwhelper (x86+x86_64)
  licence/version evidence, then combine into one SPDX expression.
  SDL3 is pinned above; SharpZipLib and LzxDecoder were pinned in Q27.
- wine-gecko x86+x86_64: per-DLL assortment for the other 14 DLLs +
  omni.ja/xpi/dictionary, unchanged (`lgpllibs.dll` pinned in Q27).

Device NOT TESTED; no build run.
