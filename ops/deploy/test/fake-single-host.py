#!/usr/bin/env python3
"""Stateful disposable host double for the single-backend release script."""
import json
import os
from pathlib import Path
import signal
import sys

path = Path(os.environ['RELEASE_TEST_STATE'])
state = json.loads(path.read_text())
args = sys.argv[1:]
name = Path(sys.argv[0]).name
scenario = state['scenario']


def finish(output='', code=0):
    path.write_text(json.dumps(state))
    if output:
        print(output)
    sys.exit(code)


def event(value):
    state['events'].append(value)


def setting(key):
    if key in os.environ:
        return os.environ[key]
    return next(line.split('=', 1)[1] for line in (Path(os.environ['DEPLOY_DIR']) / '.env').read_text().splitlines()
                if line.startswith(key + '='))


def healthy():
    return not ((state['revision'] == state['new'] and scenario in ['startup_failure', 'rollback_failure'])
                or (state.get('replaced') and state['revision'] == state['old'] and scenario == 'rollback_failure'))


if name in ['flock', 'sleep']:
    finish()
if name == 'uname':
    finish('x86_64')
if name == 'atlas':
    if args == ['version'] or 'validate' in args:
        finish('atlas test')
    if 'diff' in args:
        assert '--var' not in args
        event('audit_baseline' if not state.get('applied') else 'audit_after_apply')
        if scenario == 'legacy_schema_drift':
            finish('ALTER TABLE `legacy` DROP COLUMN `unused`;')
        if scenario == 'new_schema_drift' and state.get('applied'):
            finish('ALTER TABLE `school_email_domains` DROP INDEX `old_unique`;')
        finish()
    if '--dry-run' in args:
        event('converged' if state.get('applied') else 'plan')
        finish('Schema is synced, no changes to be made' if state.get('applied') else 'Planning migration statements')
    event('apply')
    if scenario == 'schema_failure':
        finish(code=30)
    state['applied'] = True
    finish()
assert name == 'docker', name
if args[0] == 'inspect':
    fmt = next(value.split('=', 1)[1] for value in args if value.startswith('--format='))
    if '.Config.Image' in fmt:
        finish('mysql:8.4.10' if args[-1] == 'boardbuddy-mysql' else 'backend:' + ('new' if state['revision'] == state['new'] else 'old'))
    if '.Mounts' in fmt:
        finish('stable-data')
    if '.Image' in fmt:
        finish('sha256:old')
    if '.State.Health' in fmt:
        finish('healthy' if args[-1] == 'boardbuddy-mysql' or healthy() else 'unhealthy')
    if 'json .State' in fmt:
        status_str = 'healthy' if args[-1] == 'boardbuddy-mysql' or healthy() else 'unhealthy'
        finish(json.dumps({
            'Status': 'running',
            'Running': True,
            'OOMKilled': False,
            'ExitCode': 0,
            'StartedAt': '2026-11-28T07:43:32Z',
            'Health': {
                'Status': status_str,
                'FailingStreak': 0 if status_str == 'healthy' else 3,
                'Log': [{'Start': '2026-11-28T07:46:30Z', 'ExitCode': 0 if status_str == 'healthy' else 7, 'Output': 'ok' if status_str == 'healthy' else 'curl: (7) Failed to connect'}],
            },
        }))
    if '.NetworkSettings.Ports' in fmt:
        finish('3306')
    raise AssertionError(fmt)
if args[0] == 'logs':
    finish('2026-11-28T07:43:35Z INFO Starting BoardBuddyServerApplicationKt')
if args[0] in ['tag', 'pull']:
    finish()
if args[0] == 'login':
    sys.stdin.read()
    finish()
if args[0] == 'image':
    assert '-af' not in args
    finish()
if args[0] == 'exec':
    command = ' '.join(args[2:])
    if 'printf %s "$APP_REVISION"' in command:
        finish(state['old'])
    if 'actuator' in command:
        with_status = 'HTTP_STATUS=' in command
        if not healthy():
            if with_status:
                finish('curl: (7) Failed to connect\nHTTP_STATUS=000', code=7)
            finish(code=22)
        if '/info' in command:
            revision = 'wrong' if state['revision'] == state['new'] and scenario == 'wrong_revision' else state['revision']
            body = json.dumps({'revision': revision})
            finish(f'{body}\nHTTP_STATUS=200' if with_status else body)
        finish('{"status":"UP"}\nHTTP_STATUS=200' if with_status else '{"status":"UP"}')
    finish()
assert args[0] == 'compose', args
if 'config' in args:
    if '--images' in args:
        finish(setting('BACKEND_IMAGE'))
    finish(json.dumps({'services': {'boardbuddy-mysql': {'image': 'mysql:other' if scenario == 'database_image_change' else 'mysql:8.4.10'}},
                       'volumes': {'db_data': {'name': 'wrong-data' if scenario == 'database_volume_change' else 'stable-data'}}}))
if 'up' in args:
    if args[-1] == 'boardbuddy-mysql':
        assert '--no-recreate' in args
        event('mysql_preserved')
        finish()
    assert args[-1] == 'boardbuddy-backend' and '--no-deps' in args
    state['revision'] = setting('APP_REVISION')
    state['replaced'] = True
    event('new_backend' if state['revision'] == state['new'] else 'rollback_backend')
    if scenario == 'interruption' and state['revision'] == state['new']:
        path.write_text(json.dumps(state))
        os.kill(os.getppid(), signal.SIGTERM)
    finish()
if 'exec' in args:
    command = ' '.join(args)
    if 'mysqldump' in command:
        event('backup')
        finish('-- synthetic backup')
    if 'printf %s "$MYSQL_ROOT_PASSWORD"' in command:
        finish('private-test-password')
    if 'printf %s "$MYSQL_DATABASE"' in command:
        finish('boardbuddy')
    finish()
raise AssertionError(args)
