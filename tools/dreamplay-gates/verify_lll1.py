#!/usr/bin/env python3
"""LLL1 verify: hardened PP2 detector. LIGHT static only.

- patch07 patched tree PASS, pristine (PP2 base, pre-07) FAILs
- per-file same-line plants caught (ZZ2 gap), old detector escapes
- synthetic bare/consumed/comment-string-trap classification
- PP2 mutants M1-M4 still flagged; WineInstaller no false positive
Repo/PP2/ZZ2 read-only; plants written only in this lane.
"""
import re, sys
from pathlib import Path

LANE = Path(__file__).resolve().parent
PP2 = LANE / "fixtures" / "pp2"
import importlib.util
_spec = importlib.util.spec_from_file_location(
    "verify_pp2", LANE.parent.parent / "tests" / "verify_pp2.py")
if _spec is None or _spec.loader is None:
    raise ImportError("verify_pp2 spec/loader is None: "
                      "tests/verify_pp2.py missing or unloadable")
_pp2 = importlib.util.module_from_spec(_spec)
sys.modules["verify_pp2"] = _pp2
_spec.loader.exec_module(_pp2)
find_bare_deletes = _pp2.find_bare_deletes
find_delete_calls = _pp2.find_delete_calls
gate_violations = _pp2.gate_violations

XS = "app/src/main/java/com/winlator/XServerDisplayActivity.java"
CM = "app/src/main/java/com/winlator/container/ContainerManager.java"
RF = "app/src/main/java/com/winlator/xenvironment/RootFSInstaller.java"
WI = "app/src/main/java/com/winlator/core/WineInstaller.java"
FILES = [XS, CM, RF]

passed = failed = 0
def check(name, cond, extra=""):
    global passed, failed
    if cond:
        passed += 1; print(f"PASS {name} {extra}")
    else:
        failed += 1; print(f"FAIL {name} {extra}")

def read(tree, rel):
    return (PP2 / tree / rel).read_text()

# ---- old PP2 detector (verbatim shapes) for gap comparison ----
def old_bare_dotdelete(t):
    return len(re.findall(r'^\s*[\w.]+\.delete\(\);\s*$', t, re.M))
def old_ignored_deletechecked(t):
    return bool(re.search(r'^\s*deleteChecked\([^;]*\);\s*$', t, re.M))

# ---- 1. patch07 tree PASS / pristine FAIL ----
for rel in FILES:
    v = gate_violations(rel, read("patched", rel))
    check(f"patch07 gate clean {Path(rel).stem}", not v, str(v))
    v = gate_violations(rel, read("base", rel))
    check(f"pristine gate FAILs {Path(rel).stem}", bool(v), str(v))
# pristine bare recount matches ZZ2/PP2 14-site audit
bare = {rel: find_bare_deletes(read("base", rel)) for rel in FILES}
def kinds(rel, kind):
    return sum(1 for c in bare[rel] if c["kind"] == kind)
check("pristine bare FileUtils XS8 CM2 RF2",
      (kinds(XS, "fileutils-delete"), kinds(CM, "fileutils-delete"),
       kinds(RF, "fileutils-delete")) == (8, 2, 2),
      str({Path(r).stem: len(bare[r]) for r in FILES}))
check("pristine bare dot-delete CM1 only",
      (kinds(XS, "dot-delete"), kinds(CM, "dot-delete"),
       kinds(RF, "dot-delete")) == (0, 1, 0))
check("pristine bare total 13 (14th site = CM already-checked if)",
      sum(len(bare[r]) for r in FILES) == 13)
# WineInstaller (patch06 helper, consumed file.delete) no FP
wi_bare = find_bare_deletes(read("patched", WI))
check("WineInstaller patched no bare (no FP)", not wi_bare, str(wi_bare))
check("WineInstaller delete calls found >0",
      len(find_delete_calls(read("patched", WI))) > 0,
      f"({len(find_delete_calls(read('patched', WI)))})")

# ---- 2. per-file same-line plants on patch07 tree ----
ANCHOR = "private static boolean deleteChecked(File file) {"
PLANTS = [
    ("oneline-dotdelete", "private static void lllP(File f){ f.delete(); }"),
    ("oneline-fileutils", "private static void lllP(File f){ FileUtils.delete(f); }"),
    ("oneline-deleteChecked-ignored",
     "private static void lllP(File f){ deleteChecked(f); }"),
    ("sameline-after-stmt", "private static void lllP(File f){ int i=0; f.delete(); }"),
    ("if-nobraces", "private static void lllP(File f){ if (f!=null) f.delete(); }"),
    ("else-branch",
     "private static void lllP(File f){ if (f==null) return; else f.delete(); }"),
    ("parenthesized", "private static void lllP(File f){ (f.delete()); }"),
    ("negated", "private static void lllP(File f){ !f.delete(); }"),
    ("bool-discarded", "private static void lllP(File f){ f.delete() && true; }"),
    ("ownline-regression", "private static void lllP(File f){\n        f.delete();\n    }"),
]
plants_dir = LANE / "plants"
plants_dir.mkdir(exist_ok=True)
for rel in FILES:
    t = read("patched", rel)
    assert ANCHOR in t, rel
    for name, method in PLANTS:
        mut = t.replace(ANCHOR, method + "\n    " + ANCHOR, 1)
        (plants_dir / f"{Path(rel).stem}-{name}.java").write_text(mut)
        v = gate_violations(rel, mut)
        bare_hit = [x for x in v if x.startswith("bare ")]
        check(f"plant caught {Path(rel).stem} {name}", bool(bare_hit), str(v))
    # ZZ2 gap reproduction: old detector escapes one-line plants
    for name, method in PLANTS[:3]:
        mut = t.replace(ANCHOR, method + "\n    " + ANCHOR, 1)
        if name == "oneline-dotdelete":
            check(f"old detector escapes {Path(rel).stem} {name} (ZZ2 gap)",
                  old_bare_dotdelete(mut) == old_bare_dotdelete(t))
        if name == "oneline-deleteChecked-ignored":
            check(f"old detector escapes {Path(rel).stem} {name}",
                  not old_ignored_deletechecked(mut))

# ---- 3. synthetic classification: bare must flag ----
BARE = [
    ("own-line", "class A{ void z(File f){\n f.delete();\n} }"),
    ("one-line method", "class A{ void z(File f){ f.delete(); } }"),
    ("after semicolon same line", "class A{ void z(File f){ int i=0; f.delete(); } }"),
    ("if no braces", "class A{ void z(File f){ if (f!=null) f.delete(); } }"),
    ("else", "class A{ void z(File f){ if (f==null) return; else f.delete(); } }"),
    ("do body", "class A{ void z(File f){ do f.delete(); while (f.exists()); } }"),
    ("while body", "class A{ void z(File f){ while (f.exists()) f.delete(); } }"),
    ("for body", "class A{ void z(File f){ for (int i=0;i<1;i++) f.delete(); } }"),
    ("for init", "class A{ void z(File f){ for (f.delete();;) break; } }"),
    ("for update", "class A{ void z(File f){ for (;; f.delete()) break; } }"),
    ("label", "class A{ void z(File f){ lbl: f.delete(); } }"),
    ("case", "class A{ void z(File f,int x){ switch(x){ case 1: f.delete(); break; default: break; } } }"),
    ("parenthesized", "class A{ void z(File f){ (f.delete()); } }"),
    ("negated", "class A{ void z(File f){ !f.delete(); } }"),
    ("bool right", "class A{ void z(File f){ true && f.delete(); } }"),
    ("bool left", "class A{ void z(File f){ f.delete() || true; } }"),
    ("ternary stmt", "class A{ void z(File f){ f.exists() ? f.delete() : false; } }"),
    ("new File receiver", "class A{ void z(String p){ new File(p).delete(); } }"),
    ("call receiver", "class A{ void z(){ getFile().delete(); } }"),
    ("array receiver", "class A{ void z(File[] a){ a[0].delete(); } }"),
    ("this field receiver", "class A{ File f; void z(){ this.f.delete(); } }"),
    ("trailing comment", "class A{ void z(File f){ f.delete(); // done\n} }"),
    ("block comment before", "class A{ void z(File f){ /* x */ f.delete(); } }"),
    ("string trap then real", 'class A{ void z(File f){ String s="}; //"; f.delete(); } }'),
    ("char trap then real", "class A{ void z(File f){ char c=';'; f.delete(); } }"),
    ("FileUtils one-line", "class A{ void z(File f){ FileUtils.delete(f); } }"),
    ("FileUtils if-nobraces", "class A{ void z(File f){ if (f!=null) FileUtils.delete(f); } }"),
    ("deleteChecked ignored one-line", "class A{ void z(File f){ deleteChecked(f); } }"),
    ("qualified deleteChecked ignored",
     "class A{ void z(File f){ WineInstaller.deleteChecked(f); } }"),
    ("lambda block body", "class A{ void z(File f){ Runnable r=() -> { f.delete(); }; } }"),
    ("cast discarded", "class A{ void z(File f){ (boolean) f.delete(); } }"),
    ("lambda in argument, if-nobraces (XS916 shape)",
     "class A{ void z(File f){ extract((destination, size) -> { String name = destination.getName(); if (name.endsWith(\".dll\")) FileUtils.delete(destination); return null; }); } }"),
    ("two on one line", "class A{ void z(File f,File g){ f.delete(); g.delete(); } }"),
]
for name, src in BARE:
    got = find_bare_deletes(src)
    want = 2 if name == "two on one line" else 1
    check(f"bare flagged: {name}", len(got) == want, f"(got {len(got)})")

# ---- 4. synthetic classification: consumed / traps must NOT flag ----
CLEAN = [
    ("assignment", "class A{ void z(File f){ boolean b; b = f.delete(); } }"),
    ("declaration", "class A{ void z(File f){ boolean b = f.delete(); } }"),
    ("helper body", "class A{ static boolean deleteChecked(File file){ boolean deleted = FileUtils.delete(file); return deleted; } }"),
    ("return", "class A{ boolean z(File f){ return f.delete(); } }"),
    ("return negated", "class A{ boolean z(File f){ return !deleteChecked(f); } }"),
    ("if condition", "class A{ void z(File f){ if (f.delete()) log(); } }"),
    ("if negated deleteChecked", "class A{ void z(File f){ if (!deleteChecked(f)) log(); } }"),
    ("CM checked pattern",
     "class A{ void z(File d){ if (FileUtils.delete(d)) remove(); else log(); } }"),
    ("CM link pattern",
     "class A{ void z(File f){ if ((f.exists() || FileUtils.isSymlink(f)) && !f.delete()) log(); } }"),
    ("aggregation", "class A{ void z(File f){ boolean cleared=true; cleared = deleteChecked(f) && cleared; } }"),
    ("aggregation decl", "class A{ void z(File f){ boolean d = deleteChecked(f); d = deleteChecked(f) && d; } }"),
    ("array elem assign", "class A{ void z(File f){ boolean[] ok=new boolean[1]; ok[0] = deleteChecked(f) && ok[0]; } }"),
    ("ternary assign", "class A{ void z(File f){ boolean b = f.exists() ? f.delete() : false; } }"),
    ("argument", "class A{ void z(File f){ log(f.delete()); } }"),
    ("argument deleteChecked", "class A{ void z(File f){ log(deleteChecked(f)); } }"),
    ("grouped assign", "class A{ void z(File f){ boolean b; (b = f.delete()); } }"),
    ("grouped return", "class A{ boolean z(File f){ return (f.delete()); } }"),
    ("grouped if", "class A{ void z(File f){ if ((f.delete())) log(); } }"),
    ("for condition", "class A{ void z(File f){ for (; f.delete();) break; } }"),
    ("for init assign", "class A{ void z(File f){ for (boolean b = f.delete();;) break; } }"),
    ("while condition", "class A{ void z(File f){ while (f.delete()) break; } }"),
    ("assert", "class A{ void z(File f){ assert f.delete(); } }"),
    ("array initializer", "class A{ void z(File f){ boolean[] b = { f.delete(), true }; } }"),
    ("array initializer 2nd", "class A{ void z(File f){ boolean[] b = { true, f.delete() }; } }"),
    ("field initializer", "class A{ File f; boolean b = deleteChecked(f); }"),
    ("lambda expression", "class A{ void z(File f){ java.util.function.BooleanSupplier s = () -> f.delete(); } }"),
    ("compound assign", "class A{ void z(File f){ boolean b=true; b &= f.delete(); } }"),
    ("comparison assign", "class A{ void z(File f){ boolean b = f.delete() == true; } }"),
    ("Files.delete throws (out of scope)",
     "class A{ void z(java.nio.file.Path p) throws Exception { java.nio.file.Files.delete(p); } }"),
    # comment / string traps
    ("line comment", "class A{ void z(File f){ // f.delete();\n } }"),
    ("block comment", "class A{ void z(File f){ /* f.delete(); FileUtils.delete(f); deleteChecked(f); */ } }"),
    ("trailing comment trap", "class A{ void z(File f){ int i=0; // f.delete();\n } }"),
    ("string trap", 'class A{ String s = "f.delete(); FileUtils.delete(f); deleteChecked(f);"; }'),
    ("escaped quote string trap", r'class A{ String s = "\"; f.delete();"; }'),
    ("text block trap", 'class A{ String s = """\n f.delete();\n FileUtils.delete(f);\n """; }'),
    ("char semicolon", "class A{ char c=';'; }"),
    ("lambda in argument, assigned",
     "class A{ void z(File f){ extract((destination, size) -> { boolean ok = FileUtils.delete(destination); return ok; }); } }"),
    ("definition only", "class A{ private static boolean deleteChecked(File file){ return true; } }"),
]
for name, src in CLEAN:
    got = find_bare_deletes(src)
    check(f"clean no FP: {name}", not got, str(got))

# ---- 5. PP2 mutants M1-M4 still flagged by gate ----
mutant_rel = {"M1": XS, "M2": CM, "M3": RF, "M4": XS}
for tag, rel in mutant_rel.items():
    files = list((PP2 / "mutants").glob(f"{tag}-*.java"))
    assert len(files) == 1, tag
    v = gate_violations(rel, files[0].read_text())
    check(f"PP2 mutant {tag} flagged", bool(v), str(v))

print(f"\n{passed} PASS, {failed} FAIL")
sys.exit(1 if failed else 0)
