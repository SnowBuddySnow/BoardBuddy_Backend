#!/usr/bin/env python3
"""Switch only the existing loopback backend; preserve the rest of the Caddyfile."""
import argparse
import json
import os
from pathlib import Path
import re
import signal
import subprocess
import sys
import tempfile
from urllib.parse import urlsplit
from urllib.request import ProxyHandler, Request, build_opener


def request(admin, payload=None):
    req = Request(admin.rstrip('/') + ('/load' if payload is not None else '/config/'),
                  data=json.dumps(payload).encode() if payload is not None else None,
                  headers={'Content-Type': 'application/json'})
    # Admin configuration stays on loopback even when the host exports HTTP_PROXY.
    with build_opener(ProxyHandler({})).open(req, timeout=10) as response:
        body = response.read()
    return json.loads(body) if body.strip() else None


def backend_port(config, host, allowed):
    upstreams = []
    def visit(node, matches=False):
        if isinstance(node, dict):
            host_matches = [match['host'] for match in node.get('match', []) if 'host' in match]
            if any(host in hosts for hosts in host_matches):
                if host_matches != [[host]]:
                    raise ValueError('Backend route must match the exact API hostname only')
                matches = True
            if matches and node.get('handler') == 'reverse_proxy':
                upstreams.extend(item.get('dial', '') for item in node.get('upstreams', []))
            for value in node.values():
                visit(value, matches)
        elif isinstance(node, list):
            for value in node:
                visit(value, matches)
    visit(config)
    if len(upstreams) != 1:
        raise ValueError('Expected one backend upstream for the API hostname')
    match = re.fullmatch(r'(?:127\.0\.0\.1|localhost):(\d+)', upstreams[0])
    if not match or int(match[1]) not in allowed:
        raise ValueError('API upstream is not one of the reviewed loopback ports')
    return int(match[1])


def adapt(binary, path):
    result = subprocess.run([binary, 'adapt', '--config', str(path), '--adapter', 'caddyfile'],
                            capture_output=True, text=True, check=False)
    if result.returncode:
        raise ValueError('Caddyfile adaptation failed; inspect the configuration locally')
    return json.loads(result.stdout)


def atomic_write(path, content, metadata):
    fd, name = tempfile.mkstemp(prefix='.boardbuddy-caddy-', dir=path.parent)
    try:
        with os.fdopen(fd, 'wb') as output:
            os.fchmod(output.fileno(), metadata.st_mode & 0o777)
            if os.geteuid() == 0:
                os.fchown(output.fileno(), metadata.st_uid, metadata.st_gid)
            output.write(content)
            output.flush()
            os.fsync(output.fileno())
        os.replace(name, path)
        directory = os.open(path.parent, os.O_RDONLY)
        try:
            os.fsync(directory)
        finally:
            os.close(directory)
    finally:
        if os.path.exists(name):
            os.unlink(name)


def current(args):
    path = Path(args.config).resolve(strict=True)
    config = adapt(args.caddy, path)
    configured = backend_port(config, args.host, args.ports)
    live = request(args.admin)
    running = backend_port(live, args.host, args.ports)
    if configured != running or config != live:
        raise ValueError('Persisted and running proxy configurations differ; keep both backends and repair the configuration first')
    return path, config, configured


def switch(args):
    path, previous, port = current(args)
    if port != args.expected:
        raise ValueError('Proxy upstream changed since preflight; refusing to overwrite it')
    if port == args.target:
        return
    metadata = path.stat()
    original = path.read_bytes()
    text = original.decode()
    pattern = re.compile(r'(?m)^(?P<prefix>[ \t]*reverse_proxy[ \t]+(?:127\.0\.0\.1|localhost):)(?P<port>\d+)(?P<suffix>[ \t]*(?:\{[ \t]*)?(?:#[^\r\n]*)?\r?)$')
    matches = [match for match in pattern.finditer(text) if int(match['port']) in args.ports]
    if len(matches) != 1 or int(matches[0]['port']) != port:
        raise ValueError('Expected one literal backend reverse_proxy directive in the Caddyfile')
    match = matches[0]
    candidate = (text[:match.start('port')] + str(args.target) + text[match.end('port'):]).encode()
    # Validate the staged file in the same directory so relative imports keep their meaning.
    fd, staged = tempfile.mkstemp(prefix='.boardbuddy-caddy-check-', dir=path.parent)
    try:
        with os.fdopen(fd, 'wb') as output:
            output.write(candidate)
        replacement = adapt(args.caddy, staged)
        if backend_port(replacement, args.host, args.ports) != args.target:
            raise ValueError('Candidate proxy route did not resolve to the target')
    finally:
        os.unlink(staged)
    try:
        atomic_write(path, candidate, metadata)
        request(args.admin, replacement)  # Caddy loads the new config gracefully, without a restart.
        _, _, actual = current(args)
        if actual != args.target:
            raise ValueError('Proxy route did not converge')
    except BaseException:
        atomic_write(path, original, metadata)
        try:
            request(args.admin, previous)
            current(args)
        except BaseException:
            raise RuntimeError('Proxy rollback could not be confirmed; keep both backends running') from None
        raise RuntimeError('Proxy switch failed; previous route restored') from None


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=['check', 'switch'])
    parser.add_argument('--config', default='/etc/caddy/Caddyfile')
    parser.add_argument('--caddy', default='caddy')
    parser.add_argument('--admin', default='http://127.0.0.1:2019')
    parser.add_argument('--host', required=True)
    parser.add_argument('--ports', nargs=2, type=int, required=True)
    parser.add_argument('--expected', type=int)
    parser.add_argument('--target', type=int)
    args = parser.parse_args()
    admin = urlsplit(args.admin)
    if admin.scheme != 'http' or admin.hostname not in ['localhost', '127.0.0.1', '::1'] or admin.username or admin.password or admin.query or admin.fragment or admin.path not in ['', '/']:
        parser.error('Caddy admin API must be a local HTTP endpoint')
    if len(set(args.ports)) != 2 or any(port < 1024 or port > 65535 for port in args.ports):
        parser.error('Two distinct unprivileged backend ports are required')
    if args.action == 'switch' and (args.expected not in args.ports or args.target not in args.ports):
        parser.error('Expected and target must be reviewed ports')
    for sig in [signal.SIGTERM, signal.SIGHUP]:
        signal.signal(sig, lambda signum, frame: sys.exit(128 + signum))
    try:
        if args.action == 'check':
            print(current(args)[2])
        else:
            switch(args)
    except Exception as error:
        print('ERROR: ' + str(error), file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
