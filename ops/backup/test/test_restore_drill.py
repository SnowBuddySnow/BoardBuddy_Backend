import hashlib
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

spec = importlib.util.spec_from_file_location('restore_drill', Path(__file__).parents[1] / 'restore-drill.py')
drill = importlib.util.module_from_spec(spec)
spec.loader.exec_module(drill)


class RestoreInputsTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory(prefix='boardbuddy-restore-inputs.')
        self.root = Path(self.directory.name)
        self.archive = self.root / 'backup.age'
        self.archive.write_bytes(b'synthetic ciphertext')
        self.identity = self.root / 'identity.txt'
        self.identity.write_text('synthetic key placeholder; never used for decryption')
        self.schema = self.root / 'schema'
        self.schema.mkdir()
        (self.schema / '10_test.sql').write_text('CREATE TABLE sample (id BIGINT PRIMARY KEY);')
        self.manifest = {
            'formatVersion': '1', 'content': 'mysql-base-table-data-only', 'compression': 'gzip', 'encryption': 'age',
            'tableCount': 1, 'encryptedBytes': self.archive.stat().st_size,
            'encryptedSha256': drill.digest(self.archive), 'schemaRevision': 'synthetic-test',
            'schemaSha256': hashlib.sha256(b'10_test.sql\0' + (self.schema / '10_test.sql').read_bytes()).hexdigest(),
        }
        self.path = self.root / 'manifest.json'

    def tearDown(self):
        self.directory.cleanup()

    def verify(self):
        self.path.write_text(json.dumps(self.manifest))
        return drill.verify_inputs(self.path, self.archive, self.schema, self.identity)

    def test_matching_local_inputs(self):
        self.assertEqual(self.verify()[0]['tableCount'], 1)

    def test_corrupt_archive_is_rejected_before_starting_docker(self):
        self.archive.write_bytes(b'corrupt')
        with self.assertRaisesRegex(ValueError, 'size differs'):
            self.verify()

    def test_same_size_tamper_is_rejected(self):
        self.manifest['encryptedSha256'] = '0' * 64
        with self.assertRaisesRegex(ValueError, 'checksum differs'):
            self.verify()

    def test_wrong_schema_revision_or_content_is_rejected(self):
        (self.schema / 'REVISION').write_text('wrong')
        with self.assertRaisesRegex(ValueError, 'REVISION'):
            self.verify()
        (self.schema / 'REVISION').unlink()
        (self.schema / '10_test.sql').write_text('different schema')
        with self.assertRaisesRegex(ValueError, 'Schema snapshot checksum'):
            self.verify()

    def test_symlink_and_unsupported_format_are_rejected(self):
        self.identity.unlink(); self.identity.symlink_to(self.archive)
        with self.assertRaisesRegex(ValueError, 'regular local files'):
            self.verify()
        self.identity.unlink(); self.identity.write_text('synthetic')
        self.manifest['content'] = 'full-schema-and-data'
        with self.assertRaisesRegex(ValueError, 'Unsupported backup format'):
            self.verify()


if __name__ == '__main__':
    unittest.main()
