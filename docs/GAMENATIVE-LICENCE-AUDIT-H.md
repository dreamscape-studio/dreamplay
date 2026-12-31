# DreamPlay H — GameNative licence audit & integration (text report only)

Base: `GAMENATIVE-EXPLORATION.md`, GameNative v1.4.2 @ `5e5103b`.
No local GameNative tree/APK was inspected or processed (execution-safety
hold, awaiting Nero's explicit approval). Sources: that report + official
public README/THIRD_PARTY_NOTICES/release notes. No code was copied:
every shipped behaviour below is an original reimplementation, because
per-file `only`/`or-later` scope for the app code is NOT VERIFIED.
Excluded by construction: closed components, analytics/tracking,
membership/payment, Anti-Cheat mode, every protection bypass.
Note: v1.4.2 release notes say libredirect was removed for performance;
it stays excluded regardless, and its presence at the pin is NOT VERIFIED.

## 12 code areas

| # | Area | Licence audit | Verdict | Implemented (original) / test |
|---|---|---|---|---|
| 1 | BestConfigService | App GPL-3.0, only/or-later per file NOT VERIFIED; server data licence NOT VERIFIED; anti-cheat configs inside | Original reimplementation; anti-cheat rejected | `resolve_known_config`: signed+hash verified, GPU correction, missing components — PASS |
| 2 | CommunityConfigService/browser | Same GPL-3.0 scope gap; community data licence NOT VERIFIED; unsigned trust model | Original; signed-only | `community_search`, `config_diff` compare-before-apply — PASS |
| 3 | ContainerConfigTransfer | Same GPL-3.0 scope gap | Original | Whitelist validator + export/import; forbidden keys rejected — PASS |
| 4 | BaseAppScreen lifecycle | Same GPL-3.0 scope gap; Compose deps Apache-2.0 (not taken) | Original contract | `SourceLifecycle` state machine; excluded sources rejected — PASS |
| 5 | CustomGameScanner + sidecar | Same GPL-3.0 scope gap; SteamGridDB terms/user key | Original; `.dreamplay.json` sidecar | `scan_custom_game`, `artwork_choice` local fallback — PASS |
| 6 | ManifestComponentHelper/Repository | Same GPL-3.0 scope gap; each payload own licence; closed helpers in payload set | Original signed/hash manifest; payloads gated per component | `verify_component`, `MirrorHealth`, `upgrade_plan` — PASS |
| 7 | ContainerUtils GPU defaults | Same GPL-3.0 scope gap; GPU facts not copyrightable expression | Original | `gpu_profile`: Adreno 6xx → DXVK 1.11.1-sarek, XServer, no LSFG/modern — PASS |
| 8 | In-game control editor + per-game profiles | Same GPL-3.0 scope gap; Kenney icons CC0 (candidate, none bundled) | Original logic; CC0 icons only with notice later | `InputProfile` auto-create/edit-in-game/auto-hide — PASS |
| 9 | GNAudio | LGPL-2.1-or-later proven in notices (master; v1.4.2 pin NOT VERIFIED); alsa-lib headers LGPL-2.1-or-later | Code candidate only after pin + source archive + hash + build + device measurement; NOT bundled | `audio_choice` gate: PulseAudio until measured — PASS |
| 10 | gamescope patches + libgamenative_drm | gamescope BSD-2-Clause core; libgamenative_drm GPL-3.0-or-later proven in notices; XWayland MIT | Candidate, strong devices only, after pin/source; NOT bundled | `display_gate` — PASS |
| 11 | LSFG pipeline | Pipeline GPL-3.0-or-later; Lossless.dll proprietary (user file); lsfg-vk licence changed MIT→GPL-3.0 | Excluded on Adreno 610; strong-device candidate only, never the DLL; NOT bundled | `display_gate` refuses on 6xx — PASS |
| 12 | Store services | Maxima GPL-3.0 (only/or-later NOT VERIFIED), Uplay MIT, but proprietary helpers (steamhost/eahost/rgschost/ubihost) + store terms NOT VERIFIED | Code excluded now; policy only. EA/Ubisoft/Rockstar conditional on terms check | `EXCLUDED_SOURCES` enforced in lifecycle — PASS |

## 14 ideas (all original)

| # | Idea | Implemented | Test |
|---|---|---|---|
| 1 | Compatibility badge on cover | `compat_badge` | PASS |
| 2 | Nightly broken list from opt-in local reports | `broken_list` (nothing leaves device) | PASS |
| 3 | Per-game fix log, marked launch steps | `FixLog` | PASS |
| 4 | Local save backup + deferred upload | `SaveSync` | PASS |
| 5 | Per-container upgrade, revert, skip running | `upgrade_plan` | PASS |
| 6 | Thin prefix rebuild preserving user.reg | `prefix_rebuild_plan` | PASS |
| 7 | Shared FEX/shader cache with caps | `cache_key`, `cache_within_cap` | PASS |
| 8 | Shooter Mode relative mouse | `InputProfile.relative_mouse` | PASS |
| 9 | Keyboard lifts input box | `keyboard_lift` | PASS |
| 10 | Installer wizard A:/D:, working dir, exe check | `installer_plan` | PASS |
| 11 | Java/JNI pre-launch detector + exception reader | `java_preset`, `jni_diagnosis` | PASS |
| 12 | CDN fallback/probe/cooldown | `MirrorHealth` | PASS |
| 13 | stable/prerelease channels, saves never broken | `channel_update_allowed` | PASS |
| 14 | Artwork via optional user key, full local fallback | `artwork_choice` | PASS |

## 10 exclusions (enforced, not just listed)

1. libredirect.so and every closed-source shim — excluded; validator rejects the key.
2. libsteambootstrap.so + steamhost/eahost/rgschost/ubihost — excluded.
3. libkgslshim.so + package/identity tricks — excluded.
4. Qualcomm QNN/Hexagon + Samsung Performance SDK — excluded.
5. PostHog always-on analytics — excluded; telemetry key rejected.
6. Optimize/AI-help/early-build membership + boot recommendations — excluded; membership/payment keys rejected.
7. Anti-Cheat mode + any account-risk/protection bypass — excluded; key rejected, test covers it.
8. Amazon/Nile direct, Steam Cloud direct, Epic official path — excluded in `EXCLUDED_SOURCES`.
9. Modern Proton/DXVK/VKD3D defaults on Adreno 610 — corrected in `gpu_profile`/`resolve_known_config`.
10. Unsigned community configs + unsigned manifest — rejected by signature/hash checks.

## SBOM / notices

No GameNative code or binary is bundled, so no GameNative component enters
the shipped SBOM. `sbom-gamenative-h.cdx.json` records the three code
candidates (GNAudio, libgamenative_drm, LSFG pipeline) as
`candidate-not-bundled` with licence + blockers; `NOTICES-FRAGMENT.md` is
the text to merge into `docs/THIRD_PARTY_NOTICES.md` on integration.

## Integration blocker

Staging lives outside `dreamplay-repo`: an execution-safety check on the
repo inspection result forbids running Git/build/tests inside it or opening
its content in an editor without Nero's explicit approval. Path G files
(`docs/TECHNIQUES-12.md`, `docs/sbom-techniques.cdx.json`, `DREAMPLAY.md`,
`docs/THIRD_PARTY_NOTICES.md`) were also left untouched. On approval:
port `dreamplay_gamenative.py` to the Java core (1:1 logic), translate the
14 tests, merge notices/SBOM fragment, commit locally on `dreamplay`, no push.

## NOT TESTED / NOT VERIFIED

- GameNative build/run, APK, local tree: NOT RUN (safety hold).
- Per-file only/or-later, full v1.4.2 SBOM, libredirect presence at pin: NOT VERIFIED.
- GNAudio/gamescope/LSFG performance on Adreno 610: NOT TESTED.
- EA/Ubisoft/Rockstar terms for our use: NOT VERIFIED.
- Java/JNI root cause on OPPO A74: NOT VERIFIED (detector built, device log pending).
