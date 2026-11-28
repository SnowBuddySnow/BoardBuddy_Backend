#!/usr/bin/env python3
"""Stateful host double: forbid removing a backend while it owns traffic."""
import json
import os
from pathlib import Path
import signal
import sys

path = Path(os.environ['RELEASE_TEST_STATE'])
s = json.loads(path.read_text())
args = sys.argv[1:]
name = Path(sys.argv[0]).name
scenario = s['scenario']

def save():
    path.write_text(json.dumps(s))

def event(value):
    s['events'].append(value)

def finish(text='', code=0):
    save()
    if text: print(text)
    sys.exit(code)

def setting(key):
    if key in os.environ: return os.environ[key]
    for line in (Path(os.environ['DEPLOY_DIR'])/'.env').read_text().splitlines():
        if line.startswith(key+'='): return line.split('=',1)[1]
    raise AssertionError(key)

def health(container):
    if container == 'boardbuddy-backend-candidate':
        return 'unhealthy' if scenario == 'candidate_unhealthy' else 'healthy'
    if s['revision'] == s['new'] and scenario in ['canonical_unhealthy', 'rollback_unhealthy']:
        return 'unhealthy'
    if scenario == 'rollback_unhealthy' and s.get('primary_started') and s['revision'] == s['old']:
        return 'unhealthy'
    return 'healthy'

if name in ['flock','sleep','caddy']: finish()
if name == 'uname': finish('x86_64')
if name == 'atlas':
    if args == ['version']: finish('atlas version test')
    if 'validate' in args: event('schema_validate'); finish()
    if 'diff' in args:
        assert '--var' not in args
        event('schema_audit_after_apply' if s.get('schema_applied') else 'schema_audit_baseline')
        if scenario == 'new_schema_drift' and s.get('schema_applied'):
            finish('ALTER TABLE `school_email_domains` DROP INDEX `old_unique`;')
        finish()
    if '--dry-run' in args:
        event('schema_converged' if s.get('schema_applied') else 'schema_plan')
        if scenario=='memory_drop' and s.get('schema_applied'):
            Path(os.environ['MEMINFO_PATH']).write_text('MemAvailable: 151552 kB\n')
        finish('Schema is synced, no changes to be made' if s.get('schema_applied') else 'Planning migration statements (1 in total)')
    event('schema_apply')
    if scenario == 'schema_failure': finish(code=30)
    s['schema_applied']=True; finish()
if name == 'caddy-upstream.py':
    if args[0] == 'check': finish(str(s['proxy']))
    expected=int(args[args.index('--expected')+1]); target=int(args[args.index('--target')+1])
    assert s['proxy']==expected
    if target==8081:
        assert s['candidate'] and health('boardbuddy-backend-candidate')=='healthy'
        if scenario=='first_reload_failure': event('first_reload_failed'); finish(code=1)
    if target==8080:
        assert health('boardbuddy-backend')=='healthy'
        if scenario=='return_reload_failure' and not s.get('return_failed'):
            s['return_failed']=True; event('return_reload_failed'); finish(code=1)
    s['proxy']=target; event('route_'+str(target)); finish()
if name=='curl':
    if scenario=='final_probe_failure' and s['proxy']==8080 and s['revision']==s['new'] and not s.get('probe_failed'):
        s['probe_failed']=True; event('final_probe_failed'); finish(code=22)
    revision=s['revision'] if s['proxy']==8080 else s['candidate_revision']
    assert (s['proxy']==8080 and health('boardbuddy-backend')=='healthy') or (s['proxy']==8081 and s['candidate'])
    finish(json.dumps({'revision':revision}))
if name!='docker': raise AssertionError(name)

if args[0]=='inspect':
    container=args[-1]
    if container=='boardbuddy-backend-candidate' and not s['candidate']: finish(code=1)
    fmt=next((a.split('=',1)[1] for a in args if a.startswith('--format=')), '')
    if not fmt: finish('{}')
    if '.Config.Labels' in fmt: finish('boardbuddy/boardbuddy-backend-candidate')
    if '.State.Health' in fmt: finish(health(container))
    if 'json .State' in fmt:
        h = health(container)
        finish(json.dumps({'Status': 'running', 'Running': True, 'OOMKilled': False, 'ExitCode': 0,
                           'Health': {'Status': h, 'FailingStreak': 0 if h == 'healthy' else 2,
                                      'Log': [{'Start': '2026-11-28T07:46:30Z', 'ExitCode': 0 if h == 'healthy' else 7, 'Output': h}]}}))
    if '.NetworkSettings.Ports' in fmt: finish('3306' if container=='boardbuddy-mysql' else '8080')
    if '.Mounts' in fmt: finish('boardbuddy_backend_db_data')
    if '.Config.Image' in fmt:
        finish('mysql:8.4.10' if container=='boardbuddy-mysql' else ('ghcr.io/test/backend:new' if container.endswith('candidate') or s['revision']==s['new'] else 'ghcr.io/test/backend:old'))
    if '.Image' in fmt: finish('sha256:old-image')
    raise AssertionError(fmt)
if args[0]=='logs': finish('2026-11-28T07:43:35Z INFO Starting BoardBuddyServerApplicationKt')
if args[0]=='tag': event('tag_preserved'); finish()
if args[0]=='login': sys.stdin.read(); finish()
if args[0]=='pull': event('image_pulled'); finish()
if args[0]=='image':
    if args[1]=='prune':
        assert '-af' not in args
        event('dangling_cleanup')
    finish()
if args[0] in ['stop','rm']:
    assert args[-1]=='boardbuddy-backend-candidate'
    assert s['proxy']==8080 and health('boardbuddy-backend')=='healthy', 'Cannot stop the serving bridge'
    event('candidate_'+args[0])
    if scenario=='cleanup_'+args[0]+'_failure': finish(code=1)
    if args[0]=='rm': s['candidate']=False
    finish()
if args[0]=='exec':
    container=args[1]
    command=' '.join(args[2:])
    if 'printf %s "$APP_REVISION"' in command: finish(s['old'])
    if 'actuator' in command:
        with_status = 'HTTP_STATUS=' in command
        if health(container)!='healthy':
            if with_status: finish('curl: (7) Failed to connect\nHTTP_STATUS=000', code=7)
            finish(code=22)
        if '/info' in command:
            revision=s['candidate_revision'] if container.endswith('candidate') else s['revision']
            event('probe_revision_'+container)
            body = json.dumps({'revision':revision})
            finish(f'{body}\nHTTP_STATUS=200' if with_status else body)
        event('probe_readiness_'+container)
        finish('{"status":"UP"}\nHTTP_STATUS=200' if with_status else '{"status":"UP"}')
    finish()
assert args[0]=='compose',args
if 'config' in args:
    if '--images' in args: finish(setting('BACKEND_IMAGE'))
    assert '--format' in args and 'json' in args
    mysql='mysql:other' if scenario=='database_image_change' else 'mysql:8.4.10'
    volume='wrong_volume' if scenario=='database_volume_change' else 'boardbuddy_backend_db_data'
    finish(json.dumps({'services':{
      'boardbuddy-backend':{'image':setting('BACKEND_IMAGE'),'ports':[{'target':8080,'published':'8080'}]},
      'boardbuddy-backend-candidate':{'image':setting('BACKEND_IMAGE'),'ports':[{'target':8080,'published':'8081','host_ip':'127.0.0.1'}],'environment':{'BOARD_BUDDY_BACKGROUND_JOBS_ENABLED':'false'},'deploy':{'resources':{'limits':{'memory':'1342177280'}}}},
      'boardbuddy-mysql':{'image':mysql}},'volumes':{'db_data':{'name':volume}}}))
if 'up' in args:
    container=args[-1]
    if container=='boardbuddy-mysql':
        assert '--no-recreate' in args
        event('mysql_preserved'); finish()
    assert '--no-deps' in args and '--no-build' in args
    if container=='boardbuddy-backend-candidate':
        assert s['proxy']==8080
        event('candidate_started'); s['candidate']=True
        s['candidate_revision']='wrong' if scenario=='candidate_revision_mismatch' else s['new']
        finish()
    assert container=='boardbuddy-backend'
    assert s['proxy']==8081,'Cannot replace the canonical backend before proxy handoff'
    s['revision']=setting('APP_REVISION'); s['primary_started']=True
    event('canonical_'+('new' if s['revision']==s['new'] else 'rollback'))
    save()
    if scenario=='interrupt' and s['revision']==s['new']:
        os.kill(os.getppid(),signal.SIGTERM)
    finish()
if 'exec' in args:
    command=' '.join(args)
    if 'mysqldump' in command: event('backup'); finish('-- synthetic backup only')
    if 'printf %s "$MYSQL_ROOT_PASSWORD"' in command: finish('private-test-root-secret')
    if 'printf %s "$MYSQL_DATABASE"' in command: finish('boardbuddy')
    if 'DROP USER' in command: event('temporary_db_user_dropped')
    if 'CREATE USER' in command: event('temporary_db_user_created')
    finish()
raise AssertionError(args)
