# ADR 0001: Atlas OSS Owns a View-Free MySQL Schema

- Status: Accepted
- Date: 2026-09-01
- Owners: BoardBuddy maintainers

## Decision

BoardBuddy uses Atlas Open Source in its declarative workflow as the sole owner of the MySQL
application schema. The desired state is the ordered SQL directory at
`src/main/resources/db/schema`. The application keeps Hibernate schema generation disabled and
uses `ddl-auto=validate` to reject incomplete releases.

Database views are intentionally prohibited. Do not add `CREATE VIEW`, materialized views, or an
equivalent view-management step to the schema, CI, deployment scripts, or one-off migration
directories. Express read models with repository queries, application projections, or explicit
joins instead.

Do not encode current `AUTO_INCREMENT` counters or other data-derived runtime state in desired
`CREATE TABLE` definitions. Atlas owns structural state; row contents and generated-key positions
belong to the target database.

Do not create Flyway-, Atlas-, or hand-written numbered migration directories for ordinary schema
changes. Atlas must inspect the target and calculate the transition from its current state to the
committed desired state. A data transformation that cannot be inferred safely requires a reviewed,
release-specific runbook; it does not become permanent migration infrastructure.

## CI And Deployment Invariant

Every backend release must use the schema and application image from the same commit and execute in
this order:

1. Validate the desired SQL with the pinned Atlas OSS CLI and a disposable MySQL 8.4 dev database.
2. Start the target MySQL service on its stable named volume.
3. Create and verify a compressed target backup.
4. Archive the Atlas diff and dry-run plan.
5. Apply the declarative schema only after the destructive-change guard accepts the plan: additive
   operations pass, every other operation matches a reviewed file in `db/destructive-approvals/`.
6. Confirm a second Atlas dry-run has no pending plan.
7. Start the immutable backend image and let Hibernate validate the result.
8. Verify internal health, public health, and the deployed commit revision.

Production applies remain gated by the GitHub `production` Environment. Destructive changes require
an explicit, separately reviewed approval file in `db/destructive-approvals/`; a deployment whose plan
contains any other destructive operation stops before changing the schema.

### Amendment (2026-12-22)

The original policy excluded destructive changes by default (`allow_destructive=false`). In practice
Atlas then dropped those operations from both the plan and the post-apply check, so intended
changes such as a unique-index replacement were half-applied while unrelated drift accumulated
unseen. The maintainers set the default to `true` (f6664ff, decision recorded 2026-12-14) and added
the plan guard described in `docs/database-schema.md`. This stays in place until the schema moves to
Atlas versioned migrations, which will be recorded in a superseding ADR.

## Consequences

- Atlas works without an Atlas Cloud account, login, or token because the managed schema contains
  only OSS-supported tables, indexes, constraints, and foreign keys.
- STG and PROD converge from their actual current schemas instead of replaying hand-written files.
- Legacy database views may remain temporarily on an imported volume, but they are unused,
  unmanaged, and must never become application dependencies. They may be removed in a separately
  reviewed one-time cleanup after backup verification.
- Any proposal to reintroduce database views requires replacing this ADR explicitly and explaining
  the authentication, licensing, deployment, rollback, and ownership implications.
