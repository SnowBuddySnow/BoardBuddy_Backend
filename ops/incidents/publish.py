#!/usr/bin/env python3
"""Validate and publish one redacted, idempotent GitHub incident issue."""
import base64
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request

from redact import redact_text

REPORT_FIELDS = {
    "schema_version", "incident_id", "environment", "severity", "summary", "likely_cause",
    "confidence", "evidence_references", "limitations", "suggested_remediation", "execution_performed",
}
LOGIN = re.compile(r"^[A-Za-z0-9-]{1,39}$")
MARKER = "<!-- boardbuddy-incident:{incident_id} -->"


def _clean(value, limit):
    value = redact_text(str(value)).replace("\x00", "").replace("@", "@\u200b")
    value = value.replace("<", "&lt;").replace(">", "&gt;")
    return value[:limit]


def validate_report(raw, incident, investigation_result, ai_enabled):
    report = None
    if isinstance(raw, str) and raw and len(raw.encode()) <= 12 * 1024:
        try:
            parsed = json.loads(raw)
            if isinstance(parsed, dict) and set(parsed) == REPORT_FIELDS:
                if (parsed.get("schema_version") == 1 and parsed.get("incident_id") == incident["incident_id"]
                        and parsed.get("environment") == incident["environment"]
                        and parsed.get("severity") == incident["severity"]
                        and parsed.get("execution_performed") is False
                        and parsed.get("confidence") in {"low", "medium", "high"}
                        and isinstance(parsed.get("summary"), str)
                        and isinstance(parsed.get("likely_cause"), str)
                        and isinstance(parsed.get("suggested_remediation"), str)
                        and isinstance(parsed.get("evidence_references"), list)
                        and len(parsed["evidence_references"]) <= 12
                        and all(isinstance(value, str) for value in parsed["evidence_references"])
                        and isinstance(parsed.get("limitations"), list)
                        and len(parsed["limitations"]) <= 12
                        and all(isinstance(value, str) for value in parsed["limitations"])):
                    report = parsed
        except (ValueError, UnicodeDecodeError):
            report = None
    if report is None:
        disabled = ai_enabled != "true" and investigation_result == "skipped"
        report = {
            "schema_version": 1,
            "incident_id": incident["incident_id"],
            "environment": incident["environment"],
            "severity": incident["severity"],
            "summary": "Automated Codex analysis is disabled." if disabled else "Automated investigation did not produce a valid report.",
            "likely_cause": "Unknown. No validated automated diagnosis is available.",
            "confidence": "low",
            "evidence_references": [],
            "limitations": ["An operator should review the alert and current host health."],
            "suggested_remediation": "Review the linked workflow run, Grafana evidence and deployment history before taking action.",
            "execution_performed": False,
        }
    for field, maximum in (("summary", 1000), ("likely_cause", 2000), ("suggested_remediation", 2000)):
        report[field] = _clean(report[field], maximum)
    report["evidence_references"] = [_clean(value, 300) for value in report["evidence_references"][:12]]
    report["limitations"] = [_clean(value, 500) for value in report["limitations"][:12]]
    # Reassert canonical event metadata after reading model output.
    report["incident_id"] = incident["incident_id"]
    report["environment"] = incident["environment"]
    report["severity"] = incident["severity"]
    report["execution_performed"] = False
    return report


def render_report(incident, report, run_url):
    refs = report["evidence_references"] or ["No specific evidence references were returned."]
    limitations = report["limitations"] or ["No additional limitations were reported."]
    return "\n".join([
        MARKER.format(incident_id=incident["incident_id"]),
        f"**Incident:** {incident['incident_id']}",
        f"**Environment / host / service:** {incident['environment']} / {incident['host']} / {incident['service']}",
        f"**Alert / severity:** {incident['alertname']} / {incident['severity']}",
        f"**Started:** {incident['starts_at']} (UTC) · **Received:** {incident['received_at']} (UTC)",
        f"**Confidence:** {report['confidence']} · **Simulation:** {'yes' if incident.get('simulated') else 'no'}",
        "",
        "## Summary",
        report["summary"],
        "",
        "## Likely cause",
        report["likely_cause"],
        "",
        "## Evidence references",
        *[f"- {value}" for value in refs],
        "",
        "## Limitations",
        *[f"- {value}" for value in limitations],
        "",
        "## Suggested operator action",
        report["suggested_remediation"],
        "",
        "No action was performed. Verify evidence and follow the existing release approval process before changing production.",
        f"Workflow run: {run_url}",
        "",
    ])


def _api_request(url, token, method="GET", data=None, opener=None):
    body = json.dumps(data).encode() if data is not None else None
    request = urllib.request.Request(url, data=body, method=method, headers={
        "accept": "application/vnd.github+json",
        "authorization": f"Bearer {token}",
        "content-type": "application/json",
        "x-github-api-version": "2022-11-28",
        "user-agent": "boardbuddy-incident-report",
    })
    opener = opener or urllib.request.urlopen
    try:
        with opener(request, timeout=10) as response:
            raw = response.read(512 * 1024 + 1)
            if len(raw) > 512 * 1024:
                raise RuntimeError("GitHub response exceeded size limit")
            return response.status, json.loads(raw) if raw else None, response.headers.get("Link", "")
    except urllib.error.HTTPError as error:
        raise RuntimeError(f"GitHub issue API returned HTTP {error.code}") from None
    except (TimeoutError, OSError) as error:
        raise RuntimeError(f"GitHub issue API unavailable ({type(error).__name__})") from None


def upsert_issue(repository, token, incident_id, title, body, assignee="", opener=None):
    if not re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", repository):
        raise ValueError("repository is invalid")
    if not token:
        raise ValueError("GitHub token is not configured")
    api = f"https://api.github.com/repos/{repository}/issues"
    page = 1
    existing = None
    while page <= 10:
        _, issues, link = _api_request(api + "?" + urllib.parse.urlencode({"state": "all", "per_page": 100, "page": page}), token, opener=opener)
        if not isinstance(issues, list):
            raise RuntimeError("GitHub issue list response is invalid")
        for issue in issues:
            if MARKER.format(incident_id=incident_id) in issue.get("body", ""):
                existing = issue
                break
        if existing or 'rel="next"' not in link:
            break
        page += 1
    assignees = [assignee] if LOGIN.fullmatch(assignee or "") else []
    payload = {"title": title, "body": body}
    if existing is None:
        payload["assignees"] = assignees
        status, result, _ = _api_request(api, token, "POST", payload, opener)
    else:
        if assignees:
            payload["assignees"] = assignees
        status, result, _ = _api_request(f"{api}/{existing['number']}", token, "PATCH", payload, opener)
    if not isinstance(result, dict) or not isinstance(result.get("html_url"), str) or status not in {200, 201}:
        raise RuntimeError("GitHub did not confirm the incident issue")
    return result["html_url"], existing is not None


if __name__ == "__main__":
    try:
        raw_incident = base64.b64decode(os.environ["INCIDENT_METADATA_B64"], validate=True)
        incident = json.loads(raw_incident)
        if incident.get("incident_id") != os.environ["INCIDENT_ID"]:
            raise ValueError("incident metadata does not match workflow input")
        report = validate_report(os.environ.get("CODEX_REPORT", ""), incident, os.environ.get("INVESTIGATION_RESULT", ""), os.environ.get("AI_ENABLED", "false"))
        title = f"[{incident['environment'].upper()}][{incident['severity'].upper()}] {incident['alertname']}"
        if len(title) > 240:
            raise ValueError("alert title exceeded limit")
        body = render_report(incident, report, os.environ["GITHUB_RUN_URL"])
        if len(body.encode()) > 16 * 1024:
            raise ValueError("redacted issue body exceeded size limit")
        url, updated = upsert_issue(
            os.environ["GITHUB_REPOSITORY"], os.environ.get("GITHUB_TOKEN", ""),
            incident["incident_id"], title, body, os.environ.get("INCIDENT_OPERATOR", ""),
        )
        print(json.dumps({"event": "incident_issue_updated" if updated else "incident_issue_created", "incident_id": incident["incident_id"], "issue_url": url}))
    except (ValueError, RuntimeError, OSError, KeyError, json.JSONDecodeError) as error:
        print(f"incident report publication failed: {error}", file=sys.stderr)
        sys.exit(1)
