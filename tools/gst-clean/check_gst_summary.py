#!/usr/bin/env python3
"""Gate: summary_by_verdict in plugin-audit.json must equal a fresh recount.

Recounts plugins[].verdict and fails (exit 1) on any mismatch with the
stored summary_by_verdict -- stale counts, missing verdicts, or extra
verdicts the plugins no longer carry. Malformed input exits 2.
No file is ever written by this checker.

Usage: check_gst_summary.py [path-to-plugin-audit.json]
Default path: ~/workspace/dreamplay-repo/tools/gst-clean/plugin-audit.json
"""
import json
import sys
from collections import Counter
from pathlib import Path

DEFAULT = Path.home() / "workspace/dreamplay-repo/tools/gst-clean/plugin-audit.json"


def main(argv):
    path = Path(argv[1]) if len(argv) > 1 else DEFAULT
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        plugins = data["plugins"]
        summary = data["summary_by_verdict"]
        if not isinstance(plugins, list) or not isinstance(summary, dict):
            raise TypeError("plugins must be a list, summary_by_verdict a dict")
        verdicts = [p["verdict"] for p in plugins]
        if not all(isinstance(v, str) and v for v in verdicts):
            raise TypeError("every plugin verdict must be a non-empty string")
        if not all(isinstance(k, str) and isinstance(v, int) and not isinstance(v, bool)
                   for k, v in summary.items()):
            raise TypeError("summary_by_verdict must map strings to integers")
    except (OSError, ValueError, KeyError, TypeError) as exc:
        print(f"ERROR: cannot check {path}: {exc}")
        return 2

    recount = dict(Counter(verdicts))
    if recount == summary:
        print(f"PASS: {path} summary_by_verdict matches recount of "
              f"{len(plugins)} plugins: {dict(sorted(recount.items()))}")
        return 0

    print(f"FAIL: {path} summary_by_verdict is stale/mismatched")
    for verdict in sorted(set(recount) | set(summary)):
        stored, actual = summary.get(verdict), recount.get(verdict)
        if stored != actual:
            print(f"  {verdict}: stored={stored} recount={actual}")
    print(f"  stored summary: {dict(sorted(summary.items()))}")
    print(f"  recount:        {dict(sorted(recount.items()))}")
    return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
