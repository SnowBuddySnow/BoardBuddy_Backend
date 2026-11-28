import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

REPO = Path(__file__).resolve().parents[3]
FAKE = Path(__file__).with_name('fake-single-host.py')


class SingleBackendReleaseTest(unittest.TestCase):
    def deploy(self, scenario='success', mode='single'):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        root = Path(temporary.name)
        host = root / 'host'
        incoming = host / '.incoming/.deploy-bundle'
        (incoming / 'src/main/resources/db/schema').mkdir(parents=True)
        for source in (REPO / 'src/main/resources/db/schema').glob('*.sql'):
            shutil.copy(source, incoming / 'src/main/resources/db/schema')
        (incoming / 'ops').mkdir(exist_ok=True)
        (incoming / 'ops/deploy').mkdir()
        for name in ('atlas-convergence.sh', 'atlas-audit.hcl'):
            shutil.copy(REPO / 'ops/deploy' / name, incoming / 'ops/deploy')
        shutil.copy(REPO / 'ops/validate-school-email-env.sh', incoming / 'ops')
        shutil.copy(REPO / 'docker-compose.yml', incoming / 'docker-compose.yml')
        shutil.copy(REPO / 'atlas.hcl', incoming / 'atlas.hcl')
        shutil.copy(FAKE, incoming / 'atlas')
        (incoming / 'atlas').chmod(0o755)
        old, new = 'a' * 40, 'b' * 40
        previous_schema = host / 'schema-releases' / old
        previous_schema.mkdir(parents=True)
        (previous_schema / 'REVISION').write_text(old)
        (host / 'schema-current').symlink_to(previous_schema)
        original_env = f'BACKEND_IMAGE=backend:old\nAPP_REVISION={old}\n'
        (host / '.env').write_text(original_env)
        (host / '.env').chmod(0o600)
        (host / 'docker-compose.yml').write_text('previous-compose\n')
        state_path = root / 'state.json'
        state_path.write_text(json.dumps({'old': old, 'new': new, 'revision': old, 'scenario': scenario, 'events': []}))
        commands = root / 'bin'
        commands.mkdir()
        for name in ['docker', 'uname', 'flock', 'sleep']:
            target = commands / name
            shutil.copy(FAKE, target)
            target.chmod(0o755)
        env = os.environ | {'BACKEND_DEPLOYMENT_MODE': mode, 'PATH': str(commands) + os.pathsep + os.environ['PATH'], 'DEPLOY_DIR': str(host),
                            'RELEASE_TEST_STATE': str(state_path), 'APP_REVISION': new, 'TARGET_IMAGE': 'backend:new',
                            'ENV_NAME': 'stg', 'GHCR_ACTOR': 'test', 'GHCR_AUTH_TOKEN': 'private-test-registry',
                            'HEALTH_ATTEMPTS': '2', 'HEALTH_SLEEP_SECONDS': '0', 'HEALTH_TIMEOUT_SECONDS': '10'}
        result = subprocess.run(['bash', str(REPO / 'ops/deploy/deploy-remote.sh')], env=env,
                                capture_output=True, text=True, timeout=30)
        self.assertNotIn('private-test-', result.stdout + result.stderr)
        return result, json.loads(state_path.read_text()), host, original_env

    def test_unknown_rollout_mode_refuses_before_database_or_container_changes(self):
        result, state, _, _ = self.deploy(mode='invalid')
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('must be single or bridge', result.stderr)
        self.assertEqual(state['events'], [])

    def test_backup_and_schema_converge_before_replacing_backend(self):
        result, state, host, _ = self.deploy()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        events = state['events']
        for before, after in [('backup', 'audit_baseline'), ('audit_baseline', 'plan'), ('plan', 'apply'), ('apply', 'converged'), ('converged', 'audit_after_apply'), ('audit_after_apply', 'new_backend')]:
            self.assertLess(events.index(before), events.index(after))
        self.assertIn('mysql_preserved', events)
        self.assertEqual(state['revision'], state['new'])
        self.assertEqual((host / '.env').stat().st_mode & 0o777, 0o600)

    def test_startup_revision_and_interruption_failures_restore_previous_image_and_revision(self):
        for scenario in ['startup_failure', 'wrong_revision', 'interruption']:
            with self.subTest(scenario=scenario):
                result, state, host, original_env = self.deploy(scenario)
                self.assertNotEqual(result.returncode, 0)
                self.assertEqual(state['revision'], state['old'])
                self.assertIn('rollback_backend', state['events'])
                self.assertIn('restored and healthy', result.stdout)
                self.assertEqual((host / '.env').read_text(), original_env)
                if scenario in ['startup_failure', 'wrong_revision']:
                    self.assertIn('Pre-rollback diagnostics for boardbuddy-backend', result.stderr)
                    self.assertIn('docker_state=', result.stderr)
                    self.assertIn('actuator /actuator/health =>', result.stderr)
                    self.assertIn('actuator /actuator/health/readiness =>', result.stderr)
                    self.assertIn('actuator /actuator/info =>', result.stderr)
                    self.assertIn('Starting BoardBuddyServerApplicationKt', result.stderr)

    def test_schema_failure_preserves_the_serving_backend_without_restarting_it(self):
        result, state, host, original_env = self.deploy('schema_failure')
        self.assertNotEqual(result.returncode, 0)
        self.assertNotIn('new_backend', state['events'])
        self.assertNotIn('rollback_backend', state['events'])
        self.assertEqual((host / '.env').read_text(), original_env)

    def test_new_schema_drift_blocks_deployment_and_preserves_schema_revision(self):
        result, state, host, _ = self.deploy('new_schema_drift')
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('new pending schema changes', result.stderr)
        self.assertNotIn('new_backend', state['events'])
        self.assertEqual((host / 'schema-current/REVISION').read_text(), state['old'])
        plan = host / 'backups' / f"atlas-plan-{state['new']}.remaining-drift.sql"
        self.assertIn('DROP INDEX `old_unique`', plan.read_text())

    def test_existing_drift_is_reported_without_blocking_a_release(self):
        result, state, _, _ = self.deploy('legacy_schema_drift')
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn('pre-existing schema drift remains', result.stderr)
        self.assertIn('new_backend', state['events'])

    def test_database_identity_changes_fail_before_any_mutation(self):
        for scenario in ['database_image_change', 'database_volume_change']:
            with self.subTest(scenario=scenario):
                result, state, host, original_env = self.deploy(scenario)
                self.assertNotEqual(result.returncode, 0)
                self.assertEqual(state['events'], [])
                self.assertEqual((host / '.env').read_text(), original_env)

    def test_failed_recovery_is_reported_and_previous_definition_is_retained(self):
        result, _, host, original_env = self.deploy('rollback_failure')
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('Automatic recovery is incomplete', result.stderr)
        self.assertEqual((host / '.env').read_text(), original_env)


class ContainerContractTest(unittest.TestCase):
    def test_logs_shutdown_and_database_volume_contract(self):
        result = subprocess.run(['docker', 'compose', 'config', '--format', 'json'], cwd=REPO,
                                capture_output=True, text=True, check=True)
        config = json.loads(result.stdout)
        backend = config['services']['boardbuddy-backend']
        mysql = config['services']['boardbuddy-mysql']
        self.assertEqual(backend['stop_grace_period'], '45s')
        for service in [backend, mysql]:
            self.assertEqual(service['logging'], {'driver': 'json-file', 'options': {'max-size': '10m', 'max-file': '3'}})
        self.assertEqual(mysql['volumes'][0]['source'], 'db_data')
        self.assertEqual(config['volumes']['db_data']['name'], 'boardbuddy_backend_db_data')


if __name__ == '__main__':
    unittest.main()
