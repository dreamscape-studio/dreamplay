#!/usr/bin/env python3
"""Structural wiring check for DreamPlay acceptance rescoring.

Uses ast-grep's Java AST (not regex), so imports mentioned in comments or
strings do not count as wiring. Reports which merged packages are imported
by the top-level product files; zero imports = the <=0.50 wiring cap binds.
"""
import argparse
import json
import os
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
PRODUCT_FILES = ["DreamPlayActivity.java", "DreamPlayStore.java",
                 "DeviceProbe.java", "Integrations.java",
                 "DreamPlayWiring.java"]
PACKAGES = ["compat2", "diag", "input", "stream", "mods"]
PREFIX = "com.dreamscape.dreamplay."


def imports_in(ast_grep, files):
    cmd = [ast_grep, "run", "-p", "import $X;", "--lang", "java",
           "--json=stream"] + files
    proc = subprocess.run(cmd, capture_output=True, text=True, timeout=120)
    if proc.returncode not in (0, 1):
        raise SystemExit(f"ast-grep failed rc={proc.returncode}: "
                         f"{proc.stderr[:500]}")
    found = []
    for line in proc.stdout.splitlines():
        if not line.strip():
            continue
        item = json.loads(line)
        name = item["metaVariables"]["single"]["X"]["text"]
        found.append({"file": os.path.basename(item["file"]),
                      "import": name})
    return found


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--repo", default=os.path.dirname(HERE),
                    help="repo root (default: parent of tools/)")
    ap.add_argument("--ast-grep", default=os.path.join(HERE, "bin",
                                                       "ast-grep"))
    ap.add_argument("--files", nargs="*", default=None,
                    help="explicit Java files (fixtures/tests)")
    args = ap.parse_args()
    if args.files:
        files = args.files
    else:
        base = os.path.join(
            args.repo, "app/app/src/main/java/com/dreamscape/dreamplay")
        files = [os.path.join(base, name) for name in PRODUCT_FILES]
    imports = imports_in(args.ast_grep, files)
    dreamscape = [i for i in imports if i["import"].startswith(PREFIX)]
    by_package = {}
    for pkg in PACKAGES + ["core"]:
        by_package[pkg] = sorted(
            i["import"] for i in dreamscape
            if i["import"].startswith(PREFIX + pkg + "."))
    linux_surface = [i for i in dreamscape
                     if i["import"].endswith(".LinuxSurfacePolicy")]
    unwired = [pkg for pkg in PACKAGES if not by_package[pkg]]
    result = {
        "product_files": [os.path.basename(f) for f in files],
        "total_imports": len(imports),
        "dreamscape_imports": len(dreamscape),
        "by_package": {k: len(v) for k, v in by_package.items()},
        "linux_surface_policy_imports": len(linux_surface),
        "unwired_packages": unwired,
        "wiring_cap_binds": bool(unwired) or not linux_surface,
    }
    print(json.dumps(result, indent=2, sort_keys=True))
    return 0


if __name__ == "__main__":
    sys.exit(main())
