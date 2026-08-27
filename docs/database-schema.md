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
- `90_views.sql`: cross-domain read projections, after every referenced table exists.

The boundaries match the main Spring packages while keeping dependency order explicit. Cross-domain
foreign keys remain in the owning table definition.

## Local Workflow

Start MySQL and configure Atlas with a URL-encoded password:

```bash
docker compose up -d boardbuddy-mysql
export ATLAS_DB_URL='mysql://boardbuddy:<url-encoded-password>@localhost:3306/boardbuddy'
atlas login
```

Atlas login is required because the desired state includes database views. The local environment
uses a temporary Docker-based MySQL 8.4 dev database to evaluate the SQL directory.

After editing one or more domain files:

```bash
git diff -- src/main/resources/db/schema
atlas schema validate --env local
atlas schema inspect --env local --url env://schema.src
atlas schema diff --env local --from env://url --to env://schema.src
atlas schema apply --env local --dry-run
atlas schema apply --env local
```

`schema diff` and `schema apply --dry-run` print the proposed SQL without changing the target.
The final `schema apply` prints the plan again and requires interactive approval. Do not use
`--auto-approve` for shared, staging, or production databases.

## STG And PROD

STG and PROD can each run MySQL beside the application on their own Docker Compose host; a separate
database server is not required. The MySQL port binds to loopback by default, while the backend
connects over the private Compose network. Run Atlas on that host as a separate deployment step
before starting the new application version.

Supply the Atlas token and target URL through the deployment secret store. Atlas creates and
removes a temporary Docker-based MySQL 8.4 dev database while calculating the plan, so no permanent
development database is needed. Authentication is required because the desired state contains
views:

```bash
export ATLAS_TOKEN='<atlas-token>'
export ATLAS_DB_URL='mysql://boardbuddy:<url-encoded-password>@127.0.0.1:3306/boardbuddy'
atlas schema validate --env deploy
atlas schema diff --env deploy --from env://url --to env://schema.src
atlas schema apply --env deploy --dry-run
atlas schema apply --env deploy
```

Archive the reviewed command output with the release record, take and verify a database backup,
apply during the approved window, and start the application only after Atlas succeeds. Application
startup never applies schema changes; it only validates the result. Legacy `atlas_schema_revisions`
and `flyway_schema_history` tables are excluded from declarative management so Atlas does not
propose dropping deployment metadata unexpectedly.

## Destructive Changes

By default, Atlas omits table/schema/column/view drops, constraint and index removals, column or
table modifications, and constraint renames. This prevents routine apply commands from executing
common data-loss operations. An authorized operator can reveal such changes for review with:

```bash
atlas schema diff --env deploy --from env://url --to env://schema.src --var allow_destructive=true
atlas schema apply --env deploy --dry-run --var allow_destructive=true
```

Use the same flag on the final interactive apply only after backup verification and explicit DBA
approval. Review the full SQL because enabling the flag permits all gated destructive categories.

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
