import hashlib
import fnmatch
import re
import hmac
import json
import os
import subprocess
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from collect import collect, METRIC_QUERIES
from publish import MARKER, render_report, upsert_issue, validate_report
from redact import redact_text
from simulate_staging import build_signed_webhook, worker_endpoint


class FakeResponse:
    def __init__(self, value, status=200, link=""):
        self.raw = value if isinstance(value, bytes) else json.dumps(value).encode("utf-8")
        self.status = status
        self.headers = {"Link": link}

    def read(self, limit=-1):
        return self.raw if limit < 0 else self.raw[:limit]

    def __enter__(self):
        return self

    def __exit__(self, *args):
        return False


class IncidentToolTests(unittest.TestCase):
    def test_installer_checks_the_compose_host_metrics_mapping(self):
        root = Path(__file__).resolve().parents[3]
        installer = (root / "ops/monitoring/agent/install-agent.sh").read_text()
        validator = re.search(r"python3 -c '([^']+)' \"\$\{backend_ports\}\"", installer).group(1)
        app = {"HostIp": "127.0.0.1", "HostPort": "8080"}
        metrics = {"HostIp": "127.0.0.1", "HostPort": "9091"}
        cases = [
            ({"8080/tcp": [app, metrics]}, True),
            ({"8080/tcp": [app]}, False),
            ({"9091/tcp": [metrics]}, False),
            ({"8080/tcp": [app, {**metrics, "HostIp": "0.0.0.0"}]}, False),
            ({"8080/tcp": [metrics, {**metrics, "HostIp": "::"}]}, False),
            ({"8080/tcp": [metrics], "9091/tcp": [metrics]}, False),
            ({"8080/tcp": None}, False),
        ]
        for ports, allowed in cases:
            with self.subTest(ports=ports):
                result = subprocess.run([sys.executable, "-c", validator, json.dumps(ports)], capture_output=True)
                self.assertEqual(result.returncode == 0, allowed)

    def test_monitoring_paths_do_not_trigger_backend_deployment(self):
        root = Path(__file__).resolve().parents[3]
        workflow = (root / ".github/workflows/ci-cd.yml").read_text()
        ignore_section = workflow.split("paths-ignore:", 1)[1].split("pull_request:", 1)[0]
        patterns = re.findall(r"- '([^']+)'", ignore_section)
        for name in ["ops/incidents/worker/src/state.ts", "ops/monitoring/agent/config.alloy",
                     "infra/observability/cloudflare.tf", ".github/codex/prompts/incident-investigation.md",
                     ".github/workflows/incident-investigation.yml"]:
            self.assertTrue(any(fnmatch.fnmatchcase(name, pattern) for pattern in patterns), name)
        self.assertFalse(any(fnmatch.fnmatchcase("src/main/Application.kt", pattern) for pattern in patterns))

    def test_alloy_replacements_redact_the_captured_secret_values(self):
        root = Path(__file__).resolve().parents[3]
        config = (root / "ops/monitoring/agent/config.alloy").read_text()
        line = 'ERROR {"authorization":"Bearer JsonSecret"} Bearer BearerSecret password=QuerySecret person@example.com 010-1234-5678 203.0.113.9'
        for stage in re.findall(r"stage\.replace\s*\{(.*?)\n\s*\}", config, re.S):
            pattern = json.loads(re.search(r'expression\s*=\s*("(?:[^"\\]|\\.)*")', stage).group(1))
            replacement = json.loads(re.search(r'replace\s*=\s*("(?:[^"\\]|\\.)*")', stage).group(1))
            compiled = re.compile(pattern)
            self.assertEqual(compiled.groups, 1)
            self.assertNotIn("$1", replacement)
            def replace_capture(match):
                begin, end = match.span(1)
                return match.group(0)[:begin - match.start()] + replacement + match.group(0)[end - match.start():]
            line = compiled.sub(replace_capture, line)
        for value in ["JsonSecret", "BearerSecret", "QuerySecret", "person@example.com", "010-1234-5678", "203.0.113.9"]:
            self.assertNotIn(value, line)

    def test_alloy_backend_pipeline_parses_json_levels_tails_candidate_logs_and_preserves_json_on_redaction(self):
        root = Path(__file__).resolve().parents[3]
        config = (root / "ops/monitoring/agent/config.alloy").read_text()
        self.assertIn('/var/lib/docker/volumes/boardbuddy_backend_logs/_data/application*.log', config)
        self.assertIn('stage.json {', config)
        self.assertIn('level = "level"', config)
        self.assertIn('parsed_level!~"(?i)^(WARN|ERROR|FATAL)$"', config)
        self.assertIn('{service="system"} !~ "(?i)\\\\b(warn(?:ing)?|error|failed|failure|fatal|panic)\\\\b"', config)

        structured_line = json.dumps({
            "timestamp": "2026-12-20T00:00:00Z",
            "level": "ERROR",
            "logger": "c.b.b.c.f.HttpAccessLogFilter",
            "message": "authorization: Bearer SecretTok token=QuerySecret user_id=42 person@example.com 010-1234-5678 203.0.113.9",
            "requestId": "550e8400-e29b-41d4-a716-446655440000",
            "environment": "staging",
            "revision": "abc123",
        })
        redacted = structured_line
        for stage in re.findall(r"stage\.replace\s*\{(.*?)\n\s*\}", config, re.S):
            pattern = json.loads(re.search(r'expression\s*=\s*("(?:[^"\\]|\\.)*")', stage).group(1))
            replacement = json.loads(re.search(r'replace\s*=\s*("(?:[^"\\]|\\.)*")', stage).group(1))
            compiled = re.compile(pattern)
            def replace_capture(match):
                begin, end = match.span(1)
                return match.group(0)[:begin - match.start()] + replacement + match.group(0)[end - match.start():]
            redacted = compiled.sub(replace_capture, redacted)
        parsed = json.loads(redacted)
        self.assertEqual(parsed["level"], "ERROR")
        self.assertEqual(parsed["requestId"], "550e8400-e29b-41d4-a716-446655440000")
        self.assertEqual(parsed["revision"], "abc123")
        for secret in ["SecretTok", "QuerySecret", "person@example.com", "010-1234-5678", "203.0.113.9"]:
            self.assertNotIn(secret, redacted)

    def test_alloy_replacements_handle_escaped_json_tokens_escaped_quotes_and_pre_redacted_764b_lines(self):
        root = Path(__file__).resolve().parents[3]
        config = (root / "ops/monitoring/agent/config.alloy").read_text()
        stages = []
        for stage in re.findall(r"stage\.replace\s*\{(.*?)\n\s*\}", config, re.S):
            pattern = json.loads(re.search(r'expression\s*=\s*("(?:[^"\\]|\\.)*")', stage).group(1))
            replacement = json.loads(re.search(r'replace\s*=\s*("(?:[^"\\]|\\.)*")', stage).group(1))
            stages.append((re.compile(pattern), replacement))

        def apply_stages(raw):
            out = raw
            for compiled, replacement in stages:
                def replace_capture(match):
                    begin, end = match.span(1)
                    return match.group(0)[:begin - match.start()] + replacement + match.group(0)[end - match.start():]
                out = compiled.sub(replace_capture, out)
            return out

        # 1. Escaped JSON tokens & escaped quotes inside JSON values must redact without corrupting outer JSON
        escaped_json_line = json.dumps({
            "timestamp": "2026-12-20T00:00:00Z",
            "level": "ERROR",
            "logger": "c.b.Auth",
            "message": 'Upstream body {"token":"my\\"JsonSecret","password":"p\\"Secret"}',
            "requestId": "550e8400-e29b-41d4-a716-446655440000",
            "environment": "staging",
            "revision": "abc123",
        })
        redacted_escaped = apply_stages(escaped_json_line)
        parsed_escaped = json.loads(redacted_escaped)
        self.assertEqual(parsed_escaped["level"], "ERROR")
        self.assertNotIn("JsonSecret", redacted_escaped)
        self.assertNotIn("p\\\"Secret", redacted_escaped)
        self.assertNotIn("Secret", redacted_escaped)

        # 2. Direct JSON object containing escaped quotes inside a secret value must remain valid JSON
        direct_json_line = '{"token":"my\\"DirectSecret","level":"ERROR"}'
        redacted_direct = apply_stages(direct_json_line)
        parsed_direct = json.loads(redacted_direct)
        self.assertEqual(parsed_direct["token"], "[REDACTED]")
        self.assertNotIn("DirectSecret", redacted_direct)

        # 3. Pre-redacted 764-byte backend JSON entry containing `code=[REDACTED]` must stay idempotent and <= 768B
        prefix_obj = {
            "timestamp": "2026-12-20T00:00:00Z",
            "level": "WARN",
            "logger": "c.b.Auth",
            "message": "code=[REDACTED] ",
            "requestId": "550e8400-e29b-41d4-a716-446655440000",
            "environment": "staging",
            "revision": "abc123",
        }
        pad_len = 764 - len(json.dumps(prefix_obj).encode("utf-8"))
        prefix_obj["message"] += "a" * pad_len
        line_764 = json.dumps(prefix_obj)
        self.assertEqual(len(line_764.encode("utf-8")), 764)

        after_alloy = apply_stages(line_764)
        self.assertEqual(after_alloy, line_764)
        self.assertLessEqual(len(after_alloy.encode("utf-8")), 768)
        self.assertEqual(json.loads(after_alloy)["level"], "WARN")

        # 4. camelCase compound secret keys redact cleanly while 764-byte `zipcode=x` does NOT trigger `code=` redaction
        camel_line = json.dumps({
            "timestamp": "2026-12-20T00:00:00Z",
            "level": "ERROR",
            "logger": "c.b.Auth",
            "message": '{"accessToken":"secret123","refreshToken":"secret456"} accessToken=q1 refreshToken=q2',
            "requestId": "550e8400-e29b-41d4-a716-446655440000",
            "environment": "staging",
            "revision": "abc123",
        })
        redacted_camel = apply_stages(camel_line)
        self.assertNotIn("secret123", redacted_camel)
        self.assertNotIn("secret456", redacted_camel)
        self.assertNotIn("=q1", redacted_camel)
        self.assertNotIn("=q2", redacted_camel)
        self.assertEqual(json.loads(redacted_camel)["level"], "ERROR")

        zip_obj = {
            "timestamp": "2026-12-20T00:00:00Z",
            "level": "WARN",
            "logger": "c.b.Auth",
            "message": "zipcode=x ",
            "requestId": "550e8400-e29b-41d4-a716-446655440000",
            "environment": "staging",
            "revision": "abc123",
        }
        zip_obj["message"] += "z" * (764 - len(json.dumps(zip_obj).encode("utf-8")))
        zip_line_764 = json.dumps(zip_obj)
        self.assertEqual(len(zip_line_764.encode("utf-8")), 764)
        after_alloy_zip = apply_stages(zip_line_764)
        self.assertEqual(after_alloy_zip, zip_line_764)
        self.assertLessEqual(len(after_alloy_zip.encode("utf-8")), 768)
        self.assertIn("zipcode=x ", after_alloy_zip)

    def test_metric_selectors_quote_environment_values(self):
        for templates in METRIC_QUERIES.values():
            for template in templates:
                query = template.replace("ENV", "staging")
                if "environment=" in query:
                    self.assertIn('environment="staging"', query)
                    self.assertNotIn("environment=staging", query)

    def test_redactor_removes_credentials_contact_data_and_urls(self):
        value = redact_text("Authorization: Bearer abc.def email=person@example.com phone=010-1234-5678 https://x.test/path?token=secret 203.0.113.9")
        self.assertNotIn("abc.def", value)
        self.assertNotIn("person@example.com", value)
        self.assertNotIn("010-1234-5678", value)
        self.assertNotIn("token=secret", value)
        self.assertNotIn("203.0.113.9", value)

    def test_signed_simulation_is_staging_only_and_uses_raw_body(self):
        secret = "s" * 64
        timestamp, signature, body = build_signed_webhook(secret, now=1_798_000_000, fingerprint="a" * 32)
        self.assertEqual(timestamp, "1798000000")
        expected = hmac.new(secret.encode(), timestamp.encode() + b":" + body, hashlib.sha256).hexdigest()
        self.assertEqual(signature, expected)
        event = json.loads(body)["alerts"][0]
        self.assertEqual(event["labels"]["environment"], "staging")
        self.assertEqual(event["labels"]["host"], "boardbuddy-stg")
        self.assertEqual(event["labels"]["simulated"], "true")
        self.assertNotIn("production", body.decode())

    def test_simulator_accepts_only_workers_dev_base_url(self):
        self.assertEqual(worker_endpoint("https://boardbuddy-incident-ingress.example.workers.dev"), "https://boardbuddy-incident-ingress.example.workers.dev/v1/grafana")
        for value in (
            "http://worker.example.workers.dev",
            "https://127.0.0.1.workers.dev",
            "https://worker.example.workers.dev/v1/grafana",
            "https://user:pass@worker.example.workers.dev",
            "https://worker.example.workers.dev/?target=production",
            "https://worker.example.com",
        ):
            with self.subTest(value=value), self.assertRaises(ValueError):
                worker_endpoint(value)

    def test_evidence_collection_uses_fixed_queries_and_redacts_all_external_evidence(self):
        incident = {
            "schema_version": 1,
            "incident_id": "a" * 64,
            "environment": "staging",
            "alertname": "BoardBuddyPublicHealthFailed",
            "severity": "critical",
            "host": "boardbuddy-stg",
            "service": "synthetic",
            "starts_at": "2026-10-30T10:00:00Z",
            "received_at": "2026-10-30T10:01:00Z",
            "simulated": False,
        }
        calls = []

        def opener(request, timeout=0):
            url = request.full_url
            calls.append(url)
            if url.endswith("/actuator/health"):
                return FakeResponse({"status": "UP", "revision": "abc123 email=private@example.com"})
            if url.startswith("https://prometheus.example.net/"):
                return FakeResponse({"status": "success", "data": {"result": [{
                    "metric": {"environment": "staging", "host": "boardbuddy-stg", "uri": "/api/auth/reset?email=private@example.com", "token": "drop-this"},
                    "values": [[1793350000, "1"]],
                }]}})
            if url.startswith("https://logs.example.net/"):
                return FakeResponse({"status": "success", "data": {"result": [{
                    "stream": {"environment": "staging", "host": "boardbuddy-stg", "service": "boardbuddy-backend"},
                    "values": [["1793350000000000000", "Authorization: Bearer abc.def email=private@example.com" ]],
                }]}})
            if url.endswith("/deployments?environment=staging&per_page=5"):
                return FakeResponse([{"id": 123, "sha": "b" * 40, "created_at": "2026-10-30T09:00:00Z"}])
            if url.endswith("/deployments/123/statuses?per_page=1"):
                return FakeResponse([{"state": "success", "created_at": "2026-10-30T09:00:01Z"}])
            raise AssertionError(f"unexpected evidence URL: {url}")

        env = {
            "GRAFANA_PROMETHEUS_URL": "https://prometheus.example.net",
            "GRAFANA_METRICS_USER": "metrics-id",
            "GRAFANA_METRICS_READ_TOKEN": "test-metrics-token",
            "GRAFANA_LOKI_URL": "https://logs.example.net",
            "GRAFANA_LOGS_USER": "logs-id",
            "GRAFANA_LOGS_READ_TOKEN": "test-logs-token",
            "GITHUB_TOKEN": "test-github-token",
            "GITHUB_REPOSITORY": "SnowBuddySnow/BoardBuddy_Backend",
            "SOURCE_REF": "develop",
        }
        with patch.dict(os.environ, env, clear=False), tempfile.TemporaryDirectory() as root:
            evidence = collect(incident, now=1793350060, opener=opener, source_root=root)

        serialized = json.dumps(evidence)
        self.assertEqual(evidence["public_health"]["status"], "UP")
        self.assertEqual(evidence["deployments"]["records"][0]["status"], "success")
        self.assertIn("REDACTED", serialized)
        self.assertNotIn("abc.def", serialized)
        self.assertNotIn("private@example.com", serialized)
        self.assertNotIn("drop-this", serialized)
        self.assertTrue(any("query_range" in url for url in calls))
        self.assertTrue(all("token=" not in url for url in calls))
        self.assertLessEqual(len(serialized.encode()), 64 * 1024)

    def test_report_fallback_is_canonical_and_output_is_redacted(self):
        incident = {
            "incident_id": "c" * 64,
            "environment": "staging",
            "severity": "warning",
            "host": "boardbuddy-stg",
            "service": "host",
            "alertname": "BoardBuddyCpuPressure",
            "starts_at": "2026-10-30T10:00:00Z",
            "received_at": "2026-10-30T10:01:00Z",
            "simulated": True,
        }
        report = validate_report("not json", incident, "skipped", "false")
        self.assertEqual(report["incident_id"], incident["incident_id"])
        self.assertFalse(report["execution_performed"])
        body = render_report(incident, report, "https://github.com/SnowBuddySnow/BoardBuddy_Backend/actions/runs/1")
        self.assertIn(MARKER.format(incident_id=incident["incident_id"]), body)
        self.assertIn("Simulation:** yes", body)
        self.assertIn("No action was performed", body)

    def test_issue_upsert_is_idempotent(self):
        incident_id = "d" * 64
        stored = []

        def opener(request, timeout=0):
            method = request.get_method()
            if method == "GET":
                return FakeResponse(stored)
            body = json.loads(request.data)
            if method == "POST":
                stored.append({"number": 17, "body": body["body"], "html_url": "https://github.com/SnowBuddySnow/BoardBuddy_Backend/issues/17"})
                return FakeResponse(stored[-1], status=201)
            if method == "PATCH":
                stored[0].update(body)
                return FakeResponse(stored[0], status=200)
            raise AssertionError(method)

        marked_body = f"initial\n{MARKER.format(incident_id=incident_id)}"
        first = upsert_issue("SnowBuddySnow/BoardBuddy_Backend", "test-token", incident_id, "[STAGING] test", marked_body, "jake-ops", opener=opener)
        second = upsert_issue("SnowBuddySnow/BoardBuddy_Backend", "test-token", incident_id, "[STAGING] updated", "updated", "jake-ops", opener=opener)
        self.assertEqual(first, ("https://github.com/SnowBuddySnow/BoardBuddy_Backend/issues/17", False))
        self.assertEqual(second, ("https://github.com/SnowBuddySnow/BoardBuddy_Backend/issues/17", True))
        self.assertEqual(len(stored), 1)
        self.assertEqual(stored[0]["assignees"], ["jake-ops"])


if __name__ == "__main__":
    unittest.main()
