# Audit — Winlator v11.3.0

Generated 2026-12-30T13:27:04Z by `tools/audit_tree.py` (stdlib only, read-only scan, no network). Tree: `/home/hatch/workspace/dreamplay`.

Inventory scan only: archives were **not** unpacked, `only`/`or-later` scope was **not** determined, and no binary was mapped to an upstream component or corresponding source. Per `SBOM-template.md` this report alone does not satisfy the release SBOM rules.

## Measured totals

- Files: 147
- Total size: 343239083 bytes
- Binaries (.a, .apk, .dll, .exe, .msi, .so): 4
- Opaque archives (not unpacked): 19
- Licence/notice files: 1
- Submodules in .gitmodules: 3
- Red flags: 29

## File counts by extension

| Extension | Count |
|---|---:|
| `.icp` | 53 |
| `.h` | 49 |
| `.tzst` | 19 |
| `.txt` | 7 |
| `.c` | 6 |
| `.msi` | 4 |
| `(none)` | 2 |
| `.conf` | 2 |
| `.md` | 2 |
| `.png` | 1 |
| `.sh` | 1 |
| `.yml` | 1 |

## Binaries (SHA-256, size)

| Path | Bytes | SHA-256 |
|---|---:|---|
| `wine_addons/wine-gecko-2.47.4-x86.msi` | 55187968 | `26cecc47706b091908f7f814bddb074c61beb8063318e9efc5a7f789857793d6` |
| `wine_addons/wine-gecko-2.47.4-x86_64.msi` | 53898752 | `e590b7d988a32d6aa4cf1d8aa3aa3d33766fdd4cf4c89c2dcc2095ecb28d066f` |
| `wine_addons/wine-mono-10.1.0-x86.msi` | 85491712 | `c88c2431890bc32cacec8d7ea70e53a5ae4b95c8c55ca6e75ef8db0e4ccf1070` |
| `wine_addons/wine-mono-9.0.0-x86.msi` | 84583424 | `79f6c43100675566c112f4199b9ea7b944d338164b34bd91fa11b0b0a414e1c4` |

## Opaque archives (hashed, contents NOT audited)

| Path | Bytes | SHA-256 |
|---|---:|---|
| `installable_components/box64/box64-0.3.5.tzst` | 4089369 | `97f813d3f3b8aaf3ca1b8721db2bb5149a03171b1593b47d69862f03b4dd39c0` |
| `installable_components/box64/box64-0.3.7.tzst` | 4043205 | `2f78d547fac9d5c01a4d935c51c24a035d63236d0c739b44b59f2da2ae30de74` |
| `installable_components/box64/box64-0.4.5.tzst` | 4589488 | `ba9e8acb06b9d8a33b8c8fadda6b2790b313ee38659232b59c0752ae00209911` |
| `installable_components/dxvk/dxvk-0.96.tzst` | 1918701 | `d9131ce35b39d775fcac627c0a8093896091e99247be5354cf351e449fd7cbce` |
| `installable_components/dxvk/dxvk-1.4.2.tzst` | 2226685 | `14988a4be1581a1bf43571b164d619efbe927d9e15ad2174c256a2cff42a4311` |
| `installable_components/dxvk/dxvk-1.7.2.tzst` | 3235100 | `a5d72f5b108faf8476f76d8fedd790bf9cabe361bb26b44286fed62d86a31f00` |
| `installable_components/dxvk/dxvk-2.2.tzst` | 3795012 | `4fb3616bf9d2d89a42edf1045339b84a24e149fea5dc69635f6bc8cf7c0ad718` |
| `installable_components/dxvk/dxvk-2.3.1.tzst` | 3899860 | `0e1104e1ebf34c0fd4d8f5e7d016ff6abcd6a5c6379120e022e5388983e47423` |
| `installable_components/dxvk/dxvk-2.5.2.tzst` | 4448086 | `c311f79528456eb6e8be728ff8618c132e54f66eddffd43a86dfa46b030877ba` |
| `installable_components/dxvk/dxvk-2.6.1.tzst` | 4659590 | `29a198dbc4a9e58519d4942a3725850ed23ccac36ee92d73415d5c0528a3e4b8` |
| `installable_components/turnip/turnip-24.1.0.tzst` | 1790304 | `96989279ac6e440f1c2ae73dbf7bee05b754345fa45dee905822e2a5e97576a4` |
| `installable_components/turnip/turnip-25.0.0.tzst` | 2059924 | `4a57d0fe980b3685a0e36326de8bf9d30de86075fa4e934213b8b8cfde8f492e` |
| `installable_components/turnip/turnip-26.0.3.tzst` | 2427686 | `085e05496ccf5056249d96f59f51d1ec3521fe52106e7926ad08c00dbe75c9c1` |
| `installable_components/vkd3d/vkd3d-2.12.tzst` | 3649467 | `9929ee5a3347c927b6becf635761bf3c47227ad96c3e4048b0ad1573d054bf09` |
| `installable_components/vkd3d/vkd3d-2.14.1.tzst` | 4001811 | `3d37bc37845268238201a98b749a99fb6376575efd58f3530270998a95f3a5e2` |
| `installable_components/vkd3d/vkd3d-3.0b.tzst` | 3991584 | `37bc0549e4c6f7eb291391c4e2894cbdb6346e3d4c4db547fba8b0df77a2344b` |
| `installable_components/wined3d/wined3d-10.0.tzst` | 3509091 | `6b85af76c76ac11ca08fd96b4547eae3b4fbf11825a93f918fcd9b360b3bdb9e` |
| `installable_components/wined3d/wined3d-4.21.tzst` | 2081266 | `48f2479432faf7b92de35816e007cd5dc0592c4dd2a507872023b0925cf830f3` |
| `installable_components/wined3d/wined3d-7.8.tzst` | 2985074 | `7cef3d0d1c348a2b63fa4be8013d8905ddbe9e098528eda2a82e7c5811b5fbc7` |

## Licence / notice files

| Path | Identified (text only) | First line |
|---|---|---|
| `LICENSE` | LGPL-2.1 (text) | GNU LESSER GENERAL PUBLIC LICENSE |

## Submodules (.gitmodules)

| Name | Path | URL | Branch | Files present |
|---|---|---|---|---:|
| app | `app` | https://github.com/brunodev85/winlator-app | main | 0 |
| vortek | `vortek` | https://github.com/brunodev85/vortek | main | 0 |
| gladio | `gladio` | https://github.com/brunodev85/gladio | main | 0 |

## Red flags

1. UNKNOWN/UNMAPPED BINARY: wine_addons/wine-gecko-2.47.4-x86.msi (55187968 bytes) -- no licence file in its directory; component, licence scope and corresponding source NOT VERIFIED by this scan.
2. UNKNOWN/UNMAPPED BINARY: wine_addons/wine-gecko-2.47.4-x86_64.msi (53898752 bytes) -- no licence file in its directory; component, licence scope and corresponding source NOT VERIFIED by this scan.
3. UNKNOWN/UNMAPPED BINARY: wine_addons/wine-mono-10.1.0-x86.msi (85491712 bytes) -- no licence file in its directory; component, licence scope and corresponding source NOT VERIFIED by this scan.
4. UNKNOWN/UNMAPPED BINARY: wine_addons/wine-mono-9.0.0-x86.msi (84583424 bytes) -- no licence file in its directory; component, licence scope and corresponding source NOT VERIFIED by this scan.
5. OPAQUE ARCHIVE (contents not unpacked/audited): installable_components/box64/box64-0.3.5.tzst (4089369 bytes, sha256 97f813d3f3b8aaf3...) -- any binaries/licences inside are invisible to this scan.
6. OPAQUE ARCHIVE (contents not unpacked/audited): installable_components/box64/box64-0.3.7.tzst (4043205 bytes, sha256 2f78d547fac9d5c0...) -- any binaries/licences inside are invisible to this scan.
7. OPAQUE ARCHIVE (contents not unpacked/audited): installable_components/box64/box64-0.4.5.tzst (4589488 bytes, sha256 ba9e8acb06b9d8a3...) -- any binaries/licences inside are invisible to this scan.
8. OPAQUE ARCHIVE (contents not unpacked/audited): installable_components/dxvk/dxvk-0.96.tzst (1918701 bytes, sha256 d9131ce35b39d775...) -- any binaries/licences inside are invisible to this scan.
9. OPAQUE ARCHIVE (contents not unpacked/audited): installable_components/dxvk/dxvk-1.4.2.tzst (2226685 bytes, sha256 14988a4be1581a1b...) -- any binaries/licences inside are invisible to this scan.
10. OPAQUE ARCHIVE (contents not unpacked/audited): installable_components/dxvk/dxvk-1.7.2.tzst (3235100 bytes, sha256 a5d72f5b108faf84...) -- any binaries/licences inside are invisible to this scan.
11. OPAQUE ARCHIVE (contents not unpacked/audited): installable_components/dxvk/dxvk-2.2.tzst (3795012 bytes, sha256 4fb3616bf9d2d89a...) -- any binaries/licences inside are invisible to this scan.
12. OPAQUE ARCHIVE (contents not unpacked/audited): installable_components/dxvk/dxvk-2.3.1.tzst (3899860 bytes, sha256 0e1104e1ebf34c0f...) -- any binaries/licences inside are invisible to this scan.
13. OPAQUE ARCHIVE (contents not unpacked/audited): installable_components/dxvk/dxvk-2.5.2.tzst (4448086 bytes, sha256 c311f79528456eb6...) -- any binaries/licences inside are invisible to this scan.
14. OPAQUE ARCHIVE (contents not unpacked/audited): installable_components/dxvk/dxvk-2.6.1.tzst (4659590 bytes, sha256 29a198dbc4a9e585...) -- any binaries/licences inside are invisible to this scan.
15. OPAQUE ARCHIVE (contents not unpacked/audited): installable_components/turnip/turnip-24.1.0.tzst (1790304 bytes, sha256 96989279ac6e440f...) -- any binaries/licences inside are invisible to this scan.
16. OPAQUE ARCHIVE (contents not unpacked/audited): installable_components/turnip/turnip-25.0.0.tzst (2059924 bytes, sha256 4a57d0fe980b3685...) -- any binaries/licences inside are invisible to this scan.
17. OPAQUE ARCHIVE (contents not unpacked/audited): installable_components/turnip/turnip-26.0.3.tzst (2427686 bytes, sha256 085e05496ccf5056...) -- any binaries/licences inside are invisible to this scan.
18. OPAQUE ARCHIVE (contents not unpacked/audited): installable_components/vkd3d/vkd3d-2.12.tzst (3649467 bytes, sha256 9929ee5a3347c927...) -- any binaries/licences inside are invisible to this scan.
19. OPAQUE ARCHIVE (contents not unpacked/audited): installable_components/vkd3d/vkd3d-2.14.1.tzst (4001811 bytes, sha256 3d37bc3784526823...) -- any binaries/licences inside are invisible to this scan.
20. OPAQUE ARCHIVE (contents not unpacked/audited): installable_components/vkd3d/vkd3d-3.0b.tzst (3991584 bytes, sha256 37bc0549e4c6f7eb...) -- any binaries/licences inside are invisible to this scan.
21. OPAQUE ARCHIVE (contents not unpacked/audited): installable_components/wined3d/wined3d-10.0.tzst (3509091 bytes, sha256 6b85af76c76ac11c...) -- any binaries/licences inside are invisible to this scan.
22. OPAQUE ARCHIVE (contents not unpacked/audited): installable_components/wined3d/wined3d-4.21.tzst (2081266 bytes, sha256 48f2479432faf7b9...) -- any binaries/licences inside are invisible to this scan.
23. OPAQUE ARCHIVE (contents not unpacked/audited): installable_components/wined3d/wined3d-7.8.tzst (2985074 bytes, sha256 7cef3d0d1c348a2b...) -- any binaries/licences inside are invisible to this scan.
24. EMPTY/MISSING SUBMODULE: app at 'app' (https://github.com/brunodev85/winlator-app) -- not initialised in this tree; its code and licence are NOT AUDITED.
25. UNPINNED SUBMODULE: app tracks branch 'main'; no commit pin is recorded in the extracted tree (violates SBOM-template rule 2).
26. EMPTY/MISSING SUBMODULE: vortek at 'vortek' (https://github.com/brunodev85/vortek) -- not initialised in this tree; its code and licence are NOT AUDITED.
27. UNPINNED SUBMODULE: vortek tracks branch 'main'; no commit pin is recorded in the extracted tree (violates SBOM-template rule 2).
28. EMPTY/MISSING SUBMODULE: gladio at 'gladio' (https://github.com/brunodev85/gladio) -- not initialised in this tree; its code and licence are NOT AUDITED.
29. UNPINNED SUBMODULE: gladio tracks branch 'main'; no commit pin is recorded in the extracted tree (violates SBOM-template rule 2).

## Notices summary

Winlator v11.3.0 as extracted contains 1 licence/notice file(s) (LICENSE = LGPL-2.1 (text)), 4 inventoried binaries and 19 opaque archives, and declares 3 submodule(s). Every binary/archive above still needs a verified component entry (upstream, version/commit, exact SPDX expression incl. only/or-later, copyright, archived corresponding source) before any release.

## NOT TESTED

- Contents of opaque archives (not unpacked).
- only/or-later scope and per-file licence headers.
- Binary-to-component mapping and corresponding-source availability.
- Submodule contents where empty/uninitialised.
- Runtime behaviour, signatures, and reproducible build.
