#!/usr/bin/env python3
"""Authenticate a fixed Worker claim and emit only canonical incident metadata."""
import base64
import hashlib
import hmac
import json
import os
import sys
import time
import urllib.error
import urllib.request


def claim(event_path, endpoint, run_id, run_attempt, secret, now=None, open_url=None):
    if not secret:
        raise ValueError("claim secret is not configured")
    with open(event_path, encoding="utf-8") as event_file:
        event = json.load(event_file)
    inputs = event.get("inputs", {})
    incident_id = inputs.get("incident_id")
    environment = inputs.get("environment")
    if (not isinstance(incident_id, str) or len(incident_id) != 64
            or any(c not in "0123456789abcdef" for c in incident_id)
            or environment not in {"staging", "production"}
            or inputs.get("schema_version") != "1"):
        raise ValueError("dispatch metadata is invalid")
    payload = json.dumps({
        "schema_version": 1,
        "incident_id": incident_id,
        "run_id": str(run_id),
        "run_attempt": str(run_attempt),
    }, separators=(",", ":")).encode()
    timestamp = str(int(time.time() if now is None else now))
    signature = hmac.new(secret.encode(), timestamp.encode() + b":" + payload, hashlib.sha256).hexdigest()
    request = urllib.request.Request(
        endpoint.rstrip("/") + "/v1/investigations/claim",
        data=payload,
        method="POST",
        headers={
            "content-type": "application/json",
            "x-workflow-timestamp": timestamp,
            "x-workflow-signature": signature,
        },
    )
    opener = (open_url or urllib.request.urlopen)
    try:
        with opener(request, timeout=10) as response:
            if response.status != 200:
                return None
            result = json.loads(response.read(4097))
    except urllib.error.HTTPError as error:
        if error.code == 409:
            return None
        raise RuntimeError(f"claim service returned HTTP {error.code}") from None
    except (TimeoutError, OSError) as error:
        raise RuntimeError(f"claim service unavailable ({type(error).__name__})") from None
    incident = result.get("incident")
    if (result.get("ok") is not True or not isinstance(incident, dict)
            or incident.get("incident_id") != incident_id
            or incident.get("environment") != environment
            or incident.get("schema_version") != 1):
        raise RuntimeError("claim response does not match dispatch metadata")
    encoded = base64.b64encode(json.dumps(incident, separators=(",", ":")).encode()).decode()
    if len(encoded) > 5500:
        raise RuntimeError("claim response exceeded size limit")
    return encoded


if __name__ == "__main__":
    try:
        encoded = claim(
            os.environ["GITHUB_EVENT_PATH"],
            os.environ["INCIDENT_WORKER_URL"],
            os.environ["GITHUB_RUN_ID"],
            os.environ["GITHUB_RUN_ATTEMPT"],
            os.environ.get("WORKFLOW_CLAIM_TOKEN", ""),
        )
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
            output.write(f"claimed={'true' if encoded else 'false'}\n")
            if encoded:
                output.write(f"incident_b64={encoded}\n")
    except (ValueError, RuntimeError, OSError, KeyError, json.JSONDecodeError) as error:
        print(f"incident claim failed: {error}", file=sys.stderr)
        sys.exit(1)
