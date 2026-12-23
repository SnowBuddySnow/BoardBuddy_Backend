from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "monitoring"))
import access_retention as retention

CONFIG = """api-stg.boardbuddy.kr {
    log {
        output file /var/log/caddy/api-stg-access.log {
            roll_size 100MiB
            roll_keep 10
            roll_keep_for 720h
        }
    }
    reverse_proxy 127.0.0.1:8080
}
"""


class AccessRetentionTests(unittest.TestCase):
    def test_limits_count_and_age_without_touching_other_sites(self):
        prod = CONFIG.replace("api-stg", "api")
        config, count = retention.plan(CONFIG + prod, "staging", 21, 2100)
        self.assertEqual(count, 20)
        self.assertEqual(config, CONFIG.replace("720h", "2160h").replace("roll_keep 10", "roll_keep 20") + prod)
        with self.assertRaises(ValueError):
            retention.plan(CONFIG, "staging", 21, 2099)

    def test_rejects_drift_or_wrong_host(self):
        for source in [CONFIG * 2, CONFIG.replace("api-stg", "api"),
                       CONFIG.replace("720h", "480h"), CONFIG.replace("roll_size", "roll_disabled\nroll_size")]:
            with self.assertRaises(ValueError):
                retention.plan(source, "staging", 20, 2200)

    def test_never_overwrites_live_file_or_prints_config(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "Caddyfile"
            path.write_text(CONFIG)
            args = [sys.executable, retention.__file__, "staging", str(path),
                    "--peak-mib-per-day", "20", "--log-budget-mib", "2200"]
            run = subprocess.run(args + [str(path)], capture_output=True)
            self.assertNotEqual(run.returncode, 0)
            self.assertEqual(path.read_text(), CONFIG)
            dest = path.with_suffix(".candidate")
            run = subprocess.run(args + [str(dest)], capture_output=True, check=True)
            self.assertNotIn(b"reverse_proxy", run.stdout + run.stderr)
            self.assertEqual(dest.stat().st_mode & 0o777, 0o600)
