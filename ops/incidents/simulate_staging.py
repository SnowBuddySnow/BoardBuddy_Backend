#!/usr/bin/env python3
"""Send one explicitly confirmed, signed staging-only synthetic incident."""
import datetime as dt
import hashlib
import hmac
import json
import os
import re
import secrets
import sys
import urllib.error
import urllib.parse
import urllib.request


def worker_endpoint(value):
    parsed = urllib.parse.urlsplit(value)
    if (parsed.scheme != "https" or not parsed.hostname
            or not re.fullmatch(r"[a-z0-9-]+\.[a-z0-9-]+\.workers\.dev", parsed.hostname)
            or parsed.username or parsed.password or parsed.query or parsed.fragment or parsed.path not in {"", "/"}):
        raise ValueError("INCIDENT_WORKER_URL must be the base HTTPS workers.dev URL from Terraform output")
    return value.rstrip("/") + "/v1/grafana"


def build_signed_webhook(secret, now=None, fingerprint=None):
    if not isinstance(secret, str) or len(secret) < 32:
        raise ValueError("GRAFANA_WEBHOOK_SECRET must contain at least 32 characters")
    now = int(dt.datetime.now(dt.timezone.utc).timestamp()) if now is None else int(now)
    timestamp = str(now)
    fingerprint = fingerprint or secrets.token_hex(16)
    if not re.fullmatch(r"[a-f0-9]{16,64}", fingerprint):
        raise ValueError("simulation fingerprint is invalid")
    starts_at = dt.datetime.fromtimestamp(now - 30, dt.timezone.utc).isoformat().replace("+00:00", "Z")
    payload = {
        "version": "1",
        "status": "firing",
        "alerts": [{
            "status": "firing",
            "labels": {
                "alertname": "BoardBuddySimulation",
                "environment": "staging",
                "host": "boardbuddy-stg",
                "service": "synthetic",
                "severity": "warning",
                "simulated": "true",
            },
            "startsAt": starts_at,
            "fingerprint": fingerprint,
        }],
    }
    body = json.dumps(payload, separators=(",", ":")).encode("utf-8")
    signature = hmac.new(secret.encode("utf-8"), timestamp.encode() + b":" + body, hashlib.sha256).hexdigest()
    return timestamp, signature, body


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, request, file_pointer, code, message, headers, new_url):
        return None


def main():
    if os.environ.get("CONFIRM_STAGING_SIMULATION") != "RUN":
        raise ValueError("set CONFIRM_STAGING_SIMULATION=RUN after reviewing the staging-only side effects")
    endpoint = worker_endpoint(os.environ.get("INCIDENT_WORKER_URL", ""))
    timestamp, signature, body = build_signed_webhook(os.environ.get("GRAFANA_WEBHOOK_SECRET", ""))
    request = urllib.request.Request(endpoint, body, method="POST", headers={
        "content-type": "application/json",
        "x-grafana-alerting-timestamp": timestamp,
        "x-grafana-alerting-signature": signature,
        "user-agent": "boardbuddy-staging-simulation",
    })
    opener = urllib.request.build_opener(NoRedirect())
    try:
        with opener.open(request, timeout=10) as response:
            status = response.status
    except urllib.error.HTTPError as error:
        status = error.code
    except (TimeoutError, OSError) as error:
        raise RuntimeError(f"staging simulation request failed ({type(error).__name__})") from None
    if status != 202:
        raise RuntimeError(f"Worker did not accept the staging simulation (HTTP {status})")
    print("Staging simulation accepted. Check the BoardBuddy incident workflow and issue; no production target was included.")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, RuntimeError, KeyError) as error:
        print(f"staging simulation failed: {error}", file=sys.stderr)
        sys.exit(1)
