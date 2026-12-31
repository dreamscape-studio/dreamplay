# GitHub CI snapshot

This repository is a UTF-8 source snapshot of DreamPlay (parent tree at
`2d868ed`, app tree at `0fc570c`) pushed through the Muse GitHub connector,
which cannot push binary files or gitlinks. Therefore:

- `app/` is vendored as regular files, not a submodule. Its local branch
  could not be pushed as `dreamplay-app` (connector cannot create repos).
- Binary assets (204 files) are listed with SHA-256 in
  `tools/ci/binary-manifest.json` and restored in CI by
  `tools/ci/restore-binaries.sh` from pinned upstream commits
  (winlator `30aafbd`, winlator-app `a030f55`).
- 165 binaries are byte-identical to upstream and hash-verified in CI.
- 15 launcher icons travel as base64 text under `tools/ci/icons/`.
- 19 binaries differ from upstream (rebuilt jniLibs, gladio/vortek/rootfs
  patches archives): CI uses the upstream version and reports the hash
  difference. CI APKs are therefore build/test evidence, NOT release builds.
- 5 binaries are new (box64 asset, TimGM6mb soundfont, 3 doc images):
  box64 falls back to the installable component, TimGM6mb comes from the
  Debian `timgm6mb-soundfont` package, doc images are skipped in CI.
- No release is published from this snapshot. Release builds remain local
  until provenance/SBOM gates close.
