#!/usr/bin/env python3
"""Exercise the real k6 script against a loopback contract stub; no credentials or DB."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

SCRIPT = Path(__file__).with_name("waitlist.js").resolve()
K6 = os.environ.get("BOARD_BUDDY_K6_BIN", "k6")


class ScriptContractTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory(prefix="boardbuddy-k6-contract-")
        self.users = Path(self.directory.name) / "users.json"
        self.users.write_text(json.dumps([{"accountId": 1, "token": "synthetic-contract-token"}]))
        self.requests = []
        self.reject_application = False
        self.reject_auth = False
        test = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *_):
                pass

            def do_POST(self):
                body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
                test.requests.append(("POST", self.path, body))
                self.reply(201, {"data": {"results": [{"success": not test.reject_application,
                    "date": "2099-01-01", "reservationId": 42, "status": "WAITING", "waitlistPosition": 1}]}})

            def do_GET(self):
                test.requests.append(("GET", self.path, None))
                self.reply(200, {"data": {"reservationDate": "2099-01-01", "reservations": []}})

            def reply(self, status, body):
                self.send_response(401 if test.reject_auth else status)
                self.send_header("Content-Type", "application/json")
                self.end_headers()
                self.wfile.write(json.dumps(body).encode())

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.origin = f"http://127.0.0.1:{self.server.server_port}"

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join()
        self.directory.cleanup()

    def run_k6(self, **changes):
        # Clear task-specific overrides; inherited secrets are never needed by the stub.
        env = {"PATH": os.environ.get("PATH", "/usr/bin:/bin"), "HOME": self.directory.name,
            "BASE_URL": self.origin, "CONFIRM_TARGET": self.origin, "TARGET_ENV": "local",
            "CREW_ID": "7", "RESERVATION_DATE": "2099-01-01", "USERS_FILE": str(self.users),
            "WRITE_MODE": "replay", "READS_PER_WRITE": "1", "STAGE_SECONDS": "3", "MODE": "smoke"}
        env.update(changes)
        return subprocess.run([K6, "run", "--quiet", str(SCRIPT)], env=env, text=True,
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=30)

    def test_matching_origin_is_required(self):
        result = self.run_k6(CONFIRM_TARGET="")
        self.assertNotEqual(result.returncode, 0, result.stdout)
        self.assertEqual(self.requests, [])

    def test_production_target_is_refused(self):
        result = self.run_k6(BASE_URL="https://api.example.com", CONFIRM_TARGET="https://api.example.com", TARGET_ENV="staging")
        self.assertNotEqual(result.returncode, 0, result.stdout)
        self.assertEqual(self.requests, [])

    def inspect_k6(self, origin, target_env="staging"):
        # `k6 inspect` runs only the init code (the target guard); it never sends a request.
        env = {"PATH": os.environ.get("PATH", "/usr/bin:/bin"), "HOME": self.directory.name,
            "BASE_URL": origin, "CONFIRM_TARGET": origin, "TARGET_ENV": target_env,
            "CREW_ID": "7", "RESERVATION_DATE": "2099-01-01", "USERS_FILE": str(self.users), "MODE": "smoke"}
        return subprocess.run([K6, "inspect", str(SCRIPT)], env=env, text=True,
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=30)

    def test_configured_staging_api_origin_is_accepted(self):
        result = self.inspect_k6("https://api-stg.boardbuddy.kr")
        self.assertEqual(result.returncode, 0, result.stdout)
        self.assertEqual(self.requests, [])

    def test_production_lookalike_and_http_staging_origins_are_refused(self):
        for origin, target_env in [
            ("https://api.boardbuddy.kr", "staging"),
            ("https://api-stg.boardbuddy.kr.example.com", "staging"),
            ("https://api-stgx.boardbuddy.kr", "staging"),
            ("https://xapi-stg.boardbuddy.kr", "staging"),
            ("http://api-stg.boardbuddy.kr", "staging"),
            ("https://api-stg.boardbuddy.kr", "local"),
        ]:
            with self.subTest(origin=origin, target_env=target_env):
                result = self.inspect_k6(origin, target_env)
                self.assertNotEqual(result.returncode, 0, result.stdout)
                self.assertIn("Only loopback local or HTTPS stg/staging hosts are supported", result.stdout)
        self.assertEqual(self.requests, [])

    def test_userinfo_cannot_disguise_a_production_host(self):
        result = self.run_k6(BASE_URL="https://stg.example.com@api.example.com", CONFIRM_TARGET="https://stg.example.com@api.example.com", TARGET_ENV="staging")
        self.assertNotEqual(result.returncode, 0, result.stdout)
        self.assertEqual(self.requests, [])

    def test_high_load_needs_opt_in(self):
        result = self.run_k6(MODE="load")
        self.assertNotEqual(result.returncode, 0, result.stdout)
        self.assertEqual(self.requests, [])

    def test_unique_run_does_not_silently_reuse_accounts(self):
        result = self.run_k6(WRITE_MODE="unique")
        self.assertNotEqual(result.returncode, 0, result.stdout)
        self.assertIn("synthetic users", result.stdout)
        self.assertEqual(self.requests, [])

    def test_waiting_and_idempotent_success_are_expected(self):
        result = self.run_k6()
        self.assertEqual(result.returncode, 0, result.stdout)
        methods = [r[0] for r in self.requests]
        self.assertIn("POST", methods)
        self.assertIn("GET", methods)
        for method, path, body in self.requests:
            if method == "POST":
                self.assertEqual(path, "/api/crews/7/reservations")
                self.assertEqual(body, {"dates": ["2099-01-01"], "stayPolicyVersion": 1})
            else:
                self.assertEqual(path, "/api/crews/7/reservations/days/2099-01-01")

    def test_http_201_with_failed_application_result_fails_thresholds(self):
        self.reject_application = True
        result = self.run_k6()
        self.assertNotEqual(result.returncode, 0, result.stdout)
        self.assertIn("application_failed", result.stdout)
        self.assertTrue(self.requests)

    def test_authentication_errors_fail_thresholds(self):
        self.reject_auth = True
        result = self.run_k6()
        self.assertNotEqual(result.returncode, 0, result.stdout)
        self.assertIn("http_req_failed", result.stdout)


if __name__ == "__main__":
    unittest.main()
