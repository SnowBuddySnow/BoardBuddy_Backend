ALTER TABLE crew_memberships
    ADD COLUMN manager_access TINYINT(1) NOT NULL DEFAULT 0 AFTER role;

UPDATE crew_memberships
SET manager_access = 1
WHERE role IN ('CREW_MANAGER', 'CREW_CAPTAIN');

INSERT INTO crew_event_manager_assignments (
    crew_id,
    account_id,
    granted_by_account_id,
    created_at
)
SELECT
    membership.crew_id,
    membership.account_id,
    membership.account_id,
    CURRENT_TIMESTAMP(6)
FROM crew_memberships membership
WHERE membership.status = 'ACTIVE'
  AND membership.role = 'CREW_CAPTAIN'
  AND NOT EXISTS (
      SELECT 1
      FROM crew_event_manager_assignments assignment
      WHERE assignment.crew_id = membership.crew_id
        AND assignment.account_id = membership.account_id
  );
