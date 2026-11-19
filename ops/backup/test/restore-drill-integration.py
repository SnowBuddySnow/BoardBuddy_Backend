#!/usr/bin/env python3
"""Real age + MySQL test using only generated keys and synthetic rows; no live backup access."""
import gzip
import hashlib
import importlib.util
import json
from pathlib import Path
import re
import shutil
import subprocess
import tempfile

root = Path(__file__).resolve().parents[3]
spec = importlib.util.spec_from_file_location('restore_drill', root / 'ops/backup/restore-drill.py')
drill = importlib.util.module_from_spec(spec)
spec.loader.exec_module(drill)

with tempfile.TemporaryDirectory(prefix='boardbuddy-synthetic-restore.') as directory:
    work = Path(directory)
    identity = work / 'age-identity.txt'
    subprocess.run(['age-keygen', '-o', str(identity)], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    public = next(line.split(': ', 1)[1] for line in identity.read_text().splitlines() if line.startswith('# public key:'))
    schema = work / 'schema'; schema.mkdir()
    digest = hashlib.sha256(); tables = 0
    for source in sorted((root / 'src/main/resources/db/schema').glob('*.sql')):
        shutil.copyfile(source, schema / source.name)
        digest.update(source.name.encode() + b'\0' + source.read_bytes())
        tables += len(re.findall(r'^CREATE TABLE ', source.read_text(), flags=re.MULTILINE))
    (schema / 'REVISION').write_text('synthetic-restore-drill')
    # This fixture is never read from a user's database.
    rows = b"INSERT INTO accounts (id,public_code,status,user_type) VALUES (1,'AC000000001','ACTIVE','REGULAR');\nINSERT INTO social_identities (account_id,provider,provider_user_id) VALUES (1,'KAKAO','synthetic-restore-user');\n"
    archive = work / 'backup.sql.gz.age'
    subprocess.run(['age', '--encrypt', '--recipient', public, '--output', str(archive)], input=gzip.compress(rows), check=True)
    manifest = work / 'manifest.json'
    manifest.write_text(json.dumps({'formatVersion': '1', 'content': 'mysql-base-table-data-only',
        'compression': 'gzip', 'encryption': 'age', 'tableCount': tables, 'schemaRevision': 'synthetic-restore-drill',
        'schemaSha256': digest.hexdigest(), 'encryptedBytes': archive.stat().st_size, 'encryptedSha256': drill.digest(archive)}))
    report = drill.restore(manifest, archive, schema, identity)
    assert report['rowCounts']['accounts'] == 1 and report['rowCounts']['social_identities'] == 1
    print(json.dumps({'result': report['result'], 'syntheticOnly': True, 'tableCount': report['tableCount'],
                      'durationSeconds': report['durationSeconds'], 'hostPortsPublished': report['hostPortsPublished']}))
