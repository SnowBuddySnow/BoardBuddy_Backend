#!/usr/bin/env python3
"""Daily reminder only; expiry never makes a PR or hotfix fail."""
from datetime import date
import json
import os
from pathlib import Path
import urllib.request
from registry import ROOT, REGISTRY, validate
from cli import NoRedirect


def main():
    registry = validate(json.loads((ROOT / REGISTRY).read_text()))
    overdue = [f for f in registry["active"] if f["kind"] == "RELEASE" and date.fromisoformat(f["removeBy"]) < date.today()]
    lines = ["Feature flag cleanup: no overdue RELEASE flags."] if not overdue else ["Overdue RELEASE flags:"] + [
        f"- {f['key']} · owner {f['owner']} · ticket #{f['ticket']} · remove by {f['removeBy']}" for f in overdue
    ]
    text = "\n".join(lines)
    print(text)
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with Path(summary).open("a") as output:
            output.write(text + "\n")
    webhook = os.environ.get("DISCORD_CI_WEBHOOK_URL")
    if overdue and webhook:
        payload = json.dumps({"content": text[:1900], "allowed_mentions": {"parse": []}}).encode()
        request = urllib.request.Request(webhook, data=payload, headers={"Content-Type": "application/json"})
        try:
            with urllib.request.build_opener(NoRedirect()).open(request, timeout=10):
                pass
        except Exception:
            raise SystemExit("Cleanup reminder delivery failed; see the workflow summary.") from None
    elif overdue:
        print("::warning::Set DISCORD_CI_WEBHOOK_URL for channel delivery; overdue flags are in the workflow summary.")


if __name__ == "__main__":
    main()
