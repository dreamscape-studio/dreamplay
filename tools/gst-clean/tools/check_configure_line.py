#!/usr/bin/env python3
"""CI gate: reject FFmpeg/gst-libav configure lines that break the clean
LGPL posture defined in ../decoder-allowlist.json.

Original code for DreamPlay lane-gst-clean. Stdlib only, no network.

Usage:
    check_configure_line.py [FILE|-] [--policy POLICY.json] [--json]

Input is one or more command lines (FFmpeg ./configure style and/or
meson -Doption=value style), e.g. a file recorded at build time.
Exit codes: 0 = pass, 1 = policy violations, 2 = usage/IO error.
"""
import argparse
import json
import re
import shlex
import sys
from pathlib import Path

TRUTHY = {"yes", "true", "1", "on", "enabled", "auto"}  # auto: may enable if dep found
FALSY = {"no", "false", "0", "off", "disabled"}
ENV_ASSIGN = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*=")


def load_policy(path):
    with open(path, encoding="utf-8") as fh:
        policy = json.load(fh)
    policy["_decoder_names"] = {d["name"] for d in policy["decoders"]}
    return policy


def logical_lines(text):
    """Yield (lineno, line) joining backslash continuations, dropping
    blank lines and full-line / trailing comments."""
    buf, start = "", None
    for lineno, raw in enumerate(text.splitlines(), 1):
        line = raw.rstrip()
        if start is None:
            start = lineno
        if line.endswith("\\"):
            buf += line[:-1] + " "
            continue
        buf += line
        stripped = buf.strip()
        if stripped and not stripped.startswith("#"):
            # trailing comment: ' #' outside quotes is good enough for
            # recorded configure lines; shlex below validates the rest
            stripped = re.split(r"\s+#", stripped, maxsplit=1)[0]
            yield start, stripped
        buf, start = "", None
    if buf.strip():
        yield start, buf.strip()


def tokens_of(line):
    try:
        toks = shlex.split(line)
    except ValueError:
        toks = line.split()  # unbalanced quotes: still scan raw words
    # drop leading env assignments and the program name (./configure, meson...)
    while toks and ENV_ASSIGN.match(toks[0]):
        toks.pop(0)
    if toks and not toks[0].startswith("-"):
        toks.pop(0)
    return toks


def norm(flag):
    return flag.lower().replace("_", "-")


def check_text(text, policy):
    """Return list of violation strings; empty means pass."""
    violations = []
    seen_required = set()
    enabled_decoders = []
    forbidden_names = set(policy["forbidden_enable_names"])
    forbidden_subs = [s.lower() for s in policy["forbidden_substrings_anywhere"]]
    required = [norm(t) for t in policy["required_configure_tokens"]]

    for lineno, line in logical_lines(text):
        for raw_tok in tokens_of(line):
            # normalize the flag name only; values keep underscores
            # (decoder names like aac_latm, pcm_s16le)
            head, eq, value = raw_tok.partition("=")
            tok = norm(head) + (eq + value.lower() if eq else "")
            where = f"line {lineno}: {raw_tok!r}"

            for sub in forbidden_subs:
                if sub in tok:
                    violations.append(
                        f"{where} contains forbidden component {sub!r}")
                    break

            if tok in required:
                seen_required.add(tok)
                continue

            # meson style: -Dname=value
            m = re.match(r"^-d([a-z0-9-]+)(?:=(.*))?$", tok)
            if m:
                name, value = m.group(1), (m.group(2) or "true")
                base = name.replace("lib", "", 1) if name.startswith("lib") else name
                if (name in forbidden_names or base in forbidden_names
                        or "gpl" in name or "nonfree" in name or "fdk" in name):
                    if value in TRUTHY:
                        violations.append(
                            f"{where} enables forbidden option {name!r} (={value})")
                continue

            # FFmpeg style: --enable-NAME[=value] / --disable-NAME
            m = re.match(r"^--(enable|disable)-([a-z0-9-]+)(?:=(.*))?$", tok)
            if not m:
                continue
            verb, name, value = m.group(1), m.group(2), m.group(3)
            if verb == "disable":
                continue  # disabling is always posture-safe
            if value is not None and value in FALSY:
                continue  # --enable-gpl=no does not enable anything
            if name in forbidden_names:
                violations.append(
                    f"{where} enables forbidden component {name!r}")
            elif name == "decoder":
                names = (value or "").split(",")
                for dec in names:
                    dec = dec.strip()
                    if not dec or dec == "*":
                        violations.append(
                            f"{where} enables decoders wholesale (default-deny violated)")
                    elif dec not in policy["_decoder_names"]:
                        violations.append(
                            f"{where} decoder {dec!r} is not on the allow-list")
                    else:
                        enabled_decoders.append(dec)
            elif name == "decoders":
                violations.append(
                    f"{where} enables all decoders (default-deny violated)")

    for req in required:
        if req not in seen_required:
            violations.append(f"missing required token {req!r}")
    if not enabled_decoders:
        violations.append(
            "no allow-listed decoder enabled "
            "(expected at least one --enable-decoder=<name>)")
    return violations


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("input", nargs="?", default="-",
                    help="file with configure line(s), or - for stdin")
    ap.add_argument("--policy", default=str(
        Path(__file__).resolve().parent.parent / "decoder-allowlist.json"))
    ap.add_argument("--json", action="store_true", help="machine-readable result")
    args = ap.parse_args(argv)

    try:
        policy = load_policy(args.policy)
        text = (sys.stdin.read() if args.input == "-"
                else Path(args.input).read_text(encoding="utf-8"))
    except (OSError, ValueError, KeyError) as exc:
        print(f"gate error: {exc}", file=sys.stderr)
        return 2

    violations = check_text(text, policy)
    if args.json:
        print(json.dumps({"pass": not violations, "violations": violations},
                         indent=2))
    elif violations:
        print("CONFIGURE GATE: FAIL")
        for v in violations:
            print(f"  - {v}")
    else:
        print("CONFIGURE GATE: PASS")
    return 1 if violations else 0


if __name__ == "__main__":
    sys.exit(main())
