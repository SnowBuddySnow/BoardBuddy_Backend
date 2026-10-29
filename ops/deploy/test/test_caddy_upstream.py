"""Real Caddy 2.6 routing tests on disposable loopback ports; no deployment hosts."""
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
import importlib.util
import json
import os
from pathlib import Path
import socket
import subprocess
import sys
import tempfile
import threading
import time
from types import SimpleNamespace
import unittest
from unittest.mock import patch
from urllib.request import Request, urlopen
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HELPER = Path(__file__).resolve().parents[1] / 'caddy-upstream.py'
spec = importlib.util.spec_from_file_location('upstream', HELPER)
upstream = importlib.util.module_from_spec(spec)
spec.loader.exec_module(upstream)
BINARY = os.environ.get('CADDY_BINARY')


def unused_port():
    with socket.socket() as listener:
        listener.bind(('127.0.0.1', 0))
        return listener.getsockname()[1]


class ReloadRecoveryTest(unittest.TestCase):
    def test_rejected_reload_restores_file_and_previous_runtime_configuration(self):
        with tempfile.TemporaryDirectory() as directory:
            config = Path(directory) / 'Caddyfile'
            original = b'api.example {\n reverse_proxy 127.0.0.1:8080 { # retain transport\n }\n}\n'
            config.write_bytes(original)
            config.chmod(0o640)
            args = SimpleNamespace(config=str(config), host='api.example', ports=[8080, 8081],
                                   expected=8080, target=8081, caddy='caddy', admin='http://127.0.0.1:2019')
            previous = {'previous': True}
            replacement = {'replacement': True}
            with patch.object(upstream, 'current', return_value=(config, previous, 8080)), \
                 patch.object(upstream, 'adapt', return_value=replacement), \
                 patch.object(upstream, 'backend_port', return_value=8081), \
                 patch.object(upstream, 'request', side_effect=[OSError('rejected'), None]) as reload:
                with self.assertRaisesRegex(RuntimeError, 'previous route restored'):
                    upstream.switch(args)
            self.assertEqual(config.read_bytes(), original)
            self.assertEqual(config.stat().st_mode & 0o777, 0o640)
            self.assertEqual([call.args[1] for call in reload.call_args_list], [replacement, previous])

    def test_ambiguous_or_remote_upstreams_are_rejected(self):
        def route(upstreams):
            return {'match': [{'host': ['api.example']}],
                    'handle': [{'handler': 'reverse_proxy', 'upstreams': upstreams}]}
        for values in [[{'dial': '192.0.2.1:8080'}], [{'dial': '127.0.0.1:9999'}],
                       [{'dial': '127.0.0.1:8080'}, {'dial': '127.0.0.1:8081'}]]:
            with self.subTest(values=values), self.assertRaises(ValueError):
                upstream.backend_port(route(values), 'api.example', [8080, 8081])


@unittest.skipUnless(BINARY, 'Set CADDY_BINARY to the checksum-verified test binary')
class LiveCaddyTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        root = Path(self.directory.name)
        self.counts = Counter()
        self.lock = threading.Lock()
        self.started = threading.Event()
        self.release = threading.Event()
        self.addCleanup(self.release.set)
        outer = self

        class Backend(BaseHTTPRequestHandler):
            def log_message(self, *args): pass

            def do_GET(self):
                self.reply({'backend': self.server.label})

            def do_POST(self):
                identifier = self.rfile.read(int(self.headers['Content-Length'])).decode()
                with outer.lock:
                    outer.counts[identifier] += 1
                if identifier == 'in-flight':
                    outer.started.set()
                    outer.release.wait(10)
                self.reply({'backend': self.server.label, 'id': identifier})

            def reply(self, value):
                data = json.dumps(value).encode()
                self.send_response(200)
                self.send_header('Content-Length', str(len(data)))
                self.end_headers()
                self.wfile.write(data)

        self.backends = []
        for label in ['primary', 'candidate']:
            server = ThreadingHTTPServer(('127.0.0.1', 0), Backend)
            server.label = label
            threading.Thread(target=server.serve_forever, daemon=True).start()
            self.backends.append(server)
            self.addCleanup(server.server_close)
            self.addCleanup(server.shutdown)
        self.ports = [server.server_port for server in self.backends]
        self.public = unused_port()
        self.admin = f'http://127.0.0.1:{unused_port()}'
        self.config = root / 'Caddyfile'
        self.original = ('{\n admin ' + self.admin.removeprefix('http://') + '\n auto_https off\n}\n'
                         f'http://audit.local:{self.public} {{\n bind 127.0.0.1\n'
                         f' reverse_proxy 127.0.0.1:{self.ports[0]} {{ # production uses a directive block\n'
                         '  header_up X-Deployment-Test retained\n  transport http {\n   keepalive 60s\n  }\n }\n}\n')
        self.config.write_text(self.original)
        log = open(root / 'caddy.log', 'w')
        self.addCleanup(log.close)
        process = subprocess.Popen([BINARY, 'run', '--config', str(self.config), '--adapter', 'caddyfile'],
                                   stdout=log, stderr=log,
                                   env=os.environ | {'XDG_DATA_HOME': str(root / 'data'), 'XDG_CONFIG_HOME': str(root / 'config')})
        def stop():
            process.terminate()
            try: process.wait(timeout=10)
            except subprocess.TimeoutExpired:
                process.kill(); process.wait()
        self.addCleanup(stop)
        for _ in range(100):
            try:
                if self.http()['backend'] == 'primary': break
            except OSError:
                time.sleep(0.05)
        else:
            self.fail('Isolated Caddy failed to start: ' + (root / 'caddy.log').read_text())

    def http(self, identifier=None):
        request = Request(f'http://127.0.0.1:{self.public}/',
                          data=None if identifier is None else identifier.encode(), headers={'Host': 'audit.local'})
        with urlopen(request, timeout=10) as response:
            return json.load(response)

    def helper(self, action='check', expected=None, target=None, extra=()):
        command = [sys.executable, str(HELPER), action, '--config', str(self.config), '--caddy', BINARY,
                   '--admin', self.admin, '--host', 'audit.local', '--ports', *map(str, self.ports)]
        if action == 'switch': command += ['--expected', str(expected), '--target', str(target)]
        return subprocess.run(command + list(extra), capture_output=True, text=True, timeout=20)

    def test_get_post_and_in_flight_write_survive_both_handoffs_without_duplicate_writes(self):
        self.assertEqual(self.helper().stdout.strip(), str(self.ports[0]))
        responses = []
        with ThreadPoolExecutor(max_workers=3) as pool:
            slow = pool.submit(self.http, 'in-flight')
            self.assertTrue(self.started.wait(5))
            def traffic():
                for index in range(60):
                    responses.append(self.http())
                    responses.append(self.http(str(index)))
                    time.sleep(0.01)
            traffic_future = pool.submit(traffic)
            switching = pool.submit(self.helper, 'switch', self.ports[0], self.ports[1])
            time.sleep(0.15)
            self.release.set()
            result = switching.result()
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertEqual(slow.result()['backend'], 'primary')
            self.assertEqual(self.http()['backend'], 'candidate')
            self.assertEqual(self.config.read_text(), self.original.replace(f':{self.ports[0]} {{ #', f':{self.ports[1]} {{ #'))
            time.sleep(0.1)
            result = self.helper('switch', self.ports[1], self.ports[0])
            self.assertEqual(result.returncode, 0, result.stderr)
            traffic_future.result()
        self.assertEqual(len(responses), 120)
        self.assertEqual({response['backend'] for response in responses}, {'primary', 'candidate'})
        self.assertEqual(self.counts, Counter({str(index): 1 for index in range(60)}) + Counter({'in-flight': 1}))
        self.assertEqual(self.config.read_text(), self.original)
        self.assertEqual(self.http()['backend'], 'primary')

    def test_wrong_host_remote_admin_and_unreviewed_port_cannot_change_route(self):
        for extra in [('--host', 'other.local'), ('--admin', 'http://192.0.2.1:2019'), ('--target', '1')]:
            with self.subTest(extra=extra):
                result = self.helper('switch', self.ports[0], self.ports[1], extra)
                self.assertNotEqual(result.returncode, 0)
                self.assertEqual(self.config.read_text(), self.original)
                self.assertEqual(self.http()['backend'], 'primary')

    def test_host_proxy_environment_cannot_redirect_admin_traffic(self):
        with patch.dict(os.environ, {'http_proxy': 'http://127.0.0.1:1', 'HTTP_PROXY': 'http://127.0.0.1:1',
                                     'no_proxy': '', 'NO_PROXY': ''}):
            result = self.helper()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout.strip(), str(self.ports[0]))

    def test_persisted_runtime_mismatch_refuses_to_overwrite_either(self):
        for changed in [self.original.replace(f':{self.ports[0]} {{ #', f':{self.ports[1]} {{ #'),
                        self.original.replace('X-Deployment-Test retained', 'X-Deployment-Test edited')]:
            with self.subTest(changed=changed):
                self.config.write_text(changed)
                result = self.helper('switch', self.ports[0], self.ports[1])
                self.assertNotEqual(result.returncode, 0)
                self.assertIn('Persisted and running', result.stderr)
                self.assertEqual(self.config.read_text(), changed)
                self.assertEqual(self.http()['backend'], 'primary')


if __name__ == '__main__': unittest.main()
