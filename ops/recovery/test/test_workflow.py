"""Execute the workflow's real planner without SSH, credentials, or GitHub calls."""
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import textwrap
import unittest


WORKFLOW = Path(__file__).resolve().parents[3] / '.github' / 'workflows' / 'automated-recovery.yml'


class WorkflowPlanTests(unittest.TestCase):
    def plan(self, event='workflow_dispatch', environment='staging', ref='refs/heads/develop', **flags):
        match = re.search(r"(?ms)^(?P<indent> +)python3 - <<'PY'\n(?P<code>.*?)^(?P=indent)PY$",
                          WORKFLOW.read_text())
        self.assertIsNotNone(match, 'Workflow planner Python block is missing')
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / 'output'
            env = {'PATH': os.environ.get('PATH', ''), 'EVENT_NAME': event,
                   'SELECTED_ENVIRONMENT': environment, 'SELECTED_REF': ref,
                   'STAGING_ENABLED': 'false', 'PRODUCTION_ENABLED': 'false',
                   'GITHUB_OUTPUT': str(output), **flags}
            result = subprocess.run([sys.executable, '-c', textwrap.dedent(match['code'])], env=env,
                                    capture_output=True, text=True, timeout=5)
            value = json.loads(output.read_text().split('=', 1)[1]) if output.exists() else None
            return result, value

    def test_matching_manual_environment_and_ref_are_planned(self):
        for environment, ref in [('staging', 'refs/heads/develop'), ('production', 'refs/heads/main')]:
            with self.subTest(environment=environment):
                result, value = self.plan(environment=environment, ref=ref)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual(value, [environment])

    def test_wrong_manual_ref_fails_instead_of_silently_succeeding(self):
        for environment, ref in [('staging', 'refs/heads/main'), ('production', 'refs/heads/develop'),
                                 ('staging', 'refs/heads/feature'), ('production', 'refs/tags/release')]:
            with self.subTest(environment=environment, ref=ref):
                result, value = self.plan(environment=environment, ref=ref)
                self.assertNotEqual(result.returncode, 0)
                self.assertIsNone(value)

    def test_schedule_plans_only_explicitly_enabled_environments(self):
        for staging, production, expected in [('false', 'false', []), ('true', 'false', ['staging']),
                                               ('false', 'true', ['production']),
                                               ('true', 'true', ['staging', 'production'])]:
            with self.subTest(staging=staging, production=production):
                result, value = self.plan(event='schedule', ref='refs/heads/main',
                                          STAGING_ENABLED=staging, PRODUCTION_ENABLED=production)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual(value, expected)

    def test_schedule_rejects_a_non_default_ref(self):
        result, value = self.plan(event='schedule', ref='refs/heads/develop', STAGING_ENABLED='true')
        self.assertNotEqual(result.returncode, 0)
        self.assertIsNone(value)


if __name__ == '__main__':
    unittest.main()
