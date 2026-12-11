import contextlib
import importlib.util
import io
import json
import os
from pathlib import Path
import sys
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("flag_cli", Path(__file__).resolve().parents[1] / "cli.py")
cli = importlib.util.module_from_spec(spec)
spec.loader.exec_module(cli)


class CliTest(unittest.TestCase):
    def test_rejects_remote_plaintext_credentials_and_url_queries(self):
        for url in ["http://example.com/api", "http://127.0.0.1.evil.test/api", "https://user:pass@example.com/api", "https://example.com/api?secret=abc", "ftp://localhost/api"]:
            with self.subTest(url=url), self.assertRaises(cli.InputError):
                cli.validate_url(url)
        for url in ["http://127.0.0.1:8080/api", "http://[::1]:8080/api", "http://localhost/api", "https://api.boardbuddy.kr/api"]:
            self.assertEqual(cli.validate_url(url), url)

    def test_compare_and_set_conflicts_stop_and_redirects_do_not_forward_tokens(self):
        calls = []
        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def do_GET(self):
                calls.append((self.path, self.headers.get("Authorization")))
                if self.path == "/api/redirect":
                    self.send_response(302)
                    self.send_header("Location", "/api/leak")
                    self.end_headers()
                    return
                body = json.dumps({"flags": [{"key": "checkout", "enabled": False, "source": "DEFAULT"}]}).encode()
                self.send_response(200)
                self.end_headers()
                self.wfile.write(body)

            def do_PUT(self):
                calls.append(json.loads(self.rfile.read(int(self.headers["Content-Length"]))))
                self.send_response(409)
                self.end_headers()

        server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        worker = threading.Thread(target=server.serve_forever, daemon=True)
        worker.start()
        base = f"http://127.0.0.1:{server.server_port}/api"
        try:
            with patch.dict(os.environ, {"OPERATOR_TOKEN": "synthetic-secret"}), contextlib.redirect_stdout(io.StringIO()) as output:
                with self.assertRaisesRegex(cli.ApiError, "409"):
                    cli.main(["--env", "local", "--base-url", base, "set", "checkout", "on", "--reason", "launch"])
                self.assertNotIn("synthetic-secret", output.getvalue())
            self.assertEqual(calls[-1], {"enabled": True, "expectedEnabled": False, "reason": "launch"})
            with self.assertRaisesRegex(cli.ApiError, "302"):
                cli.request(base, "synthetic-secret", "/redirect")
            self.assertFalse(any(isinstance(call, tuple) and call[0] == "/api/leak" for call in calls))
        finally:
            server.shutdown()
            server.server_close()
            worker.join(2)

    def test_input_errors_do_not_send_requests(self):
        with patch.dict(os.environ, {"OPERATOR_TOKEN": "synthetic-secret"}), patch.object(cli, "request") as request:
            for args in [["--env", "local", "set", "checkout", "on", "--reason", " "], ["--env", "local", "set", "Uppercase", "on", "--reason", "test"]]:
                with self.assertRaises(cli.InputError):
                    cli.main(args)
            request.assert_not_called()
