# Destructive schema approvals

Atlas applies the full difference between a target database and
`src/main/resources/db/schema` (`allow_destructive` defaults to `true`).
`ops/deploy/atlas-plan-guard.py` stops a deployment, before any change, when the
plan contains a destructive operation that is not listed in a `*.sql` file here.

Additive operations need no approval: `CREATE TABLE`, `CREATE INDEX`,
`ALTER TABLE ... ADD ...` (without partitioning clauses), and replacing a named
`CHECK` constraint in the same statement (`DROP CHECK x, ADD CONSTRAINT x CHECK (...)`). Everything else does:
`DROP TABLE`, `DROP COLUMN`, `DROP INDEX`, `DROP FOREIGN KEY`, `MODIFY`/`CHANGE`
column (including charset or collation), renames, table option changes and any
statement the guard does not recognise.

## Approving a change

1. Change the desired schema and open the pull request. The
   `Backend Schema and Operations` CI job prints the destructive operations the
   change would plan and fails until they are approved.
2. Add `db/destructive-approvals/<yyyymmdd>-<slug>.sql` with a
   `-- reason: ...` line and the statements copied from that output:

   ```sql
   -- reason: allow two campuses to share one email domain (#71)
   ALTER TABLE `school_email_domains` DROP INDEX `uq_school_email_domains_domain`,
     ADD UNIQUE INDEX `uq_school_email_domains_school_domain` (`school_id`, `domain`);
   ```

   Operations are matched per `ALTER TABLE` clause, so additive clauses in the
   same statement and the order Atlas groups clauses in do not matter. Data
   changes (backfills) still belong in a reviewed release runbook such as
   `ops/releases/shared-season-house/`.
3. A maintainer reviews the approval together with the schema change. Merging
   it is the approval for staging; the `production` Environment gate is the
   approval for production.
4. Delete the file once production has applied it, so the same operation cannot
   run again unreviewed later. Each deployment replaces the host's copy of this
   directory, so a deleted file stops approving with the next deployment.

If a deployment stops with `Schema plan rejected`, the database and the
serving backend are untouched. The log lists the exact
statements to approve or to remove from the desired schema.
