# Q105 mono residual gap proof — Code Project TLS snippet exact licence NOT found, CPOL-1.02 still NOT claimed (2026-12-31)

Method: licence-first web search for the article's own licence
statement or an upstream (mono/boringssl/dotnet) exact-licence
statement — the two closing routes Q94/Q100 left open
(`docs/licences/Q94-CODEPROJECT-TLS.md`,
`docs/licences/Q100-WPFGFX-LLVM-RUNTIME.md`). No grant is
invented and no component is upgraded: wine-mono stays
`partial-not-verified`, strict stays 13 (see
`docs/SBOM-CLOSURE.md` §23). This lane proves the gap exactly
instead of leaving it as "not searched hard enough": the one
licence pointer upstream gives is, by CodeProject's own terms,
incapable of naming a licence, and the article page itself is
gone from the live web.

## What was already pinned (Q65/Q94/Q100, unchanged)

- Vendored `THIRD-PARTY-NOTICES.TXT` (boringssl gitlink
  `2153da68...`, 853 bytes, SHA-256 `69edb922...`) attributes
  `crypto/thread_win.c` lines 138-148 to the Code Project
  article "Thread Local Storage - The C++ Way"
  (`https://www.codeproject.com/Articles/8113/Thread-Local-Storage-The-C-Way`,
  reference commit `eec2ca7e...`) and gives as its licence
  only `https://www.codeproject.com/info/EULA.aspx` — no
  licence name or version.
- Attributed lines are comment-only; the functional MSVC
  pragma block (149-191) is inert under mingw (measured both
  arches, Q94); shipped-DLL extraction found no `.CRT`
  section/symbol but 2 PE TLS callbacks per arch, so the
  retire-by-extraction route is not satisfied (Q100).

## New evidence this lane

- **The EULA pointer cannot identify a licence — by
  CodeProject's own terms.** The CodeProject Terms of Service
  (mirror of `java.codeproject.com/info/TermsOfUse.aspx`,
  fetched this lane) state that a code contributor is "asked
  to select your preferred End User License Agreement (EULA)
  from a menu we provide, or to insert your own EULA"; that
  "Not all Contributors make their intellectual property
  available on the same license terms"; that CodeProject
  provided "several templates of EULA's that we prefer
  Contributors select from, but, Contributors are free to
  state their own terms"; and (§8) "Not all Code is governed
  by the same EULA, please review the applicable EULA before
  using any Software downloaded." So `info/EULA.aspx` was a
  generic mechanism page, not a licence: citing it, as the
  vendored notices do, records that *some* contributor-chosen
  EULA applied without saying which one. No exact SPDX can
  be derived from it, in either direction.
  Source: https://mathesis.myscaleloft.com/api/proxy?url=http%3A%2F%2Fjava.codeproject.com%2Finfo%2FTermsOfUse.aspx&mode=page
- **The article and EULA pages are gone from the live web.**
  Fetching both URLs from the vendored notices this lane
  (2026-12-31) returned only a parked-domain placeholder
  ("Copyright © 1999-2026 GoDaddy, LLC"). Corroborating:
  CodeProject switched to read-only in October 2024, was
  acquired by D2 Emerge LLC in November 2024, and
  codeproject.com went offline in March 2026; the Wayback
  Machine preserves much of the content.
  Sources: https://en.wikipedia.org/wiki/CodeProject
  (article/EULA URLs as in the vendored notices above).
- **No archived copy of article 8113 was found.** A
  `site:web.archive.org codeproject.com Articles 8113`
  search returned no snapshot of this article (only an
  unrelated archived article), and title/ID searches
  (`"Thread Local Storage - The C++ Way" CPOL`,
  `"Articles/8113" license OR CPOL OR EULA`, author/date
  query) returned no page stating this article's licence,
  author, or date. Those are NOT FOUND results, recorded
  as such — not proof no snapshot exists anywhere.
- **CPOL-1.02 remains unclaimable, now with the reason
  sharpened.** CPOL 1.02 was published 2008-04-15 (SPDX
  `CPOL-1.02`, licence page `codeproject.com/info/cpol10.aspx`
  — a different page from the `info/EULA.aspx` the notices
  cite). "Most articles and sources are released under the
  Code Project Open License (CPOL), although the license can
  be configured by the user" — most-plus-configurable is
  exactly what cannot be applied to one specific article
  whose contributor-selected EULA is unrecorded, especially
  one whose in-file citation is the older
  `threads/tls.asp` / VC++ 7.0-era form. Claiming CPOL-1.02
  would invent the grant.
  Sources: http://en.wikipedia.org/wiki/Code_Project_Open_License
  https://en.wikipedia.org/wiki/CodeProject
  https://spdx.org/licenses/preview/CPOL-1.02.html#licenseText
- **No upstream exact-licence statement found.** Searches
  over mono/boringssl/dotnet notices and the snippet's other
  known citers found only technique citations with no
  Code Project licence attribution: Chromium
  `base/threading/thread_local_storage_win.cc` (BSD-style
  file header, "magic is from
  http://www.codeproject.com/threads/tls.asp"), Rust
  `thread_local.rs` and RocksDB `thread_local.cc` (cite
  article 8113 as a reference only), and current BoringSSL
  `thread_win.c` copies (Google ISC header, same comment,
  no licence addition). Contrast, not proof: Unity's
  third-party notices name a *different* Code Project
  component explicitly as CPOL-1.02 — when CPOL is the
  licence, notices in this ecosystem say so; the vendored
  mono notices for this snippet do not.
  Sources: https://chromium.googlesource.com/chromium/src/+/127.0.6533.119/base/threading/thread_local_storage_win.cc
  https://fuchsia.googlesource.com/third_party/rust/+/593db005d4dbce2ff72009c1ba03477b031b2c0f/src/libstd/sys/windows/thread_local.rs
  http://hex.pm/packages/etls/1.2.0/files/c_src/deps/boringssl/crypto/thread_win.c

## Exact gap, restated

The snippet's licence is a contributor-selected Code Project
EULA whose identity upstream (mono/boringssl notices, in-file
comment) never recorded, whose article page is offline and
parked, and for which no archived licence statement or
upstream exact-licence statement was found in the searches
above. Closing it now needs one of: an archived capture of
article 8113 showing its licence field, the article author
stating the licence, an upstream statement naming it, or a
shipped-DLL proof that nothing of the block survives the
mingw link (Q100 extraction did not satisfy that). Until
then `libmono-btls-shared` keeps its Q65 expression plus
this named residual, CPOL-1.02 explicitly not claimed, and
wine-mono stays partial. This is a documentation gap about
a comment-attributed, mingw-inert technique — not a finding
that the shipped DLLs infringe anything.

## Remaining blockers after Q105 (for SBOM missing-evidence)

- wine-mono: Code Project TLS snippet exact licence
  (Q65/Q94/Q100/Q105 — gap proved exact above); then combine
  into one SPDX expression.
- wine-gecko x86+x86_64: per-DLL assortment for the other
  14 DLLs + omni.ja/xpi/dictionary, unchanged.

Device NOT TESTED; no wine-mono build run; web sources
searched/fetched 2026-12-31 as cited above (one proxied
EULA-page fetch failed upstream 502 and was not retried;
the live EULA URL itself returned the parked placeholder).
