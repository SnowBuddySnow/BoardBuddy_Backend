import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from fake_deploy_storage import release_ref

REPO=Path(__file__).resolve().parents[3]
FAKE=Path(__file__).with_name('fake-release-host.py')


class ReleaseTest(unittest.TestCase):
    def deploy(self, scenario='success', memory_kib=3*1024*1024):
        self.temp=tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        root=Path(self.temp.name); host=root/'host'; incoming=host/'.incoming'/'.deploy-bundle'
        (incoming/'ops'/'deploy').mkdir(parents=True)
        (incoming/'src'/'main'/'resources'/'db'/'schema').mkdir(parents=True)
        shutil.copy(REPO/'ops/deploy/deploy-with-bridge.sh', incoming/'ops/deploy')
        for source in (REPO/'src/main/resources/db/schema').glob('*.sql'):
            shutil.copy(source,incoming/'src/main/resources/db/schema')
        shutil.copy(REPO/'ops/validate-school-email-env.sh',incoming/'ops')
        shutil.copy(REPO/'docker-compose.yml',incoming/'docker-compose.yml')
        shutil.copy(REPO/'atlas.hcl',incoming/'atlas.hcl')
        shutil.copy(REPO/'ops/deploy/readiness-bridge.sh',incoming/'ops/deploy')
        shutil.copy(REPO/'ops/deploy/cleanup-images.sh',incoming/'ops/deploy')
        shutil.copy(REPO / 'ops/deploy/require-shared-house-transition.sh', incoming / 'ops/deploy')
        for helper in ['apply-schema.sh', 'atlas-plan-guard.py']:
            shutil.copy(REPO / 'ops/deploy' / helper, incoming / 'ops/deploy')
        shutil.copytree(REPO / 'db/destructive-approvals', incoming / 'db/destructive-approvals')
        for destination in [incoming/'atlas',incoming/'ops/deploy/caddy-upstream.py']:
            shutil.copy(FAKE,destination); destination.chmod(0o755)
        old='a'*40; new='b'*40
        previous_env=f'BACKEND_IMAGE=ghcr.io/test/backend:old\nAPP_REVISION={old}\nFRONTEND_BASE_URL=https://stg.boardbuddy.kr\nCORS_ALLOWED_ORIGINS=https://stg.boardbuddy.kr\n'
        (host/'.env').write_text(previous_env); (host/'.env').chmod(0o600)
        previous_compose='name: previous-definition\n'; (host/'docker-compose.yml').write_text(previous_compose)
        mem=root/'meminfo'; mem.write_text(f'MemAvailable: {memory_kib} kB\n')
        state=root/'state.json'; state.write_text(json.dumps({'scenario':scenario,'old':old,'new':new,'revision':old,'candidate_revision':new,'candidate':False,'proxy':8080,'events':[]}))
        commands=root/'bin'; commands.mkdir()
        for name in ['docker','df','curl','caddy','uname','flock','sleep']:
            target=commands/name; shutil.copy(FAKE,target); target.chmod(0o755)
        env=os.environ|{'BACKEND_DEPLOYMENT_MODE':'bridge','PATH':str(commands)+os.pathsep+os.environ['PATH'],'PYTHONPATH':str(FAKE.parent),'RELEASE_TEST_STATE':str(state),'DEPLOY_DIR':str(host),'MEMINFO_PATH':str(mem),'TARGET_IMAGE':'ghcr.io/test/backend:new','ENV_NAME':'stg','APP_REVISION':new,'GHCR_ACTOR':'test','GHCR_AUTH_TOKEN':'private-test-registry-token','HEALTH_ATTEMPTS':'2','HEALTH_SLEEP_SECONDS':'0','DRAIN_SECONDS':'0'}
        result=subprocess.run(['bash',str(REPO/'ops/deploy/deploy-remote.sh')],env=env,capture_output=True,text=True,timeout=30)
        self.assertNotIn('private-test-root-secret',result.stdout+result.stderr)
        self.assertNotIn('private-test-registry-token',result.stdout+result.stderr)
        return result,json.loads(state.read_text()),host,previous_env,previous_compose

    def test_success_orders_backup_schema_health_proxy_and_cleanup(self):
        result,s,host,_,_=self.deploy()
        self.assertEqual(result.returncode,0,result.stdout+result.stderr)
        events=s['events']
        for earlier,later in [('backup','schema_plan'),('schema_plan','schema_apply'),('schema_apply','schema_converged'),('schema_converged','candidate_started'),('probe_revision_boardbuddy-backend-candidate','route_8081'),('route_8081','canonical_new'),('canonical_new','route_8080'),('route_8080','candidate_stop')]:
            self.assertLess(events.index(earlier),events.index(later),(earlier,later,events))
        self.assertEqual(s['proxy'],8080); self.assertEqual(s['revision'],s['new']); self.assertFalse(s['candidate'])
        self.assertIn('mysql_preserved',events)
        self.assertEqual((host/'schema-current/REVISION').read_text().strip(),s['new'])
        self.assertEqual(s['removed_image_tags'], [release_ref('d'), release_ref('e')])
        self.assertLess(events.index('tag_preserved'), events.index('stale_image_removed'))
        self.assertLess(events.index('anonymous_volume_cleanup'), events.index('image_pulled'))
        self.assertEqual(events[-2:], ['anonymous_volume_cleanup', 'dangling_cleanup'])

    def test_bridge_deployment_pins_the_feature_flag_environment(self):
        result,_,host,_,_=self.deploy()
        self.assertEqual(result.returncode,0,result.stdout+result.stderr)
        lines=(host/'.env').read_text().splitlines()
        self.assertEqual([line for line in lines if line.startswith('FEATURE_FLAGS_ENVIRONMENT=')],['FEATURE_FLAGS_ENVIRONMENT=staging'])

    def test_unfinished_shared_house_transition_stops_before_atlas(self):
        for scenario in ['legacy_shared_house', 'unreadable_shared_house_state']:
            with self.subTest(scenario=scenario):
                result, state, *_ = self.deploy(scenario)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn('data transition is incomplete', result.stderr)
                self.assertIn('backup', state['events'])
                for mutation in ['apply', 'schema_apply', 'new_backend', 'candidate_started']:
                    self.assertNotIn(mutation, state['events'])

    def test_full_disk_blocks_bridge_before_pull_or_writing_rollback_files(self):
        result,s,host,env,compose=self.deploy('disk_full_docker')
        self.assertNotEqual(result.returncode,0)
        self.assertIn('Insufficient or unknown deployment disk space',result.stderr)
        self.assertNotIn('image_pulled',s['events'])
        self.assertNotIn('mysql_preserved',s['events'])
        self.assertNotIn('candidate_started',s['events'])
        self.assertEqual((host/'.env').read_text(),env)
        self.assertEqual((host/'docker-compose.yml').read_text(),compose)
        self.assertFalse((host/'.env.rollback').exists())
        self.assertFalse((host/'.docker-compose.yml.rollback').exists())

    def test_candidate_failure_or_wrong_revision_leaves_old_traffic_untouched(self):
        for scenario in ['candidate_unhealthy','candidate_revision_mismatch','first_reload_failure']:
            with self.subTest(scenario=scenario):
                result,s,host,env,compose=self.deploy(scenario)
                self.assertNotEqual(result.returncode,0)
                self.assertEqual(s['proxy'],8080); self.assertEqual(s['revision'],s['old']); self.assertFalse(s['candidate'])
                self.assertNotIn('canonical_new',s['events'])
                self.assertEqual((host/'.env').read_text(),env)
                self.assertEqual((host/'docker-compose.yml').read_text(),compose)

    def test_low_memory_refuses_before_database_or_container_mutation(self):
        result,s,host,env,compose=self.deploy(memory_kib=148*1024)
        self.assertNotEqual(result.returncode,0); self.assertIn('Existing traffic is unchanged',result.stderr)
        self.assertEqual((host/'.env').read_text(),env); self.assertEqual((host/'docker-compose.yml').read_text(),compose)
        self.assertNotIn('backup',s['events']); self.assertNotIn('mysql_preserved',s['events']); self.assertNotIn('candidate_started',s['events'])

    def test_database_image_or_volume_changes_require_separate_maintenance(self):
        for scenario in ['database_image_change','database_volume_change']:
            with self.subTest(scenario=scenario):
                result,s,_,_,_=self.deploy(scenario)
                self.assertNotEqual(result.returncode,0); self.assertIn('separate maintenance',result.stderr)
                self.assertNotIn('mysql_preserved',s['events']); self.assertNotIn('candidate_started',s['events'])

    def test_schema_failure_does_not_replace_or_route_away_from_old_backend(self):
        result,s,host,env,_=self.deploy('schema_failure')
        self.assertNotEqual(result.returncode,0); self.assertEqual(s['proxy'],8080)
        self.assertNotIn('candidate_started',s['events']); self.assertNotIn('canonical_new',s['events'])
        self.assertEqual((host/'.env').read_text(),env)

    def test_unapproved_destructive_plan_stops_before_apply_or_candidate(self):
        result,s,host,env,_=self.deploy('unapproved_drop')
        self.assertNotEqual(result.returncode,0); self.assertIn('DROP TABLE `season_passes`;',result.stderr)
        self.assertIn('schema_plan',s['events']); self.assertNotIn('schema_apply',s['events'])
        self.assertNotIn('candidate_started',s['events']); self.assertEqual(s['proxy'],8080)
        self.assertEqual((host/'.env').read_text(),env)

    def test_canonical_failure_rolls_back_while_bridge_keeps_serving(self):
        for scenario in ['canonical_unhealthy','return_reload_failure','interrupt','final_probe_failure']:
            with self.subTest(scenario=scenario):
                result,s,_,_,_=self.deploy(scenario)
                self.assertNotEqual(result.returncode,0)
                self.assertIn('canonical_rollback',s['events']); self.assertEqual(s['revision'],s['old'])
                self.assertEqual(s['proxy'],8080); self.assertFalse(s['candidate'])

    def test_memory_loss_after_schema_apply_does_not_start_candidate(self):
        result,s,_,_,_=self.deploy('memory_drop')
        self.assertNotEqual(result.returncode,0); self.assertIn('schema_apply',s['events'])
        self.assertNotIn('candidate_started',s['events']); self.assertEqual(s['revision'],s['old'])
        self.assertEqual(s['proxy'],8080)

    def test_cleanup_failure_does_not_replace_the_committed_serving_backend(self):
        for scenario in ['cleanup_stop_failure','cleanup_rm_failure']:
            with self.subTest(scenario=scenario):
                result,s,host,_,_=self.deploy(scenario)
                self.assertNotEqual(result.returncode,0); self.assertIn('cleanup is incomplete',result.stderr)
                self.assertEqual(s['proxy'],8080); self.assertEqual(s['revision'],s['new'])
                self.assertNotIn('canonical_rollback',s['events'])
                self.assertIn(s['new'],(host/'.env').read_text())

    def test_post_deploy_cleanup_interrupt_preserves_the_completed_release(self):
        result,s,host,_,_=self.deploy('interrupt_post_deploy_cleanup')
        self.assertEqual(result.returncode,143,result.stdout+result.stderr)
        self.assertNotIn('candidate cleanup is incomplete',result.stderr)
        self.assertNotIn('canonical_rollback',s['events'])
        self.assertEqual(s['proxy'],8080)
        self.assertEqual(s['revision'],s['new'])
        self.assertFalse(s['candidate'])
        self.assertIn(s['new'],(host/'.env').read_text())

    def test_failed_rollback_keeps_the_healthy_serving_bridge(self):
        result,s,_,_,_=self.deploy('rollback_unhealthy')
        self.assertNotEqual(result.returncode,0); self.assertEqual(s['proxy'],8081); self.assertTrue(s['candidate'])
        self.assertNotIn('candidate_stop',s['events']); self.assertIn('Automatic recovery is incomplete',result.stderr)


if __name__=='__main__': unittest.main()
