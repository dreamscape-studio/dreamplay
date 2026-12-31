# DreamPlay Acceptance Criteria — One Complete Release

DreamPlay ships as **one complete version, delivered once** — not stages,
not trials, not a beta with promised later phases. Internal build order is
allowed; partial delivery is not. Exclusions below are permanent scope
decisions (impossibility or risk), not deferred promises.

A criterion passes only with evidence: a real-device result, a test that has
failed once on a planted bug, measured numbers with their source, and review
by someone other than the executor. Anything not yet evidenced is
**NOT VERIFIED**, split into BLOCKED (named cause) vs NOT DONE YET (owner +
next step). Strength labels (unit / matrix / emulator / real-device /
NOT RUN) are never collapsed into "verified". No final percentage is
invented; progress is reported as criteria passed / failed / not run.

Reference device for the first gate: **OPPO A74 4G — Snapdragon 662 /
Adreno 610 / 6 GB RAM / Android 13**. Adreno 610 facts that bound every
promise: stock Qualcomm Vulkan 1.1 / OpenGL ES 3.2; realistic DX9/11 path is
WineD3D and DXVK-Sarek or DXVK legacy, with Turnip only after it is proven
on this device; current DXVK and DX12/VKD3D are outside the Adreno 610
promise. No project guarantees Windows JRE/Java/JNI support; Java is
NOT VERIFIED until the gate below passes.

## 1. Dino Storm gate (OPPO A74) — first, before any expansion claim

All of the following on the reference device, with the exact build that
would ship:

- [ ] 10 cold starts reach the login screen in at least 9, with no reinstall
      and no data wipe between starts.
- [ ] Login, enter world, movement, and basic combat for 30 continuous
      minutes with no crash and no freeze requiring killing the app.
- [ ] Performance at 960×540 or lower: median ≥ 20 FPS and 1% low ≥ 12 FPS.
      (Proposed acceptance threshold, not a result. If it cannot be met, the
      measured numbers are reported and the gate is failed, not redefined.)
- [ ] Touch controls, virtual keyboard/mouse, and audio all work in-game.
- [ ] Network drop and reconnect recover without restarting the container.
- [ ] Background/resume returns to the game; settings survive an app restart
      and a device restart.
- [ ] Memory, temperature, and battery measured over 30 minutes at 800×600,
      960×540, and 1280×720; Turnip compared against fallbacks and Box64
      Stability against Performance, with numbers recorded per configuration.
- [ ] The working configuration is captured as a signed, exportable known
      config; importing it on a clean install reproduces the result.

### Safe test procedure (no password handling)

1. The tester uses only their own legally owned game client/installer and
   their own account. No shared, borrowed, or test credentials from anyone
   else, and no account creation by automation.
2. **Nobody types, asks for, records, or transmits the tester's password.**
   If login is tested, the account owner types their own password
   themselves, directly into the game, with screen recording/screenshots
   paused. Automated and assisted test runs stop at the login screen; that
   still counts toward the 10-cold-starts criterion.
3. Screenshots, logs, and reports are checked before sharing for account
   names, tokens, paths, and IPs, and redacted. Logs are exported only by
   the tester, after inspection.
4. No bots, no automation of gameplay, no DRM/anti-cheat bypass or
   concealment, no modified client. If the game or its anti-cheat objects to
   the translation layer, the test stops and the objection is recorded as a
   result, not worked around.
5. Before the run: container snapshot/backup taken; battery ≥ 50% or on
   charger; free storage recorded; build version, component versions, and
   config hash recorded.
6. Stop conditions: unusual heat, rapid battery drain, any system thermal
   warning, repeated crashes, or account-security prompts from the game.
   Stopping is a recorded result, not a failure of the tester.
7. After the run: record starts attempted/passed, FPS median and 1% low,
   peak temperature, battery delta, memory, crashes with redacted logs, and
   the exact config. Claims are graded real-device only for what was
   actually run on the OPPO A74.

## 2. Windows compatibility

- [ ] A 32-bit installer, a DirectDraw title, a DX9 title, an OpenGL title,
      and a simple .NET/Mono application each run to actual use/gameplay
      using only built-in presets — no manual tweaking outside presets.
- [ ] A light DX11 title reaches real gameplay, not only a menu.
- [ ] DX12 is offered only on stronger devices and only counts with measured
      gameplay, never with a menu screenshot. It is outside the Adreno 610
      promise.
- [ ] Deleting one game never deletes another game's saves; container
      snapshot/restore works per game.

## 3. Linux

- [ ] A native ARM64 Linux application and a light Linux program/game run via
      proot/Box64/FEX as appropriate to the device tier.
- [ ] Game mode and program/desktop mode are clearly separated; Linux
      support is not claimed beyond what was device-tested.

## 4. Library, stores, saves

- [ ] Local import (EXE/folder/installer the user owns), GOG offline import,
      and gogdl flow work end to end.
- [ ] Epic via Legendary works only behind the explicit unofficial-helper
      warning, with the kill switch demonstrated.
- [ ] Steam shows the owned library via the official Web API with the user's
      own key; no key is embedded; no Steam Cloud, Amazon/Nile direct, or
      official-Epic claim is made anywhere in UI or docs.
- [ ] Save conflict produces two dated versions and an explicit user choice;
      silent overwrite is tested as a planted-bug failure case.
- [ ] No store password is ever requested or stored; tokens live only in
      Keystore-backed storage and are revocable in one tap.

## 5. Smart setup and diagnostics

- [ ] A signed compatibility profile is verified before parsing; a tampered
      or unsigned profile is rejected (planted-bug test).
- [ ] Device/GPU fingerprinting selects engine, graphics backend, and
      resolution; a short self-test runs; diagnosis from Wine/DXVK logs and
      thermal/battery state produces one comprehensible fix suggestion.
- [ ] Instant rollback to the last known-good configuration works after a
      deliberately broken profile/component update.
- [ ] Export/import of a known config reproduces the result on a clean
      install, with secrets stripped and that fact stated.

## 6. Controls, measurement, accessibility

- [ ] Per-game touch layout, gamepad, virtual keyboard/mouse, remapping, and
      control profiles work on the reference device.
- [ ] Optional HUD shows FPS/frametime/temperature/battery with negligible
      measured overhead; resolution/FPS reduction is suggested before thermal
      throttling.
- [ ] TalkBack and Switch Access cover menus and settings; touch targets
      ≥ 48dp; gesture alternatives exist. (The game surface itself is not
      claimed readable.)

## 7. Mods and plugins

- [ ] Mod staging is reversible, data-only by default, never touches original
      game files, and declares conflicts/load order; purge restores vanilla.
- [ ] A mod containing executables/DLLs/scripts is blocked by default and
      requires the explicit untrusted-code warning.
- [ ] A WASM plugin runs in an isolated process with deny-by-default
      capabilities, time/memory limits, no undeclared network/file access
      (planted-bug test), and instant revocation.

## 8. Streaming and sync

- [ ] Moonlight pairing requires a short-lived PIN on LAN/VPN; unpaired
      devices receive nothing; paired devices are revocable; emergency
      input-stop works.
- [ ] Sync uploads ciphertext only (verified by inspecting server-side
      contents); conflicts are explicit; recovery-key flow is documented and
      tested; key loss behaviour is stated before first sync.
- [ ] No GeForce NOW/Xbox integration, no UPnP, no DreamPlay server.

## 9. Devices, components, updates

- [ ] Weak/strong device profiles are selected from detected GPU/Vulkan/
      memory/thermal capability; Adreno, Mali, and Xclipse (stock Vulkan
      only) paths each have a tested fallback.
- [ ] Turnip/PanVK packages are signed with hashes and SBOM entries; a
      crashing driver package falls back automatically to stock/previous.
- [ ] A failed component update rolls back automatically; malicious rollback
      to a vulnerable version is rejected; signed recovery rollback works.
- [ ] Every downloadable component verifies signature + hash before loading.

## 10. Security, privacy, supply chain

- [ ] `THREAT-MODEL.md` controls each have a failing-when-removed test or a
      named BLOCKED/NOT DONE YET entry; "Wine is not a sandbox" wording is
      present in-product.
- [ ] No analytics/tracking/ads SDKs in the APK (verified by scan); logs
      redacted; developer mode is local-only with exporters off.
- [ ] Complete SPDX + CycloneDX SBOM, `THIRD_PARTY_NOTICES.md`, `LICENSES/`,
      and archived corresponding source for the exact release; automated
      gate blocks release on any binary without SBOM entry, ambiguous
      licence, proprietary component, or unpinned submodule.
- [ ] Reproducible build demonstrated, or the exact gap published and
      reproducibility not claimed for that part. SLSA level claimed only as
      evidenced.
- [ ] English UI throughout, Simple/Pro progressive disclosure, every screen
      screenshot-reviewed before being shown as done.

## 11. Permanently out of scope (not deferred)

Nile/Amazon direct integration; Steam Cloud direct; official Epic/EOS path
for other developers' saves; Steam ARM64 as a foundation; UserLAnd code;
GeForce NOW/Xbox integration; Sentry/tracking; alternative Xclipse driver;
closed-source code; DRM/anti-cheat bypass; pirated games; executing
community scripts/DLLs by default; stored store passwords; default
analytics; package-name impersonation tricks.

## 12. Explicitly NOT VERIFIED until evidenced

Dino Storm gameplay and all performance/thermal/battery numbers on the OPPO
A74; Turnip on Adreno 610 specifically; Thermal Headroom and StrongBox on
the reference device; Chicory and Moonlight performance on the A74;
`only`/`or-later` scopes and community-config licences; ProtonDB data
freshness; Epic launcher permission; PanVK on specific Mali devices;
GameActivity merge with Winlator. None of these may be claimed in UI, docs,
or release notes before a real build and real-device evidence exist.
