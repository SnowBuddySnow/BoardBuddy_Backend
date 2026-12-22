# BoardBuddy Backend Agent Instructions

Start feature/fix branches from an up-to-date `develop`, and target `develop` for their PRs.
Follow existing branch types such as `feat/...` and `fix/...`; do not use `codex/...`.
After validation, open a PR for a maintainer to review and merge. Do not merge it yourself unless
the user explicitly authorizes that merge. Pushes to `develop` trigger staging deployment.
After an authorized merge, follow the staging deployment to completion, verify its revision and
test the affected journeys before handing the result back. A production promotion to `main` is
a separate operation and must not be inferred from a staging implementation request.

When adding or reviewing backend tests or changing their CI jobs, read the
[backend integration tests skill](skills/backend-integration-tests/SKILL.md).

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
  release operations. Destructive statements ship only with a reviewed file in
  `db/destructive-approvals/` (see its README); never add one without the maintainer's approval.
