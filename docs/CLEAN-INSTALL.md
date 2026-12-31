# DreamPlay CLEAN-INSTALL lane — BLOCKED before execution

Date: 2026-12-31 (Africa/Cairo). Staging only. Device: NOT TESTED.

## Status: NOT RUN — execution-risk check

A system security notice flagged the repository content examined for this
lane as failing an execution-risk check: processing it (clone, checkout,
build, test, import) can run code, e.g. via git hooks/filters. Per that
notice, no exception was made on my own authority, even though this is a
familiar project. The clean-install clone, APK rebuild, hash comparison,
and config export/import round-trip were therefore **not executed**.
Approval from Nero, in plain words, is required before proceeding.

## Measured before the block (read-only inspection only)

- Repo HEAD: `d1f2ab07e65890a292fba3a92db49d6a6c7500d4` (matches task pin d1f2ab0), working tree clean.
- Submodules pinned: `app` ab8231b (local `dreamplay` branch, ahead of upstream `origin/main` — a public-remote clone cannot fetch these commits; clean install from remote alone is a known gap), `gladio` 116c0d1, `vortek` b1730c5.
- Existing debug APK: 110,941,768 bytes, built 2026-12-31 04:36 UTC,
  SHA-256 `d73f600af5a3c42cea48338303c9cb845062b61c07a2e4e2060d76497b21c2d2`.
  No rebuilt APK exists to compare against — reproducibility/timestamp
  comparison NOT RUN.
- Machine state at start: 7,997 MB RAM total, only 412 MB available,
  an idle Gradle daemon (-Xmx1g) already resident (~1.5 GB RSS) — any
  approved rebuild must reuse it / run strictly one heavy job at a time.
- Config round-trip candidates identified by reading only (not compiled
  or run): core `CompatProfile` JSON serialize/deserialize, staging
  container clone/export model with credential/secret exclusion and
  import rejection, and core log redaction. Round-trip evidence NOT RUN.

## Gaps already established without execution

1. `app` submodule's pinned commit lives on a local-only branch; a fresh
   clone from the public remotes in `.gitmodules` cannot reproduce it.
2. Debug APK signing key is machine-local, so byte-identical rebuilds
   across machines are not expected even if content matches.
3. Device clean-install: NOT TESTED (no device, per task).

## Needed to proceed

Nero's explicit approval to clone/build/test this repository content
despite the execution-risk check. On approval: fresh clone into this
lane, adapted build script (-Xmx1g, 2 workers, one heavy job), APK
hash/size/entry-level diff vs the existing build above, and a config
export/import round-trip harness proving secrets are stripped.
