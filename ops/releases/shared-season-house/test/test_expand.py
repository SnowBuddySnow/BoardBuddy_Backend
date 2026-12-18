#!/usr/bin/env python3
"""Offline checks for expand.py: the production baseline predates window_count_version."""
import importlib.util
from pathlib import Path
import re
import shutil
import tempfile
import unittest

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[3]
spec = importlib.util.spec_from_file_location('shared_expand', HERE.parent / 'expand.py')
expand = importlib.util.module_from_spec(spec)
spec.loader.exec_module(expand)


def policy_table(directory):
    return expand.table((directory / '20_organization.sql').read_text(), 'season_house_policies')


class ExpandBaselineTest(unittest.TestCase):
    def setUp(self):
        self.temporary = Path(tempfile.mkdtemp(prefix='bb-expand-test-'))
        self.addCleanup(shutil.rmtree, self.temporary, True)

    def legacy(self, production):
        legacy = self.temporary / ('production' if production else 'staging')
        shutil.copytree(HERE / 'legacy-schema', legacy)
        if production:
            org = legacy / '20_organization.sql'
            text = re.sub(r"  `window_count_version` int[^\n]*\n", '', org.read_text())
            text = re.sub(r"  CONSTRAINT `chk_shp_window_version`[^\n]*\n", '', text)
            org.write_text(text)
            self.assertNotIn('window_count_version', policy_table(legacy))
        return legacy

    def expanded_policy(self, production):
        output = self.temporary / ('out-production' if production else 'out-staging')
        expand.generate(self.legacy(production), REPO / 'src/main/resources/db/schema', output)
        return policy_table(output)

    def test_staging_baseline_policy_is_retained_unchanged(self):
        self.assertEqual(self.expanded_policy(False), policy_table(HERE / 'legacy-schema'))

    def test_production_baseline_gets_version_one_column_and_check(self):
        policy = self.expanded_policy(True)
        self.assertEqual(policy.count('`window_count_version` int NOT NULL DEFAULT \'1\''), 1)
        self.assertIn("CONSTRAINT `chk_shp_window_version` CHECK (`window_count_version` IN (1,2))", policy)
        self.assertEqual(policy, policy_table(HERE / 'legacy-schema'))

    def test_social_identity_provider_constraint_is_widened_only_at_contract(self):
        output = self.temporary / 'out-identity'
        expand.generate(self.legacy(True), REPO / 'src/main/resources/db/schema', output)
        name = 'chk_social_identities_provider'
        pattern = r"  CONSTRAINT `" + name + r"` CHECK [^\n]+"
        retained = re.search(pattern, (output / '10_identity.sql').read_text()).group()
        self.assertEqual(retained, re.search(pattern, (HERE / 'legacy-schema/10_identity.sql').read_text()).group())
        self.assertIn("'APPLE'", re.search(pattern, (REPO / 'src/main/resources/db/schema/10_identity.sql').read_text()).group())

    def test_unrecognised_policy_declaration_is_rejected(self):
        with self.assertRaises(ValueError):
            expand.with_window_count_version('CREATE TABLE `season_house_policies` (\n  `crew_id` bigint NOT NULL\n) ENGINE=InnoDB;')


if __name__ == '__main__':
    unittest.main()
