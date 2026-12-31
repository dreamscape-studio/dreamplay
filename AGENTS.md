# DreamPlay — agent instructions

- One complete version, English UI, navy-gold. No stages/trials to Nero.
- Phase cycle: A merge+wiring+build+test+measure together, then B production.
  Cap 12 lanes; heavy jobs one at a time (RAM budget).
- Acceptance: `python3 tools/rescore.py` — report percent beside bullets
  fully met and boxes; never invent a percentage. Device NOT TESTED
  until Nero's phone test at the end.
- Wiring gate: `python3 tools/wiring_gate.py --root
  app/app/src/main/java/com/dreamscape --entry
  com.dreamscape.dreamplay.DreamPlayActivity` with required packages
  compat2/diag/input/stream/mods. A composition root nobody calls fails.
- Build: `cd app && ./gradlew assembleDebug` (cache on, 2 workers).
- No closed code, no DRM/anti-cheat bypass, no pirated games, no
  publishing/accounts/spending without Nero. Store sign-in is per-user.
- Lane finding: lane index FTS, never recursive grep over staging.
