# DreamPlay K — competitor merge (23 competitors, best-of)

Source studies: `COMPETITORS-EXPLORATION.md` + `GAMENATIVE-EXPLORATION.md`
(2026-12-30): 23 competitors, 83 code candidates + 12 conditional,
163 ideas, 128 excluded. Nero approved processing/building/running
Winlator despite the execution check, completing the legendary build,
then GitHub after gates. No publishing before gates, no accounts/spend,
no closed code, analytics, membership, package-name tricks, or
protection bypass.

## Licence method

Every candidate below was audited against the exploration record. Where
per-file `only`/`or-later` scope is NOT VERIFIED (GameNative app files
mostly carry no header — treated GPL-3.0; Ludashi GPL-3.0; Bionic/Cmod/
Mali MIT-apparent with Winlator-origin conflict; Bannerlator/WinHub
GPL-3.0 web-read only; Orion GPL-3.0), **no competitor code was copied**:
the merge is original DreamPlay code implementing the idea, so no
copyleft notice is owed for these files and nothing closed enters.
WineDirect upstream is explicitly LGPL-2.1-or-later, but its native
driver is not vendored here — only the selection policy. GameHub is
closed: UX lessons only. SteamDB filedetect origin is MIT, but our
rules are written from scratch in `FileDetect.java`.

## Merged candidates

| Candidate | Source (pin) | Licence verdict | Implementation | Planted tests |
|---|---|---|---|---|
| Java launcher protection + workingDir + `A:` verify | GameNative v1.4.2 `5e5103b` | GPL-3.0 practical, per-file NOT VERIFIED → original code | `core/LaunchGuard.java` | small launcher not demoted; absolute-path workingDir; A: mismatch blocked |
| filedetect | GameNative v1.4.2; SteamDB origin MIT | original rules, no rule file copied | `core/FileDetect.java` | Java→OldJava32; anti-cheat blocks optimize |
| Session analyzer | GameNative v1.4.2 | original code, local-only, no upload | `core/SessionAnalyzer.java` | crash/playable verdicts; redaction |
| Local mods + FOMOD choices + journal/rollback | GameNative v1.4.2 (Nexus part excluded) | original code over `Mods` data-only rules | `core/LocalModJournal.java` | conflict named; rollback; invalid choice refused |
| HTML5/WebView runtime policy | GameNative v1.4.2 | original code; telemetry/fingerprint excluded | `core/Html5Runtime.java` | classify; remote entry refused |
| powercontrol/autotuning | GameNative v1.4.2 (Samsung SDK excluded) | original code | `core/PowerControl.java` | heat lowers; never above preset; critical floor |
| X++ / DisplayX policy | Ludashi `cf86c563` GPL-3.0; Bionic `da12b7a0` MIT-apparent | policy only, native not vendored | `core/DisplayPath.java` | refused on A74, X11 kept |
| WineDirect policy (strong only) | DirectGames v0.8.3 `3b69031a` | LGPL-2.1-or-later upstream; native not vendored | `core/DisplayPath.java`, `RuntimeCatalog` | refused on A74 |
| Log Manager + Save Manager (legit only) | WinlatorMali 1.2.1 `dfcdd4ae` MIT-apparent | original code; pirate paths excluded | `core/LogSaveManager.java` | CODEX path excluded from backup; redacted export |
| Community config diff + surgical merge | Bannerlator 3.4.1 `0078e6c2`, WinHub 2.0 `b43fa80e`, Mali | GPL-3.0/MIT-apparent → original code; signed-only, no voter UUID | `core/CommunityConfig.java` | allowlist; unsigned refused; pinned kept; undo |
| Game Doctor (diagnose+fix+undo) | WinHub 2.0 | original code over `Diagnostics` | `core/GameDoctor.java` | JNI fix; undo round-trip |
| Signed runtime catalog | Orion (10 runtimes, SHA-256); GameNative manifest lesson | original code; hash+licence mandatory | `core/RuntimeCatalog.java` | unhashed/NOASSERTION refused; A74 gets Sarek only |
| GameHub UX (rating, 3 presets, tabs, sidebar) | GameHub closed | UX only; privacy/tracking/permissions rejected | `core/LibraryUx.java` | anti-cheat BLOCKED; Java PLAYABLE untested |

## Not merged / excluded (unchanged)

Closed components (`libredirect.so`, steambootstrap, kgslshim, store
host helpers, QNN/QAIRT, Samsung Performance SDK, Lossless.dll),
analytics (PostHog), membership/RevenueCat/Gold, affiliate
recommendations, package-name tricks, Goldberg/crack save paths,
anti-cheat bypass promises, unsigned configs/manifests, modern
Proton/DXVK defaults on Adreno 610, Nexus account automation,
Steam Cloud direct / Epic official path.

## NOT TESTED

Everything device-facing: Dino Storm/Java on OPPO A74, X++/DisplayX/
WineDirect native paths, powercontrol thermals, HTML5 WebView on
device, session analyzer against real sessions. Core logic is covered
by `CompetitorTests` (planted rejections included); device gates remain
before any release or GitHub publishing.
