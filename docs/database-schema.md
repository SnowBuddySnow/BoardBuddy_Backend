# Declarative Database Schema

Atlas owns the production schema. Hibernate uses `ddl-auto: validate`: it must not create or alter
production objects, but it prevents the application from starting against a missed or partially
applied schema change. Git history for the desired SQL files is the schema history; this project
does not maintain Atlas or Flyway versioned migration files.

## Source Layout

Atlas loads `src/main/resources/db/schema` in lexical order:

- `10_identity.sql`: accounts, social identities, verified phones, verification challenges, Sign in
  with Apple records (used nonces, and Apple refresh tokens kept only so account deletion can revoke them),
  and one-time codes that hand a Web sign-in to the native app (`native_login_handoffs`).
- `20_organization.sql`: schools, crews, profiles, permissions, memberships, and applications.
- `30_events.sql`: organizer groups, events, consent, participants, attendance, and trust controls.
- `40_reservations.sql`: guests, reservation days, and reservation bookings.
- `50_notifications.sql`: messages, audiences, channels, receipts, and native app push devices
  (`notification_devices`, holding only a hash of each installation's secret and at most ten
  installations per account). The [push outbox and delivery queue](mobile-push.md) keep
  registration references and provider ticket IDs. Both use cascading cleanup.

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
`--auto-approve` by hand against shared, staging, or production databases; the deployment scripts
use it only behind the destructive-change guard below.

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
atlas schema apply --env deploy --dry-run --format '{{ json .Changes }}' > plan.json
python3 ops/deploy/atlas-plan-guard.py plan --changes plan.json --approvals db/destructive-approvals
atlas schema apply --env deploy
```

The deployment scripts run these steps through `ops/deploy/apply-schema.sh`.

Archive the reviewed command output with the release record, take and verify a database backup,
apply during the approved window, and start the application only after Atlas succeeds. Application
startup never applies schema changes; it only validates the result. Legacy `atlas_schema_revisions`
and `flyway_schema_history` tables are excluded from declarative management so Atlas does not
propose dropping deployment metadata unexpectedly.

## Destructive Changes

`allow_destructive` is `true` in `atlas.hcl`, so Atlas plans the full difference between the target
and the desired schema, including drops, in-place column/foreign-key/index modifications and
renames. Setting it to `false` is not a safe alternative: Atlas then silently omits those operations
from both the plan and the post-apply check, which half-applies intended changes (for example an
index replacement keeps the old unique index) and lets unrelated drift accumulate unseen.

Instead, deployments run every plan through `ops/deploy/atlas-plan-guard.py`
(`ops/deploy/apply-schema.sh`):

1. The dry-run plan is read as JSON. Additive operations (`CREATE TABLE`, `CREATE INDEX`,
   `ALTER TABLE ... ADD ...` without partitioning clauses, and replacing a named `CHECK` in the same
   statement) pass. Every other
   operation must match a reviewed file in
   [`db/destructive-approvals/`](../db/destructive-approvals/README.md); otherwise the deployment
   stops before any schema change and lists the exact statements.
2. After apply, the statements Atlas actually executed are checked the same way, so a plan that
   changed between dry-run and apply fails before the new backend starts.
3. A fresh plan must be empty (`{}`); otherwise the deployment fails. When the first plan is
   already empty, apply is skipped entirely.

The plan, applied statements and convergence result are archived as
`backups/atlas-<revision>-<timestamp>-*.json|sql` next to a timestamped pre-deploy backup.

Pull requests run `ops/deploy/check-schema-transition.sh`, which plans the base-to-head transition
on a disposable MySQL through the same guard, so a missing approval fails in review. Approve a
destructive change by adding the statements to `db/destructive-approvals/<yyyymmdd>-<slug>.sql`
with a `-- reason:` line, review it with the schema change, and delete it once production has
applied it. The production Environment gate remains the production approval.

The guard compares Atlas' own plan with reviewed statements; it does not prove data safety. Pair
column drops, type or collation changes and constraint tightening with the expand/backfill/verify
steps below. A move to Atlas versioned migrations is planned after the upcoming schema redesign.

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
