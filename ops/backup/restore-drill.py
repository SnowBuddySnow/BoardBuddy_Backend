#!/usr/bin/env python3
"""Verify a local encrypted backup by restoring only into an isolated, disposable MySQL container.

No host ports, existing DB targets, live credentials or cloud downloads are accepted.
"""
import argparse
import gzip
import hashlib
import json
from pathlib import Path
import re
import secrets
import shutil
import subprocess
import time
import uuid

MYSQL_IMAGE = 'mysql:8.4.10'


def digest(path):
    result = hashlib.sha256()
    with path.open('rb') as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b''):
            result.update(chunk)
    return result.hexdigest()


def verify_inputs(manifest_path, archive, schema_dir, identity):
    for path in (manifest_path, archive, identity):
        if path.is_symlink() or not path.is_file():
            raise ValueError('Inputs must be regular local files, not symlinks')
    manifest = json.loads(manifest_path.read_text())
    expected = {'formatVersion': '1', 'content': 'mysql-base-table-data-only', 'compression': 'gzip', 'encryption': 'age'}
    if any(manifest.get(key) != value for key, value in expected.items()):
        raise ValueError('Unsupported backup format')
    if type(manifest.get('tableCount')) is not int or manifest['tableCount'] < 1:
        raise ValueError('Invalid expected table count')
    if type(manifest.get('encryptedBytes')) is not int or archive.stat().st_size != manifest['encryptedBytes']:
        raise ValueError('Encrypted archive size differs from manifest')
    if digest(archive) != manifest.get('encryptedSha256'):
        raise ValueError('Encrypted archive checksum differs from manifest')
    if not re.fullmatch(r'[A-Za-z0-9._-]{1,64}', manifest.get('schemaRevision', '')):
        raise ValueError('Invalid schema revision')
    files = sorted(schema_dir.glob('*.sql'))
    if schema_dir.is_symlink() or not files or any(p.is_symlink() or not p.is_file() for p in files):
        raise ValueError('Expected a local schema snapshot containing regular SQL files')
    schema_hash = hashlib.sha256()
    for file in files:
        schema_hash.update(file.name.encode() + b'\0')
        schema_hash.update(file.read_bytes())
    if schema_hash.hexdigest() != manifest.get('schemaSha256'):
        raise ValueError('Schema snapshot checksum differs from manifest')
    marker = schema_dir / 'REVISION'
    if marker.exists() and marker.read_text().strip() != manifest['schemaRevision']:
        raise ValueError('Schema REVISION marker differs from manifest')
    return manifest, files


def restore(manifest_path, archive, schema_dir, identity):
    manifest, files = verify_inputs(manifest_path, archive, schema_dir, identity)
    if not shutil.which('age') or not shutil.which('docker'):
        raise ValueError('Install age and Docker before running a restore drill')
    label = uuid.uuid4().hex
    name = 'boardbuddy-restore-drill-' + label
    started = time.monotonic()
    created = False

    def command(arguments, **kwargs):
        return subprocess.run(arguments, check=True, stderr=subprocess.DEVNULL, **kwargs)

    def mysql(sql=None):
        return command(['docker', 'exec', '-i', name, 'sh', '-c',
                        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot --batch --skip-column-names restore'],
                       input=sql, stdout=subprocess.PIPE).stdout.decode().strip()

    try:
        command(['docker', 'run', '--detach', '--rm', '--name', name, '--network', 'none',
                 '--label', 'boardbuddy.restore-drill=' + label,
                 '--env', 'MYSQL_ROOT_PASSWORD=' + secrets.token_hex(24), '--env', 'MYSQL_DATABASE=restore',
                 MYSQL_IMAGE, '--skip-log-bin', '--innodb-buffer-pool-size=64M'], stdout=subprocess.DEVNULL)
        created = True
        for attempt in range(120):
            try:
                mysql(b'SELECT 1;'); break
            except subprocess.CalledProcessError:
                if attempt == 119:
                    raise ValueError('Disposable MySQL did not become ready')
                time.sleep(0.5)
        for file in files:
            mysql(file.read_bytes())

        decrypt = subprocess.Popen(['age', '--decrypt', '--identity', str(identity), str(archive)],
                                   stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
        importer = subprocess.Popen(['docker', 'exec', '-i', name, 'sh', '-c',
                                     'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot restore'],
                                    stdin=subprocess.PIPE, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try:
            with gzip.GzipFile(fileobj=decrypt.stdout) as plaintext:
                shutil.copyfileobj(plaintext, importer.stdin, length=1024 * 1024)
            importer.stdin.close()
            if decrypt.wait() != 0 or importer.wait() != 0:
                raise ValueError('Backup decryption or SQL import failed')
        finally:
            for process in (decrypt, importer):
                if process.poll() is None:
                    process.kill()
                process.wait()
            decrypt.stdout.close()

        names = mysql(b"SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE() AND table_type='BASE TABLE' ORDER BY table_name;").splitlines()
        if len(names) != manifest['tableCount'] or 'flyway_schema_history' in names:
            raise ValueError('Restored base tables differ from the recorded snapshot')
        if mysql(b"SELECT COUNT(*) FROM information_schema.views WHERE table_schema=DATABASE();") != '0':
            raise ValueError('Views are prohibited in restored schema')
        if any(not re.fullmatch(r'[A-Za-z0-9_]+', name) for name in names):
            raise ValueError('Unsupported schema identifier')
        # Dumps can temporarily disable FK checks. Re-enabling them does not validate old rows.
        keys = mysql(b"SELECT table_name,constraint_name,column_name,referenced_table_name,referenced_column_name FROM information_schema.key_column_usage WHERE table_schema=DATABASE() AND referenced_table_name IS NOT NULL ORDER BY table_name,constraint_name,ordinal_position;")
        constraints = {}
        for line in keys.splitlines():
            table, constraint, column, parent, referenced = line.split('\t')
            if any(not re.fullmatch(r'[A-Za-z0-9_]+', value) for value in (table, constraint, column, parent, referenced)):
                raise ValueError('Unsupported foreign key identifier')
            constraints.setdefault((table, constraint, parent), []).append((column, referenced))
        for (table, _, parent), columns in constraints.items():
            present = ' AND '.join('c.`' + column + '` IS NOT NULL' for column, _ in columns)
            matches = ' AND '.join('p.`' + referenced + '`=c.`' + column + '`' for column, referenced in columns)
            query = 'SELECT COUNT(*) FROM `' + table + '` c WHERE ' + present + ' AND NOT EXISTS (SELECT 1 FROM `' + parent + '` p WHERE ' + matches + ');'
            if mysql(query.encode()) != '0':
                raise ValueError('Restored data violates a foreign key')
        counts = {table: int(mysql(('SELECT COUNT(*) FROM `' + table + '`;').encode())) for table in names}
        return {'result': 'PASS', 'scope': 'isolated database restore; not deployed application acceptance',
                'schemaRevision': manifest['schemaRevision'], 'tableCount': len(names), 'rowCounts': counts,
                'durationSeconds': round(time.monotonic() - started, 2), 'hostPortsPublished': False}
    finally:
        if created:
            # Remove only the container this invocation created and labeled; never accept a target name.
            found = subprocess.run(['docker', 'inspect', '--format', '{{ index .Config.Labels "boardbuddy.restore-drill" }}', name],
                                   stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True)
            if found.returncode == 0 and found.stdout.strip() == label:
                command(['docker', 'rm', '--force', '--volumes', name], stdout=subprocess.DEVNULL)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('manifest', 'archive', 'schema-dir', 'identity'):
        parser.add_argument('--' + name, type=Path, required=True)
    args = parser.parse_args()
    try:
        result = restore(args.manifest, args.archive, args.schema_dir, args.identity)
    except (ValueError, OSError, subprocess.SubprocessError, EOFError) as error:
        # Never print SQL, subprocess stderr, keys or row contents from a failed import.
        if isinstance(error, ValueError):
            parser.exit(1, str(error) + '\n')
        parser.exit(1, 'Restore drill failed; no shared database was targeted.\n')
    print(json.dumps(result, indent=2))


if __name__ == '__main__':
    main()
