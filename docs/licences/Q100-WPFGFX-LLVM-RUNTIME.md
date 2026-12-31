# Q100 mono residual pin — wpfgfx_cor3 static runtime is LLVM libc++/libc++abi/libunwind, Apache-2.0 WITH LLVM-exception (2026-12-31)

Method: resolve the Q68 residual ("static `-lunwind` +
`-static-libstdc++` toolchain runtime unpinned") from the exact
wine-mono pin already recorded, plus extraction of the shipped
DLLs from the shipped MSI. No GNU libstdc++/libgcc is claimed —
the evidence shows there is none in the shipped DLLs. wine-mono
stays `partial-not-verified`: the Code Project TLS residual
(Q65/Q94) and the final combine-expression remain (see
`docs/SBOM-CLOSURE.md` §22).

## Toolchain pin chain (exact pins)

- wine-mono tag `wine-mono-10.1.0`, commit
  `6315586d79e0ad7381ecd8f96b12ab736e2bdc1d` (the Q31/Q65/Q68
  anchor; re-cloned this lane, HEAD identical).
- `llvm.make` at the tag (blob
  `8a7690723b3cfb711fb16fb7ff3d6458d6950069`, 1409 bytes,
  SHA-256 `5c79cb46d756f828d9c5e4ec0ee27362624f4c4294e94fdc11e4949063552abe`)
  pins the default toolchain:
  `FETCH_LLVM_MINGW_VERSION=20250417`,
  archive `llvm-mingw-20250417-ucrt-ubuntu-22.04-x86_64.tar.xz`
  fetched from `github.com/mstorsjo/llvm-mingw` releases, used
  automatically unless the builder overrides `MINGW_x86` /
  `MINGW_x86_64` / `LLVM_MINGW_PATH`.
- `wpf.make` line 18 builds the shipped netcore wpfgfx with
  `LLVM_MINGW_ENV` (PATH = the fetched llvm-mingw `bin`), while
  other native deps use plain `MINGW_ENV`. `wpf.make` blob
  `b59b7c14...`, 19113 bytes, SHA-256 `4b1d9f44...` — identical
  to Q68's measurement.
- llvm-mingw tag `20250417` = commit
  `c608b57a2e8d040fc418327c3a0ca0e9daf9fd8f`. Its
  `build-llvm.sh` (blob `3964cfe9...`, SHA-256 `34ef0889...`)
  pins `LLVM_VERSION=llvmorg-20.1.3`; `build-mingw-w64.sh`
  pins mingw-w64 `c67e9a7ab6d4551c65f7d81dccbd8826e4b5ad78`.
- `wrappers/mingw32-common.cfg` (68 bytes, SHA-256
  `0924577c...`) sets for every target:
  `-rtlib=compiler-rt`, `-unwindlib=libunwind`,
  `-stdlib=libc++`, `-fuse-ld=lld`. So the WpfGfx Makefile's
  `-static-libstdc++` does **not** select GNU libstdc++ in this
  toolchain: measured this lane with the system clang
  (`-target x86_64-w64-mingw32 -stdlib=libc++ -static-libstdc++
  -###`, driver-mode g++), the link line becomes
  `-Bstatic -lc++ -Bdynamic` — i.e. static **libc++**. (Local
  clang is newer than 20.1.3; this measures flag semantics,
  not the shipped build.)
- `build-libcxx.sh` (blob `77c867d2...`, SHA-256 `d17569ca...`)
  builds `LLVM_ENABLE_RUNTIMES="libunwind;libcxxabi;libcxx"`
  static + shared, `LIBCXX_ENABLE_STATIC_ABI_LIBRARY=TRUE`,
  `LIBCXXABI_USE_LLVM_UNWINDER=ON`, compiler-rt based. The
  Makefile's explicit `-Wl,-Bstatic -Wl,-lunwind -Wl,-Bdynamic`
  therefore links static LLVM libunwind.

## Shipped-DLL extraction (closes the override caveat)

The default-toolchain pin alone would leave "did the MSI builder
override it?" open. Extracted this lane from the shipped
`wine_addons/wine-mono-10.1.0-x86.msi` (embedded MSZIP cab,
2920 files, 236092765 uncompressed bytes — identical to the Q20
inventory totals, validating the extraction):

| DLL | bytes | SHA-256 |
|---|---:|---|
| `lib/x86/wpfgfx_cor3.dll` | 6339072 | `30ffe705bdf81a0d7f5578babfb5981a0d96556415a0ab3a84688a17737d2382` |
| `lib/x86_64/wpfgfx_cor3.dll` | 6429184 | `b83c92c201e83e4f17177b324e1949001cd4f85e4a371e3ffbc0ef254e77ec20` |
| `lib/x86/libmono-btls-shared.dll` | 1283072 | `0f8186b80760c75fd13f1ffd767f4138bf22219497dafbb561e17994179d57dd` |
| `lib/x86_64/libmono-btls-shared.dll` | 1469440 | `d31ead3e84a50105c1ab0344759320ddddc7f99a088cd0dbe522a462a7b5257d` |

wpfgfx_cor3, both arches, measured:

- **No runtime DLL imports**: import table is the Q68 Win32 set
  plus `api-ms-win-crt-*` (UCRT, matching the `-ucrt-`
  toolchain variant); no `libc++.dll`, `libunwind.dll`,
  `libstdc++-6.dll`, or `libgcc*.dll` — the C++ runtime is
  static, as the Makefile flags say.
- **LLVM libunwind inside**: `libunwind:` debug strings
  (74 occurrences x86, 44 x86_64), e.g.
  `libunwind: unwind_phase1(ex_obj=%p): __unw_step() reached
  bottom` (x86) and `__libunwind_seh_personality() calling
  LanguageHandler` (x86_64) — LLVM libunwind internals, not
  GNU libgcc.
- **libc++abi inside**: the string `libc++abi: ` in both
  arches; `__cxa_` (3) and `_Unwind_` (12) symbols present.
- **No GNU runtime markers**: `libstdc++` 0, `__cxx11` 0,
  `__gcc_personality` 0, `__gxx_personality` 0, `libgcc` 0 in
  both arches.
- PDB path `/builds/mono/wine-mono/wine-mono-10.1.0/build/
  wpfgfx-netcore-<arch>/wpfgfx_cor3.pdb` confirms these are the
  netcore build of the pinned tag.

So the shipped static runtime is the pinned llvm-mingw one,
not an override: **static LLVM libc++ + libc++abi + libunwind
(llvm-mingw 20250417, LLVM 20.1.3)**. compiler-rt builtins
(`-rtlib=compiler-rt`) may also be statically present; same
licence expression below, not separately measured in the DLL.

## Licence

LLVM 20.1.3 (`llvmorg-20.1.3` = commit
`923a5c4f83d2b3675bb88e9fe441daeaa4d69488`): `libcxx`,
`libcxxabi`, `libunwind`, and `compiler-rt` `LICENSE.TXT` each
state "The LLVM Project is under the Apache License v2.0 with
LLVM Exceptions", with a legacy dual-licence note (University
of Illinois BSD-like / MIT) for the named library. SPDX:
**Apache-2.0 WITH LLVM-exception**. Vendored byte-identical:

- `docs/licences/wine-mono-10.1.0/LLVM-libcxx-LICENSE.TXT`
  (16703 bytes, SHA-256 `539dd7ae...`, blob `e159d283...`)
- `docs/licences/wine-mono-10.1.0/LLVM-libcxxabi-LICENSE.TXT`
  (16706 bytes, SHA-256 `e2b35be4...`, blob `b75c0441...`)
- `docs/licences/wine-mono-10.1.0/LLVM-libunwind-LICENSE.TXT`
  (16706 bytes, SHA-256 `b5efebca...`, blob `1e312062...`)

(compiler-rt `LICENSE.TXT` 16708 bytes, SHA-256 `1a8f1058...`,
blob `5a79a1b9...`, identical text except the library name;
not vendored.) The three vendored texts differ from each other
only in the legacy-note library name (diff measured).

Boundary, unchanged from Q68: mingw-w64 CRT/UCRT import-library
parts statically linked by any mingw build are not pinned by
this slice, consistent with prior native-dep slices not
pinning toolchain CRT. This pin covers the explicit static
runtime Q68 named.

So shipped `wpfgfx_cor3.dll` (both arches) =
**MIT AND LGPL-2.1-or-later (Q68) AND Apache-2.0 WITH
LLVM-exception (static LLVM libc++/libc++abi/libunwind,
llvm-mingw 20250417 / LLVM 20.1.3, Q100).** The Q68
unwind/libstdc++ residual is resolved; there is no GNU
libstdc++ in the shipped DLLs.

## btls extraction — Code Project block confirmed, not retired

Same extraction, `libmono-btls-shared.dll` both arches: no
`.CRT` section and no `p_thread_callback` /
`thread_local_destructor` strings (stripped), consistent with
Q94's inert-pragma measurement — but the PE TLS directory
**does** carry a callback array with 2 entries in both arches
(x86 `0x100f7a00`, `0x100f7a80`; x86_64 `0x18010dc20`,
`0x18010dca0`), presumably mingw CRT TLS init/termination
callbacks. Without symbols this extraction cannot prove none
of the callback machinery derives from the attributed block,
so the Q94 retire-by-extraction route is **not** satisfied by
section/symbol absence alone. The Code Project residual stays
exactly as Q94 left it: CPOL-1.02 not claimed, closing needs
the article's own licence statement or an upstream
exact-licence statement.

## Remaining blockers after Q100 (for SBOM missing-evidence)

- wine-mono: Code Project TLS snippet exact licence
  (Q65/Q94, extraction-confirmed above, not retired); then
  combine into one SPDX expression. Static unwind/libstdc++
  residual resolved above.
- wine-gecko x86+x86_64: per-DLL assortment for the other
  14 DLLs + omni.ja/xpi/dictionary, unchanged.

Device NOT TESTED; no wine-mono build run; shipped-DLL
extraction is from the MSI already in-tree, hashes above.
