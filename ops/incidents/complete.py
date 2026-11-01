#!/usr/bin/env python3
"""Report a bounded workflow completion to the existing Worker claim store."""
import hashlib
import hmac
import json
import os
import time
import urllib.error
import urllib.request


def send_completion(endpoint, token, incident_id, run_id, attempt, succeeded, opener=None, now=None):
    if not token:
        raise ValueError("claim token is not configured")
    body = json.dumps({
        "schema_version": 1, "incident_id": incident_id, "run_id": str(run_id),
        "run_attempt": str(attempt), "succeeded": succeeded is True,
    }, separators=(",", ":")).encode()
    timestamp = str(int(time.time() if now is None else now))
    signature = hmac.new(token.encode(), timestamp.encode() + b":" + body, hashlib.sha256).hexdigest()
    request = urllib.request.Request(
        endpoint.rstrip("/") + "/v1/investigations/complete",
        data=body, method="POST",
        headers={"content-type": "application/json", "x-workflow-timestamp": timestamp, "x-workflow-signature": signature},
    )
    opener = opener or urllib.request.urlopen
    try:
        with opener(request, timeout=8) as response:
            if response.status != 200:
                raise RuntimeError(f"completion endpoint returned HTTP {response.status}")
    except urllib.error.HTTPError as error:
        raise RuntimeError(f"completion endpoint returned HTTP {error.code}") from None
    except (TimeoutError, OSError) as error:
        raise RuntimeError(f"completion endpoint unavailable ({type(error).__name__})") from None


if __name__ == "__main__":
    send_completion(
        os.environ["INCIDENT_WORKER_URL"], os.environ.get("WORKFLOW_CLAIM_TOKEN", ""),
        os.environ["INCIDENT_ID"], os.environ["GITHUB_RUN_ID"], os.environ["GITHUB_RUN_ATTEMPT"],
        os.environ.get("INVESTIGATION_RESULT") == "success",
    )
