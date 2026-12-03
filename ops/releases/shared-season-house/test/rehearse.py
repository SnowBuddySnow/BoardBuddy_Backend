#!/usr/bin/env python3
"""Exercise this release against synthetic legacy data on a disposable MySQL 8.4 only."""
import argparse
import importlib.util
import os
from pathlib import Path
import re
import secrets
import shutil
import subprocess
import tempfile
import time
import uuid

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[3]


def production_baseline(ddl):
    """The PROD deployed schema (041da8a) predates season_house_policies.window_count_version."""
    ddl = re.sub(r"  `window_count_version` int[^\n]*\n", '', ddl)
    ddl = re.sub(r"  CONSTRAINT `chk_shp_window_version`[^\n]*\n", '', ddl)
    return ddl


def production_seed(seed):
    """Drop window_count_version from the synthetic legacy policy rows (the 10th value of each)."""
    seed = seed.replace('booking_window_days,window_count_version,', 'booking_window_days,')

    def row(match):
        values = match.group(0).split(',')
        del values[9]
        return ','.join(values)

    seed = re.sub(r'(?m)^ \((?:10|20),[^\n]*', row, seed)
    assert 'window_count_version' not in seed
    return seed


def rehearse(atlas, docker, legacy_ddl=None, production=False):
    password = secrets.token_hex(24) if docker else os.environ['BOARD_BUDDY_TEST_MYSQL_PASSWORD']
    container = 'bb-shared-rehearsal-' + uuid.uuid4().hex[:12]
    created = []

    def run(command, *, data=None, env=None):
        result = subprocess.run(command, input=data, env=env, text=True, capture_output=True, timeout=120)
        if result.returncode:
            raise RuntimeError((result.stdout + result.stderr).replace(password, '[synthetic-password]'))
        return result.stdout.replace(password, '[synthetic-password]')

    try:
        if docker:
            run(['docker', 'run', '-d', '--name', container, '-e', 'MYSQL_ROOT_HOST=%', '-e', 'MYSQL_ROOT_PASSWORD=' + password,
                 '-p', '127.0.0.1::3306', 'mysql:8.4.10'])
            port = int(run(['docker', 'inspect', '--format', '{{(index (index .NetworkSettings.Ports "3306/tcp") 0).HostPort}}', container]).strip())
            mysql = ['docker', 'exec', '-i', '-e', 'MYSQL_PWD=' + password, container, 'mysql', '-uroot', '--batch', '--skip-column-names', '--default-character-set=utf8mb4']
        else:
            port = int(os.environ['BOARD_BUDDY_TEST_MYSQL_PORT'])
            directory = Path(os.environ['BOARD_BUDDY_TEST_MYSQL_DIRECTORY']).resolve(strict=True)
            assert 10000 <= port <= 65535 and directory.name == 'data'
            assert directory.parent.name.startswith('boardbuddy-native-mysql.') and directory.parent.parent == Path('/tmp').resolve()
            mysql_binary = Path(os.environ.get('SCENARIO_MYSQLD', '/usr/local/bin/mysqld')).with_name('mysql')
            mysql = [str(mysql_binary), '--no-defaults', '--no-login-paths', '--protocol=TCP', '-h127.0.0.1', '-P' + str(port), '-uroot', '--batch', '--skip-column-names', '--default-character-set=utf8mb4']

        mysql_env = os.environ | {'MYSQL_PWD': password}

        def sql(statement, database=None):
            return run(mysql + ([database] if database else []), data=statement, env=mysql_env).strip()

        for attempt in range(90):
            try:
                actual = sql('SELECT @@datadir, VERSION();').split('\t')
                assert actual[1].startswith('8.4.'), 'MySQL 8.4 required'
                if not docker:
                    assert Path(actual[0]).resolve() == directory, 'Refusing non-disposable server'
                break
            except RuntimeError:
                if not docker or attempt == 89:
                    raise
                time.sleep(1)

        database = 'bbsharedtarget' + uuid.uuid4().hex
        dev = 'bbshareddev' + uuid.uuid4().hex
        for name in [database, dev]:
            sql(f'CREATE DATABASE `{name}` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;')
            created.append(name)
        db_url = f'mysql://root:{password}@127.0.0.1:{port}/{database}'
        dev_url = f'mysql://root:{password}@127.0.0.1:{port}/{dev}'
        legacy_sql = legacy_ddl.read_text() if legacy_ddl else '\n'.join(
            p.read_text() for p in sorted((HERE / 'legacy-schema').glob('*.sql')))
        if production:
            assert not legacy_ddl, 'The production baseline is derived from the committed fixtures'
            legacy_sql = production_baseline(legacy_sql)
            assert 'window_count_version' not in legacy_sql[legacy_sql.index('CREATE TABLE `season_house_policies`'):].split(') ENGINE', 1)[0]
        if legacy_ddl and re.search(r'(?mi)^\s*(INSERT|REPLACE|UPDATE|DELETE|LOAD|USE|GRANT|CREATE\s+(DATABASE|USER)|ALTER\s+USER|DROP\s+DATABASE)\b', legacy_sql):
            raise ValueError('The legacy DDL input must contain schema only, never row data or database selection')
        sql(legacy_sql, database)
        artifacts = REPO / 'build/releases/shared-season-house' / ('production-baseline' if production else 'staging-baseline')
        artifacts.mkdir(parents=True, exist_ok=True)
        if legacy_ddl:
            plan = run([str(atlas), 'schema', 'apply', '--env', 'deploy', '--url', db_url,
                        '--dev-url', dev_url, '--to', 'file://' + str(HERE / 'legacy-schema'), '--dry-run'])
            (artifacts / 'legacy-baseline-plan.sql').write_text(plan)
            assert 'Planning migration statements' not in plan, 'Actual legacy DDL differs from the rehearsed baseline'
        seed = (HERE / 'seed.sql').read_text()
        sql(production_seed(seed) if production else seed, database)
        # Rows without the column keep the pre-existing N+1-dates meaning, which is version 1.
        expected_version = 1 if production else 2
        changed_version = 2 if production else 1
        tables = ['accounts', 'crews', 'crew_memberships', 'member_season_passes', 'reservation_days', 'reservations', 'guests', 'stay_charges', 'crew_member_manager_notes', 'notification_messages']
        columns = {table: sql(f'SELECT column_name FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name="{table}" ORDER BY ordinal_position;', database).splitlines() for table in tables}
        columns['reservation_days'].remove('crew_id')

        def snapshot():
            return {table: sql('SELECT ' + ','.join(f'`{c}`' for c in names) + f' FROM `{table}` ORDER BY id;', database) for table, names in columns.items()}

        before = snapshot()
        with tempfile.TemporaryDirectory(prefix='bb-shared-expand-') as temporary:
            spec = importlib.util.spec_from_file_location('shared_expand', HERE.parent / 'expand.py')
            module = importlib.util.module_from_spec(spec)
            spec.loader.exec_module(module)
            expanded = Path(temporary) / 'schema'
            module.generate(HERE / 'legacy-schema', REPO / 'src/main/resources/db/schema', expanded)

            def apply(desired, phase):
                command = [str(atlas), 'schema', 'apply', '--env', 'deploy', '--url', db_url, '--dev-url', dev_url, '--to', 'file://' + str(desired)]
                plan = run(command + ['--dry-run'])
                (artifacts / f'{phase}-plan.sql').write_text(plan)
                if phase == 'expand':
                    statements = re.sub(r'--[^\n]*', '', plan)
                    assert not re.search(r'\b(DROP|MODIFY|CHANGE|RENAME)\b', statements, re.I), 'Expand must contain additions only'
                run(command + ['--auto-approve'])
                convergence = run(command + ['--dry-run'])
                assert 'Planning migration statements' not in convergence, 'Atlas failed to converge'

            apply(expanded, 'expand')
            verify = (HERE.parent / 'verify.sql').read_text()

            def valid():
                report = sql(verify, database)
                return all(line.endswith('\t0') for line in report.splitlines())

            assert not valid(), 'Missing backfill must be rejected'
            sql((HERE.parent / 'backfill.sql').read_text(), database)
            assert valid(), 'Backfill verification failed'
            assert snapshot() == before, 'Backfill changed reservation history, timestamps, passes, charges or notes'
            assert sql('SELECT COUNT(*) FROM season_house_crews WHERE crew_id IN (30,40);', database) == '0', 'Unconfigured crews must remain unconfigured'
            # Missing policies for historical stays are unsafe regardless of crew status.
            for crew_id in [30, 40]:
                sql(f"INSERT INTO reservation_days(id,crew_id,reservation_date) VALUES(402,{crew_id},'2026-12-21');", database)
                assert 'reservation_crews_without_policy\t1' in sql(verify, database)
                assert not valid(), 'A reservation crew with no legacy policy must block contract'
                sql('DELETE FROM reservation_days WHERE id=402;', database)
                assert valid()
            # Hosts may have no old announcement table; populated retained tables must stop contract.
            assert sql('SELECT COUNT(*) FROM stay_announcements;', database) == '0'
            sql('DROP TABLE stay_announcements;', database)
            assert valid(), 'An absent legacy announcement table is supported'
            sql((HERE / 'legacy-schema/60_stay_announcements.sql').read_text(), database)
            sql("INSERT INTO stay_announcements(id,crew_id,stay_date,request_key,notification_id) VALUES(901,10,'2026-12-20','legacy-request',900);", database)
            assert 'unmigrated_legacy_stay_announcements\t1' in sql(verify, database)
            assert not valid(), 'Nonempty legacy announcements require a separate preservation decision'
            sql('DELETE FROM stay_announcements WHERE id=901;', database)
            assert valid()
            # A partial mapping is repaired on retry; pre-existing mismatches never silently pass.
            sql('UPDATE reservations SET booking_crew_id=NULL,updated_at=updated_at WHERE id=501;', database)
            assert not valid()
            sql((HERE.parent / 'backfill.sql').read_text(), database)
            assert valid()
            sql(f'UPDATE season_houses SET window_count_version={changed_version} WHERE public_code="SH000000010";', database)
            assert not valid(), 'Changed window semantics must be rejected'
            sql('UPDATE season_houses h JOIN season_house_policies p ON h.public_code=CONCAT("SH",LPAD(p.crew_id,9,"0")) SET h.window_count_version=p.window_count_version,h.updated_at=p.updated_at;', database)
            assert valid()
            sql((HERE.parent / 'backfill.sql').read_text(), database)
            assert valid(), 'Backfill must be idempotent'
            apply(REPO / 'src/main/resources/db/schema', 'contract')
            assert snapshot() == before, 'Contract changed retained data'
            assert sql('SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name="season_house_policies";', database) == '0'
            assert sql('SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name="stay_announcements";', database) == '0'
            assert sql('SELECT COUNT(*) FROM reservation_days WHERE season_house_id IS NULL;', database) == '0'
            assert sql('SELECT COUNT(*) FROM reservations WHERE booking_crew_id IS NULL;', database) == '0'
            assert sql('SELECT booking_window_days,window_count_version FROM season_houses WHERE public_code="SH000000010";', database) == f'7\t{expected_version}'
        print(('PASS (production baseline 041da8a): ' if production else 'PASS: ') + 'legacy -> additive expand -> backfill/retry/mismatch detection -> contract/convergence; reservation IDs/history, timestamps, passes, paid charges and notes preserved.')
    finally:
        if docker:
            subprocess.run(['docker', 'rm', '-f', container], capture_output=True)
        elif created:
            sql(''.join(f'DROP DATABASE `{name}`;' for name in created))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--atlas', type=Path, required=True)
    parser.add_argument('--docker', action='store_true', help='Start a private MySQL 8.4.10 container (CI)')
    parser.add_argument('--baseline', choices=['staging', 'production'], default='staging',
                        help='production rehearses the deployed 041da8a schema that lacks window_count_version')
    parser.add_argument('--legacy-ddl', type=Path, help='Rehearse a read-only schema-only inspection against the committed baseline')
    args = parser.parse_args()
    os.chdir(REPO)
    rehearse(args.atlas.resolve(), args.docker, args.legacy_ddl, args.baseline == 'production')
