#!/usr/bin/env python3
"""Bounded backend recovery. All output is fixed status text; never emit raw host data."""
import argparse
from datetime import datetime
import fcntl
import ipaddress
import json
import os
from pathlib import Path
import re
import socket
import subprocess
import tempfile
import time


BACKEND = 'boardbuddy-backend'
MYSQL = 'boardbuddy-mysql'
DEPLOY = Path('/opt/boardbuddy')
COOLDOWN = 1800
WINDOW = 86400
MAX_ATTEMPTS = 2
STARTUP_GRACE = 600
VERIFY_SECONDS = 360


class Refused(Exception):
    """Only fixed messages may cross the host/runner boundary."""


def require(condition, message):
    if not condition:
        raise Refused(message)


def command(arguments, timeout=20):
    try:
        result = subprocess.run(arguments, capture_output=True, text=True, timeout=timeout)
    except (OSError, subprocess.TimeoutExpired):
        raise Refused('host_command_unavailable') from None
    require(result.returncode == 0, 'host_command_failed')
    return result.stdout


def decoded(raw):
    try:
        return json.loads(raw)
    except (ValueError, TypeError):
        raise Refused('invalid_host_response') from None


def upstream(config, hostname):
    """Accept exactly one loopback canonical route, including its exact host match."""
    found = []

    def visit(node, matched=False):
        if isinstance(node, list):
            for value in node:
                visit(value, matched)
        elif isinstance(node, dict):
            hosts = [match['host'] for match in node.get('match', []) if 'host' in match]
            if any(hostname in group for group in hosts):
                require(hosts == [[hostname]], 'ambiguous_proxy_host')
                matched = True
            if matched and node.get('handler') == 'reverse_proxy':
                found.extend(item.get('dial', '') for item in node.get('upstreams', []))
            for value in node.values():
                visit(value, matched)

    visit(config)
    require(found in [['127.0.0.1:8080'], ['localhost:8080']], 'noncanonical_proxy_route')


def deployed_environment():
    values = {}
    for line in (DEPLOY / '.env').read_text().splitlines():
        if '=' in line and not line.lstrip().startswith('#'):
            key, value = line.split('=', 1)
            require(key not in values, 'duplicate_environment_key')
            values[key] = value.strip().strip('\"\'')
    return values


def revision(environment, values=None):
    values = deployed_environment() if values is None else values
    expected = values.get('APP_REVISION', '')
    require(re.fullmatch(r'[0-9a-f]{40}', expected), 'invalid_deployed_revision')
    require((DEPLOY / 'schema-current' / 'REVISION').read_text().strip() == expected,
            'schema_application_revision_mismatch')
    require(values.get('OBSERVABILITY_ENVIRONMENT', environment) == environment,
            'environment_mismatch')
    return expected, values.get('BACKEND_IMAGE'), values.get('MYSQL_DATA_VOLUME') or 'boardbuddy_backend_db_data'


def backend_ports(backend, values):
    """Keep the canonical route and allow only the configured private metrics binding."""
    address = values.get('METRICS_BIND_IP') or '127.0.0.1'
    port = values.get('METRICS_PORT') or '9091'
    try:
        parsed = ipaddress.IPv4Address(address)
    except ipaddress.AddressValueError:
        raise Refused('invalid_metrics_bind_address') from None
    require(address == '127.0.0.1' or any(parsed in ipaddress.IPv4Network(network)
            for network in ['10.0.0.0/8', '172.16.0.0/12', '192.168.0.0/16']),
            'invalid_metrics_bind_address')
    require(bool(re.fullmatch(r'[0-9]+', port)) and 0 < int(port) <= 65535, 'invalid_metrics_bind_port')
    canonical = {'HostIp': '127.0.0.1', 'HostPort': '8080'}
    metrics = {'HostIp': address, 'HostPort': str(int(port))}
    require(metrics != canonical, 'duplicate_backend_bindings')
    bindings = backend.get('NetworkSettings', {}).get('Ports', {}).get('8080/tcp')
    require(bindings == [canonical] or
            (isinstance(bindings, list) and len(bindings) == 2 and canonical in bindings and metrics in bindings),
            'noncanonical_backend_port')


class Host:
    def __init__(self, environment):
        self.environment = environment
        self.hostname = 'api.boardbuddy.kr' if environment == 'production' else 'api-stg.boardbuddy.kr'
        require(socket.gethostname() == ('boardbuddy-prod' if environment == 'production' else 'boardbuddy-stg'),
                'unexpected_host')

    def inspect(self, name):
        # Full inspect is consumed privately. No env, health output, or stderr is printed.
        data = decoded(command(['docker', 'inspect', name]))
        require(isinstance(data, list) and len(data) == 1, 'invalid_container_inspection')
        return data[0]

    def proxy(self):
        saved = decoded(command(['caddy', 'adapt', '--config', '/etc/caddy/Caddyfile', '--adapter', 'caddyfile']))
        live = decoded(command(['curl', '--noproxy', '*', '-fsS', '--max-time', '5',
                                'http://127.0.0.1:2019/config/']))
        require(saved == live, 'proxy_configuration_drift')
        upstream(live, self.hostname)

    def preflight(self):
        values = deployed_environment()
        expected, image, volume = revision(self.environment, values)
        names = command(['docker', 'container', 'ls', '-a', '--format', '{{.Names}}']).splitlines()
        require('boardbuddy-backend-candidate' not in names, 'candidate_requires_operator')
        backend, database = self.inspect(BACKEND), self.inspect(MYSQL)
        for container, name in [(backend, BACKEND), (database, MYSQL)]:
            labels = container.get('Config', {}).get('Labels') or {}
            require(labels.get('com.docker.compose.project') == 'boardbuddy'
                    and labels.get('com.docker.compose.service') == name, 'container_ownership_mismatch')
            state = container['State']
            require(state.get('Running') and not state.get('Paused') and not state.get('Restarting'),
                    'container_not_running')
        require(database['State'].get('Health', {}).get('Status') == 'healthy', 'database_not_healthy')
        require([mount.get('Name') for mount in database.get('Mounts', [])
                 if mount.get('Destination') == '/var/lib/mysql'] == [volume], 'database_volume_mismatch')
        require(bool(image) and backend['Config'].get('Image') == image, 'application_image_mismatch')
        env = backend['Config'].get('Env', [])
        require(f'APP_REVISION={expected}' in env, 'application_revision_mismatch')
        backend_ports(backend, values)
        self.proxy()
        return backend, expected

    def request(self, path, public=False):
        address = f'https://{self.hostname}{path}' if public else f'http://127.0.0.1:8080{path}'
        args = ['curl', '--noproxy', '*', '-fsS', '--max-time', '5']
        if public:
            # Verify TLS and Caddy locally without trusting DNS or following redirects.
            args += ['--resolve', f'{self.hostname}:443:127.0.0.1']
        return decoded(command(args + [address], timeout=10))

    def ready(self, container_id, image_id, expected):
        try:
            current, current_revision = self.preflight()
            require(current['Id'] == container_id and current['Image'] == image_id
                    and current_revision == expected, 'container_identity_changed')
            require(current['State'].get('Health', {}).get('Status') == 'healthy', 'backend_not_healthy')
            for public in [False, True]:
                for path in ['/actuator/health', '/actuator/health/readiness']:
                    require(self.request(path, public).get('status') == 'UP', 'backend_not_ready')
                require(self.request('/actuator/info', public).get('revision') == expected,
                        'served_revision_mismatch')
            return True
        except Refused:
            return False

    def restart(self, container_id):
        # ID, rather than a name that may have been reassigned. Never Compose up/pull/down.
        command(['docker', 'restart', '--time', '45', container_id], timeout=65)


def load_state(path, now):
    if not path.exists():
        return {'attempts': [], 'outcome': 'none'}
    state = decoded(path.read_text())
    require(isinstance(state, dict) and state.get('outcome') in ['none', 'pending', 'failed', 'recovered']
            and isinstance(state.get('attempts'), list), 'invalid_recovery_state')
    require(len(state['attempts']) <= MAX_ATTEMPTS
            and all(type(item) is int and 0 < item <= now for item in state['attempts']),
            'invalid_recovery_history')
    return state


def save_state(path, state):
    path.parent.mkdir(mode=0o700, exist_ok=True)
    fd, temporary = tempfile.mkstemp(prefix='.recovery-', dir=path.parent)
    try:
        with os.fdopen(fd, 'w') as output:
            json.dump(state, output)
            output.flush()
            os.fsync(output.fileno())
        os.replace(temporary, path)
        directory = os.open(path.parent, os.O_RDONLY)
        try:
            os.fsync(directory)
        finally:
            os.close(directory)
    finally:
        if os.path.exists(temporary):
            os.unlink(temporary)


def recover(host, action, state_path, now=None):
    require(action in ['inspect', 'restart-unhealthy-backend'], 'unsupported_action')
    now = int(time.time()) if now is None else now
    current, expected = host.preflight()
    state = load_state(state_path, now)
    health = current['State'].get('Health', {})
    if health.get('Status') == 'healthy':
        require(host.ready(current['Id'], current['Image'], expected), 'healthy_container_failed_route_checks')
        return 'healthy'
    require(health.get('Status') == 'unhealthy' and health.get('FailingStreak', 0) >= 3,
            'backend_not_persistently_unhealthy')
    started = datetime.fromisoformat(current['State']['StartedAt'].replace('Z', '+00:00')).timestamp()
    require(0 <= now - started and now - started >= STARTUP_GRACE, 'backend_startup_grace')
    require(state['outcome'] not in ['pending', 'failed'], 'operator_reset_required')
    attempts = [item for item in state['attempts'] if now - item < WINDOW]
    require(not attempts or now - max(attempts) >= COOLDOWN, 'recovery_cooldown')
    require(len(attempts) < MAX_ATTEMPTS, 'recovery_daily_budget')
    if action == 'inspect':
        return 'eligible_no_action'
    # Recheck all prerequisites immediately before recording intent and touching the container.
    latest, latest_revision = host.preflight()
    require(latest['Id'] == current['Id'] and latest['Image'] == current['Image']
            and latest['State']['StartedAt'] == current['State']['StartedAt']
            and latest_revision == expected, 'container_changed_since_preflight')
    require(latest['State'].get('Health', {}).get('Status') == 'unhealthy', 'container_health_changed')
    state = {'attempts': attempts + [now], 'outcome': 'pending'}
    # Persist before mutation: a killed/timeout run cannot silently spend another attempt.
    save_state(state_path, state)
    try:
        host.restart(current['Id'])
        deadline = time.monotonic() + VERIFY_SECONDS
        while time.monotonic() < deadline:
            if host.ready(current['Id'], current['Image'], expected):
                state['outcome'] = 'recovered'
                save_state(state_path, state)
                return 'recovered'
            time.sleep(5)
        raise Refused('post_restart_verification_failed')
    except Exception:
        state['outcome'] = 'failed'
        save_state(state_path, state)
        raise


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--environment', required=True, choices=['staging', 'production'])
    parser.add_argument('--action', choices=['inspect', 'restart-unhealthy-backend'], default='inspect')
    args = parser.parse_args()
    try:
        require(os.geteuid() == 0, 'root_required')
        host = Host(args.environment)
        # Same inode/lock as deploy and backup. Never wait then act on stale observations.
        with (DEPLOY / '.deploy.lock').open('r+') as lock:
            try:
                fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            except BlockingIOError:
                print(json.dumps({'environment': args.environment, 'outcome': 'deployment_or_backup_busy'}))
                return 0
            outcome = recover(host, args.action, DEPLOY / '.recovery' / 'state.json')
            expected, _, _ = revision(args.environment)
        print(json.dumps({'environment': args.environment, 'outcome': outcome, 'revision': expected}))
        return 0
    except Refused as error:
        print(json.dumps({'environment': args.environment, 'outcome': 'operator_required', 'reason': str(error)}))
    except Exception:
        # Tracebacks, exception reprs and subprocess stderr may contain secrets.
        print(json.dumps({'environment': args.environment, 'outcome': 'operator_required', 'reason': 'host_check_failed'}))
    return 1


if __name__ == '__main__':
    raise SystemExit(main())
