# Q65 mono native-dep pin — libmono-btls-shared MIT AND (OpenSSL AND SSLeay) AND ISC, no version number (2026-12-31)

Method: pin chain from the exact wine-mono tag already recorded in
the SBOM (`wine-mono-10.1.0`, tag object `6b762029...`, commit
`6315586d79e0ad7381ecd8f96b12ab736e2bdc1d`; `COPYING` there
byte-identical to vendored, SHA-256 `16c16ab3...`, the Q31 anchor).
`mono.make` at the tag (blob
`845c95b03dcb5adb4376587d94a2263caaa788ff`, 14563 bytes, SHA-256
`caa9c013...`), included by `GNUmakefile` line 152, has a BTLS
section in its per-arch template (x86 and x86_64): it configures
`mono/mono/btls` with CMake `-DOPENSSL_NO_ASM=1
-DBTLS_ROOT=mono/external/boringssl -DBUILD_SHARED_LIBS=1` and
installs the result as `lib/$(arch)/libmono-btls-shared.dll` — the
shipped DLL in the MSI inventory
(`docs/licences/MSI-INVENTORY-Q20.md`). Mono is pinned in the tag
tree at `c9082e42bd6a32eb7cd791ecc3c4e3ee39c6aae9` (already in the
SBOM); at that commit `external/boringssl` is gitlink
`2153da68cbe3a3afe5416b4373edc7a64146da13` (`.gitmodules` URL
`https://gitlab.winehq.org/mono/boringssl.git`, branch `mono`;
commit dated 2025-04-11, "CMakeLists: Fix build on cmake 4.0.").
That gitlink is not present in the `mono/boringssl` GitHub mirror
(fetch by SHA there fails "not our ref"); it was read from the
WineHQ GitLab repo named in `.gitmodules`. All files below were
read at those exact pins. No component is upgraded: wine-mono
stays `partial-not-verified`, strict stays 13 (see
`docs/SBOM-CLOSURE.md` §16).

## libmono-btls-shared (shipped x86 + x86_64)

Build definition: `mono/mono/btls/CMakeLists.txt` at `c9082e42`
(blob `12cf13c7f77d910706bac5167b071dcce62ea9d4`, 3162 bytes,
SHA-256 `db92ef62...`) builds one shared library
`mono-btls-shared` from the 34 `mono/btls/btls-*.c/.h` wrapper
sources plus `${BORINGSSL_OBJECTS}`, after
`add_subdirectory(${BTLS_ROOT} boringssl)` with
`BUILD_SHARED_LIBS OFF` for that subdirectory — so BoringSSL
objects are linked statically into this DLL, not shipped as a
separate library. On Win32 it links only `wsock32`/`ws2_32`.
BoringSSL's top-level `CMakeLists.txt` at `2153da68` (9605 bytes,
SHA-256 `29cdd35a...`) sets `BORINGSSL_OBJECTS` to the
`crypto-objects` + `ssl-objects` object libraries only;
`decrepit`/`tool`/`fuzz`/tests are behind
`ENABLE_DECREPIT`/`ENABLE_TOOL`/`FUZZ`/`ENABLE_TESTS`, none of
which `mono.make` sets, and `third_party/` contains only the
android-cmake toolchain files (build-time, not compiled).

- Mono wrapper part — **MIT**: the 33 `btls-*.c/.h` files other
  than `btls-time64.c` carry only a Xamarin copyright line
  (2015/2016, Martin Baulig) with no per-file licence grant, so
  their licence rests on the mono tree licence already vendored
  (`docs/licences/wine-mono-10.1.0/submodules/mono-LICENSE`:
  "the runtime and its class libraries are licensed under the
  terms of the MIT license"; `mono/btls` is runtime code).
  `btls-time64.c` (blob
  `941682b3c7b8afa2a454a0e211dd49e8a2a77c42`) carries its own MIT
  grant in its header (copyright 2007-2008 Michael G Schwern,
  derived from Paul Sheer's `pivotal_gmtime_r.c`).
- BoringSSL part — **(OpenSSL AND SSLeay) AND ISC**: `LICENSE` at
  `2153da68` (blob `a25996f7202450900287f565f995a85e290822b2`),
  vendored at
  `docs/licences/wine-mono-10.1.0/BTLS-boringssl-LICENSE`
  (9287 bytes, SHA-256
  `2404801e55fe82c3b5b258c5328facbc25c823f07e7ef3fbd69160c888b02288`),
  states BoringSSL is a fork of OpenSSL: large parts fall under
  OpenSSL licensing, where "both the conditions of the OpenSSL
  License and the original SSLeay license apply" (dual, both
  apply — SPDX `OpenSSL AND SSLeay`, not an OR choice), and
  completely new files have a Google copyright and an ISC licence
  (SPDX `ISC`; e.g. `crypto/thread_win.c` header at the pin).
- Intel part — **not shipped in this build**: `LICENSE` also
  reproduces an Intel BSD-3-Clause-style grant, but at the pin
  the only files carrying an Intel Corporation copyright under
  `crypto/`/`ssl/`/`include/`/`decrepit/` are
  `crypto/bn/asm/rsaz-avx2.pl` and `crypto/bn/asm/rsaz-x86_64.pl`
  (perlasm generators). `mono.make` passes `-DOPENSSL_NO_ASM=1`,
  which makes the `perlasm()` CMake function a no-op and sets
  `ARCH=generic`, so no Intel-licensed code is compiled into
  this DLL and BSD-3-Clause is not claimed for it.
- Code Project snippet — **exact SPDX not stated upstream, not
  claimed**: `THIRD-PARTY-NOTICES.TXT` at `2153da68` (blob
  `069ac8f2ae45886927d7ce820b68d44b56d425db`), vendored at
  `docs/licences/wine-mono-10.1.0/BTLS-boringssl-THIRD-PARTY-NOTICES.TXT`
  (853 bytes, SHA-256
  `69edb92202628143b820436dfdc376358f24e8a3e5a83b0dc3f9e52cfe5de571`),
  attributes the TLS-callback code in `crypto/thread_win.c`
  (lines 138-148 in the referenced older commit; the same
  "magic is from codeproject.com/threads/tls.asp" block is in
  `thread_win.c` at the pin, 7622 bytes, SHA-256 `2c37c866...`)
  to Code Project under its EULA, without naming a licence
  version. `thread_win.c` is in the unconditional
  `crypto-objects` source list and its body is guarded by
  `OPENSSL_WINDOWS && !OPENSSL_NO_THREADS`, both of which hold
  for the mingw Win32 build (`mono.make` defines neither
  `OPENSSL_NO_THREADS` nor a disabling flag), so that snippet
  ships. Its file header is Google ISC, but the notices file
  adds the Code Project attribution on top; no SPDX expression
  for that snippet is stated upstream, so none is claimed here.
  This is a residual sub-blocker for a single exact expression
  for the whole DLL, recorded rather than papered over.
- Version: **none stated upstream**. BoringSSL has no release
  version number; `include/openssl/base.h` at the pin defines
  only the compatibility macro `OPENSSL_VERSION_NUMBER
  0x10002000` and `BORINGSSL_API_VERSION 1`. The pin is the
  boringssl gitlink `2153da68...` inside mono `c9082e42...`
  inside wine-mono 10.1.0 — that, not an invented version
  number, is the version evidence.

So shipped `libmono-btls-shared.dll` (both arches) =
**libmono-btls-shared at mono `c9082e42...` + boringssl
`2153da68...` (no upstream version number), MIT (mono btls
wrapper incl. btls-time64.c) AND (OpenSSL AND SSLeay) AND ISC
(BoringSSL), Intel BSD-3-Clause part not compiled under
OPENSSL_NO_ASM=1, plus a Code Project TLS snippet in
thread_win.c whose exact SPDX upstream does not state.**

## Remaining blockers after Q65

- wine-mono: native deps PresentationNative_cor3/wpfgfx_cor3/
  wmwpfdwhelper (x86+x86_64) licence/version evidence, the
  Code Project snippet exact-SPDX question above, then combine
  into one SPDX expression. SharpZipLib/LzxDecoder pinned Q27;
  SDL3 pinned Q31; FAudio/FNA3D pinned Q35; FNAMF pinned Q39;
  btls pinned above.
- wine-gecko x86+x86_64: per-DLL assortment for the other 14 DLLs +
  omni.ja/xpi/dictionary, unchanged (`lgpllibs.dll` pinned Q27).

Device NOT TESTED; no build run; shipped-DLL symbols/exports were
not extracted — pinning rests on upstream build definitions +
licence headers/files at the exact pins.
