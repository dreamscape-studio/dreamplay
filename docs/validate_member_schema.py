#!/usr/bin/env python3
"""Validate archive!member records of binary-manifest.json against the
member-records JSON Schema with a real schema engine (jsonschema).

Candidate for docs/validate_member_schema.py at landing (A271).
The schema deliberately covers member records only (path contains
"!"): plain records are enforced by duplicate_path_enforcement.py
through check_sbom.py, and feeding the whole manifest to this schema
fails every plain row by design -- so filter first, never widen the
schema silently. Fail closed: missing jsonschema, unreadable/invalid
schema, non-list manifest, or zero member records all exit nonzero
named, never a silent pass.

Usage: validate_member_schema.py <schema.json> <binary-manifest.json>
"""
import json
import sys


def main(argv):
    if len(argv) != 3:
        print("usage: validate_member_schema.py <schema> <manifest>",
              file=sys.stderr)
        return 2
    try:
        from jsonschema import Draft202012Validator
    except ImportError:
        print("FAIL jsonschema unavailable: install python3-jsonschema "
              "(schema-engine validation cannot be skipped silently)",
              file=sys.stderr)
        return 1
    try:
        schema = json.load(open(argv[1], encoding="utf-8"))
        manifest = json.load(open(argv[2], encoding="utf-8"))
    except (OSError, ValueError) as e:
        print(f"FAIL unreadable input: {e}", file=sys.stderr)
        return 1
    try:
        Draft202012Validator.check_schema(schema)
    except Exception as e:  # SchemaError and friends: named, fail closed
        print(f"FAIL schema itself invalid: {e}", file=sys.stderr)
        return 1
    if not isinstance(manifest, list):
        print("FAIL manifest is not a top-level list", file=sys.stderr)
        return 1
    members = [r for r in manifest
               if isinstance(r, dict) and "!" in str(r.get("path", ""))]
    plain = len(manifest) - len(members)
    if not members:
        print("FAIL zero member records: schema would validate nothing",
              file=sys.stderr)
        return 1
    errors = sorted(Draft202012Validator(schema).iter_errors(members),
                    key=lambda e: list(e.absolute_path))
    if errors:
        for e in errors:
            print(f"FAIL member schema: {list(e.absolute_path)} "
                  f"{e.message}", file=sys.stderr)
        return 1
    print(f"PASS member-records schema: {len(members)} member records "
          f"valid, {plain} plain records out of schema scope "
          f"(enforcement module covers those)")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
