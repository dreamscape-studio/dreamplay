#!/usr/bin/env python3
"""EK2 FileDetect merge-order guard. Staging only; reads plan JSON, writes nothing.
Usage: check_order.py PLAN.json [--require-ea1]
Exit 0 = order/target/hash/Marker OK (WARNs may print); 1 = STOP/FAIL; 2 = bad input.
Plan: {target, current_hash, steps:[{id,base_hash?,result_hash?,patch_file?,result_file?}|"AV3"],
       marker_before_file?, marker_after_file?, marker_consumers?:[file-or-dir]}
Hashes pinned from EA2/DT1/CT1 reports. EA1 result hash is NOT pinned: EA1 had no
REPORT at EK2 build time, so EA1 must declare result_hash and result_file (both
mandatory) and its base must be the CT1 hash.
--require-ea1 is the final-merge gate: the plan's final state must be EA1 (G1
Option A). Marker expectations are stage-aware (G2): an AV3-only plan expects
exactly the AV3 6 values and the consumer switch scan does not run.
Switch scan is a heuristic, not a Java parser: comments/string/char literals are
stripped, selector/body are parsed with balanced parens/braces, coverage comes
from parsed case/default labels only."""
import hashlib, json, re, sys
from pathlib import Path

PRE_AV3 = "3dca6a412f289bae15468937eeec6c69396e4b78a4c9c814d9fa273ce62f0fe1"
AV3     = "d5c6fdce3653d4266512fe35e682ea42da96d3a7dd8742ac2a528d303d38025a"
CT1     = "9cf90779bb369f625c5aba38dfcd062deafcab09dfb837543518dc497d1c8b2b"
TARGET_SUFFIX = "app/src/main/java/com/dreamscape/dreamplay/compat2/FileDetect.java"
CORE_SUFFIX   = "app/src/main/java/com/dreamscape/dreamplay/core/FileDetect.java"
ORDER = ["AV3", "CT1", "EA1"]
# step -> (required base hash, pinned result hash or None)
STEP = {"AV3": (PRE_AV3, AV3), "CT1": (AV3, CT1), "EA1": (CT1, None)}
MARKER_BEFORE = ["ANTI_CHEAT","DRM","KERNEL_DRIVER","NATIVE_64","NATIVE_32","PATH_TRAVERSAL_ENTRY"]
MARKER_NEW = ["TRAILING_DATA_AFTER_EOCD","SIGNATURE_ENTRIES_PRESENT"]
EA2 = Path(__file__).resolve().parent.parent / "lane-ea2-ct1-bundle" / "files"

fails, warns = [], []
def fail(m): fails.append(m); print("FAIL", m)
def warn(m): warns.append(m); print("WARN", m)
def ok(m): print("PASS", m)

class BadInput(Exception):
    """Schema / unreadable-input error: rc=2, no traceback (D4-D6)."""

def sha(p):
    try: return hashlib.sha256(Path(p).read_bytes()).hexdigest()
    except OSError as e: raise BadInput(f"unreadable file {p}: {e.strerror or e}")

def read_or_bad(p, what):
    try: return Path(p).read_text(errors="replace")
    except OSError as e: raise BadInput(f"unreadable {what} file {p}: {e.strerror or e}")

def validate_schema(plan):
    # D4-D6: explicit schema validation before any logic; rc=2, no traceback.
    if not isinstance(plan, dict):
        raise BadInput(f"plan must be a JSON object, got {type(plan).__name__}")
    for field in ("target", "current_hash", "marker_before_file", "marker_after_file"):
        if field in plan and not isinstance(plan[field], str):
            raise BadInput(f"plan.{field} must be a string, got {type(plan[field]).__name__}")
    if "steps" in plan and not isinstance(plan["steps"], list):
        raise BadInput(f"plan.steps must be a list, got {type(plan['steps']).__name__}")
    for i, s in enumerate(plan.get("steps") or []):
        if isinstance(s, str):
            continue
        if not isinstance(s, dict):
            raise BadInput(f"plan.steps[{i}] must be a string or object, got {type(s).__name__}")
        if not isinstance(s.get("id"), str):
            raise BadInput(f"plan.steps[{i}] must declare a string id")
        for field in ("base_hash", "result_hash", "patch_file", "result_file"):
            if field in s and not isinstance(s[field], str):
                raise BadInput(f"plan.steps[{i}].{field} must be a string, got {type(s[field]).__name__}")
    if "marker_consumers" in plan:
        mc = plan["marker_consumers"]
        if not isinstance(mc, list) or not all(isinstance(c, str) for c in mc):
            raise BadInput("plan.marker_consumers must be a list of strings")

def check_target(t, what="target"):
    t = str(t).replace("\\", "/").lstrip("./")
    if t.endswith(CORE_SUFFIX) or "/core/FileDetect.java" in t:
        fail(f"{what} is the core/ twin ({t}) — STOP: CT1/AV3/EA1 touch compat2 only"); return False
    # accept submodule-relative or superproject (app/ + submodule-relative)
    if t == TARGET_SUFFIX or t == "app/" + TARGET_SUFFIX:
        ok(f"{what} exact compat2 FileDetect"); return True
    fail(f"{what} not exact compat2 target: {t}"); return False

def check_patch(pf):
    txt = read_or_bad(pf, "patch")  # D4: missing/unreadable patch = bad input rc=2
    heads = re.findall(r"^(?:---|\+\+\+) (.+)$", txt, re.M)
    if len(heads) != 2:
        fail(f"patch {pf}: {len(heads)} ---/+++ headers, want exactly 2 (single file)"); return
    for h in heads:
        # D3: unified-diff timestamps are tab-separated; strip them before the
        # a/ b/ prefix. A space-separated timestamp stays rejected (ambiguous
        # with spaces in paths). /dev/null = create/delete, not this guard's
        # single-file modify.
        path = h.split("\t")[0].strip()
        if path == "/dev/null":
            fail(f"patch header in {Path(pf).name} is /dev/null — create/delete is not a single-file modify of the compat2 target")
            continue
        check_target(re.sub(r"^[ab]/", "", path), f"patch header in {Path(pf).name}")

def marker_values(path):
    txt = read_or_bad(path, "marker")
    m = re.search(r"enum\s+Marker\s*\{(.*?)\}", txt, re.S)
    if not m: return None, txt
    return [v.strip() for v in m.group(1).split(",") if v.strip()], txt

def check_api(txt, label):
    # D7: same signature pair for the after-file and the EA1 result file.
    for sig in ("boolean has(Marker", "static Detection detect(byte[]"):
        if sig not in txt: fail(f"Marker/API surface missing in {label}: {sig}")

# SCANNER-BEGIN (D8-D11: comment/string stripping, balanced braces, label parsing)
def strip_comments_strings(txt):
    """Blank // /* */ comments and string/char/text-block literals, preserving
    newlines and length, so mentions inside them never count as coverage."""
    out = list(txt); i, n = 0, len(txt)
    def blank(a, b):
        for j in range(a, min(b, n)):
            if out[j] != "\n": out[j] = " "
    while i < n:
        two = txt[i:i+2]
        if txt.startswith('"""', i):
            j = txt.find('"""', i + 3); j = n if j < 0 else j + 3
            blank(i, j); i = j
        elif two == "//":
            j = txt.find("\n", i); j = n if j < 0 else j
            blank(i, j); i = j
        elif two == "/*":
            j = txt.find("*/", i + 2); j = n if j < 0 else j + 2
            blank(i, j); i = j
        elif txt[i] in "\"'":
            q = txt[i]; j = i + 1
            while j < n:
                if txt[j] == "\\": j += 2; continue
                if txt[j] == q or txt[j] == "\n": j += 1; break
                j += 1
            blank(i, j); i = j
        else:
            i += 1
    return "".join(out)

def _balanced(txt, start, open_c, close_c):
    """Index just past the matching close_c for the open_c at txt[start], or -1."""
    depth = 0
    for i in range(start, len(txt)):
        if txt[i] == open_c: depth += 1
        elif txt[i] == close_c:
            depth -= 1
            if depth == 0: return i + 1
    return -1

def scan_switches(txt, fname):
    clean = strip_comments_strings(txt)
    marker_set = set(MARKER_BEFORE + MARKER_NEW)
    pos = 0
    for m in re.finditer(r"\bswitch\s*\(", clean):
        if m.start() < pos: continue  # inside a body already scanned whole
        sel_open = clean.index("(", m.start())
        sel_end = _balanced(clean, sel_open, "(", ")")
        if sel_end < 0: continue
        selector = clean[sel_open + 1:sel_end - 1]
        brace = sel_end
        while brace < len(clean) and clean[brace] in " \t\r\n": brace += 1
        if brace >= len(clean) or clean[brace] != "{": continue
        body_end = _balanced(clean, brace, "{", "}")
        if body_end < 0: continue
        body = clean[brace + 1:body_end - 1]
        pos = body_end
        labels = []
        for lm in re.finditer(r"\bcase\s+([^:;{]+?)\s*(?:->|:)", body):
            labels += re.findall(r"[A-Z][A-Z0-9_]*", lm.group(1))
        has_default = bool(re.search(r"\bdefault\s*(?:->|:)", body))
        # Marker-switch evidence, any of: selector names Marker; selector is a
        # variable declared Marker / FileDetect.Marker; or every case label is
        # a Marker value (name-independent). A switch over another enum (e.g.
        # Kind) whose labels are not Marker values is not flagged.
        var = selector.strip()
        is_marker = "Marker" in selector
        if not is_marker and re.fullmatch(r"[A-Za-z_][A-Za-z0-9_]*", var):
            is_marker = bool(re.search(
                r"\b(?:FileDetect\s*\.\s*)?Marker\s+" + re.escape(var) + r"\b", clean))
        if not is_marker and labels and all(v in marker_set for v in labels):
            is_marker = True
        if not is_marker: continue
        missing = [v for v in MARKER_NEW if v not in labels]
        if missing and not has_default:
            fail(f"exhaustive switch over Marker in {fname} lacks {missing} and no default — will not compile/behave after CT1")
        else:
            ok(f"switch over Marker in {fname} covers new values or has default")
# SCANNER-END

def check_marker(plan, steps, ids, cur_hash):
    # G2: Marker expectations follow the plan's final step (stage-aware).
    ct1_stage = ("CT1" in ids or "EA1" in ids)
    expected_new = MARKER_NEW if ct1_stage else []
    before_p = plan.get("marker_before_file") or str(EA2 / "FileDetect.java.av3-base")
    if plan.get("marker_after_file"):
        after_p = plan["marker_after_file"]  # explicit: always validated vs stage
    elif ct1_stage or cur_hash == CT1:
        after_p = str(EA2 / "FileDetect.java.ct1-patched")
    else:
        after_p = str(EA2 / "FileDetect.java.av3-base")
    before, _ = marker_values(before_p); after, atxt = marker_values(after_p)
    if before != MARKER_BEFORE:
        fail(f"Marker before != AV3 set/order: {before}"); return
    if not after or after[:len(before)] != before:
        fail(f"Marker API break: AV3 values removed/reordered in after: {after}"); return
    if after[len(before):] != expected_new:
        fail(f"Marker additions != {'CT1 ' if ct1_stage else 'AV3-only (none) '}{expected_new}: got {after[len(before):]}"); return
    if ct1_stage:
        ok(f"Marker compat: AV3 {len(before)} preserved in order, CT1 appends {MARKER_NEW}")
    else:
        ok(f"Marker compat: AV3-only stage, after-set is exactly the AV3 {len(before)} values")
    check_api(atxt, "after file")
    # EA1 result file must not shrink/reorder CT1 Marker set nor drop the API (D7).
    for s in steps:
        if s["id"] == "EA1" and s.get("result_file") and Path(s["result_file"]).exists():
            vals, etxt = marker_values(s["result_file"])
            if not vals or vals[:len(after)] != after:
                fail(f"EA1 Marker breaks CT1 set/order: {vals}")
            else: ok("EA1 Marker preserves CT1 set/order (append-only)")
            check_api(etxt, "EA1 result file")
    # Exhaustive-switch scan over declared consumers; gated on CT1/EA1 (G2):
    # an AV3-only plan introduces no new values, so the scan does not run.
    if not ct1_stage:
        return
    for c in plan.get("marker_consumers") or []:
        files = [Path(c)] if Path(c).is_file() else sorted(Path(c).rglob("*.java"))
        if not files: fail(f"marker consumer not found: {c}"); continue
        for f in files:
            scan_switches(read_or_bad(f, "marker consumer"), f.name)

def main():
    if len(sys.argv) < 2: print(__doc__); return 2
    # D2: strict argv — a gate-flag typo must never silently downgrade to
    # warn-only. Unknown flags FAIL rc=1 (FH1 ct1-alone-typo-flag want_rc=1);
    # a malformed --require-ea1=<value> is bad input rc=2 (new plant). See
    # SPEC rule 4 note on the FIX-PACKET D2 rc inconsistency.
    extra = sys.argv[2:]
    for tok in extra:
        if tok == "--require-ea1":
            continue
        if tok.startswith("--require-ea1="):
            print(f"FAIL bad input: {tok!r} takes no value; usage: check_order.py PLAN.json [--require-ea1]")
            return 2
        print(f"FAIL unknown argument {tok!r} — refusing to guess gate flags; usage: check_order.py PLAN.json [--require-ea1]")
        return 1
    require_ea1 = "--require-ea1" in extra
    try: plan = json.loads(Path(sys.argv[1]).read_text())
    except Exception as e: print("FAIL bad plan JSON:", e); return 2
    try:
        return run(plan, require_ea1)
    except BadInput as e:
        print("FAIL bad input:", e); return 2

def run(plan, require_ea1):
    validate_schema(plan)
    check_target(plan.get("target", ""))
    steps = [{"id": s} if isinstance(s, str) else dict(s) for s in plan.get("steps") or []]
    ids = [s.get("id") for s in steps]
    if not ids: fail("plan has no steps")
    for i in ids:
        if i not in ORDER: fail(f"unknown step {i!r} (want subset of {ORDER})")
    if len(set(ids)) != len(ids): fail(f"duplicate step in {ids}")
    if ids != sorted(ids, key=lambda x: ORDER.index(x) if x in ORDER else 99):
        fail(f"wrong merge order {ids} — required AV3 -> CT1 -> EA1")
    else:
        if ids: ok(f"step order {ids} respects AV3 -> CT1 -> EA1")
    # hash state machine
    cur = str(plan.get("current_hash", "")).lower()
    known = {PRE_AV3: "pre-AV3", AV3: "AV3", CT1: "CT1"}
    if cur not in known:
        fail(f"current_hash {cur or '(missing)'} is not a known state {list(known.values())} — STOP, re-verify target")
    else: ok(f"current state = {known[cur]}")
    for s in steps:
        if s["id"] not in STEP: continue
        base, pinned = STEP[s["id"]]
        if cur == PRE_AV3 and s["id"] != "AV3":
            fail(f"STOP: target is pre-AV3 ({PRE_AV3[:8]}…) but next step is {s['id']} — AV3 must land first"); break
        if cur != base:
            fail(f"STOP: {s['id']} requires base {known.get(base, base[:8])} ({base[:8]}…) but current state is {known.get(cur, cur[:8])}"); break
        if s.get("base_hash") and s["base_hash"].lower() != base:
            fail(f"{s['id']} declared base_hash {s['base_hash'][:8]}… != required {base[:8]}…"); break
        result = (s.get("result_hash") or pinned or "").lower()
        if pinned and result != pinned:
            fail(f"{s['id']} result_hash {result[:8]}… != pinned {pinned[:8]}…"); break
        if not pinned:  # EA1: unpinned, must declare a fresh, verifiable result
            if not re.fullmatch(r"[0-9a-f]{64}", result):
                fail("EA1 must declare result_hash (64-hex); EK2 does not pin it (no EA1 report at build time)"); break
            if result in known:
                fail(f"EA1 result_hash equals known {known[result]} state — tail fix changed nothing?"); break
            if not s.get("result_file"):  # D1 (inseparable from D7 API recheck)
                fail("EA1 must declare result_file (and result_hash, both mandatory) so the result can be verified"); break
        if s.get("result_file"):
            if not Path(s["result_file"]).exists(): fail(f"{s['id']} result_file missing"); break
            got = sha(s["result_file"])
            if got != result:
                fail(f"{s['id']} result_file hash {got[:8]}… != declared/pinned {result[:8]}…"); break
            ok(f"{s['id']} result_file hash verified {got[:8]}…")
        if s.get("patch_file"): check_patch(s["patch_file"])
        ok(f"{s['id']}: {known.get(base,base[:8])} -> {known.get(result,'EA1-declared')} ({result[:8]}…)")
        cur = result
    # G1 Option A: --require-ea1 is the final-merge gate — final state must be EA1.
    ending = known.get(cur, "EA1" if "EA1" in ids else (cur[:8] or "unknown"))
    ct1_msg = ("CT1 alone leaves >4 MiB appended text unflagged (trailing gate only when whole "
               "input <=4 MiB; DT1 measured preset-promised-but-corrupt on 6,292,784 B jar) — "
               "land EA1 tail fix on top before calling FileDetect done")
    if require_ea1 and "EA1" not in ids:
        if "CT1" in ids and cur == CT1:
            fail(ct1_msg + " [--require-ea1]")
        else:
            fail(f"plan ends at {ending}, not EA1 — final state must be EA1 [--require-ea1]")
    elif "CT1" in ids and "EA1" not in ids and cur == CT1:
        warn(ct1_msg)
    elif ids and ids[-1] == "AV3" and cur == AV3 and "EA1" not in ids:
        warn("staged plan ends at AV3 (CT1+EA1 still owed)")
    check_marker(plan, steps, ids, str(plan.get("current_hash", "")).lower())
    print(f"EK2 {'FAIL' if fails else 'PASS'} ({len(fails)} fail, {len(warns)} warn)")
    return 1 if fails else 0

if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, KeyError, TypeError, AttributeError, ValueError) as e:
        # Backstop (D4-D6): explicit validation is primary; never a traceback.
        print(f"FAIL bad input: {type(e).__name__}: {e}")
        sys.exit(2)
