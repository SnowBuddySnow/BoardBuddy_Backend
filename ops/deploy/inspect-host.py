#!/usr/bin/env python3
"""Read-only deployment diagnostics. Never print environment values or raw logs."""
import argparse
import json
from pathlib import Path
import re
import shutil
import subprocess


def command(arguments, include_stderr=False):
    try:
        result = subprocess.run(arguments, capture_output=True, text=True, timeout=30)
        return result.stdout + (result.stderr if include_stderr else '') if result.returncode == 0 else None
    except (OSError, subprocess.TimeoutExpired):
        return None


def summarize_container(container):
    state = container.get('State', {})
    host = container.get('HostConfig', {})
    config = container.get('Config', {})
    health = state.get('Health', {})
    return {
        'name': container.get('Name', '').lstrip('/'),
        'image': config.get('Image'),
        'status': state.get('Status'),
        'health': health.get('Status'),
        'failingHealthChecks': health.get('FailingStreak'),
        'recentHealthExitCodes': [entry.get('ExitCode') for entry in health.get('Log', [])],
        'restarts': container.get('RestartCount'),
        'oomKilled': state.get('OOMKilled'),
        'memoryLimitMiB': host.get('Memory', 0) // (1024 * 1024),
        'stopTimeoutSeconds': config.get('StopTimeout'),
        'logPolicy': host.get('LogConfig'),
        'ports': container.get('NetworkSettings', {}).get('Ports', {}),
        'dataVolumes': [mount.get('Name') for mount in container.get('Mounts', [])
                        if mount.get('Destination') == '/var/lib/mysql'],
    }


def memory_report(text):
    memory = {line.split(':', 1)[0]: int(line.split()[1]) // 1024
              for line in text.splitlines() if re.match(r'^(MemTotal|MemAvailable|SwapTotal|SwapFree):', line)}
    return {
        'totalMiB': memory.get('MemTotal'),
        'availableMiB': memory.get('MemAvailable'),
        'swapTotalMiB': memory.get('SwapTotal'),
        'swapFreeMiB': memory.get('SwapFree'),
        'readinessHandoffRequiredAvailableMiB': 1536,
        'readinessHandoffHasCapacity': memory.get('MemAvailable', 0) >= 1536,
    }


def collect(environment):
    report = {'environment': environment, 'hostname': (command(['hostname']) or '').strip()}
    expected = 'boardbuddy-stg' if environment == 'staging' else 'boardbuddy-prod'
    if report['hostname'] != expected:
        raise SystemExit('Unexpected deployment host; refusing diagnostics')
    report['memory'] = memory_report(Path('/proc/meminfo').read_text())
    disk = shutil.disk_usage('/var/lib/docker')
    report['dockerDisk'] = {'totalMiB': disk.total // 1048576, 'freeMiB': disk.free // 1048576}
    report['containers'] = []
    for name in ['boardbuddy-backend', 'boardbuddy-mysql', 'boardbuddy-backend-candidate']:
        inspected = command(['docker', 'inspect', name])
        if inspected:
            report['containers'].append(summarize_container(json.loads(inspected)[0]))
        elif name != 'boardbuddy-backend-candidate':
            report.setdefault('inspectionErrors', []).append(name)
    report['dockerStats'] = [json.loads(line) for line in
                             (command(['docker', 'stats', '--no-stream', '--format', '{{json .}}',
                                       'boardbuddy-backend', 'boardbuddy-mysql']) or '').splitlines()]
    report['backendPid1'] = (command(['docker', 'exec', 'boardbuddy-backend', 'cat', '/proc/1/comm']) or '').strip()
    backend_logs = command(['docker', 'logs', '--since', '30m', 'boardbuddy-backend'], include_stderr=True)
    report['backendRecentErrorLines'] = (sum(bool(re.search(r'\b(ERROR|FATAL)\b', line))
                                            for line in backend_logs.splitlines())
                                         if backend_logs is not None else None)
    journal = command(['journalctl', '-u', 'caddy', '--since', '30 minutes ago', '-o', 'cat', '--no-pager'])
    report['caddyJournalAvailable'] = journal is not None
    records = []
    for line in (journal or '').splitlines():
        try:
            records.append(json.loads(line))
        except ValueError:
            pass
    report['caddyRecent5xx'] = sum(isinstance(record.get('status'), int) and record['status'] >= 500
                                  for record in records)
    report['caddyVersion'] = (command(['caddy', 'version']) or '').strip()
    report['failedSystemdUnits'] = (command(['systemctl', '--failed', '--no-legend', '--plain']) or '').strip()
    return report


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--environment', choices=['staging', 'production'], required=True)
    print(json.dumps(collect(parser.parse_args().environment), indent=2))
