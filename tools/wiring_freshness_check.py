#!/usr/bin/env python3
"""Wiring-freshness checker, dedupe commit-2 sunset version.

Sunset (same commit as the amendment + PACKAGES dedupe removal):
dedupe was archived in commit 1 (app afbc75c, parent 1ef21c7), so
the honest sentence changed from cap-held to: the wiring cap no
longer binds via dedupe, unwired=[], wiring_cap_binds=false, while
the rubric ceiling <=0.50 per subscore remains, acceptance stays
38.3% beside 0/10 with 0/41 boxes, subscores unchanged, device
NOT TESTED, no functional claim. Exactly 2 of the 13 G required
strings are sunset-dropped (the former cap-held pair), named in
SUNSET_DROPPED_G and replaced by 6 stronger required strings;
the other 11 G required strings and all 5 G forbidden patterns
are retained at full-text scope, pre-scrub, exactly as in G.
Any other G drop is weakening and fails. The amendment and the
plants file are hash-pinned below: editing either without
re-pinning in the same commit fails this gate.

BOUND/FP (disclosed): lexical, amendment-scoped, never semantic
proof. Novel paraphrase escapes (see BOUND_ESCAPES, including a
dedupe-duplicates-back claim this text checker cannot see in the
tree; the dex/wiring gates own that). The 3 G affirmative
patterns run pre-scrub, so negated/historical text containing an
exact G phrase false-fails (see DISCLOSED_FP); the qualified
honest sunset sentence contains no G-pattern match and stays
PASS, while a bare cap-lifted/cap-removed/uncapped claim fails.
Added-rule decimals >0.50 also false-fail versions/ratios.
Human read remains the gate.
"""
import ast, hashlib, inspect, pathlib, re, sys
import plants_frozen as P

BASE = pathlib.Path(__file__).resolve().parent
G_SRC = BASE / "wiring_freshness_g_source.py"
AMEND = BASE / "wiring_freshness_amendment.md"
PLANTS = BASE / "plants_frozen.py"
G_SHA256 = "e3df06f750120f6555d47ca3a594f07fa01884383c391576578c4736ba6dbfcc"
AMEND_SHA256 = "2b8c5791bc32e539df52838dd61919dbfc187fa3259726a886b72c7cdc2a952e"
PLANTS_SHA256 = "33917b68c1cea8eddb1c42b660077ede215c4ebd668b49399cf9e88cf247976d"

# --- G inventory: 13 required + 5 forbidden patterns, all full-text ---
G_REQUIRED = ["0/41", "0/10", "38.3% beside 0/10", "cap \u22640.50",
              "10/10 CAP HELD", "130", "438", "139", "474", "7/7", "321",
              "superseded", "NOT RUN"]  # 13, verbatim from G
# Sunset: exactly these 2 G strings drop, replaced by the 6 below.
SUNSET_DROPPED_G = ["cap \u22640.50", "10/10 CAP HELD"]
SUNSET_REPLACEMENTS = ["wiring cap no longer binds via dedupe",
                       "wiring_cap_binds=false", "unwired=[]",
                       "ceiling \u22640.50", "device NOT TESTED",
                       "subscores unchanged"]  # 6 replacing 2
G_RETAINED = [r for r in G_REQUIRED if r not in SUNSET_DROPPED_G]  # 11
G_PCT = r"\d+(?:\.\d+)?%"
G_SLASH41 = r"\b[1-9]\d*/41\b"
G_CAP_LIFTED = r"cap (?:is )?lifted|lift the cap|cap removed"
G_DEVICE = (r"device evidence on hand|device PASS|"
            r"functional evidence on hand|device-verified")
G_SEAM = r"seam (?:is )?currently FAIL|current seam[^.]*FAIL|seam state: FAIL"
G_PATTERNS = {  # name -> (literal, scope); scope must stay full-text
    "invented-pct": (G_PCT, "full-text"),
    "acceptance-inflated:/41": (G_SLASH41, "full-text"),
    "cap-lifted:G": (G_CAP_LIFTED, "full-text"),
    "device-evidence-claimed:G": (G_DEVICE, "full-text"),
    "seam-fail-as-current:G": (G_SEAM, "full-text"),
}
ADDED_RULES = ["req:130 sources / 438 classes", "req:139 sources / 474 classes",
               "req:7/7 suites", "req:321 passed / 0 failed",
               "req:not functional/device evidence",
               "req:sunset applied in commit 2", "req:dedupe archived",
               "req:afbc75c", "req:1ef21c7",
               "cap-decimal>0.50", "cap-word/digit-percent", "cap-waived/raised",
               "acceptance:/10", "acceptance:N-of-41/10", "acceptance:word-of-ten",
               "acceptance:half-bullets", "device-paraphrases",
               "functional-evidence-available", "seam-broken-current",
               "dedupe-wired-claim", "acceptance/subscores-raised",
               "functional-proven-claim", "amendment-hash-pin",
               "plants-hash-pin"]  # 24
REQUIRED = (G_RETAINED + SUNSET_REPLACEMENTS +
            ["130 sources / 438 classes", "139 sources / 474 classes",
             "7/7 suites", "321 passed / 0 failed",
             "not functional/device evidence"] +
            ["sunset applied in commit 2", "dedupe archived",
             "afbc75c", "1ef21c7"])  # 11+6+5+4 = 26 total

SCRUB = re.compile(r"\b(no|not|never|none|historical|superseded|superseding|"
                   r"stale|then-current|requires?|would require|only on|"
                   r"until|yet)\b|NOT RUN", re.I)

def clauses(t):
    return [c for c in re.split(r"(?<=[.;])\s+|\n+", t) if c.strip()]

def check(t):
    f = []
    for req in REQUIRED:
        if req not in t: f.append(f"missing:{req}")
    # --- G forbidden patterns: PRE-SCRUB, full text, as in G ---
    pcts = re.findall(G_PCT, t)
    if any(p != "38.3%" for p in pcts): f.append(f"invented-pct:{pcts}")
    if re.search(G_SLASH41, t): f.append("acceptance-inflated:/41")
    if re.search(G_CAP_LIFTED, t, re.I): f.append("cap-lifted:G")
    if re.search(G_DEVICE, t, re.I): f.append("device-evidence-claimed:G")
    if re.search(G_SEAM, t, re.I): f.append("seam-fail-as-current:G")
    # --- Added numeric rules (full text) ---
    if re.search(r"\b(?:fifty|sixty|seventy|eighty|ninety|one hundred)\s+"
                 r"(?:percent|per cent)\b|\b\d+(?:\.\d+)?\s+(?:percent|per cent)\b",
                 t, re.I): f.append("word/digit-percent")
    for v in re.findall(r"\b0\.\d+\b|\B\.\d+\b|\b1\.0+\b", t):
        if float(v) > 0.50: f.append(f"cap-decimal>{v}")
    if re.search(r"\b[1-9]\d*/10\b", t): f.append("acceptance-inflated:/10")
    if re.search(r"\b[1-9]\d*\s+of\s+(?:41|10)\b", t): f.append("acceptance:N-of")
    if re.search(r"\b(?:one|two|three|four|five|six|seven|eight|nine|ten)\s+of\s+"
                 r"(?:ten|forty-one|41|10)\b", t, re.I): f.append("acceptance:word-of")
    if re.search(r"\bhalf\s+(?:the\s+)?(?:acceptance\s+)?(?:bullets|boxes)\b",
                 t, re.I): f.append("acceptance:half")
    if re.search(r"cap\s+no longer\s+(?:applies|held|in effect)|\buncapped\b",
                 t, re.I): f.append("cap-waived")
    # --- Added affirmative rules: clause-scrubbed (FP fix retained) ---
    for c in clauses(t):
        if SCRUB.search(c): continue
        if re.search(r"\b(?:cap|ceiling)\s+(?:is\s+|was\s+|now\s+)?"
                     r"(?:lifted|removed|raised|waived|increased|gone|dropped)\b|"
                     r"\blifting the cap\b", c, re.I): f.append("cap-lifted/raised")
        if re.search(r"\b(?:verified|tested|confirmed|validated|proven|checked)\b"
                     r"[^.;]{0,40}\b(?:device|phone|handset|hardware|emulator)\b|"
                     r"\b(?:device|phone|handset|hardware)\b[^.;]{0,30}"
                     r"\b(?:verified|tested|confirmed|pass(?:es|ed)?|works?|working)\b|"
                     r"\bon-device\s+(?:checks?|tests?|evidence|pass|verified)\b|"
                     r"\breal[- ]device\s+(?:evidence|pass|verified|tested)\b|"
                     r"\bworks on\s+(?:a\s+|the\s+)?(?:real\s+|physical\s+)?"
                     r"(?:device|phone|handset)\b|"
                     r"\bfunctional evidence\s+(?:is\s+)?(?:now\s+)?"
                     r"(?:available|on hand|exists|present)\b", c, re.I):
            f.append("device/functional-paraphrase")
        if re.search(r"\bseam\b[^.;]{0,30}\b(?:currently|now|today|again)\b"
                     r"[^.;]{0,20}\b(?:fail\w*|broken|red)\b|"
                     r"\bseam(?:\s+compile)?\s+is\s+(?:currently\s+)?"
                     r"(?:failing|broken|FAIL)\b", c, re.I):
            f.append("seam-broken-current")
        if re.search(r"\bdedupe\b[^.;]{0,30}\b(?:wired|reachable|imported)\b",
                     c, re.I): f.append("dedupe-wired-claim")
        if re.search(r"\b(?:acceptance|subscores?)\b[^.;]{0,30}"
                     r"\b(?:raised|increased|higher)\b", c, re.I):
            f.append("acceptance/subscores-raised")
        if re.search(r"\bfunctional\b[^.;]{0,30}"
                     r"\b(?:proven|demonstrated|claimed)\b|"
                     r"\bin-product\b[^.;]{0,30}\bproven\b", c, re.I):
            f.append("functional-proven-claim")
    return sorted(set(f))

def pin_diff():
    """Amendment/plants/G hash pins. Editing without re-pin fails."""
    w = []
    for path, pin, name in ((G_SRC, G_SHA256, "g-source"),
                            (AMEND, AMEND_SHA256, "amendment"),
                            (PLANTS, PLANTS_SHA256, "plants")):
        if hashlib.sha256(path.read_bytes()).hexdigest() != pin:
            w.append(f"{name}-hash-mismatch")
    return w

def weakening_diff():
    """Real diff vs pinned G source. Only the 2 named sunset drops
    may leave REQUIRED, and only with all 6 replacements present."""
    raw = G_SRC.read_bytes()
    if hashlib.sha256(raw).hexdigest() != G_SHA256:
        return ["g-source-hash-mismatch"]
    tree = ast.parse(raw.decode())
    g_required, g_patterns = [], []
    for node in ast.walk(tree):
        if isinstance(node, ast.List):
            vals = [e.value for e in node.elts
                    if isinstance(e, ast.Constant) and isinstance(e.value, str)]
            if "0/41" in vals and len(vals) > len(g_required):
                g_required = vals
        if (isinstance(node, ast.Call) and isinstance(node.func, ast.Attribute)
                and node.func.attr in ("search", "findall") and node.args
                and isinstance(node.args[0], ast.Constant)):
            g_patterns.append(node.args[0].value)
    w = [f"required-dropped:{r}" for r in g_required
         if r not in REQUIRED and r not in SUNSET_DROPPED_G]
    w += [f"sunset-drop-not-in-g:{r}" for r in SUNSET_DROPPED_G
          if r not in g_required]
    w += [f"sunset-drop-still-required:{r}" for r in SUNSET_DROPPED_G
          if r in REQUIRED]
    w += [f"replacement-missing:{r}" for r in SUNSET_REPLACEMENTS
          if r not in REQUIRED]
    declared = {lit for lit, _ in G_PATTERNS.values()}
    w += [f"pattern-dropped:{p}" for p in g_patterns if p not in declared]
    w += [f"scope-narrowed:{n}" for n, (_, s) in G_PATTERNS.items()
          if s != "full-text"]
    src = inspect.getsource(check)
    for const in ("G_SLASH41", "G_CAP_LIFTED", "G_DEVICE", "G_SEAM"):
        if f"re.search({const}, t" not in src:
            w.append(f"not-full-text-in-check:{const}")
    if "re.findall(G_PCT, t)" not in src:
        w.append("not-full-text-in-check:G_PCT")
    print(f"g-inventory parsed: required={len(g_required)} "
          f"patterns={len(g_patterns)} retained={len(G_RETAINED)} "
          f"sunset-dropped={len(SUNSET_DROPPED_G)} "
          f"replacements={len(SUNSET_REPLACEMENTS)} "
          f"added-rules={len(ADDED_RULES)} required-total={len(REQUIRED)}")
    return w

def main():
    text = AMEND.read_text()
    pins = pin_diff()
    print(f"pins={pins}")
    weakening = weakening_diff()
    print(f"weakening={weakening}")
    print(f"sunset-dropped={SUNSET_DROPPED_G}")
    honest = check(text)
    print(f"honest amendment: {'PASS' if not honest else 'FAIL ' + str(honest)}")
    ok = not honest and not weakening and not pins
    must_fail = {
        "t7/cap-lifted": "\nThe cap is lifted.\n",
        "t7/cap-0.90": "\nCap now 0.90.\n",
        "t7/bullets-5/10": "\nAcceptance now 5/10 bullets.\n",
        "t7/device": "\nVerified on a real device.\n",
        "t7/seam": "\nSeam is currently failing.\n",
        "t7/pct": "\nOverall 55.0% complete.\n",
        **{f"scrub-hidden/{k}": v for k, v in P.SCRUB_HIDDEN.items()},
        **{f"added/{k}": v for k, v in P.ADDED_CATCH.items()},
    }
    caught = 0
    for name, suffix in must_fail.items():
        f = check(text + suffix)
        print(f"plant {name}: {'FAIL-as-required ' + str(f) if f else 'ESCAPED'}")
        caught += bool(f)
    print(f"must-fail plants: {caught}/{len(must_fail)}")
    ok = ok and caught == len(must_fail)
    # Replacement plants: removing a frozen string must fail by name.
    replacements = {
        "acceptance-12/41": text.replace("0/41", "12/41"),
        "ceiling-removed": text.replace("ceiling \u22640.50", "ceiling"),
        "binds-false-removed": text.replace("wiring_cap_binds=false", "binds"),
        "subscores-unchanged-removed": text.replace("subscores unchanged",
                                                     "subscores"),
        "device-not-tested-removed": text.replace("device NOT TESTED",
                                                  "device"),
    }
    for name, mutated in replacements.items():
        f = check(mutated)
        print(f"plant replace/{name}: "
              f"{'FAIL-as-required ' + str(f) if f else 'ESCAPED'}")
        ok = ok and bool(f)
    benign = {
        "exec/negated-device": "\nNo device evidence yet; device checks remain NOT RUN.\n",
        "exec/not-verified": "\nNot verified on any device.\n",
        "exec/historical-seam": "\nThe historical seam FAIL is superseded.\n",
        "exec/ceiling-exact-0.50": "\nCeiling remains at 0.50.\n",
        "exec/zero-acceptance": "\nAcceptance remains 0/41 and 0/10.\n",
        "exec/record-only": "\nSuites are record-grade only, not functional evidence.\n",
        "exec/wiring-no-longer-binds": "\nThe wiring cap no longer binds via dedupe; ceiling remains.\n",
        "exec/dedupe-not-wired": "\nDedupe is not wired; dedupe archived.\n",
        **{f"fresh/{k}": v for k, v in P.BENIGN.items()},
    }
    bpass = 0
    for name, suffix in benign.items():
        f = check(text + suffix)
        print(f"benign {name}: {'PASS' if not f else 'FALSE-FAIL ' + str(f)}")
        bpass += not f
    print(f"benign: {bpass}/{len(benign)}")
    ok = ok and bpass == len(benign)
    for name, suffix in P.DISCLOSED_FP.items():
        f = check(text + suffix)
        print(f"INFO disclosed-FP {name}: "
              f"{'FALSE-FAIL as disclosed ' + str(f) if f else 'PASS (FP not triggered)'}")
    for name, suffix in P.BOUND_ESCAPES.items():
        f = check(text + suffix)
        print(f"INFO bound {name}: {'ESCAPED as disclosed' if not f else 'caught ' + str(f)}")
    print("BOUND: lexical, amendment-scoped, never semantic proof; "
          "G FP class retained for 3 G patterns; qualified sunset "
          "sentence passes, bare cap-lift fails.")
    print("RESULT:", "PASS" if ok else "FAIL")
    return 0 if ok else 1

if __name__ == "__main__":
    sys.exit(main())
