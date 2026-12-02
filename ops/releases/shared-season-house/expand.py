#!/usr/bin/env python3
"""Generate this release's intermediate Atlas desired state; never execute DDL."""
import argparse
from pathlib import Path
import re


def table(sql, name):
    match = re.search(rf'CREATE TABLE `{name}` \(.*?\) ENGINE=.*?;', sql, re.S)
    if not match:
        raise ValueError(f'Missing expected table: {name}')
    return match.group()


def generate(legacy, target, output):
    legacy_org = (legacy / '20_organization.sql').read_text()
    legacy_days = table((legacy / '40_reservations.sql').read_text(), 'reservation_days')
    policy = table(legacy_org, 'season_house_policies')
    if 'season_houses' in legacy_org:
        raise ValueError('Expected the deployed standalone-house schema, not a partly migrated schema')
    if output.exists():
        raise ValueError('Output must be a new directory; retain each reviewed plan')
    target_files = {source.name for source in target.glob('*.sql')}
    legacy_only = {source.name for source in legacy.glob('*.sql')} - target_files
    if legacy_only - {'60_stay_announcements.sql'}:
        raise ValueError('Unexpected legacy-only schema files; review before expanding')
    output.mkdir(parents=True)
    for source in sorted(target.glob('*.sql')):
        sql = source.read_text()
        if source.name == '20_organization.sql':
            sql += '\n-- Retained until approved contract.\n' + policy + '\n'
        if source.name == '40_reservations.sql':
            target_days = table(sql, 'reservation_days')
            expanded_days = legacy_days.replace('  `reservation_date`', '  `season_house_id` bigint DEFAULT NULL,\n  `reservation_date`', 1)
            expanded_days = expanded_days.replace('  PRIMARY KEY', '  UNIQUE KEY `uq_reservation_days_house_date` (`season_house_id`,`reservation_date`),\n  CONSTRAINT `fk_reservation_days_house` FOREIGN KEY (`season_house_id`) REFERENCES `season_houses` (`id`),\n  PRIMARY KEY', 1)
            sql = sql.replace(target_days, expanded_days)
            if sql.count('  `booking_crew_id` bigint NOT NULL,') != 1:
                raise ValueError('Unexpected target booking_crew_id definition')
            sql = sql.replace('  `booking_crew_id` bigint NOT NULL,', '  `booking_crew_id` bigint DEFAULT NULL,')
        if source.name == '50_notifications.sql':
            # Retain the deployed constraint until contract; old writers use crew context.
            old = (legacy / source.name).read_text()
            expression = r'    CONSTRAINT chk_notification_context_pair CHECK \([^\n]+'
            prior = re.search(expression, old)
            if not prior:
                raise ValueError('Missing legacy notification context constraint')
            sql, count = re.subn(r'    CONSTRAINT chk_notification_context_pair CHECK \(.*?\n    \)', lambda _: prior.group(), sql, flags=re.S)
            if count != 1:
                raise ValueError('Unexpected notification context constraint')
        (output / source.name).write_text(sql)
    if '60_stay_announcements.sql' in legacy_only:
        retained = table((legacy / '60_stay_announcements.sql').read_text(), 'stay_announcements')
        (output / '60_stay_announcements.sql').write_text(
            '-- Retained through expand/backfill; verify empty before the approved contract.\n' + retained + '\n')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--legacy', type=Path, required=True)
    parser.add_argument('--target', type=Path, default=Path('src/main/resources/db/schema'))
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    generate(args.legacy, args.target, args.output)
