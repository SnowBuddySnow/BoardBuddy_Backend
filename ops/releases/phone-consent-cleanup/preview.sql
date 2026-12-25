-- Read-only. How many members apply.sql would change, and how many of them belong to a crew now
-- (their current managers can see the number today). Prints counts only, no names or numbers.
SELECT COUNT(*) AS members_to_change,
       COALESCE(SUM(EXISTS (SELECT 1 FROM crew_memberships a WHERE a.account_id = p.account_id AND a.status = 'ACTIVE')), 0) AS in_a_crew_now
FROM account_profiles p
WHERE p.phone_sharing_always = 1
  AND EXISTS (
      SELECT 1 FROM crew_memberships m
      WHERE m.account_id = p.account_id AND m.status <> 'ACTIVE'
        AND m.left_at > COALESCE((SELECT MAX(c.recorded_at) FROM account_consents c
            WHERE c.account_id = p.account_id AND c.kind = 'PHONE_SHARING_ALWAYS' AND c.agreed = 1), '1970-01-01')
  );
