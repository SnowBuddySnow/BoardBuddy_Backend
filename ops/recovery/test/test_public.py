import importlib.util
import io
import json
from pathlib import Path
import unittest
from unittest.mock import patch


SPEC = importlib.util.spec_from_file_location('public', Path(__file__).parents[1] / 'verify-public.py')
public = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(public)
REVISION = 'a' * 40


class PublicVerificationTests(unittest.TestCase):
    def test_both_environments_require_exact_public_health_readiness_and_revision(self):
        for environment, host in [('staging', 'api-stg.boardbuddy.kr'), ('production', 'api.boardbuddy.kr')]:
            calls = []

            class Opener:
                def open(self, url, timeout):
                    calls.append((url, timeout))
                    return io.BytesIO(json.dumps({'revision': REVISION} if url.endswith('/info')
                                                 else {'status': 'UP'}).encode())

            with self.subTest(environment=environment), patch.object(public, 'build_opener', return_value=Opener()):
                public.verify(environment, REVISION)
                self.assertEqual(calls, [(f'https://{host}/actuator/{path}', 10)
                                         for path in ['health', 'health/readiness', 'info']])

    def test_down_readiness_and_wrong_revision_cannot_pass(self):
        for failure in ['readiness', 'revision']:
            class Opener:
                def open(self, url, timeout):
                    data = {'status': 'UP'}
                    if url.endswith('/info'):
                        data = {'revision': 'b' * 40 if failure == 'revision' else REVISION}
                    elif url.endswith('/readiness') and failure == 'readiness':
                        data['status'] = 'DOWN'
                    return io.BytesIO(json.dumps(data).encode())

            with self.subTest(failure=failure), patch.object(public, 'build_opener', return_value=Opener()):
                with self.assertRaises(ValueError):
                    public.verify('staging', REVISION)

    def test_redirects_are_not_accepted_as_health(self):
        self.assertIsNone(public.NoRedirect().redirect_request(None, None, 302, '', {}, 'https://other.example'))


if __name__ == '__main__':
    unittest.main()
