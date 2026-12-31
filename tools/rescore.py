#!/usr/bin/env python3
"""Mechanical half of a DreamPlay acceptance rescore.

Judgement stays human: sub-scores are supplied in a JSON file under the
frozen AM2/JJ12 rubric. Everything mechanical is recomputed here so a
rescore cannot drift by arithmetic or stale pins: bullet percentages,
total, acceptance box count, git pins, wiring cap (ast-grep), and SBOM
component/licence counts. The percentage is never printed without the
fully-met bullet count beside it.
"""
import argparse
import json
import os
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from wiring_check import imports_in, PACKAGES, PREFIX, PRODUCT_FILES  # noqa: E402
from wiring_gate import parse_tree, build_graph, reachable  # noqa: E402


def git(repo, *args):
    return subprocess.run(["git", "-C", repo] + list(args),
                          capture_output=True, text=True,
                          timeout=60).stdout.strip()



def wiring_reachable(repo):
    """Package -> wired? Reachable from Activity AND used from outside.

    Direct-import counting went stale when wiring moved behind the
    DreamPlayWiring composition root; reachability is the cap test.
    """
    root = os.path.join(repo, "app/app/src/main/java/com/dreamscape")
    classes = parse_tree(root)
    edges, _import_only = build_graph(classes)
    entry = "com.dreamscape.dreamplay.DreamPlayActivity"
    reach = reachable(edges, [entry]) if entry in classes else set()
    out = {}
    for pkg in PACKAGES:
        fq_pkg = PREFIX + pkg
        members = {c for c in classes if classes[c]["package"] == fq_pkg}
        used = members & reach
        external = {src for src in reach
                    if classes[src]["package"] != fq_pkg
                    for dst in edges.get(src, ()) if dst in members}
        out[pkg] = bool(used and external)
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--repo", default=os.path.dirname(HERE),
                    help="repo root (default: parent of tools/)")
    ap.add_argument("--subscores", default=os.path.join(
        HERE, "subscores-am2.json"))
    ap.add_argument("--ast-grep", default=os.path.join(HERE, "bin",
                                                       "ast-grep"))
    args = ap.parse_args()
    data = json.load(open(args.subscores))
    bullets = []
    for bullet in data["bullets"]:
        scores = bullet["subscores"]
        pct = 100.0 * sum(scores) / len(scores)
        bullets.append({"name": bullet["name"], "subscores": scores,
                        "percent": round(pct, 1)})
    total = sum(b["percent"] for b in bullets) / len(bullets)
    fully = sum(1 for b in bullets if b["percent"] >= 100.0)
    acceptance = open(os.path.join(
        args.repo, "docs/ACCEPTANCE.md"), encoding="utf-8").read()
    boxes_open = acceptance.count("- [ ]")
    boxes_done = acceptance.count("- [x]") + acceptance.count("- [X]")
    base = os.path.join(
        args.repo, "app/app/src/main/java/com/dreamscape/dreamplay")
    imports = imports_in(args.ast_grep,
                         [os.path.join(base, n) for n in PRODUCT_FILES])
    wired = {pkg: sum(1 for i in imports
                      if i["import"].startswith(PREFIX + pkg + "."))
             for pkg in PACKAGES}
    reach_wired = wiring_reachable(args.repo)
    sbom_path = os.path.join(args.repo,
                             "docs/sbom-dreamplay-1.2.0.cdx.json")
    sbom = json.load(open(sbom_path))
    statuses = {}
    for comp in sbom.get("components", []):
        props = {p["name"]: p["value"] for p in comp.get("properties", [])}
        status = props.get("dreamplay:licence-status", "missing")
        statuses[status] = statuses.get(status, 0) + 1
    result = {
        "rubric": data["rubric"],
        "parent_head": git(args.repo, "rev-parse", "--short", "HEAD"),
        "app_head": git(os.path.join(args.repo, "app"),
                        "rev-parse", "--short", "HEAD"),
        "bullets": bullets,
        "acceptance_percent": round(total, 1),
        "bullets_fully_met": f"{fully}/{len(bullets)}",
        "acceptance_boxes": {"done": boxes_done, "open": boxes_open},
        "wiring_imports_by_package": wired,
        "wiring_reachable_by_package": reach_wired,
        "wiring_cap_binds": not all(reach_wired.values()),
        "sbom_components": len(sbom.get("components", [])),
        "sbom_licence_statuses": statuses,
        "device": "NOT TESTED",
    }
    print(json.dumps(result, indent=2, sort_keys=True))
    return 0


if __name__ == "__main__":
    sys.exit(main())
