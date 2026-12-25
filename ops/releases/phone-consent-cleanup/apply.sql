-- Ends 항상 동의 for members who left a crew after giving it. Run preview.sql first.
-- The insert keeps the matched profile rows locked until the update, and running it again changes nothing.
START TRANSACTION;
INSERT INTO account_consents (account_id, kind, agreed, document_version, recorded_at)
SELECT p.account_id, 'PHONE_SHARING_ALWAYS', 0, NULL, CONVERT_TZ(UTC_TIMESTAMP(6), '+00:00', '+09:00')
FROM account_profiles p
WHERE p.phone_sharing_always = 1
  AND EXISTS (
      SELECT 1 FROM crew_memberships m
      WHERE m.account_id = p.account_id AND m.status <> 'ACTIVE'
        AND m.left_at > COALESCE((SELECT MAX(c.recorded_at) FROM account_consents c
            WHERE c.account_id = p.account_id AND c.kind = 'PHONE_SHARING_ALWAYS' AND c.agreed = 1), '1970-01-01')
  );
UPDATE account_profiles p
SET p.phone_sharing_always = 0
WHERE p.phone_sharing_always = 1
  AND EXISTS (
      SELECT 1 FROM crew_memberships m
      WHERE m.account_id = p.account_id AND m.status <> 'ACTIVE'
        AND m.left_at > COALESCE((SELECT MAX(c.recorded_at) FROM account_consents c
            WHERE c.account_id = p.account_id AND c.kind = 'PHONE_SHARING_ALWAYS' AND c.agreed = 1), '1970-01-01')
  );
COMMIT;
