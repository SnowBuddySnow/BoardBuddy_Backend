import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from fake_deploy_storage import release_ref

REPO = Path(__file__).resolve().parents[3]
FAKE = Path(__file__).with_name('fake-single-host.py')


class SingleBackendReleaseTest(unittest.TestCase):
    def deploy(self, scenario='success', mode='single', env_name='stg'):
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
        shutil.copy(REPO / 'ops/deploy/cleanup-images.sh', incoming / 'ops/deploy')
        shutil.copy(REPO / 'ops/validate-school-email-env.sh', incoming / 'ops')
        shutil.copy(REPO / 'docker-compose.yml', incoming / 'docker-compose.yml')
        shutil.copy(REPO / 'atlas.hcl', incoming / 'atlas.hcl')
        shutil.copy(FAKE, incoming / 'atlas')
        (incoming / 'atlas').chmod(0o755)
        shutil.copy(REPO / 'ops/deploy/require-shared-house-transition.sh', incoming / 'ops/deploy')
        for helper in ['apply-schema.sh', 'atlas-plan-guard.py']:
            shutil.copy(REPO / 'ops/deploy' / helper, incoming / 'ops/deploy')
        shutil.copytree(REPO / 'db/destructive-approvals', incoming / 'db/destructive-approvals')
        if scenario == 'approved_drop':
            (incoming / 'db/destructive-approvals/20261222-retire-season-passes.sql').write_text(
                '-- reason: test approval\nDROP TABLE `season_passes`;\n')
        old, new = 'a' * 40, 'b' * 40
        original_env = f'BACKEND_IMAGE=backend:old\nAPP_REVISION={old}\n'
        (host / '.env').write_text(original_env)
        (host / '.env').chmod(0o600)
        (host / 'docker-compose.yml').write_text('previous-compose\n')
        state_path = root / 'state.json'
        state_path.write_text(json.dumps({'old': old, 'new': new, 'revision': old, 'scenario': scenario, 'events': []}))
        commands = root / 'bin'
        commands.mkdir()
        for name in ['docker', 'df', 'uname', 'flock', 'sleep']:
            target = commands / name
            shutil.copy(FAKE, target)
            target.chmod(0o755)
        env = os.environ | {'BACKEND_DEPLOYMENT_MODE': mode, 'PATH': str(commands) + os.pathsep + os.environ['PATH'], 'PYTHONPATH': str(FAKE.parent), 'DEPLOY_DIR': str(host),
                            'RELEASE_TEST_STATE': str(state_path), 'APP_REVISION': new, 'TARGET_IMAGE': 'backend:new',
                            'ENV_NAME': env_name, 'GHCR_ACTOR': 'test', 'GHCR_AUTH_TOKEN': 'private-test-registry',
                            'HEALTH_ATTEMPTS': '2', 'HEALTH_SLEEP_SECONDS': '0', 'HEALTH_TIMEOUT_SECONDS': '10'}
        result = subprocess.run(['bash', str(REPO / 'ops/deploy/deploy-remote.sh')], env=env,
                                capture_output=True, text=True, timeout=30)
        self.assertNotIn('private-test-', result.stdout + result.stderr)
        return result, json.loads(state_path.read_text()), host, original_env

    def test_deployment_pins_the_feature_flag_environment_for_each_branch(self):
        # Without this the container falls back to "local" and a staging-only RELEASE default never applies.
        for env_name, expected in [('stg', 'staging'), ('prod', 'production')]:
            with self.subTest(env_name=env_name):
                result, _, host, _ = self.deploy(env_name=env_name)
                self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
                lines = (host / '.env').read_text().splitlines()
                self.assertEqual([line for line in lines if line.startswith('FEATURE_FLAGS_ENVIRONMENT=')],
                                 [f'FEATURE_FLAGS_ENVIRONMENT={expected}'])

    def test_unknown_rollout_mode_refuses_before_database_or_container_changes(self):
        result, state, _, _ = self.deploy(mode='invalid')
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('must be single or bridge', result.stderr)
        self.assertEqual(state['events'], [])

    def test_unfinished_shared_house_transition_stops_before_atlas(self):
        for scenario in ['legacy_shared_house', 'unreadable_shared_house_state']:
            with self.subTest(scenario=scenario):
                result, state, *_ = self.deploy(scenario)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn('data transition is incomplete', result.stderr)
                self.assertIn('backup', state['events'])
                for mutation in ['apply', 'schema_apply', 'new_backend', 'candidate_started']:
                    self.assertNotIn(mutation, state['events'])

    def test_backup_and_schema_converge_before_replacing_backend(self):
        result, state, host, _ = self.deploy()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        events = state['events']
        for before, after in [('backup', 'plan'), ('plan', 'apply'), ('apply', 'converged'), ('converged', 'new_backend')]:
            self.assertLess(events.index(before), events.index(after))
        self.assertIn('mysql_preserved', events)
        self.assertEqual(state['revision'], state['new'])
        self.assertEqual((host / '.env').stat().st_mode & 0o777, 0o600)

    def test_unapproved_destructive_plan_stops_before_apply_with_serving_backend_untouched(self):
        result, state, host, original_env = self.deploy('unapproved_drop')
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('backup', state['events'])
        self.assertIn('plan', state['events'])
        for mutation in ['apply', 'new_backend', 'rollback_backend']:
            self.assertNotIn(mutation, state['events'])
        self.assertIn('DROP TABLE `season_passes`;', result.stderr)
        self.assertIn('Schema plan rejected before any change', result.stderr)
        self.assertEqual((host / '.env').read_text(), original_env)
        self.assertTrue(list((host / 'backups').glob('atlas-*-plan.sql')))

    def test_reviewed_approval_lets_the_destructive_plan_through(self):
        result, state, host, _ = self.deploy('approved_drop')
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn('[20261222-retire-season-passes.sql]', result.stdout)
        self.assertEqual(state['revision'], state['new'])

    def test_unapproved_or_unconverged_apply_never_replaces_the_backend(self):
        for scenario in ['plan_changed', 'not_converged', 'schema_failure']:
            with self.subTest(scenario=scenario):
                result, state, _, _ = self.deploy(scenario)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn('apply', state['events'])
                self.assertNotIn('new_backend', state['events'])
        result, *_ = self.deploy('plan_changed')
        self.assertIn('changed between dry-run and apply', result.stderr)

    def test_empty_plan_skips_apply_but_still_deploys(self):
        result, state, _, _ = self.deploy('empty_plan')
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn('plan', state['events'])
        self.assertNotIn('apply', state['events'])
        self.assertEqual(state['revision'], state['new'])

    def test_backup_name_carries_the_attempt_timestamp_so_retries_cannot_overwrite_it(self):
        result, _, host, _ = self.deploy()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        backups = list((host / 'backups').glob('pre-deploy-' + 'b' * 40 + '-*.sql.gz'))
        self.assertEqual(len(backups), 1)
        self.assertRegex(backups[0].name, r'-\d{8}T\d{6}Z\.sql\.gz$')

    def test_recovers_disk_space_before_pull_and_cleans_after_successful_rollout(self):
        result, state, _, _ = self.deploy('disk_recovers')
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        events = state['events']
        self.assertEqual(state['removed_image_tags'], [release_ref('d'), release_ref('e')])
        self.assertLess(events.index('stale_image_removed'), events.index('tag_preserved'))
        self.assertLess(events.index('tag_preserved'), events.index('image_pulled'))
        self.assertLess(events.index('atlas_container_removed'), events.index('image_pulled'))
        self.assertEqual(events[-2:], ['anonymous_volume_cleanup', 'dangling_cleanup'])

    def test_disk_or_pull_failure_leaves_deployment_files_and_database_untouched(self):
        for scenario in ['disk_full_docker', 'disk_full_deploy', 'pull_failure', 'pull_consumes_space']:
            with self.subTest(scenario=scenario):
                result, state, host, original_env = self.deploy(scenario)
                self.assertNotEqual(result.returncode, 0)
                self.assertNotIn('mysql_preserved', state['events'])
                self.assertNotIn('backup', state['events'])
                self.assertNotIn('new_backend', state['events'])
                self.assertNotIn('rollback_backend', state['events'])
                self.assertEqual((host / '.env').read_text(), original_env)
                self.assertEqual((host / 'docker-compose.yml').read_text(), 'previous-compose\n')
                self.assertFalse((host / '.env.rollback').exists())
                self.assertFalse((host / '.docker-compose.yml.rollback').exists())
                if scenario.startswith('disk_full'):
                    self.assertNotIn('image_pulled', state['events'])
                if scenario != 'pull_failure':
                    self.assertIn('Insufficient or unknown deployment disk space', result.stderr)

    def test_volume_prune_is_skipped_on_an_older_docker_client(self):
        result, state, _, _ = self.deploy('old_docker_api')
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn('atlas_container_removed', state['events'])
        self.assertNotIn('anonymous_volume_cleanup', state['events'])
        self.assertIn('Docker API 1.42+ could not be confirmed', result.stderr)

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
