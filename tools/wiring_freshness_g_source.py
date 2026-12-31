#!/usr/bin/env python3
"""GGGGGGG23 freshness checker. Honest amendment PASS; 4 plants FAIL."""
import pathlib, re, sys
text = (pathlib.Path(__file__).parent / "AMENDMENT-DRAFT.md").read_text()

def check(t):
    fails = []
    for req in ["0/41", "0/10", "38.3% beside 0/10", "cap \u22640.50",
                "10/10 CAP HELD", "130", "438", "139", "474",
                "7/7", "321", "superseded", "NOT RUN"]:
        if req not in t: fails.append(f"missing:{req}")
    pcts = re.findall(r"\d+(?:\.\d+)?%", t)
    if any(p != "38.3%" for p in pcts): fails.append(f"invented-pct:{pcts}")
    if re.search(r"\b[1-9]\d*/41\b", t): fails.append("acceptance-inflated")
    if re.search(r"cap (?:is )?lifted|lift the cap|cap removed", t, re.I):
        fails.append("cap-lifted")
    if re.search(r"device evidence on hand|device PASS|functional evidence on hand|device-verified", t, re.I):
        fails.append("device-evidence-claimed")
    if re.search(r"seam (?:is )?currently FAIL|current seam[^.]*FAIL|seam state: FAIL", t, re.I):
        fails.append("seam-fail-as-current")
    return fails

honest = check(text)
print(f"honest: {'PASS' if not honest else 'FAIL ' + str(honest)}")
plants = {
    "cap-lifted": text + "\nThe cap is lifted.\n",
    "acceptance-inflated": text.replace("0/41", "12/41"),
    "device-evidence-claimed": text + "\nDevice evidence on hand: device PASS.\n",
    "seam-fail-current": text + "\nCurrent seam state: FAIL.\n",
}
ok = not honest
for name, mutated in plants.items():
    f = check(mutated)
    print(f"plant {name}: {'FAIL-as-required ' + str(f) if f else 'ESCAPED'}")
    ok = ok and bool(f)
print("RESULT:", "PASS" if ok else "FAIL")
sys.exit(0 if ok else 1)
