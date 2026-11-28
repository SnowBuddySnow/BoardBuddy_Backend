# Declarative Database Schema

Atlas owns the production schema. Hibernate uses `ddl-auto: validate`: it must not create or alter
production objects, but it prevents the application from starting against a missed or partially
applied schema change. Git history for the desired SQL files is the schema history; this project
does not maintain Atlas or Flyway versioned migration files.

## Source Layout

Atlas loads `src/main/resources/db/schema` in lexical order:

- `10_identity.sql`: accounts, social identities, verified phones, and verification challenges.
- `20_organization.sql`: schools, crews, profiles, permissions, memberships, and applications.
- `30_events.sql`: organizer groups, events, consent, participants, attendance, and trust controls.
- `40_reservations.sql`: guests, reservation days, and reservation bookings.
- `50_notifications.sql`: messages, audiences, channels, receipts, devices, preferences, and delivery.

The boundaries match the main Spring packages while keeping dependency order explicit. Cross-domain
foreign keys remain in the owning table definition.

Desired table definitions must not pin current `AUTO_INCREMENT` counters or other data-derived
runtime state; those values belong to each target database and otherwise create perpetual diffs.

Database views are prohibited by
[ADR 0001](architecture-decisions/0001-atlas-without-database-views.md). Use repository queries,
application projections, or explicit joins for read models. This keeps the entire managed schema
within Atlas Open Source and avoids an Atlas Cloud login or token.

## Local Workflow

Start MySQL and configure Atlas with a URL-encoded password:

```bash
docker compose up -d boardbuddy-mysql
export ATLAS_DB_URL='mysql://boardbuddy:<url-encoded-password>@localhost:3306/boardbuddy'
```

No Atlas login is required. The local environment uses a temporary Docker-based MySQL 8.4 dev
database to evaluate the SQL directory.

After editing one or more domain files:

```bash
git diff -- src/main/resources/db/schema
atlas schema validate --env local
atlas schema inspect --env local --url env://schema.src
atlas schema apply --env local --dry-run
atlas schema apply --env local
```

`schema apply --dry-run` prints the proposed SQL without changing the target. Use this environment-aware
plan rather than combining a database-scoped target URL with a realm-scoped `schema diff` invocation.
The final `schema apply` prints the plan again and requires interactive approval. Do not use
`--auto-approve` for shared, staging, or production databases.

## STG And PROD

STG and PROD can each run MySQL beside the application on their own Docker Compose host; a separate
database server is not required. The MySQL port binds to loopback by default, while the backend
connects over the private Compose network. Run Atlas on that host as a separate deployment step
before starting the new application version.

CI ships a pinned Atlas OSS binary and the target URL is assembled on the deployment host from the
existing Compose MySQL environment without printing credentials. Atlas creates and removes a
temporary Docker-based MySQL 8.4 dev database while calculating the plan, so no permanent
development database or Atlas Cloud authentication is needed:

```bash
export ATLAS_DB_URL='mysql://boardbuddy:<url-encoded-password>@127.0.0.1:3306/boardbuddy'
atlas schema validate --env deploy
atlas schema apply --env deploy --dry-run
atlas schema apply --env deploy
```

Archive the reviewed command output with the release record, take and verify a database backup,
apply during the approved window, and start the application only after Atlas succeeds. Application
startup never applies schema changes; it only validates the result. Legacy `atlas_schema_revisions`
and `flyway_schema_history` tables are excluded from declarative management so Atlas does not
propose dropping deployment metadata unexpectedly.

## Destructive Changes

By default, Atlas omits table/schema/column drops, constraint and index removals, in-place
column/foreign-key/index modifications, and constraint renames. Safe additive tables, columns,
foreign keys, and indexes remain eligible for routine apply. An authorized operator can reveal the
gated changes for review with:

```bash
atlas schema apply --env deploy --dry-run --var allow_destructive=true
atlas schema apply --env deploy --var allow_destructive=true
```

Use the same flag on the final interactive apply only after backup verification and explicit DBA
approval. Review the full SQL because enabling the flag permits all gated destructive categories.

Both deployment modes record an unfiltered, read-only Atlas diff against the previously published
schema before applying the guarded plan. They record another diff against the incoming schema
after applying it. New remaining changes block backend replacement and leave the previous
`schema-current` pointer in place. Previously recorded drift is reported as a warning. The
`atlas-plan-<revision>.remaining-drift.sql` report identifies that drift, and is for review only.
The automated apply continues to use the default destructive-change guard.

## Manual Data Operations

The former Flyway V6 structural result is already folded into the desired schema. Because the
current database volume is empty, its historical crew-role backfill can be discarded safely. It is
needed only if a populated pre-V6 database is imported later.

More generally, desired-state diffing cannot safely infer semantic renames, populated `NOT NULL`
additions, value backfills, type conversions, or table splits/merges. Handle these with a reviewed,
one-off runbook or SQL script:

1. Add compatible schema alongside the old shape.
2. Backfill and validate data explicitly.
3. Deploy application code that uses the new shape.
4. Remove the old shape in a later release using the destructive approval process.

Do not commit permanent numbered migration infrastructure for these exceptions. Keep the runbook
with the release or operational change record and make the final desired state authoritative.
