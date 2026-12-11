#!/usr/bin/env python3
"""Validate the code-owned registry and export public contracts. Never reads a database."""
import argparse
from datetime import date
import json
from pathlib import Path
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
REGISTRY = Path("src/main/resources/feature-flags.json")


def validate(document):
    assert set(document) == {"active", "retired"}, "Registry needs active and retired lists"
    keys = set()
    for group in ("active", "retired"):
        assert isinstance(document[group], list)
        for flag in document[group]:
            key = flag["key"]
            assert isinstance(key, str) and len(key) <= 64 and re.fullmatch(r"[a-z][a-z0-9]*(?:-[a-z0-9]+)*", key), "Invalid key"
            assert key not in keys, "Duplicate or reused key"
            keys.add(key)
            assert isinstance(flag.get("clientVisible", False), bool), "clientVisible must be boolean"
            if group == "retired":
                assert isinstance(flag["final"], bool), "Retired flags require a final boolean"
                continue
            assert flag["kind"] in ("OPS", "RELEASE"), "Invalid kind"
            if flag["kind"] == "OPS":
                assert not flag.get("clientVisible", False), "OPS must not be public"
            else:
                assert isinstance(flag["owner"], str) and flag["owner"].strip(), "Missing owner"
                assert type(flag["ticket"]) is int and flag["ticket"] > 0, "Missing ticket"
                date.fromisoformat(flag["removeBy"])
    return document


def compare_base(current, previous, cap=5):
    previous_active = {f["key"]: f for f in previous["active"]}
    current_active = {f["key"]: f for f in current["active"]}
    previous_retired = {f["key"]: f for f in previous["retired"]}
    current_retired = {f["key"]: f for f in current["retired"]}
    assert previous_retired.keys() <= current_retired.keys(), "Retired keys must be preserved forever"
    for key, flag in previous_retired.items():
        assert current_retired[key]["final"] == flag["final"], "Retired final values are immutable"
        assert not current_retired[key].get("clientVisible", False) or flag.get("clientVisible", False), "Retired public keys cannot be reintroduced"
    assert previous_active.keys() - current_active.keys() <= current_retired.keys(), "Removed active keys must move to retired"
    for key in previous_active.keys() - current_active.keys():
        assert not current_retired[key].get("clientVisible", False) or previous_active[key].get("clientVisible", False), "Retirement must not expose a previously private key"
    for key in previous_active.keys() & current_active.keys():
        assert previous_active[key]["kind"] == current_active[key]["kind"], "Flag kinds are immutable"
    releases = {k for k, f in current_active.items() if f["kind"] == "RELEASE"}
    previous_releases = {k for k, f in previous_active.items() if f["kind"] == "RELEASE"}
    assert not (releases - previous_releases) or len(releases) <= cap, "Retire an existing RELEASE before adding another"


def artifacts(document):
    public = sorted(f["key"] for group in ("active", "retired") for f in document[group] if f.get("clientVisible", False))
    public_schema = {"type": "object", "additionalProperties": False, "required": ["flags"], "properties": {
        "flags": {"type": "object", "additionalProperties": False, "required": public,
                  "properties": {key: {"type": "boolean"} for key in public}}
    }}
    operation = {"responses": {"200": {"description": "Public feature flag snapshot", "content": {
        "application/json": {"schema": {"$ref": "#/components/schemas/PublicFeatureFlags"}}
    }}, "503": {"description": "No successful snapshot has been loaded"}}}
    openapi = {"openapi": "3.1.0", "info": {"title": "BoardBuddy public feature flags", "version": "1.0.0"},
               "paths": {"/api/feature-flags": {"get": operation}},
               "components": {"schemas": {"PublicFeatureFlags": public_schema}}}
    typescript = "// Generated from the backend code registry. Do not edit.\n"
    typescript += "export const publicFlagKeys = " + json.dumps(public) + " as const;\n"
    typescript += "export type PublicFlagKey = typeof publicFlagKeys[number];\n"
    typescript += "// Missing keys during rolling deployments are evaluated as false.\n"
    typescript += "export type PublicFlags = Readonly<Partial<Record<PublicFlagKey, boolean>>>;\n"
    return {
        "docs/contracts/feature-flags.openapi.json": json.dumps(openapi, indent=2) + "\n",
        "docs/contracts/feature-flags.generated.ts": typescript
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--base", help="Compare immutable keys and WIP limit with this git revision")
    parser.add_argument("--expired", action="store_true", help="Print overdue RELEASE flags as JSON; does not fail on dates")
    args = parser.parse_args()
    document = validate(json.loads((ROOT / REGISTRY).read_text()))
    if args.base:
        listing = subprocess.run(["git", "ls-tree", args.base, "--", str(REGISTRY)], cwd=ROOT, text=True, capture_output=True, check=True)
        previous = json.loads(subprocess.check_output(["git", "show", f"{args.base}:{REGISTRY}"], cwd=ROOT)) if listing.stdout else {"active": [], "retired": []}
        compare_base(document, validate(previous))
    if args.expired:
        print(json.dumps([f for f in document["active"] if f["kind"] == "RELEASE" and date.fromisoformat(f["removeBy"]) < date.today()]))
        return
    for name, content in artifacts(document).items():
        target = ROOT / name
        if args.check:
            assert target.exists() and target.read_text() == content, "Run python3 ops/feature-flags/registry.py to regenerate contracts"
        else:
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(content)
    print("Feature flag registry and generated contracts verified")


if __name__ == "__main__":
    try:
        main()
    except (AssertionError, ValueError, KeyError, TypeError) as error:
        sys.exit(f"Invalid feature flag registry: {error}")
