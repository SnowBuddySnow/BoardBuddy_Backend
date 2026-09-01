# BoardBuddy Backend Agent Instructions

Before changing database schema or deployment behavior, read
`docs/architecture-decisions/0001-atlas-without-database-views.md` and acknowledge its constraints
in your working update.

- Atlas Open Source declaratively owns `src/main/resources/db/schema`.
- Never introduce database views, `CREATE VIEW`, materialized views, or application dependencies on
  legacy views.
- Never add permanent numbered/manual schema migrations for ordinary structural changes.
- Never encode current `AUTO_INCREMENT` counters or other data-derived runtime values in desired
  schema files.
- Keep Hibernate at `ddl-auto=validate`; application startup must not mutate shared schemas.
- Preserve the stable MySQL volume and verified pre-deploy backup/dry-run/apply/convergence-check ordering.
- Treat destructive schema changes and semantic data transformations as separately approved
  release operations.
