#!/usr/bin/env python3
"""Planted tests: rescore wiring cap must bind on fake wiring."""
import os, sys, tempfile
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from rescore import wiring_reachable

def tree(tmp, activity_body):
    base = os.path.join(tmp, "app/app/src/main/java/com/dreamscape/dreamplay")
    for pkg in ["compat2", "diag", "input", "stream", "mods"]:
        os.makedirs(os.path.join(base, pkg))
        name = pkg.capitalize() + "Thing"
        with open(os.path.join(base, pkg, name + ".java"), "w") as f:
            f.write(f"package com.dreamscape.dreamplay.{pkg};\n"
                    f"public class {name} {{ public static int go() {{ return 1; }} }}\n")
    with open(os.path.join(base, "DreamPlayActivity.java"), "w") as f:
        f.write("package com.dreamscape.dreamplay;\n" + activity_body)
    return tmp

with tempfile.TemporaryDirectory() as tmp:
    # import-only, never used -> cap must bind (all False)
    imports = "".join(f"import com.dreamscape.dreamplay.{p}.{p.capitalize()}Thing;\n"
                      for p in ["compat2", "diag", "input", "stream", "mods"])
    r = wiring_reachable(tree(tmp, imports +
        "public class DreamPlayActivity { void onCreate() {} }\n"))
    assert not any(r.values()), f"planted import-only must fail: {r}"
with tempfile.TemporaryDirectory() as tmp:
    # composition root called from Activity, root uses each package
    base = os.path.join(tmp, "app/app/src/main/java/com/dreamscape/dreamplay")
    tree(tmp, "public class DreamPlayActivity { void onCreate() "
              "{ DreamPlayWiring.run(); } }\n")
    uses = " ".join(f"{p.capitalize()}Thing.go();"
                    for p in ["compat2", "diag", "input", "stream", "mods"])
    with open(os.path.join(base, "DreamPlayWiring.java"), "w") as f:
        imps = "".join(f"import com.dreamscape.dreamplay.{p}.{p.capitalize()}Thing;\n"
                       for p in ["compat2", "diag", "input", "stream", "mods"])
        f.write("package com.dreamscape.dreamplay;\n" + imps +
                f"public class DreamPlayWiring {{ static void run() {{ {uses} }} }}\n")
    r = wiring_reachable(tmp)
    assert all(r.values()), f"wired composition root must pass: {r}"
print("PASS test_rescore_wiring planted=2/2")
