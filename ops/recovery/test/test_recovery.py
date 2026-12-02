import contextlib
import copy
from datetime import datetime, timezone
import importlib.util
import io
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch


SPEC = importlib.util.spec_from_file_location('recovery', Path(__file__).parents[1] / 'recover.py')
r = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(r)
NOW = 1800000000
REVISION = 'a' * 40
SECRET = 'must-never-appear-in-output'


def container(name=r.BACKEND, healthy=False):
    return {
        'Id': 'id-' + name, 'Image': 'sha256:original',
        'Config': {'Image': 'ghcr.io/snowbuddysnow/boardbuddy_backend:sha-' + REVISION,
                   'Env': [f'APP_REVISION={REVISION}', f'MYSQL_PASSWORD={SECRET}'],
                   'Labels': {'com.docker.compose.project': 'boardbuddy', 'com.docker.compose.service': name}},
        'State': {'Running': True, 'Paused': False, 'Restarting': False,
                  'StartedAt': datetime.fromtimestamp(NOW - 3600, timezone.utc).isoformat(),
                  'Health': {'Status': 'healthy' if healthy else 'unhealthy', 'FailingStreak': 30}},
        'Mounts': [{'Destination': '/var/lib/mysql', 'Name': 'boardbuddy_backend_db_data'}],
        'NetworkSettings': {'Ports': {'8080/tcp': [
            {'HostIp': '127.0.0.1', 'HostPort': '8080'},
            {'HostIp': '127.0.0.1', 'HostPort': '9091'},
        ]}},
    }


def proxy():
    return {'apps': {'http': {'servers': {'srv0': {'routes': [{
        'match': [{'host': ['api-stg.boardbuddy.kr']}],
        'handle': [{'handler': 'reverse_proxy', 'upstreams': [{'dial': '127.0.0.1:8080'}]}],
    }]}}}}}


class FakeHost:
    def __init__(self):
        self.container = container()
        self.restarts = []
        self.ready_after_restart = True
        self.before_restart = None
        self.preflights = 0

    def preflight(self):
        self.preflights += 1
        if self.before_restart and self.preflights == 2:
            self.before_restart(self.container)
        return copy.deepcopy(self.container), REVISION

    def ready(self, *_args):
        return self.ready_after_restart

    def restart(self, container_id):
        self.restarts.append(container_id)


class RecoveryTests(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.state = Path(self.directory.name) / '.recovery' / 'state.json'
        self.host = FakeHost()

    def recover(self, action='restart-unhealthy-backend', now=NOW):
        return r.recover(self.host, action, self.state, now)

    def test_inspect_does_not_create_state_or_restart(self):
        self.assertEqual(self.recover('inspect'), 'eligible_no_action')
        self.assertFalse(self.state.exists())
        self.assertEqual(self.host.restarts, [])

    def test_healthy_container_is_verified_without_restart(self):
        self.host.container['State']['Health']['Status'] = 'healthy'
        self.assertEqual(self.recover(), 'healthy')
        self.assertFalse(self.state.exists())
        self.assertEqual(self.host.restarts, [])

    def test_healthy_container_with_broken_route_does_not_restart(self):
        self.host.container['State']['Health']['Status'] = 'healthy'
        self.host.ready_after_restart = False
        with self.assertRaisesRegex(r.Refused, 'healthy_container_failed_route_checks'):
            self.recover()
        self.assertEqual(self.host.restarts, [])

    def test_intent_is_durable_before_restart_and_success_is_verified(self):
        original = self.host.restart

        def restart(identifier):
            self.assertEqual(json.loads(self.state.read_text()), {'attempts': [NOW], 'outcome': 'pending'})
            self.assertEqual(self.state.stat().st_mode & 0o777, 0o600)
            original(identifier)

        self.host.restart = restart
        self.assertEqual(self.recover(), 'recovered')
        self.assertEqual(self.host.restarts, ['id-boardbuddy-backend'])
        self.assertEqual(json.loads(self.state.read_text())['outcome'], 'recovered')

    def test_failed_verification_trips_breaker_across_next_run(self):
        with patch.object(r, 'VERIFY_SECONDS', 0):
            with self.assertRaisesRegex(r.Refused, 'post_restart_verification_failed'):
                self.recover()
        self.assertEqual(json.loads(self.state.read_text())['outcome'], 'failed')
        with self.assertRaisesRegex(r.Refused, 'operator_reset_required'):
            self.recover(now=NOW + 7200)
        self.assertEqual(len(self.host.restarts), 1)

    def test_uncertain_restart_command_failure_also_trips_breaker(self):
        self.host.restart = lambda _id: (_ for _ in ()).throw(r.Refused('host_command_failed'))
        with self.assertRaises(r.Refused):
            self.recover()
        self.assertEqual(json.loads(self.state.read_text())['outcome'], 'failed')

    def test_interrupted_run_keeps_pending_breaker(self):
        r.save_state(self.state, {'attempts': [NOW - 4000], 'outcome': 'pending'})
        with self.assertRaisesRegex(r.Refused, 'operator_reset_required'):
            self.recover()
        self.assertEqual(self.host.restarts, [])

    def test_cooldown_and_rolling_budget_survive_process_restart(self):
        for attempts, reason in [([NOW - 10], 'recovery_cooldown'),
                                 ([NOW - 5000, NOW - 3000], 'recovery_daily_budget')]:
            with self.subTest(reason=reason):
                r.save_state(self.state, {'attempts': attempts, 'outcome': 'recovered'})
                with self.assertRaisesRegex(r.Refused, reason):
                    self.recover()
        self.assertEqual(self.host.restarts, [])

    def test_inspection_reports_restart_blockers_without_changing_state(self):
        for state, reason in [
            ({'attempts': [NOW - 4000], 'outcome': 'pending'}, 'operator_reset_required'),
            ({'attempts': [NOW - 4000], 'outcome': 'failed'}, 'operator_reset_required'),
            ({'attempts': [NOW - 10], 'outcome': 'recovered'}, 'recovery_cooldown'),
            ({'attempts': [NOW - 5000, NOW - 3000], 'outcome': 'recovered'}, 'recovery_daily_budget'),
        ]:
            with self.subTest(reason=reason):
                r.save_state(self.state, state)
                before = self.state.read_bytes()
                with self.assertRaisesRegex(r.Refused, reason):
                    self.recover('inspect')
                self.assertEqual(self.state.read_bytes(), before)
                self.assertEqual(self.host.restarts, [])

    def test_old_attempts_expire_without_expiring_failed_breaker(self):
        r.save_state(self.state, {'attempts': [NOW - 90000], 'outcome': 'recovered'})
        self.assertEqual(self.recover(), 'recovered')
        self.assertEqual(json.loads(self.state.read_text())['attempts'], [NOW])

    def test_corrupt_future_or_malformed_history_refuses_without_reset(self):
        for raw in ['{', '{}', '[]', json.dumps({'attempts': [NOW + 1], 'outcome': 'recovered'}),
                    json.dumps({'attempts': [True], 'outcome': 'recovered'})]:
            with self.subTest(raw=raw):
                self.state.parent.mkdir(exist_ok=True)
                self.state.write_text(raw)
                with self.assertRaises(r.Refused):
                    self.recover()
                self.assertEqual(self.state.read_text(), raw)
        self.assertEqual(self.host.restarts, [])

    def test_starting_recently_started_or_transiently_unhealthy_does_not_restart(self):
        for status, streak, age in [('starting', 30, 3600), ('unhealthy', 2, 3600),
                                    ('unhealthy', 30, 599), ('unhealthy', 30, -1)]:
            with self.subTest(status=status, streak=streak, age=age):
                self.host.container['State']['Health'] = {'Status': status, 'FailingStreak': streak}
                self.host.container['State']['StartedAt'] = datetime.fromtimestamp(NOW - age, timezone.utc).isoformat()
                with self.assertRaises(r.Refused):
                    self.recover()
        self.assertEqual(self.host.restarts, [])

    def test_recreation_image_change_health_change_or_external_restart_aborts(self):
        changes = [lambda c: c.update(Id='replacement'), lambda c: c.update(Image='sha256:new'),
                   lambda c: c['State'].update(StartedAt='changed'),
                   lambda c: c['State']['Health'].update(Status='healthy')]
        for change in changes:
            with self.subTest(change=change):
                self.host = FakeHost()
                self.host.before_restart = change
                with self.assertRaises(r.Refused):
                    self.recover()
                self.assertEqual(self.host.restarts, [])
                self.assertFalse(self.state.exists())

    def test_unknown_action_is_rejected(self):
        with self.assertRaisesRegex(r.Refused, 'unsupported_action'):
            self.recover('restart-mysql')


class HostGuardsTests(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.deploy = Path(self.directory.name)
        (self.deploy / 'schema-current').mkdir()
        (self.deploy / 'schema-current' / 'REVISION').write_text(REVISION)
        (self.deploy / '.env').write_text(f'APP_REVISION={REVISION}\nBACKEND_IMAGE={container()["Config"]["Image"]}\n')
        (self.deploy / '.deploy.lock').touch()
        self.backend = container()
        self.database = container(r.MYSQL, True)
        self.names = [r.BACKEND, r.MYSQL]
        self.saved = proxy()
        self.live = copy.deepcopy(self.saved)
        self.calls = []
        for context in [patch.object(r, 'DEPLOY', self.deploy), patch.object(r.socket, 'gethostname', return_value='boardbuddy-stg'),
                        patch.object(r, 'command', side_effect=self.command)]:
            context.start()
            self.addCleanup(context.stop)
        self.host = r.Host('staging')

    def command(self, args, timeout=20):
        self.calls.append(args)
        if args[:3] == ['docker', 'container', 'ls']:
            return '\n'.join(self.names)
        if args[:2] == ['docker', 'inspect']:
            return json.dumps([self.backend if args[-1] == r.BACKEND else self.database])
        if args[:2] == ['caddy', 'adapt']:
            return json.dumps(self.saved)
        if args[-1] == 'http://127.0.0.1:2019/config/':
            return json.dumps(self.live)
        raise AssertionError('Unexpected host command')

    def test_preflight_permits_only_known_canonical_identity(self):
        current, expected = self.host.preflight()
        self.assertEqual(current['Id'], self.backend['Id'])
        self.assertEqual(expected, REVISION)

    def test_legacy_canonical_port_without_metrics_is_still_supported(self):
        self.backend['NetworkSettings']['Ports']['8080/tcp'].pop()
        self.host.preflight()

    def test_configured_private_metrics_binding_is_supported_in_any_order(self):
        with (self.deploy / '.env').open('a') as env:
            env.write('METRICS_BIND_IP=10.20.0.5\nMETRICS_PORT=9191\n')
        self.backend['NetworkSettings']['Ports']['8080/tcp'] = [
            {'HostIp': '10.20.0.5', 'HostPort': '9191'},
            {'HostIp': '127.0.0.1', 'HostPort': '8080'},
        ]
        self.host.preflight()

    def test_missing_canonical_or_unexpected_metrics_bindings_are_rejected(self):
        canonical = {'HostIp': '127.0.0.1', 'HostPort': '8080'}
        metrics = {'HostIp': '127.0.0.1', 'HostPort': '9091'}
        for bindings in [[], [metrics], [canonical, canonical],
                         [canonical, {'HostIp': '0.0.0.0', 'HostPort': '9091'}],
                         [canonical, {'HostIp': '127.0.0.1', 'HostPort': '9092'}],
                         [canonical, metrics, {'HostIp': '127.0.0.1', 'HostPort': '9093'}]]:
            with self.subTest(bindings=bindings):
                self.backend['NetworkSettings']['Ports']['8080/tcp'] = bindings
                with self.assertRaises(r.Refused):
                    self.host.preflight()

    def test_public_metrics_binding_is_rejected_even_if_configured(self):
        with (self.deploy / '.env').open('a') as env:
            env.write('METRICS_BIND_IP=0.0.0.0\n')
        self.backend['NetworkSettings']['Ports']['8080/tcp'][1]['HostIp'] = '0.0.0.0'
        with self.assertRaises(r.Refused):
            self.host.preflight()

    def test_empty_volume_setting_uses_the_compose_default(self):
        with (self.deploy / '.env').open('a') as env:
            env.write('MYSQL_DATA_VOLUME=\n')
        self.host.preflight()

    def test_wrong_host_rejected(self):
        with patch.object(r.socket, 'gethostname', return_value='boardbuddy-prod'):
            with self.assertRaisesRegex(r.Refused, 'unexpected_host'):
                r.Host('staging')

    def test_candidate_blocks_recovery_even_if_stopped(self):
        self.names.append('boardbuddy-backend-candidate')
        with self.assertRaisesRegex(r.Refused, 'candidate_requires_operator'):
            self.host.preflight()

    def test_bad_database_ownership_volume_health_or_state_blocks_recovery(self):
        baseline = copy.deepcopy(self.database)
        for change in [lambda c: c['Config']['Labels'].update({'com.docker.compose.project': 'other'}),
                       lambda c: c['Mounts'][0].update(Name='other-volume'),
                       lambda c: c['State']['Health'].update(Status='unhealthy'),
                       lambda c: c['State'].update(Running=False),
                       lambda c: c['State'].update(Paused=True),
                       lambda c: c['State'].update(Restarting=True)]:
            self.database = copy.deepcopy(baseline)
            change(self.database)
            with self.subTest(change=change), self.assertRaises(r.Refused):
                self.host.preflight()

    def test_wrong_backend_revision_image_port_or_ownership_blocks_recovery(self):
        baseline = copy.deepcopy(self.backend)
        for change in [lambda c: c['Config'].update(Image='other-image'),
                       lambda c: c['Config'].update(Env=[f'APP_REVISION={"b" * 40}']),
                       lambda c: c['Config']['Labels'].update({'com.docker.compose.service': 'other'}),
                       lambda c: c['NetworkSettings']['Ports']['8080/tcp'][0].update(HostIp='0.0.0.0'),
                       lambda c: c['State'].update(Running=False)]:
            self.backend = copy.deepcopy(baseline)
            change(self.backend)
            with self.subTest(change=change), self.assertRaises(r.Refused):
                self.host.preflight()

    def test_schema_revision_mismatch_blocks_recovery_after_failed_deployment(self):
        (self.deploy / 'schema-current' / 'REVISION').write_text('b' * 40)
        with self.assertRaisesRegex(r.Refused, 'schema_application_revision_mismatch'):
            self.host.preflight()

    def test_proxy_drift_noncanonical_route_and_shared_host_refuse(self):
        self.live['extra'] = True
        with self.assertRaisesRegex(r.Refused, 'proxy_configuration_drift'):
            self.host.preflight()
        self.live = self.saved
        route = self.saved['apps']['http']['servers']['srv0']['routes'][0]
        route['handle'][0]['upstreams'][0]['dial'] = '127.0.0.1:8081'
        with self.assertRaisesRegex(r.Refused, 'noncanonical_proxy_route'):
            self.host.preflight()
        route['handle'][0]['upstreams'][0]['dial'] = '127.0.0.1:8080'
        route['match'][0]['host'].append('other.example')
        with self.assertRaisesRegex(r.Refused, 'ambiguous_proxy_host'):
            self.host.preflight()

    def test_shared_deployment_lock_skips_without_inspection_or_state_mutation(self):
        with (self.deploy / '.deploy.lock').open('r+') as lock:
            r.fcntl.flock(lock, r.fcntl.LOCK_EX | r.fcntl.LOCK_NB)
            output = io.StringIO()
            with patch.object(r.os, 'geteuid', return_value=0), \
                    patch('sys.argv', ['recover.py', '--environment', 'staging', '--action', 'restart-unhealthy-backend']), \
                    contextlib.redirect_stdout(output):
                self.assertEqual(r.main(), 0)
        self.assertEqual(json.loads(output.getvalue())['outcome'], 'deployment_or_backup_busy')
        self.assertEqual(self.calls, [])
        self.assertFalse((self.deploy / '.recovery').exists())

    def test_raw_host_exception_cannot_escape_to_logs(self):
        output = io.StringIO()
        with patch.object(r.os, 'geteuid', return_value=0), \
                patch.object(r.Host, 'preflight', side_effect=RuntimeError(SECRET)), \
                patch('sys.argv', ['recover.py', '--environment', 'staging']), contextlib.redirect_stdout(output):
            self.assertEqual(r.main(), 1)
        self.assertNotIn(SECRET, output.getvalue())
        self.assertEqual(json.loads(output.getvalue())['reason'], 'host_check_failed')

    def test_subprocess_stderr_and_timeout_are_sanitized(self):
        # Reach the real wrapper, which the rest of this class replaces with a host double.
        real = importlib.util.module_from_spec(SPEC)
        SPEC.loader.exec_module(real)
        with patch.object(r.subprocess, 'run', return_value=subprocess.CompletedProcess([], 1, SECRET, SECRET)):
            with self.assertRaises(real.Refused) as caught:
                real.command(['docker', 'inspect', r.BACKEND])
            self.assertNotIn(SECRET, str(caught.exception))
        with patch.object(r.subprocess, 'run', side_effect=subprocess.TimeoutExpired(SECRET, 1)):
            with self.assertRaises(real.Refused) as caught:
                real.command(['docker', 'inspect', r.BACKEND])
            self.assertNotIn(SECRET, str(caught.exception))

    def test_ready_requires_local_and_proxy_health_readiness_and_exact_revision(self):
        self.backend['State']['Health']['Status'] = 'healthy'
        expected = [('/actuator/health', False), ('/actuator/health/readiness', False), ('/actuator/info', False),
                    ('/actuator/health', True), ('/actuator/health/readiness', True), ('/actuator/info', True)]

        def request(path, public=False):
            return {'revision': REVISION} if path == '/actuator/info' else {'status': 'UP'}

        with patch.object(self.host, 'request', side_effect=request) as call:
            self.assertTrue(self.host.ready(self.backend['Id'], self.backend['Image'], REVISION))
            self.assertEqual([(args.args[0], args.args[1]) for args in call.call_args_list], expected)
        for field, value in [('status', 'DOWN'), ('revision', 'b' * 40)]:
            def broken(path, public=False):
                result = request(path, public)
                if public and field in result:
                    result[field] = value
                return result
            with patch.object(self.host, 'request', side_effect=broken):
                self.assertFalse(self.host.ready(self.backend['Id'], self.backend['Image'], REVISION))
        with patch.object(self.host, 'request', side_effect=request):
            self.assertFalse(self.host.ready('replacement', self.backend['Image'], REVISION))


if __name__ == '__main__':
    unittest.main()
