import importlib.util
import io
import json
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
import tempfile
import unittest

SPEC = importlib.util.spec_from_file_location('guard', Path(__file__).resolve().parents[1] / 'atlas-plan-guard.py')
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

# Statements copied from real STG/PROD Atlas plans (deploys of 2026-11-28).
RESERVATIONS = ("ALTER TABLE `reservations` DROP COLUMN `payment_status`, MODIFY COLUMN `manager_memo` varchar(500) NULL, "
                "MODIFY COLUMN `active_participant_key` tinyint AS (case when ((`status` not in "
                "(_utf8mb4'CANCELED',_utf8mb4'REJECTED')) and (`participant_account_id` is not null)) then 1 else NULL end) STORED NULL")
SCHOOL_INDEX = ("ALTER TABLE `school_email_domains` DROP INDEX `uq_school_email_domains_domain`, "
                "ADD UNIQUE INDEX `uq_school_email_domains_school_domain` (`school_id`, `domain`)")
CHECK_REPLACEMENT = ("ALTER TABLE `social_identities` DROP CHECK `chk_social_identities_provider`, ADD CONSTRAINT "
                     "`chk_social_identities_provider` CHECK (`provider` in (_utf8mb4'KAKAO',_utf8mb4'NAVER',_utf8mb4'APPLE'))")
CREATE = ("CREATE TABLE `apple_sign_in_used_nonces` (\n  `nonce_hash` char(64) NOT NULL,\n  `expires_at` datetime(6) NOT NULL,\n"
          "  PRIMARY KEY (`nonce_hash`),\n  INDEX `idx_apple_nonce_expires` (`expires_at`)\n) CHARSET utf8mb4 COLLATE utf8mb4_unicode_ci")


def kinds(statement):
    return [safe for safe, _, _ in guard.operations(statement)]


class OperationTest(unittest.TestCase):
    def test_additive_statements_are_safe(self):
        for statement in [CREATE, 'CREATE UNIQUE INDEX `x` ON `t` (`a`)',
                          'ALTER TABLE `events` ADD COLUMN `allow_non_member_applications` bool NOT NULL DEFAULT 0',
                          "ALTER TABLE `refresh_sessions` ADD COLUMN `client_type` varchar(16) NOT NULL DEFAULT \"WEB\"",
                          'ALTER TABLE `stay_notification_jobs` ADD CONSTRAINT `fk_stay_job_reservation` FOREIGN KEY '
                          '(`reservation_id`) REFERENCES `reservations` (`id`) ON UPDATE NO ACTION ON DELETE CASCADE']:
            with self.subTest(statement=statement[:40]):
                self.assertTrue(all(kinds(statement)))

    def test_same_name_check_replacement_is_safe_but_other_drops_are_not(self):
        self.assertEqual(kinds(CHECK_REPLACEMENT), [True, True])
        self.assertEqual(kinds('ALTER TABLE `crews` DROP CONSTRAINT `chk_crews_daily_capacity`'), [False])
        self.assertEqual(kinds('ALTER TABLE `t` DROP CHECK `a`, ADD CONSTRAINT `b` CHECK (`x` > 0)'), [False, True])

    def test_each_destructive_clause_is_separate_and_commas_inside_expressions_do_not_split(self):
        ops = guard.operations(RESERVATIONS)
        self.assertEqual([safe for safe, _, _ in ops], [False, False, False])
        self.assertTrue(ops[2][1][1].endswith('STORED NULL'))
        self.assertEqual(kinds(SCHOOL_INDEX), [False, True])
        self.assertEqual(kinds('ALTER TABLE `stay_notification_jobs` DROP FOREIGN KEY `fk_stay_job_reservation`'), [False])

    def test_drop_table_rename_collation_and_unknown_statements_need_approval(self):
        self.assertEqual(guard.operations('DROP TABLE `season_passes`')[0][1], ('season_passes', 'DROP TABLE'))
        for statement in ['RENAME TABLE `a` TO `b`', 'TRUNCATE TABLE `a`', 'ALTER TABLE `a` COLLATE utf8mb4_bin',
                          'ALTER TABLE `a` RENAME INDEX `x` TO `y`', 'ALTER TABLE `a` ADD PARTITION (PARTITION p1)',
                          'ALTER TABLE `social_identities` MODIFY COLUMN `provider_user_id` varchar(120) NOT NULL COLLATE utf8mb4_0900_bin']:
            with self.subTest(statement=statement):
                self.assertFalse(any(kinds(statement)))

    def test_whitespace_and_semicolons_do_not_change_identity(self):
        compact = guard.operations(SCHOOL_INDEX)[0][1]
        spaced = guard.operations('ALTER  TABLE `school_email_domains`\n  DROP INDEX   `uq_school_email_domains_domain` ,\n'
                                  '  ADD UNIQUE INDEX `uq_school_email_domains_school_domain` (`school_id`, `domain`);')[0][1]
        self.assertEqual(compact, spaced)
        self.assertNotEqual(guard.normalize("DEFAULT 'a  b'"), guard.normalize("DEFAULT 'a b'"))

    def test_malformed_sql_fails_closed(self):
        for statement in ['ALTER TABLE `t` DROP COLUMN `a`, ', "ALTER TABLE `t` ADD COLUMN `a` int DEFAULT 'x",
                          'ALTER TABLE `t` ADD CHECK ((`a` > 0)']:
            with self.subTest(statement=statement), self.assertRaises(guard.GuardError):
                guard.operations(statement)


    def test_partitioning_never_rides_on_an_additive_clause(self):
        for statement in ['ALTER TABLE `events` ADD COLUMN `note` varchar(50) NULL REMOVE PARTITIONING',
                          'ALTER TABLE `events` ADD COLUMN `note` varchar(50) NULL PARTITION BY HASH(`id`) PARTITIONS 4',
                          'CREATE TABLE `p` (`id` int) PARTITION BY HASH(`id`) PARTITIONS 2']:
            with self.subTest(statement=statement):
                self.assertFalse(any(kinds(statement)))
        self.assertTrue(all(kinds("ALTER TABLE `t` ADD COLUMN `partition` int NULL COMMENT 'PARTITION BY'")))
        # A backslash before a newline inside a literal must not flip what counts as quoted.
        self.assertFalse(any(kinds("ALTER TABLE `events` ADD COLUMN `note` varchar(50) DEFAULT 'a\\\n' "
                                   "PARTITION BY RANGE COLUMNS(`note`) (PARTITION p0 VALUES LESS THAN ('z'))")))
        self.assertTrue(all(kinds("ALTER TABLE `t` ADD COLUMN `a` varchar(50) DEFAULT 'a\\\nPARTITION'")))

    def test_more_than_one_statement_or_leading_comment_fails_closed(self):
        for statement in ['CREATE TABLE `a` (`id` int); DROP TABLE `users`', "CREATE TABLE `a` (`id` int DEFAULT 'x",
                          '# DROP TABLE `a`', '/* x */ DROP TABLE `a`']:
            with self.subTest(statement=statement), self.assertRaises(guard.GuardError):
                guard.operations(statement)

    def test_a_comment_anywhere_fails_closed_instead_of_hiding_a_clause(self):
        # The unbalanced parenthesis or quote in the comment used to swallow the DROP COLUMN.
        for statement in ['ALTER TABLE `t` ADD COLUMN `a` int /* ( */, DROP COLUMN `b` /* ) */',
                          "ALTER TABLE `t` ADD COLUMN `a` int /* ' */, DROP COLUMN `b` /* ' */",
                          'ALTER TABLE `t` ADD COLUMN `a` int -- (\n, DROP COLUMN `b` -- )',
                          'ALTER TABLE `t` ADD COLUMN `a` int # (\n, DROP COLUMN `b` # )',
                          'CREATE TABLE `t` (`a` int) /*!50100 PARTITION BY HASH(`a`) */']:
            with self.subTest(statement=statement), self.assertRaises(guard.GuardError):
                guard.operations(statement)
        self.assertTrue(all(kinds("ALTER TABLE `t` ADD COLUMN `a#b` varchar(9) DEFAULT '/* -- # */' COMMENT 'it''s -- ok'")))

    def test_check_names_compare_case_insensitively_and_drop_table_options_parse(self):
        self.assertEqual(kinds('ALTER TABLE `t` DROP CHECK `CHK_A`, ADD CONSTRAINT `chk_a` CHECK (`a` > 0)'), [True, True])
        self.assertEqual(guard.operations('DROP TABLE `foo` RESTRICT')[0][1], ('foo', 'DROP TABLE'))

    def test_display_keeps_the_original_quoting_so_it_can_be_copied_back(self):
        display = guard.operations('ALTER TABLE `boardbuddy`.`users` DROP COLUMN `x`')[0][2]
        self.assertEqual(display, 'ALTER TABLE `boardbuddy`.`users` DROP COLUMN `x`')
        self.assertEqual(guard.operations(display)[0][1], guard.operations('ALTER TABLE `boardbuddy`.`users` DROP COLUMN `x`')[0][1])
        self.assertEqual(guard.operations('DROP TABLE `a``b`')[0][2], 'DROP TABLE `a``b`')

    def test_comment_stripping_respects_escapes_doubled_quotes_and_multiline_strings(self):
        text = ("ALTER TABLE `t` MODIFY COLUMN `msg` varchar(64) NOT NULL DEFAULT 'it\\'s -- ok' -- note\n"
                "  , DROP COLUMN `old`; -- trailing\n"
                "ALTER TABLE `t` MODIFY COLUMN `c` varchar(20) COMMENT 'line 1\n-- line 2';\n"
                "ALTER TABLE `t` MODIFY COLUMN `d` varchar(9) DEFAULT 'a''-- b';")
        stripped = guard._strip_comments(text)
        self.assertIn("'it\\'s -- ok'", stripped)
        self.assertNotIn('-- note', stripped)
        self.assertNotIn('-- trailing', stripped)
        self.assertIn("'line 1\n-- line 2'", stripped)
        self.assertIn("'a''-- b'", stripped)
        statements = [part for part in guard._split_top_level(stripped, ';') if part.strip()]
        self.assertEqual(len(statements), 3)
        self.assertEqual(len(guard.operations(statements[0])), 2)


class CommandTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.approvals = self.root / 'approvals'
        self.approvals.mkdir()
        (self.approvals / 'README.md').write_text('not sql')

    def changes(self, **data):
        path = self.root / f'changes-{len(list(self.root.iterdir()))}.json'
        path.write_text('A new version of Atlas is available\n' + json.dumps(data) + '\n')
        return str(path)

    def run_guard(self, *argv):
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = guard.main(list(argv))
        return code, out.getvalue(), err.getvalue()

    def approve(self, name, text):
        (self.approvals / name).write_text(text)

    def test_empty_and_additive_plans_pass_and_archive_sql(self):
        sql_out = self.root / 'plan.sql'
        self.assertEqual(self.run_guard('plan', '--changes', self.changes(), '--approvals', str(self.approvals))[0], 0)
        code, out, _ = self.run_guard('plan', '--changes', self.changes(Pending=[CREATE, CHECK_REPLACEMENT]),
                                      '--approvals', str(self.approvals), '--sql-out', str(sql_out))
        self.assertEqual(code, 0)
        self.assertIn('additive', out)
        self.assertIn('CREATE TABLE `apple_sign_in_used_nonces`', sql_out.read_text())

    def test_unapproved_destructive_plan_is_rejected_with_copyable_statements(self):
        code, _, err = self.run_guard('plan', '--changes', self.changes(Pending=[SCHOOL_INDEX, 'DROP TABLE `season_passes`']),
                                      '--approvals', str(self.approvals))
        self.assertEqual(code, guard.EXIT_REJECTED)
        self.assertIn('ALTER TABLE `school_email_domains` DROP INDEX `uq_school_email_domains_domain`;', err)
        self.assertIn('DROP TABLE `season_passes`;', err)
        self.assertNotIn('ADD UNIQUE INDEX', err)

    def test_approval_matches_per_clause_regardless_of_grouping(self):
        self.approve('20261222-school-domain.sql', '-- reason: share a domain across campuses (#71)\n'
                     'ALTER TABLE `school_email_domains`\n  DROP INDEX `uq_school_email_domains_domain`;\n')
        regrouped = SCHOOL_INDEX + ', ADD COLUMN `note` varchar(10) NULL'
        code, out, _ = self.run_guard('plan', '--changes', self.changes(Pending=[regrouped]), '--approvals', str(self.approvals))
        self.assertEqual(code, 0)
        self.assertIn('[20261222-school-domain.sql]', out)
        code, _, err = self.run_guard('plan', '--changes', self.changes(Pending=[SCHOOL_INDEX, 'DROP TABLE `season_passes`']),
                                      '--approvals', str(self.approvals))
        self.assertEqual(code, guard.EXIT_REJECTED)
        self.assertNotIn('uq_school_email_domains_domain', err)

    def test_approval_files_need_a_reason_and_a_destructive_operation(self):
        self.approve('a.sql', 'DROP TABLE `season_passes`;\n')
        self.assertEqual(self.run_guard('approvals', '--approvals', str(self.approvals))[0], guard.EXIT_INVALID)
        self.approve('a.sql', '-- reason: nothing destructive\nCREATE INDEX `i` ON `t` (`a`);\n')
        self.assertEqual(self.run_guard('approvals', '--approvals', str(self.approvals))[0], guard.EXIT_INVALID)
        self.approve('a.sql', '-- reason: retire legacy passes; a -- inside a string stays\n'
                     "DROP TABLE `season_passes`; -- trailing comment\n")
        self.assertEqual(self.run_guard('approvals', '--approvals', str(self.approvals))[0], 0)

    def test_reason_line_needs_a_space_after_the_dashes(self):
        self.approve('a.sql', '--reason: retire legacy passes\nDROP TABLE `season_passes`;\n')
        self.assertEqual(self.run_guard('approvals', '--approvals', str(self.approvals))[0], guard.EXIT_INVALID)

    def test_plan_and_applied_reject_the_other_commands_output(self):
        drop = ['DROP TABLE `season_passes`']
        self.assertEqual(self.run_guard('plan', '--changes', self.changes(Applied=drop),
                                        '--approvals', str(self.approvals))[0], guard.EXIT_REJECTED)
        self.assertEqual(self.run_guard('applied', '--changes', self.changes(Pending=drop),
                                        '--approvals', str(self.approvals))[0], guard.EXIT_REJECTED)
        for raw in ['{"Pending": false}', '{"Applied": ""}']:
            path = self.root / 'falsy.json'
            path.write_text(raw)
            self.assertEqual(self.run_guard('plan', '--changes', str(path), '--approvals', str(self.approvals))[0],
                             guard.EXIT_INVALID)

    def test_applied_reports_unapproved_execution_even_when_a_later_statement_failed(self):
        code, _, err = self.run_guard('applied', '--changes', self.changes(
            Applied=['DROP TABLE `drifted`'], Pending=['ALTER TABLE `t` ADD UNIQUE INDEX `uq` (`v`)'],
            Error={'Stmt': 'ALTER TABLE `t` ADD UNIQUE INDEX `uq` (`v`);', 'Text': 'Error 1062'}),
            '--approvals', str(self.approvals))
        self.assertEqual(code, guard.EXIT_REJECTED)
        self.assertIn('changed between dry-run and apply', err)
        self.assertIn('DROP TABLE `drifted`;', err)
        self.assertIn('Error 1062', err)

    def test_empty_marker_tracks_whether_the_plan_is_empty(self):
        marker = self.root / 'plan.empty'
        self.run_guard('plan', '--changes', self.changes(), '--approvals', str(self.approvals), '--empty-marker', str(marker))
        self.assertTrue(marker.exists())
        self.run_guard('plan', '--changes', self.changes(Pending=[CREATE]), '--approvals', str(self.approvals),
                       '--empty-marker', str(marker))
        self.assertFalse(marker.exists())

    def test_missing_approval_directory_means_nothing_is_approved(self):
        code, _, _ = self.run_guard('plan', '--changes', self.changes(Pending=['DROP TABLE `x`']),
                                    '--approvals', str(self.root / 'missing'))
        self.assertEqual(code, guard.EXIT_REJECTED)

    def test_applied_detects_unapproved_or_failed_execution(self):
        self.assertEqual(self.run_guard('applied', '--changes', self.changes(Applied=[CREATE]),
                                        '--approvals', str(self.approvals))[0], 0)
        code, _, err = self.run_guard('applied', '--changes', self.changes(Applied=['DROP TABLE `season_passes`']),
                                      '--approvals', str(self.approvals))
        self.assertEqual(code, guard.EXIT_REJECTED)
        self.assertIn('changed between dry-run and apply', err)
        code, _, err = self.run_guard('applied', '--changes', self.changes(
            Pending=['ALTER TABLE `zz` ADD UNIQUE INDEX `uq_v` (`v`)'],
            Error={'Stmt': 'ALTER TABLE `zz` ADD UNIQUE INDEX `uq_v` (`v`);', 'Text': "Error 1062 (23000): Duplicate entry"}),
            '--approvals', str(self.approvals))
        self.assertEqual(code, guard.EXIT_REJECTED)
        self.assertIn('Duplicate entry', err)

    def test_converged_requires_an_empty_plan(self):
        self.assertEqual(self.run_guard('converged', '--changes', self.changes())[0], 0)
        code, _, err = self.run_guard('converged', '--changes', self.changes(Pending=[CREATE]))
        self.assertEqual(code, guard.EXIT_REJECTED)
        self.assertIn('CREATE TABLE', err)

    def test_unreadable_atlas_output_fails_closed(self):
        for raw in ['', 'Schema is synced, no changes to be made', '{"Pending": "DROP TABLE x"}', '{"Surprise": []}']:
            with self.subTest(raw=raw):
                path = self.root / 'raw.json'
                path.write_text(raw)
                self.assertEqual(self.run_guard('converged', '--changes', str(path))[0], guard.EXIT_INVALID)


if __name__ == '__main__':
    unittest.main()
