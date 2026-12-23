import json
from pathlib import Path
import subprocess
import unittest

REPO = Path(__file__).resolve().parents[3]


class ComposeContractTest(unittest.TestCase):
    def test_candidate_is_private_and_mysql_volume_is_stable(self):
        result = subprocess.run(['docker', 'compose', '--profile', 'deployment', 'config', '--format', 'json'],
                                cwd=REPO, capture_output=True, text=True, check=True)
        config = json.loads(result.stdout)
        primary = config['services']['boardbuddy-backend']
        candidate = config['services']['boardbuddy-backend-candidate']
        mysql = config['services']['boardbuddy-mysql']
        self.assertEqual(candidate['profiles'], ['deployment'])
        self.assertEqual(candidate['ports'][0]['host_ip'], '127.0.0.1')
        self.assertNotEqual(candidate['ports'][0]['published'], primary['ports'][0]['published'])
        self.assertEqual(candidate['image'], primary['image'])
        self.assertEqual(candidate['environment']['BOARD_BUDDY_BACKGROUND_JOBS_ENABLED'], 'false')
        self.assertNotIn('BOARD_BUDDY_BACKGROUND_JOBS_ENABLED', primary['environment'])
        self.assertEqual(primary['environment']['LOGGING_FILE_NAME'], '/var/log/boardbuddy/application.log')
        self.assertEqual(candidate['environment']['LOGGING_FILE_NAME'], '/var/log/boardbuddy/application-candidate.log')
        self.assertNotEqual(candidate['environment']['LOGGING_FILE_NAME'], primary['environment']['LOGGING_FILE_NAME'])
        self.assertEqual(primary['stop_grace_period'], '45s')
        for service in [primary, candidate, mysql]:
            self.assertEqual(service['logging'], {'driver': 'json-file', 'options': {'max-size': '10m', 'max-file': '3'}})
        self.assertEqual(mysql['volumes'][0]['source'], 'db_data')
        self.assertEqual(config['volumes']['db_data']['name'], 'boardbuddy_backend_db_data')


if __name__ == '__main__': unittest.main()
