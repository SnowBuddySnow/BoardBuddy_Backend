# Unified crew manager rollout

Crew membership now grants both crew and event operations through `CREW_MANAGER`. Captains inherit that access and can assign or revoke the manager role. Host-group permissions still depend on each user's role in that group. The existing invitation-policy identifiers remain valid for stored links and API clients. Both accept active crew managers and captains.

## Staging and production cutover

Use the existing release workflow and coordinate both application versions in one window. Before merging the backend to `develop` (or promoting to `main` after staging verification), obtain separate approval for the data backfill. Freeze crew membership, role, and legacy event-assignment writes until the new versions are verified. Take and verify a target backup first. Atlas owns the schema and the normal deploy checks still apply.

Run the following preflight query against the target before the new backend takes traffic. Review and securely retain the result for rollback. Each row is an active member who already has at least one of the old manager permissions. The rows include current memberships in paused crews so they retain the role if their crew becomes active again.

```sql
SELECT m.id, m.crew_id, m.account_id, m.role, m.manager_access
FROM crew_memberships AS m
LEFT JOIN crew_event_manager_assignments AS a
  ON a.crew_id = m.crew_id AND a.account_id = m.account_id
WHERE m.status = 'ACTIVE'
  AND m.role = 'CREW_MEMBER'
  AND (m.manager_access = 1 OR a.id IS NOT NULL)
ORDER BY m.id;
```

Run this transaction while writes are still frozen. Compare the update count to the approved preflight rows, then rerun the preflight query in the same session. Commit if the counts agree and the query returns zero rows. Roll back if either check fails.

```sql
START TRANSACTION;

UPDATE crew_memberships AS m
LEFT JOIN crew_event_manager_assignments AS a
  ON a.crew_id = m.crew_id AND a.account_id = m.account_id
SET m.role = 'CREW_MANAGER', m.manager_access = 1
WHERE m.status = 'ACTIVE'
  AND m.role = 'CREW_MEMBER'
  AND (m.manager_access = 1 OR a.id IS NOT NULL);

SELECT ROW_COUNT() AS promoted_memberships;
```

```sql
COMMIT;
```

The legacy assignment table retains data for account export and rollback. It no longer grants access. Keep the preflight and backfill confined to this cutover because repeating it after reopening writes could re-promote a member who was deliberately demoted.

Verify the deployed backend revision before switching the Web client. Confirm a converted manager can reach crew operations and create a host group, a captain can grant and revoke the single role, and an ordinary member cannot use manager actions. Confirm an existing host-group viewer can still view the group and only its authorized managers and owners can manage its events. Confirm the Web shows a single manager control in crew and developer administration. Reopen writes after verification.

For a cutover rollback before reopening writes, restore the previous application versions and use the saved preflight rows to restore each changed membership's original role and `manager_access` by ID. Once writes resume, review subsequent role changes before rolling back because the old backend interprets the retained assignment rows as live grants.
