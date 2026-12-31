# MSI inventory mapping — wine-mono 10.1.0 / wine-gecko 2.47.4 (Q20, 2026-12-31)

Method: parsed each shipped MSI's OLE streams locally (File table +
_StringPool/_StringData, column-major rows, MSI integer bias removed);
no extraction of payloads, no gate change. Canonical inventory hash =
SHA-256 of sorted `path<TAB>size` lines, LF-terminated.

## wine-mono-10.1.0-x86.msi

- 2920 files, 236092765 uncompressed bytes, inventory SHA-256
  `4bcba34ca648a6f98146cdd949aed409698c2c5a030a6a355dd7dc1e3deb8eeb`.
- Layout: `lib\mono` 2873, `lib\x86` 10, `lib\x86_64` 10, `etc\mono` 18,
  `support` 7, `bin` 2 (libmono x86+x86_64). Extensions: dll 2743, exe 63,
  targets 35, xml/config 20+20, rest data.
- NOT shipped (build-time only, removes COPYING ambiguities): no `jay`,
  no `vbnc.exe`, no `Compat.ICSharpCode.SharpZipLib`, no `mono.exe`.
  So BSD `mcs/jay` and mono-basic compiler LGPL-v2 do not enter the
  shipped expression via those binaries; `Microsoft.VisualBasic.dll`
  (mono-basic class libs, MIT X11) and `vbc.exe`/`VBCSCompiler.exe`
  (Roslyn, in mono tree) do ship.
- Shipped exception assemblies: `ICSharpCode.SharpZipLib.dll` x9
  (2.0/4.0/4.5*/4.6* -api dirs, 34304 bytes each) — GPL-with-linking-
  exception, version unstated in vendored README; `RabbitMQ.Client.dll`
  family x29 paths — mono LICENSE: dual Apache-2.0 OR MPL-1.1;
  `WineMono.FNA.dll` + `WineMono.FNA.NetStub.dll` — Ms-PL (+ MIT Mono.Xna
  parts, LzxDecoder dual Ms-PL/LGPL version unstated in FNA README);
  Presentation*/System.Windows.Forms* — wpf/winforms MIT (vendored,
  byte-identical LICENSE.TXT); `monodx.dll` x2 — monoDX MIT (vendored).
- Native deps shipped x86+x86_64: FAudio, FNA3D, FNAMF, SDL3,
  libmono-btls-shared, MonoPosixHelper, PresentationNative_cor3,
  wpfgfx_cor3, wmwpfdwhelper, monodx. COPYING names SDL2/zlib-era deps;
  shipped binary is SDL3.dll — COPYING is stale for this build, so
  FAudio/FNA3D/FNAMF/SDL3/btls/wpfgfx licence versions are NOT decided
  by vendored texts. This is the refined blocker.
- Mono core: vendored `submodules/mono-LICENSE` at pinned mono commit
  c9082e42: runtime+class libs MIT, some third-party BSD-3-Clause,
  runtime BSD parts (minizip etc.), SharpZipLib GPL+exception,
  RabbitMQ dual Apache-2.0/MPL-1.1, TimeZoneInfo.Android Apache-2.0
  (COPYING: not used in Wine Mono build).

## wine-gecko-2.47.4 x86 / x86_64

- 30 files each, identical name set; x86 109271809 bytes inventory
  SHA-256 `e43fb7e10a0bbf61e94832b92a111ff8fa2a6323b2e0c593668458cb30808d83`;
  x86_64 107957491 bytes, `f60f10809250df81fbc89d9cdfce4b0db01243c640d61776626daa4d13eb66ed`.
  Only DLL/omni.ja sizes differ by arch.

| file | x86 bytes | x86_64 bytes |
|---|---:|---:|
| AccessibleMarshal.dll | 98304 | 106496 |
| VERSION | 17 | 17 |
| browser!blocklist.xml | 232312 | 232312 |
| browser!chrome.manifest | 40 | 40 |
| browser!components!browsercomps.dll | 573440 | 552960 |
| browser!components!components.manifest | 34 | 34 |
| browser!extensions!{972ce4c6-7e08-4474-a285-3208198ce6fd}.xpi | 4867 | 4867 |
| browser!features!e10srollout@mozilla.org.xpi | 2217 | 2217 |
| browser!features!firefox@getpocket.com.xpi | 671042 | 671042 |
| browser!features!loop@mozilla.org.xpi | 1651318 | 1651318 |
| browser!omni.ja | 11997889 | 11997889 |
| defaults!pref!channel-prefs.js | 245 | 245 |
| dependentlibs.list | 42 | 42 |
| dictionaries!en-US.aff | 3074 | 3074 |
| dictionaries!en-US.dic | 576051 | 576051 |
| freebl3.dll | 482304 | 523264 |
| gmp-clearkey!0.1!clearkey.dll | 987136 | 978944 |
| gmp-clearkey!0.1!clearkey.info | 310 | 310 |
| lgpllibs.dll | 466944 | 430080 |
| libEGL.dll | 3436544 | 3305472 |
| libGLESv2.dll | 3665920 | 3510272 |
| mozavcodec.dll | 2002944 | 1929216 |
| mozavutil.dll | 421888 | 454656 |
| mozglue.dll | 978944 | 958464 |
| nss3.dll | 2412544 | 2576384 |
| nssckbi.dll | 519680 | 599552 |
| nssdbm3.dll | 194048 | 223744 |
| omni.ja | 5854335 | 5854321 |
| softokn3.dll | 271360 | 313856 |
| xul.dll | 71766016 | 70500352 |

Mapping notes: payload is 15 DLLs (xul, mozglue, nss3/freebl3/
softokn3/nssckbi/nssdbm3, libEGL/libGLESv2, mozavcodec/mozavutil,
lgpllibs, browsercomps, AccessibleMarshal, clearkey), 2 omni.ja,
4 xpi, dictionary aff/dic, manifests/blocklist. `lgpllibs.dll` shows
LGPL parts are segregated into a named DLL, but which LGPL version/
only-or-later, and the per-DLL split of the license.html assortment
(MPL-2.0 bulk vs ANGLE/NSS/ffmpeg/clearkey/dictionary terms), is not
decided by any vendored text — refined blocker for both arches.


Q27 addendum (2026-12-31): the version blockers above are pinned —
SharpZipLib GPL-2.0-or-later + linking exception, LzxDecoder
LGPL-2.1-only OR Ms-PL, `lgpllibs.dll` LGPL-2.1-or-later
(SoundTouch + libav FFT) AND MPL-2.0 factory. See
`docs/licences/Q27-SHARPZIPLIB-LZXDECODER-LGPLLIBS.md`. Inventory
numbers in this file are unchanged.

Q31 addendum (2026-12-31): shipped `SDL3.dll` (both arches) pinned —
SDL 3.2.10, zlib AND (GPL-3.0 OR BSD-style OR HIDAPI-original) for
the bundled hidapi part, no election claimed. See
`docs/licences/Q31-SDL3.md`. Inventory numbers unchanged; remaining
native deps FAudio/FNA3D/FNAMF/btls/wpfgfx etc. still undecided.

Q35 addendum (2026-12-31): shipped `FAudio.dll` + `FNA3D.dll`
(both arches) pinned — both 25.04, both zlib (FAudio bundled
stb/stb_vorbis MIT OR Unlicense, no election; FNA3D bundled
MojoShader gitlink `6c90330d...` zlib; FNA3D links SDL3 per
`ENABLE_SDL3=1`). See `docs/licences/Q35-FAUDIO-FNA3D.md`.
Inventory numbers unchanged; remaining native deps
FNAMF/btls/wpfgfx etc. still undecided.

Q39 addendum (2026-12-31): shipped `FNAMF.dll` (both arches)
pinned — MIT (`main.c`) AND LGPL-2.1-or-later (bundled Wine
`debug.c`/`debug.h`/`heap.h`), no upstream version number, pin
FNA `ff4b9c46...`; Media Foundation `tf_*` implementation, no
Theorafile/libtheora code in the DLL. See
`docs/licences/Q39-FNAMF.md`. Inventory numbers unchanged;
remaining native deps btls/wpfgfx etc. still undecided.

Q65 addendum (2026-12-31): shipped `libmono-btls-shared.dll`
(both arches) pinned — MIT (mono btls wrapper) AND (OpenSSL AND
SSLeay) AND ISC (BoringSSL gitlink `2153da68...`), no upstream
version number; Intel BSD-3-Clause part not compiled under
`OPENSSL_NO_ASM=1`; Code Project TLS snippet in `thread_win.c`
exact SPDX not stated upstream. See
`docs/licences/Q65-BTLS.md`. Inventory numbers unchanged;
remaining native deps wpfgfx etc. still undecided.

Q68 addendum (2026-12-31): shipped `PresentationNative_cor3.dll`
+ `wpfgfx_cor3.dll` (both arches) pinned — PresentationNative
MIT (wpf `796ed725...`, no version; Unicode 12.1.0 UCD-derived
`class_table.h` data licence not in-tree residual), wpfgfx
MIT AND LGPL-2.1-or-later Wine debug part (450 sources, 20/20
header sample; static unwind/libstdc++ unpinned residual);
wpf THIRD-PARTY-NOTICES vendored. See
`docs/licences/Q68-WPFGFX-PRESENTATIONNATIVE.md`. Inventory
numbers unchanged; remaining native dep wmwpfdwhelper etc.
still undecided.

Q82 addendum (2026-12-31): Unicode 12.1.0 UCD data licence
for PresentationNative `class_table.h` pinned
Unicode-DFS-2016 from 2019 unicode.org terms (text vendored
`docs/licences/wine-mono-10.1.0/Unicode-DFS-2016.txt`,
2272 bytes, SHA-256 `e3b81dc7...`; Unicode-3.0 not
retroactive). PresentationNative_cor3 = MIT AND
Unicode-DFS-2016. See `docs/licences/Q82-UNICODE-UCD.md`.
Inventory numbers unchanged; wine-mono residuals now Code
Project snippet, static unwind/libstdc++, WIDL dwrite.h.

Q91 addendum (2026-12-31): WIDL-generated `wine/dwrite.h`
(226912 bytes, SHA-256 `bdb79b99...`) licence pinned
LGPL-2.1-or-later — wpf `wine/` directory licence
`wine/LICENSE` (824 bytes, SHA-256 `f3ca909e...`, already
vendored as `FNAMF-wine-LICENSE`, commit `9a159034...`),
header imported with wmwpfdwhelper in commit
`fe2402c0...`, generating Wine `include/dwrite.idl` at
`wine-5.0` carries LGPL-2.1-or-later header.
wmwpfdwhelper = MIT AND LGPL-2.1-or-later. See
`docs/licences/Q91-WIDL-DWRITE.md`. Inventory numbers
unchanged; wine-mono residuals now Code Project snippet,
static unwind/libstdc++.

Q94 addendum (2026-12-31): Code Project TLS snippet residual
refined, not resolved — attributed `thread_win.c` lines
138-148 comment-only (7622 bytes, SHA-256 `2c37c866...`),
MSVC pragma block inert under mingw both arches (measured),
notices cite EULA page with no licence name/version,
CPOL-1.02 explicitly not claimed. See
`docs/licences/Q94-CODEPROJECT-TLS.md`. Inventory numbers
unchanged; wine-mono residuals now Code Project snippet
(refined), static unwind/libstdc++.

Q100 addendum (2026-12-31): Q68 static unwind/libstdc++
residual resolved — shipped `wpfgfx_cor3.dll` static runtime
is LLVM libc++/libc++abi/libunwind (llvm-mingw 20250417
pinned by `llvm.make` at the tag, LLVM 20.1.3),
Apache-2.0 WITH LLVM-exception, licence texts vendored
`docs/licences/wine-mono-10.1.0/LLVM-*-LICENSE.TXT`; no GNU
libstdc++ in the shipped DLLs (extraction measured both
arches). btls extraction: no `.CRT` section/symbol but
2 TLS callbacks per arch, Code Project residual confirmed
not retired. See `docs/licences/Q100-WPFGFX-LLVM-RUNTIME.md`.
Inventory numbers unchanged; wine-mono residual now Code
Project snippet only, then combine-expression.
