import importlib.util
import json
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location('inspect_host', Path(__file__).parents[1] / 'inspect-host.py')
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class HostInspectionTest(unittest.TestCase):
    def test_container_summary_excludes_credentials_and_health_output(self):
        container = {
            'Name': '/boardbuddy-backend', 'RestartCount': 2,
            'Config': {'Image': 'backend:revision', 'Env': ['JWT_SECRET=private-secret'], 'StopTimeout': 45},
            'State': {'Status': 'running', 'OOMKilled': True,
                      'Health': {'Status': 'unhealthy', 'FailingStreak': 3,
                                 'Log': [{'ExitCode': 1, 'Output': 'private-health-output'}]}},
            'HostConfig': {'Memory': 1342177280, 'LogConfig': {'Type': 'json-file', 'Config': {'max-file': '3'}}},
            'Mounts': [{'Destination': '/var/lib/mysql', 'Name': 'stable-data'}],
        }
        result = module.summarize_container(container)
        self.assertNotIn('private-', json.dumps(result))
        self.assertEqual(result['restarts'], 2)
        self.assertTrue(result['oomKilled'])
        self.assertEqual(result['recentHealthExitCodes'], [1])
        self.assertEqual(result['dataVolumes'], ['stable-data'])

    def test_swap_is_not_counted_as_candidate_memory_headroom(self):
        result = module.memory_report('MemTotal: 1010000 kB\nMemAvailable: 151552 kB\nSwapTotal: 4194304 kB\nSwapFree: 4194304 kB\n')
        self.assertEqual(result['availableMiB'], 148)
        self.assertFalse(result['readinessHandoffHasCapacity'])
        self.assertTrue(module.memory_report('MemAvailable: 1572864 kB')['readinessHandoffHasCapacity'])


if __name__ == '__main__':
    unittest.main()
