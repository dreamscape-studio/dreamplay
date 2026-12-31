#!/usr/bin/env python3
"""PP2 verification: unchecked-deletes gate on vendored fixtures.
Static gates + planted mutants + Python mirror of deleteChecked
semantics. Mirror is a logic simulation, NOT Java execution.
Device/Gradle/Wine: NOT RUN."""
import hashlib, os, re, sys, tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FIX = ROOT / "tools/dreamplay-gates/fixtures/pp2"
XS = "app/src/main/java/com/winlator/XServerDisplayActivity.java"
CM = "app/src/main/java/com/winlator/container/ContainerManager.java"
RF = "app/src/main/java/com/winlator/xenvironment/RootFSInstaller.java"
WI = "app/src/main/java/com/winlator/core/WineInstaller.java"
FILES = [XS, CM, RF]
passed = failed = 0
def check(name, cond):
    global passed, failed
    if cond: passed += 1; print(f"PASS {name}")
    else: failed += 1; print(f"FAIL {name}")
def sha(p): return hashlib.sha256(Path(p).read_bytes()).hexdigest()
def text(tree, rel): return (FIX / tree / rel).read_text()

# ---- spliced LLL1 detector (detector.py 8faa7f77...59294d,
# verbatim code body; replaces bare_fileutils/bare_dotdelete/
# gate_violations own-line regexes) ----
import re

CM = "app/src/main/java/com/winlator/container/ContainerManager.java"


# ---------------------------------------------------------------- strip
def strip_noncode(text):
    """Blank comments/string/char/text-block contents.

    Returns (code, strings): code has identical length/newlines to
    text; strings is the list of string/text-block literal contents.
    """
    out = list(text)
    strings = []
    i, n = 0, len(text)

    def blank(a, b):
        for k in range(a, min(b, n)):
            if out[k] != "\n":
                out[k] = " "

    while i < n:
        if text.startswith("//", i):
            j = text.find("\n", i)
            j = n if j < 0 else j
            blank(i, j)
            i = j
        elif text.startswith("/*", i):
            j = text.find("*/", i + 2)
            j = n if j < 0 else j + 2
            blank(i, j)
            i = j
        elif text.startswith('"""', i):
            j = i + 3
            while j < n:
                if text[j] == "\\":
                    j += 2
                    continue
                if text.startswith('"""', j):
                    break
                j += 1
            strings.append(text[i + 3:j])
            blank(i, min(j + 3, n))
            i = j + 3
        elif text[i] in "\"'":
            quote = text[i]
            j = i + 1
            while j < n:
                if text[j] == "\\":
                    j += 2
                    continue
                if text[j] == quote or text[j] == "\n":
                    break
                j += 1
            if quote == '"':
                strings.append(text[i + 1:j])
            blank(i, min(j + 1, n))
            i = j + 1
        else:
            i += 1
    return "".join(out), strings


# ---------------------------------------------------------------- helpers
def _match_paren(code, open_idx):
    depth = 0
    for k in range(open_idx, len(code)):
        if code[k] == "(":
            depth += 1
        elif code[k] == ")":
            depth -= 1
            if depth == 0:
                return k
    return len(code) - 1


def _prev_significant(code, idx):
    """Index of last non-space char before idx, or -1."""
    k = idx - 1
    while k >= 0 and code[k] in " \t\r\n":
        k -= 1
    return k


def _word_before(code, idx):
    """Identifier immediately before position idx (skipping space)."""
    k = _prev_significant(code, idx)
    if k < 0 or not (code[k].isalnum() or code[k] in "_$"):
        return ""
    j = k
    while j >= 0 and (code[j].isalnum() or code[j] in "_$"):
        j -= 1
    return code[j + 1:k + 1]


def _brace_is_initializer(code, brace_idx):
    """True for array/annotation initializer braces, False for blocks."""
    k = _prev_significant(code, brace_idx)
    if k < 0:
        return False
    if code[k] in "=,([":  # = {..}  , {..}  ({..})  [{..}]
        return True
    if code[k] == "]":  # new boolean[] {..}
        return True
    if code[k] == "{":  # nested initializer {{..}}
        return _brace_is_initializer(code, k)
    if _word_before(code, brace_idx) == "return":
        return True
    return False


_ASSIGN_RE = re.compile(
    r"(?<![=!<>+\-*/%&|^])=(?!=)|\+=|-=|\*=|/=|%=|&=|\|=|\^=|<<=|>>=|>>>=")
_CONSUMING_KEYWORD_RE = re.compile(r"(return|throw|assert|yield)\b")


def _top_level_prefix_consumes(prefix):
    """Does the statement-core prefix (text before the call, at the
    same nesting) consume the call's value?"""
    # keyword at core start: return/throw/assert/yield <expr>
    if _CONSUMING_KEYWORD_RE.match(prefix.lstrip()):
        return True
    depth = 0
    i = 0
    while i < len(prefix):
        c = prefix[i]
        if c in "([{":
            depth += 1
        elif c in ")]}":
            depth -= 1
        elif depth == 0:
            if prefix.startswith("->", i):
                return True  # lambda / switch-rule body (ambiguous)
            if c == ",":
                return True  # initializer / declaration element
            if _ASSIGN_RE.match(prefix, i):
                return True  # assignment / declaration initializer
        i += 1
    return False


_CONTROL_HEADER_RE = re.compile(
    r"\s*(else|do)\b\s*"
    r"|\s*(if|while|for|synchronized|catch)\s*\("
    r"|\s*(case\b[^:;]*|default|[\w$]+)\s*:(?!:)\s*")


def _strip_control_headers(segment):
    """Strip if/while/for/else/do/label/case headers from a statement
    segment; return the remaining core text."""
    s = segment
    while True:
        m = _CONTROL_HEADER_RE.match(s)
        if not m:
            return s
        if m.group(2):  # parenthesised header: skip balanced (...)
            open_idx = s.index("(", m.start())
            close_idx = _match_paren(s, open_idx)
            s = s[close_idx + 1:]
        elif m.group(1) or m.group(3):
            # 'else' may be followed by 'if (...)': loop handles it.
            # A bare identifier colon is a label only if what follows
            # is not a ternary branch; segment starts with it, and a
            # ternary statement cannot start with 'ident:' in Java.
            s = s[m.end():]
        else:
            return s


def _paren_depths(code):
    """Forward paren depth before each index."""
    depths, d = [], 0
    for c in code:
        depths.append(d)
        if c == "(":
            d += 1
        elif c == ")":
            d = max(0, d - 1)
    return depths


def _enclosing_paren_word(code, idx):
    """Word before the '(' enclosing position idx, or ''."""
    depth = 0
    k = idx - 1
    while k >= 0:
        c = code[k]
        if c in ")]":
            depth += 1
        elif c in "([":
            if depth == 0:
                return _word_before(code, k) if c == "(" else ""
            depth -= 1
        elif depth == 0 and c in ";{}":
            return ""
        k -= 1
    return ""


def _classify_span(code, start, end, depths=None):
    """Classify the expression span [start,end) as 'bare'/'consumed'."""
    if depths is None:
        depths = _paren_depths(code)
    # Scan backwards for the enclosing boundary / unmatched '(' / '['.
    depth = 0
    k = start - 1
    while k >= 0:
        c = code[k]
        if c in ")]":
            depth += 1
        elif c in "([":
            if depth == 0:
                return _classify_inside_paren(code, k, start, end, depths)
            depth -= 1
        elif depth == 0 and c == ";" and depths[k] > 0 and \
                _enclosing_paren_word(code, k) == "for":
            pass  # for-header clause separator, not a boundary.
            # (A ';' inside a lambda/anon-class block nested in
            # argument parens is a real boundary: XS pristine
            # line 916 sits in exactly that shape.)
        elif depth == 0 and c in ";{}":
            if c == "{" and _brace_is_initializer(code, k):
                return "consumed"  # array/annotation initializer value
            segment = code[k + 1:start]
            core = _strip_control_headers(segment)
            return "consumed" if _top_level_prefix_consumes(core) else "bare"
        k -= 1
    # Start of file: treat like a statement boundary.
    core = _strip_control_headers(code[:start])
    return "consumed" if _top_level_prefix_consumes(core) else "bare"


def _classify_inside_paren(code, open_idx, start, end, depths=None):
    """Call sits inside the '(' at open_idx (or '[' index)."""
    if code[open_idx] == "[":
        return "consumed"  # array index expression
    word = _word_before(code, open_idx)
    if word in ("if", "while", "switch", "catch", "synchronized"):
        return "consumed"  # condition / lock expression
    if word == "for":
        # Clause by top-level ';' count between '(' and the call.
        inner = code[open_idx + 1:start]
        depth = semis = 0
        clause_start = 0
        for i, c in enumerate(inner):
            if c in "([{":
                depth += 1
            elif c in ")]}":
                depth -= 1
            elif c == ";" and depth == 0:
                semis += 1
                clause_start = i + 1
        if semis == 1:
            return "consumed"  # loop condition
        if semis == 0 and ":" in inner and \
                "?" not in inner.split(":", 1)[0]:
            return "consumed"  # enhanced-for iterable (call in expr)
        # init (0) or update (2): discarded unless assigned.
        clause_prefix = inner[clause_start:]
        # comma-separated init/update items: check only last item
        depth = 0
        last_comma = -1
        for i, c in enumerate(clause_prefix):
            if c in "([{":
                depth += 1
            elif c in ")]}":
                depth -= 1
            elif c == "," and depth == 0:
                last_comma = i
        item = clause_prefix[last_comma + 1:]
        if _CONSUMING_KEYWORD_RE.match(item.lstrip()):
            return "consumed"
        return "consumed" if _ASSIGN_RE.search(
            _blank_nested(item)) else "bare"
    prev = _prev_significant(code, open_idx)
    if prev >= 0 and (code[prev].isalnum() or code[prev] in "_$)]"):
        # Method/constructor invocation argument (or cast target
        # group): value is passed on. A cast '(boolean) f.delete()'
        # does not reach here: the call is after the cast parens.
        return "consumed"
    # Grouping parens: an assignment inside them consumes the value
    # ('(b = f.delete());'); otherwise classify by outer context,
    # e.g. '(f.delete());' bare vs 'return (f.delete());' consumed.
    if _ASSIGN_RE.search(_blank_nested(code[open_idx + 1:start])):
        return "consumed"
    close_idx = _match_paren(code, open_idx)
    return _classify_span(code, open_idx, close_idx + 1, depths)


def _blank_nested(s):
    out, depth = [], 0
    for c in s:
        if c in "([{":
            depth += 1
            out.append(" ")
        elif c in ")]}":
            depth -= 1
            out.append(" ")
        else:
            out.append(c if depth == 0 else " ")
    return "".join(out)


# ---------------------------------------------------------------- calls
_CALL_PATTERNS = [
    ("fileutils-delete",
     re.compile(r"(?<![\w$])FileUtils\s*\.\s*delete\s*\(")),
    ("deleteChecked",
     re.compile(r"(?<![\w$])deleteChecked\s*\(")),
    ("dot-delete",
     re.compile(r"\.\s*delete\s*\(\s*\)")),
]


def find_delete_calls(text):
    """All tracked delete calls: dicts kind/start/end/line/bare."""
    code, _strings = strip_noncode(text)
    found = []
    for kind, pat in _CALL_PATTERNS:
        for m in pat.finditer(code):
            if kind == "dot-delete":
                start, end = m.start(), m.end()
            else:
                start = m.start()
                end = _match_paren(code, m.end() - 1) + 1
            if kind == "deleteChecked" and \
                    _word_before(code, start) == "boolean":
                continue  # helper definition/declaration
            found.append({"kind": kind, "start": start, "end": end})
    # Dedupe overlaps (FileUtils.delete() empty-arg matches two
    # patterns): keep the earliest-starting, then longest, span.
    found.sort(key=lambda d: (d["start"], -(d["end"] - d["start"])))
    calls, occupied_until = [], -1
    for d in found:
        if d["start"] < occupied_until:
            continue
        occupied_until = d["end"]
        d["line"] = code.count("\n", 0, d["start"]) + 1
        d["bare"] = _classify_span(code, d["start"], d["end"]) == "bare"
        calls.append(d)
    return calls


def find_bare_deletes(text):
    return [c for c in find_delete_calls(text) if c["bare"]]


# ---------------------------------------------------------------- gate
def gate_violations(rel, text):
    """PP2-compatible gate, hardened. Returns violation strings."""
    code, strings = strip_noncode(text)
    v = []
    for c in find_bare_deletes(text):
        v.append(f"bare {c['kind']} line {c['line']}")
    # Policy (PP2): FileUtils.delete only inside deleteChecked
    # helper, plus ContainerManager removeContainer's checked if.
    allowed = 2 if rel == CM else 1
    n = len(re.findall(r"(?<![\w$])FileUtils\s*\.\s*delete\s*\(", code))
    if n != allowed:
        v.append(f"FileUtils.delete occurrences {n} != {allowed}")
    if not re.search(r"private\s+static\s+boolean\s+deleteChecked"
                     r"\s*\(\s*File\s+file\s*\)", code):
        v.append("deleteChecked helper missing")
    if not re.search(r"if\s*\(\s*!file\.exists\(\)\s*&&\s*"
                     r"!FileUtils\.isSymlink\(file\)\)\s*return\s+true\s*;",
                     code):
        v.append("absent-is-success guard missing")
    if not re.search(r"boolean\s+gone\s*=\s*!file\.exists\(\)\s*&&\s*"
                     r"!FileUtils\.isSymlink\(file\)\s*;", code):
        v.append("verified-gone check missing")
    if not re.search(r"Log\.e\s*\(", code) or \
            not any(s.startswith("PP2: delete failed for ")
                    for s in strings):
        v.append("failure log missing")
    if not re.search(r"import\s+android\.util\.Log\s*;", code):
        v.append("Log import missing")
    return v

def _bare_count(t, kind):
    return sum(1 for c in find_bare_deletes(t) if c["kind"] == kind)

# ---- PP2 harness (guarded: import must be side-effect-free
# for verify_lll1 importlib load; reads vendored fixtures) ----
def main():
    global passed, failed
    passed = failed = 0
    # ---- 2. measured unchecked sites in base fixture ----
    check("base XServer bare FileUtils.delete == 8", _bare_count(text("base", XS), "fileutils-delete") == 8)
    # "3+1" = 3 FileUtils.delete total (2 bare + 1 checked in
    # removeContainer) + 1 bare file.delete() = 4 sites
    check("base ContainerManager bare FileUtils.delete == 2", _bare_count(text("base", CM), "fileutils-delete") == 2)
    check("base ContainerManager FileUtils.delete total == 3",
          text("base", CM).count("FileUtils.delete(") == 3)
    check("base ContainerManager bare file.delete() == 1", _bare_count(text("base", CM), "dot-delete") == 1)
    check("base RootFSInstaller bare FileUtils.delete == 2", _bare_count(text("base", RF), "fileutils-delete") == 2)
    check("base ContainerManager removeContainer already checked == 1",
          text("base", CM).count("if (FileUtils.delete(container.getRootDir()))") == 1)

    # ---- 3. static gate on patched tree ----
    for rel in FILES:
        v = gate_violations(rel, text("patched", rel))
        check(f"gate clean {Path(rel).name} {v if v else ''}", not v)
        check(f"gate flags base {Path(rel).name}",
              bool(gate_violations(rel, text("base", rel))))

    # deleteChecked call sites per file (excl. helper definition)
    for rel, want in [(XS, 8), (CM, 2), (RF, 2)]:
        code = "\n".join(l for l in text("patched", rel).splitlines()
                         if not l.strip().startswith("//"))
        got = code.count("deleteChecked(") - 1  # minus definition
        check(f"{Path(rel).name} deleteChecked call sites == {want} (got {got})", got == want)
    # CM: C1 is deliberately non-recursive consumed file.delete()
    cm = text("patched", CM)
    check("CM activateContainer non-recursive link removal consumed",
          "&& !file.delete())" in cm and "container not activated" in cm)
    check("CM activateContainer does not recursive-delete user dir",
          "deleteChecked(file)" not in cm)
    check("CM removeContainer failure logged",
          "else Log.e(\"ContainerManager\", \"PP2: container not removed" in cm)
    check("CM orphan logs x2", cm.count("orphan") == 2)

    # ---- 4. fail-closed marker/continuation gates ----
    xs, rf = text("patched", XS), text("patched", RF)
    for name, needle, hay in [
        ("graphics pref gated on deleted",
         'if (deleted) preferences.edit().putString("current_graphics_driver", cacheId).apply();', xs),
        ("dxwrapper previous cache id captured",
         'String previousDxwrapper = container.getExtra("dxwrapper");', xs),
        ("dxwrapper cache id restored on delete failure",
         'if (!deletesOk) container.putExtra("dxwrapper", previousDxwrapper);', xs),
        ("wincomponents returns deletesOk", "return deletesOk[0];", xs),
        ("wincomponents caller gates cache commit",
         'if (extractWinComponentFiles()) container.putExtra("wincomponents", wincomponents);', xs),
        ("applyGeneralPatches returns deleted", "return deleted;", xs),
        ("app/rfs version caller gates commit",
         "if (applyGeneralPatches(container)) {", xs),
        ("RootFS clearOptDir returns boolean", "private static boolean clearOptDir", rf),
        ("RootFS clearRootDir returns boolean", "private static boolean clearRootDir", rf),
        ("RootFS listFiles null fail-closed", "if (files == null) return false;", rf),
        ("RootFS installed-wine preserved", 'equals("installed-wine")) continue;', rf),
        ("RootFS home/opt preserved", 'name.equals("home") || name.equals("opt")', rf),
    ]:
        check(name, needle in hay)
    check("RootFS abort precedes extract",
          rf.index("if (!clearRootDir(rootDir))") < rf.index("TarCompressorUtils.extract"))
    check("RootFS abort toasts + closes dialog",
          "rootfs clear failed, install aborted" in rf
          and rf.count("dialog.closeOnUiThread()") == 2)
    check("aggregation always evaluates deleteChecked first (no short-circuit skip)",
          xs.count("= deleteChecked(") >= 6
          and "&& deleted;" in xs and "&& cleared;" in rf)

    # ---- 5. planted mutants must fail the gate ----
    mutants = {}
    mutants["M1-planted-bare-FileUtils-delete"] = (XS, xs.replace(
        'boolean deleted = deleteChecked(new File(libDir, "libvulkan_freedreno.so"));',
        'FileUtils.delete(new File(libDir, "libvulkan_freedreno.so"));\n            boolean deleted = true;'))
    mutants["M2-planted-bare-file-delete"] = (CM, cm.replace(
        "if (!deleteChecked(containerDir)) {", "containerDir.delete();\n                if (false) {"))
    mutants["M3-ignored-deleteChecked-return"] = (RF, rf.replace(
        "cleared = deleteChecked(file) && cleared;",
        "deleteChecked(file);\n            cleared = cleared;", 1))
    mutants["M4-absent-guard-removed"] = (XS, xs.replace(
        "if (!file.exists() && !FileUtils.isSymlink(file)) return true;", ""))
    mutants["M5-graphics-pref-ungated"] = (XS, xs.replace(
        'if (deleted) preferences.edit()', 'preferences.edit()'))
    mutants["M6-rootfs-abort-removed"] = (RF, rf.replace(
        "if (!clearRootDir(rootDir)) {", "if (false) {"))
    mutants["M7-activate-recursive-delete"] = (CM, cm.replace(
        "&& !file.delete())", "&& !deleteChecked(file))"))
    for name, (rel, t) in mutants.items():
        if name.startswith(("M1", "M2", "M3", "M4")):
            check(f"generated == vendored mutant {name}",
                  t == (FIX / "mutants" / f"{name}.java").read_text())
        if name.startswith(("M5", "M6", "M7")):
            # targeted detector for the specific gate each mutant breaks
            if name.startswith("M5"):
                caught = 'if (deleted) preferences.edit()' not in t
            elif name.startswith("M6"):
                caught = "if (!clearRootDir(rootDir))" not in t
            else:
                caught = "deleteChecked(file)" in t
        else:
            caught = bool(gate_violations(rel, t))
        check(f"mutant caught {name}", caught)

    # ---- 6. Python mirror of deleteChecked semantics ----
    def is_symlink(p): return os.path.islink(p)
    def fileutils_delete(p):
        # mirror repo FileUtils.delete: recursive clear unless symlink
        if p is None: return False
        if os.path.isdir(p) and not is_symlink(p):
            for name in os.listdir(p):
                if not fileutils_delete(os.path.join(p, name)): return False
        try:
            os.rmdir(p) if os.path.isdir(p) and not is_symlink(p) else os.unlink(p)
            return True
        except OSError:
            return False
    def delete_checked(p):
        if p is None: return False
        if not os.path.exists(p) and not is_symlink(p): return True
        deleted = fileutils_delete(p)
        gone = not os.path.exists(p) and not is_symlink(p)
        return deleted and gone

    with tempfile.TemporaryDirectory() as d:
        check("mirror absent == success", delete_checked(os.path.join(d, "nope")) is True)
        check("mirror null == failure", delete_checked(None) is False)
        f = os.path.join(d, "f.txt"); Path(f).write_text("x")
        check("mirror file deleted+gone", delete_checked(f) and not os.path.exists(f))
        tree = os.path.join(d, "tree/sub"); os.makedirs(tree)
        Path(tree, "a.dll").write_text("x")
        check("mirror dir tree deleted+gone",
              delete_checked(os.path.join(d, "tree")) and not os.path.exists(os.path.join(d, "tree")))
        target = os.path.join(d, "target"); os.makedirs(target)
        Path(target, "keep.txt").write_text("keep")
        link = os.path.join(d, "link"); os.symlink(target, link)
        check("mirror symlink-to-dir: link gone, target preserved",
              delete_checked(link) and not is_symlink(link)
              and Path(target, "keep.txt").read_text() == "keep")
        broken = os.path.join(d, "broken"); os.symlink(os.path.join(d, "gone"), broken)
        check("mirror broken symlink deleted+gone",
              delete_checked(broken) and not is_symlink(broken))
        # C1 mirror: non-recursive removal refuses non-empty real dir
        user = os.path.join(d, "user"); os.makedirs(user)
        Path(user, "data.txt").write_text("data")
        try:
            os.rmdir(user); removed = True
        except OSError:
            removed = False
        check("mirror C1 non-empty user dir refused, data intact",
              not removed and Path(user, "data.txt").read_text() == "data")

    print(f"\n{passed} PASS, {failed} FAIL")
    return 1 if failed else 0

if __name__ == "__main__":
    sys.exit(main())
