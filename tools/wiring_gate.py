#!/usr/bin/env python3
"""Reachability wiring gate for DreamPlay (original, stdlib only).

Import-only checks can be gamed by an unused import. This gate builds a
class-reference graph from Java sources (imports + simple-name usages
outside comments/strings), then BFS from declared entrypoints
(Activity/Application/composition root). A merged package passes only if
at least one of its classes is reachable AND actually referenced
(not merely imported) from a reachable class outside the package.
Exit 1 if any required package is unwired: fail-closed.

PERF FIX (lane-bbbbbbb27, staging): build_graph tokenizes each distinct
file body once and intersects the token set with known simple names,
instead of running one regex search per (class x simple-name) pair over
the whole body -- that was O(classes^2 x body) and hung on whole-root
trees. Verdict semantics unchanged: a simple name (\\w+ by construction)
matches r"\\b<name>\\b" in the import-stripped body iff it is one of the
body's \\w+ tokens. Package membership test uses a set instead of a list.
"""
import argparse, json, os, re, sys
from collections import defaultdict, deque

def strip_noise(src):
    src = re.sub(r"/\*.*?\*/", " ", src, flags=re.S)
    src = re.sub(r"//[^\n]*", " ", src)
    src = re.sub(r'"(?:\\.|[^"\\])*"', '""', src)
    src = re.sub(r"'(?:\\.|[^'\\])'", "''", src)
    return src

def parse_tree(root):
    classes = {}   # fqcn -> {file, package, imports, body}
    for dirpath, _, files in os.walk(root):
        for f in sorted(files):
            if not f.endswith(".java"):
                continue
            path = os.path.join(dirpath, f)
            src = strip_noise(open(path, encoding="utf-8").read())
            pkg_m = re.search(r"^\s*package\s+([\w.]+)\s*;", src, re.M)
            pkg = pkg_m.group(1) if pkg_m else ""
            imports = re.findall(r"^\s*import\s+(?:static\s+)?([\w.]+)\s*;", src, re.M)
            for m in re.finditer(r"\b(?:class|interface|enum|record)\s+(\w+)", src):
                fqcn = f"{pkg}.{m.group(1)}" if pkg else m.group(1)
                if fqcn not in classes:  # first top-level type wins per file set
                    classes[fqcn] = {"file": path, "package": pkg,
                                     "imports": imports, "body": src}
    return classes

def build_graph(classes):
    by_simple = defaultdict(list)
    for fqcn in classes:
        by_simple[fqcn.rsplit(".", 1)[-1]].append(fqcn)
    edges = defaultdict(set)       # fqcn -> referenced fqcns (usage, not import)
    import_only = defaultdict(set)
    token_cache = {}               # body -> frozenset of \w+ tokens (imports stripped)
    for fqcn, info in classes.items():
        tokens = token_cache.get(info["body"])
        if tokens is None:
            body = re.sub(r"^\s*import\s+[\w.]+\s*;", " ", info["body"], flags=re.M)
            tokens = frozenset(re.findall(r"\w+", body))
            token_cache[info["body"]] = tokens
        imported = {i.rsplit(".", 1)[-1]: i for i in info["imports"]}
        for simple in tokens:
            targets = by_simple.get(simple)
            if not targets:
                continue
            for t in targets:
                if t == fqcn:
                    continue
                # Resolve: same package, or explicit import, else ambiguous
                if classes[t]["package"] == info["package"] or imported.get(simple) == t:
                    edges[fqcn].add(t)
        for imp in info["imports"]:
            if imp in classes and imp not in edges[fqcn]:
                import_only[fqcn].add(imp)
    return edges, import_only

def reachable(edges, entries):
    seen, q = set(entries), deque(entries)
    while q:
        cur = q.popleft()
        for nxt in edges.get(cur, ()):
            if nxt not in seen:
                seen.add(nxt); q.append(nxt)
    return seen

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", required=True, help="Java source root")
    ap.add_argument("--entry", action="append", required=True,
                    help="entrypoint fqcn (repeatable)")
    ap.add_argument("--require-package", action="append", default=[],
                    help="package that must be reachable+used (repeatable)")
    args = ap.parse_args()
    classes = parse_tree(args.root)
    edges, import_only = build_graph(classes)
    missing_entries = [e for e in args.entry if e not in classes]
    reach = reachable(edges, [e for e in args.entry if e in classes])
    members_by_pkg = defaultdict(list)
    for c in classes:
        members_by_pkg[classes[c]["package"]].append(c)
    packages = {}
    for pkg in args.require_package:
        members = members_by_pkg.get(pkg, [])
        member_set = set(members)
        used = sorted(c for c in members if c in reach)
        # used-from-outside: a reachable class in another package references it
        external = sorted({src for src in reach
                           if classes[src]["package"] != pkg
                           for dst in edges.get(src, ()) if dst in member_set})
        packages[pkg] = {"classes": len(members), "reachable": used,
                         "referenced_from": external,
                         "wired": bool(used and external)}
    unwired = [p for p, v in packages.items() if not v["wired"]]
    result = {"classes": len(classes), "entries": args.entry,
              "missing_entries": missing_entries,
              "reachable_classes": len(reach),
              "import_only_edges": sum(len(v) for v in import_only.values()),
              "packages": packages, "unwired_packages": unwired,
              "verdict": "PASS" if not unwired and not missing_entries else "FAIL"}
    print(json.dumps(result, indent=2, sort_keys=True))
    return 0 if result["verdict"] == "PASS" else 1

if __name__ == "__main__":
    sys.exit(main())
