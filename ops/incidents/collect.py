#!/usr/bin/env python3
"""Collect fixed, bounded and sanitized evidence for one authenticated incident."""
import base64
import datetime as dt
import json
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

from redact import redact_text, safe_log_line

HERE = os.path.dirname(os.path.abspath(__file__))
with open(os.path.join(HERE, "queries.json"), encoding="utf-8") as handle:
    TARGETS = json.load(handle)
with open(os.path.join(HERE, "worker", "config.json"), encoding="utf-8") as handle:
    SETTINGS = json.load(handle)

# These expressions are code-owned and are never accepted from alert metadata.
METRIC_QUERIES = {
    "BoardBuddyCpuPressure": ['100 - (avg by (host) (rate(node_cpu_seconds_total{mode="idle",environment="ENV"}[5m])) * 100)'],
    "BoardBuddyMemoryPressure": ['node_memory_MemAvailable_bytes{environment="ENV"}', 'node_memory_MemTotal_bytes{environment="ENV"}'],
    "BoardBuddyDiskPressure": ['node_filesystem_avail_bytes{mountpoint="/",environment="ENV"}', 'node_filesystem_size_bytes{mountpoint="/",environment="ENV"}'],
    "BoardBuddyBackendUnreachable": ['up{job="boardbuddy-backend",environment="ENV"}'],
    "BoardBuddyBackendServerErrors": ['sum by (environment) (rate(http_server_requests_seconds_count{status=~"5..",environment="ENV"}[5m]))'],
    "BoardBuddyBackendLatency": ['histogram_quantile(0.95, sum by (le) (rate(http_server_requests_seconds_bucket{environment="ENV"}[5m])))'],
    "BoardBuddyPublicHealthFailed": ['probe_success{job="boardbuddy-ENV-health"}'],
    "BoardBuddyTelemetryMissing": ['up{job="boardbuddy-node",environment="ENV"}'],
    "BoardBuddyContainerMissing": ['boardbuddy_container_present{environment="ENV"}'],
    "BoardBuddyContainerNotRunning": ['boardbuddy_container_running{environment="ENV"}'],
    "BoardBuddyContainerUnhealthy": ['boardbuddy_container_healthy{environment="ENV"}'],
    "BoardBuddyContainerMetricsStale": ['boardbuddy_container_metrics_last_run_timestamp_seconds{environment="ENV"}'],
    "BoardBuddyDatabaseMissing": ['boardbuddy_container_present{container="boardbuddy-mysql",environment="ENV"}'],
    "BoardBuddyDatabaseNotRunning": ['boardbuddy_container_running{container="boardbuddy-mysql",environment="ENV"}'],
    "BoardBuddyDatabaseUnhealthy": ['boardbuddy_container_healthy{container="boardbuddy-mysql",environment="ENV"}'],
    "BoardBuddyDatabaseRestarted": ['boardbuddy_container_restart_count{container="boardbuddy-mysql",environment="ENV"}'],
    "BoardBuddyBackendRestarted": ['boardbuddy_container_restart_count{container="boardbuddy-backend",environment="ENV"}'],
    "BoardBuddyBackupFailed": ['boardbuddy_backup_last_run_success{environment="ENV"}'],
    "BoardBuddyBackupStale": ['boardbuddy_backup_last_success_timestamp_seconds{environment="ENV"}'],
    "BoardBuddyBackupMetricsMissing": ['boardbuddy_backup_last_success_timestamp_seconds{environment="ENV"}'],
    "BoardBuddySimulation": ['vector(1)'],
}
SAFE_METRIC_LABELS = {
    "application", "environment", "host", "service", "job", "device", "mountpoint",
    "container", "mode", "status", "uri", "method", "le", "cpu", "unit", "fstype",
}
SAFE_URI_LABELS = {"/actuator/health", "/actuator/prometheus", "/api/auth/**", "UNKNOWN"}
INCIDENT_ID = re.compile(r"^[a-f0-9]{64}$")
MAX_RESPONSE_BYTES = 384 * 1024
MAX_EVIDENCE_BYTES = 64 * 1024
MAX_LOG_LINES = 80


def _https_url(base, suffix):
    parsed = urllib.parse.urlsplit(base)
    if parsed.scheme != "https" or not parsed.hostname or parsed.username or parsed.password or parsed.query or parsed.fragment:
        raise ValueError("Grafana endpoint must be HTTPS without embedded credentials or query parameters")
    return base.rstrip("/") + suffix


def _read_json(url, headers, timeout=8, opener=None):
    request = urllib.request.Request(url, headers=headers)
    try:
        with (opener or urllib.request.urlopen)(request, timeout=timeout) as response:
            raw = response.read(MAX_RESPONSE_BYTES + 1)
    except urllib.error.HTTPError as error:
        raise RuntimeError(f"evidence endpoint returned HTTP {error.code}") from None
    except (TimeoutError, OSError) as error:
        raise RuntimeError(f"evidence endpoint unavailable ({type(error).__name__})") from None
    if len(raw) > MAX_RESPONSE_BYTES:
        raise RuntimeError("evidence endpoint exceeded the response byte limit")
    try:
        return json.loads(raw), getattr(response, "status", 200)
    except (ValueError, UnicodeDecodeError):
        raise RuntimeError("evidence endpoint returned invalid JSON") from None


def fetch_json(url, user, token, timeout=8, opener=None):
    credentials = base64.b64encode(f"{user}:{token}".encode()).decode()
    return _read_json(url, {
        "authorization": f"Basic {credentials}",
        "accept": "application/json",
        "user-agent": "boardbuddy-incident-evidence",
    }, timeout=timeout, opener=opener)[0]


def _query_metrics(incident, start_s, end_s, opener=None):
    endpoint = os.environ.get("GRAFANA_PROMETHEUS_URL", "")
    username = os.environ.get("GRAFANA_METRICS_USER", "")
    token = os.environ.get("GRAFANA_METRICS_READ_TOKEN", "")
    if not (endpoint and username and token):
        return {"unavailable": "Prometheus query credentials are not configured"}
    queries = METRIC_QUERIES.get(incident["alertname"], [])
    results = []
    for template in queries[:4]:
        expression = template.replace("ENV", incident["environment"])
        params = urllib.parse.urlencode({"query": expression, "start": start_s, "end": end_s, "step": "60"})
        url = _https_url(endpoint, "/api/v1/query_range") + "?" + params
        try:
            response = fetch_json(url, username, token, opener=opener)
            if response.get("status") != "success":
                results.append({"unavailable": "Prometheus query returned an error"})
                continue
            series = response.get("data", {}).get("result", [])[:20]
            safe_series = []
            for item in series:
                raw_labels = item.get("metric", {})
                metric = {
                    key: redact_text(str(value))[:80]
                    for key, value in raw_labels.items()
                    if key in SAFE_METRIC_LABELS and (key != "uri" or value in SAFE_URI_LABELS)
                }
                values = item.get("values", [])
                safe_values = [[point[0], str(point[1])[:32]] for point in values[-31:] if isinstance(point, list) and len(point) == 2]
                safe_series.append({"labels": metric, "values": safe_values})
            results.append({"series": safe_series})
        except (RuntimeError, ValueError):
            results.append({"unavailable": "metrics query could not be collected"})
    return {"range_unix_seconds": [start_s, end_s], "results": results}


def _query_logs(incident, start_ns, end_ns, opener=None):
    endpoint = os.environ.get("GRAFANA_LOKI_URL", "")
    username = os.environ.get("GRAFANA_LOGS_USER", "")
    token = os.environ.get("GRAFANA_LOGS_READ_TOKEN", "")
    if not (endpoint and username and token):
        return {"unavailable": "Loki query credentials are not configured"}
    selector = TARGETS[incident["environment"]]["logs"]
    params = urllib.parse.urlencode({"query": selector, "start": start_ns, "end": end_ns, "limit": str(MAX_LOG_LINES), "direction": "backward"})
    try:
        response = fetch_json(_https_url(endpoint, "/loki/api/v1/query_range") + "?" + params, username, token, opener=opener)
        if response.get("status") != "success":
            return {"unavailable": "Loki query returned an error"}
        lines = []
        for stream in response.get("data", {}).get("result", [])[:20]:
            labels = {key: redact_text(str(value))[:80] for key, value in stream.get("stream", {}).items() if key in SAFE_METRIC_LABELS}
            for _, value in stream.get("values", []):
                lines.append({"labels": labels, "line": safe_log_line(value, 768)})
                if len(lines) >= MAX_LOG_LINES:
                    return {"lines": lines}
        return {"lines": lines}
    except (RuntimeError, ValueError):
        return {"unavailable": "log query could not be collected"}


def _github_headers(token):
    return {
        "authorization": f"Bearer {token}",
        "accept": "application/vnd.github+json",
        "x-github-api-version": "2022-11-28",
        "user-agent": "boardbuddy-incident-evidence",
    }


def _recent_deployments(incident, opener=None):
    token = os.environ.get("GITHUB_TOKEN", "")
    repository = os.environ.get("GITHUB_REPOSITORY", "")
    if not token or not re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", repository):
        return {"unavailable": "read-only deployment metadata is not configured"}
    environment = "production" if incident["environment"] == "production" else "staging"
    base = f"https://api.github.com/repos/{repository}/deployments"
    params = urllib.parse.urlencode({"environment": environment, "per_page": "5"})
    try:
        rows, _ = _read_json(base + "?" + params, _github_headers(token), timeout=6, opener=opener)
        if not isinstance(rows, list):
            return {"unavailable": "deployment metadata response was invalid"}
        deployments = []
        for row in rows[:5]:
            deployment_id = row.get("id")
            if not isinstance(deployment_id, int):
                continue
            record = {
                "environment": environment,
                "created_at": row.get("created_at", "")[:32],
                "ref": str(row.get("sha", ""))[:40],
            }
            try:
                statuses, _ = _read_json(f"{base}/{deployment_id}/statuses?per_page=1", _github_headers(token), timeout=6, opener=opener)
                status = statuses[0] if isinstance(statuses, list) and statuses else {}
                if status.get("state") in {"error", "failure", "inactive", "in_progress", "queued", "pending", "success"}:
                    record["status"] = status["state"]
                if isinstance(status.get("created_at"), str):
                    record["status_at"] = status["created_at"][:32]
            except (RuntimeError, ValueError):
                record["status"] = "unavailable"
            deployments.append(record)
        return {"records": deployments}
    except (RuntimeError, ValueError):
        return {"unavailable": "deployment metadata could not be collected"}


def _recent_commits(source_root, limit=8):
    try:
        result = subprocess.run(
            ["git", "-C", source_root, "log", f"-{limit}", "--date=iso-strict", "--format=%H%x09%aI%x09%s"],
            check=True, capture_output=True, text=True, timeout=5,
        )
    except (OSError, subprocess.SubprocessError):
        return {"unavailable": "local source history could not be collected"}
    commits = []
    for line in result.stdout.splitlines()[:limit]:
        parts = line.split("\t", 2)
        if len(parts) != 3 or not re.fullmatch(r"[a-f0-9]{40,64}", parts[0]):
            continue
        commits.append({"sha": parts[0][:12], "committed_at": parts[1][:32], "subject": safe_log_line(parts[2], 240)})
    return {"source_ref": os.environ.get("SOURCE_REF", ""), "records": commits}


def collect(incident, now=None, opener=None, source_root=None):
    environment = incident.get("environment")
    alertname = incident.get("alertname")
    definition = SETTINGS["alerts"].get(alertname)
    if (environment not in TARGETS or not definition or not INCIDENT_ID.fullmatch(str(incident.get("incident_id", "")))
            or incident.get("host") != SETTINGS["hosts"][environment]
            or incident.get("service") != definition["service"]
            or incident.get("severity") != definition["severity"]):
        raise ValueError("incident is outside the authenticated evidence allowlist")
    now = int(time.time() if now is None else now)
    end = dt.datetime.fromtimestamp(now, dt.timezone.utc).isoformat()
    start = dt.datetime.fromtimestamp(now - 1800, dt.timezone.utc).isoformat()
    target = TARGETS[environment]
    evidence = {"incident": incident, "window_utc": {"from": start, "to": end}}
    try:
        health_url = urllib.parse.urlsplit(target["health_url"])
        if health_url.scheme != "https" or not health_url.hostname:
            raise ValueError("configured health URL must be HTTPS")
        raw, status = _read_json(target["health_url"], {"accept": "application/json", "user-agent": "boardbuddy-incident-evidence"}, timeout=8, opener=opener)
        evidence["public_health"] = {
            "http_status": status,
            "status": raw.get("status") if raw.get("status") in {"UP", "DOWN", "OUT_OF_SERVICE", "UNKNOWN"} else "unrecognized",
            "revision": redact_text(str(raw.get("revision", "unknown")))[:100],
        }
    except (RuntimeError, ValueError):
        evidence["public_health"] = {"unavailable": "public health could not be collected"}
    evidence["metrics"] = _query_metrics(incident, str(now - 1800), str(now), opener)
    evidence["logs"] = _query_logs(incident, str((now - 1800) * 1_000_000_000), str(now * 1_000_000_000), opener)
    evidence["deployments"] = _recent_deployments(incident, opener)
    evidence["git_history"] = _recent_commits(source_root or os.getcwd())
    encoded = json.dumps(evidence, separators=(",", ":"), ensure_ascii=False).encode()
    if len(encoded) > MAX_EVIDENCE_BYTES:
        lines = evidence.get("logs", {}).get("lines", [])
        while lines and len(encoded) > MAX_EVIDENCE_BYTES:
            lines.pop()
            encoded = json.dumps(evidence, separators=(",", ":"), ensure_ascii=False).encode()
    if len(encoded) > MAX_EVIDENCE_BYTES:
        raise RuntimeError("sanitized evidence exceeded size limit")
    return evidence


if __name__ == "__main__":
    try:
        raw = base64.b64decode(os.environ["INCIDENT_METADATA_B64"], validate=True)
        incident = json.loads(raw)
        result = collect(incident)
        with open(os.path.join(os.environ["RUNNER_TEMP"], "incident-evidence.json"), "w", encoding="utf-8") as handle:
            json.dump(result, handle, separators=(",", ":"), ensure_ascii=False)
        print("Collected bounded sanitized incident evidence.")
    except (ValueError, RuntimeError, OSError, KeyError, json.JSONDecodeError) as error:
        print(f"evidence collection failed: {error}", file=sys.stderr)
        sys.exit(1)
