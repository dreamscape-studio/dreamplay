# Q94 mono residual refinement — Code Project TLS snippet in btls thread_win.c: CPOL-1.02 NOT claimed, blocker narrowed (2026-12-31)

Method: re-examine the Q65 residual from the exact pins already
recorded in the SBOM (wine-mono 10.1.0, mono `c9082e42...`,
boringssl gitlink `2153da68...`). No licence grant is invented:
this slice does **not** resolve the residual and does **not**
upgrade any component — wine-mono stays `partial-not-verified`,
strict stays 13 (see `docs/SBOM-CLOSURE.md` §21). It pins down
exactly what the attributed snippet is, what of it can ship in
the mingw build, and why the obvious SPDX candidate must not
be claimed.

## What Q65 already established

- Shipped `libmono-btls-shared.dll` (x86 + x86_64) = MIT (mono
  btls wrapper) AND (OpenSSL AND SSLeay) AND ISC (BoringSSL),
  no upstream version number; Intel BSD-3-Clause part not
  compiled under `OPENSSL_NO_ASM=1`.
- `THIRD-PARTY-NOTICES.TXT` at `2153da68` (blob
  `069ac8f2ae45886927d7ce820b68d44b56d425db`, vendored at
  `docs/licences/wine-mono-10.1.0/BTLS-boringssl-THIRD-PARTY-NOTICES.TXT`,
  853 bytes, SHA-256
  `69edb92202628143b820436dfdc376358f24e8a3e5a83b0dc3f9e52cfe5de571`)
  attributes TLS-callback code in `crypto/thread_win.c` to
  Code Project, naming the article "Thread Local Storage -
  The C++ Way" (`codeproject.com/Articles/8113/...`), a
  reference commit `eec2ca7e76c04ca41ef5bfc875ee3b0374cb7a94`
  lines 138-148, and as its licence
  `https://www.codeproject.com/info/EULA.aspx` — no licence
  name or version.

## New evidence this lane

- **The attributed lines are comment-only.** `thread_win.c` at
  the notices' reference commit `eec2ca7e...` re-fetched this
  lane: 7622 bytes, SHA-256
  `2c37c86645a1f24a4532a4539dab54c074a32b8b4f30fe5d32fde9770f8bd00f`
  — byte-identical size/hash to the file Q65 measured at the
  `2153da68` pin, so the reference and the pin are the same
  file content. Lines 138-148 are entirely the
  "Thread Termination Callbacks … This magic is from
  http://www.codeproject.com/threads/tls.asp and it works for
  VC++ 7.0 and later" comment block. The functional technique
  follows at lines 149-191: MSVC `#pragma comment(linker,
  "/INCLUDE:_tls_used")` / `"/INCLUDE:p_thread_callback_boringssl"`
  (149-155), then the `.CRT$XLC` section placement of
  `p_thread_callback_boringssl` via `#pragma const_seg` /
  `#pragma data_seg` (173-191). The file header itself is
  Google ISC (Copyright 2015, Google Inc.).
- **That functional block is inert under the mingw build.**
  wine-mono builds btls with mingw (Q65 pin chain), not MSVC.
  Measured this lane with mingw GCC 13-win32, both
  `x86_64-w64-mingw32-gcc` and `i686-w64-mingw32-gcc`, on a
  minimal reproduction of the pragma block: both compilers
  emit `warning: ignoring '#pragma comment '` and
  `ignoring '#pragma const_seg '` (`-Wunknown-pragmas`), exit
  0, and the resulting objects contain **no `.CRT` section**
  (`objdump -h`). So in the shipped mingw DLLs the
  `/INCLUDE:` linker directives do not apply and the callback
  pointer is not placed in `.CRT$XLC` by these pragmas; at
  most an ordinary unreferenced pointer variable definition
  (`p_thread_callback_boringssl = thread_local_destructor`,
  external linkage, referenced nowhere else in the file)
  remains. Whether that variable survives into the shipped
  DLLs was not extracted (see NOT TESTED below) and is not
  claimed either way.
- **CPOL-1.02 must not be claimed.** An SPDX identifier exists
  (`CPOL-1.02`, Code Project Open License 1.02, published
  2008-04-15, licence page `codeproject.com/info/cpol10.aspx`),
  but nothing in the pin chain offers this snippet under it:
  the vendored notices cite `info/EULA.aspx`, a different
  page from the CPOL page, and name no licence or version;
  the in-file comment cites the older `threads/tls.asp`
  article form and VC++ 7.0-era technique, and no evidence
  was found this lane that the article's code was offered
  under CPOL (the article page itself returned no readable
  text to the fetch tool). Applying `CPOL-1.02` would invent
  a grant upstream does not state — the same failure mode as
  claiming Unicode-3.0 retroactively in Q82. It is therefore
  recorded as **not claimed**, explicitly, so a later lane
  does not "fix" the residual by guessing it.

## Refined residual

So the Q65 residual narrows from "Code Project TLS snippet,
exact SPDX not stated upstream" to: **an upstream-attributed
TLS-callback technique in `thread_win.c` (comment lines
138-148; MSVC pragma block 149-191 inert under the mingw
build, measured both arches) whose licence the vendored
notices give only as the Code Project EULA page with no name
or version; CPOL-1.02 exists but is not evidenced for this
article and is not claimed.** Closing it needs one of: the
article's own licence statement at a citable revision, an
upstream (mono/boringssl/dotnet) statement naming the exact
licence, or a shipped-DLL symbol/section extraction proving
nothing of the block survives the mingw link (which would
retire it as not-shipped, like the Intel part in Q65) — none
of which this lane had. Until then `libmono-btls-shared`
keeps its Q65 expression plus this named residual, and
wine-mono stays partial.

## Remaining blockers after Q94 (for SBOM missing-evidence)

- wine-mono residuals only: Code Project TLS snippet exact
  licence (Q65, refined above — CPOL-1.02 not claimed);
  static unwind/libstdc++ toolchain runtime in wpfgfx_cor3
  (Q68); then combine into one SPDX expression.
- wine-gecko x86+x86_64: per-DLL assortment for the other
  14 DLLs + omni.ja/xpi/dictionary, unchanged.

Device NOT TESTED; no wine-mono build run; shipped-DLL
symbols/sections were not extracted — the mingw pragma test
above is a minimal local reproduction with the system mingw
GCC, not the wine-mono toolchain, and pinning otherwise
rests on upstream build definitions + licence files at the
exact pins.
