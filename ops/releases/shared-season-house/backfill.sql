-- Release-specific DML only. Pause all application writers first; keep the legacy source intact.
-- Re-running fills missing mappings but never overwrites existing values. verify.sql must pass.
START TRANSACTION;
INSERT INTO season_houses (
 public_code, name, is_active, daily_capacity, capacity_limited,
 open_day_of_week, open_time_kst, open_offset_days, booking_window_days, window_count_version,
 cancel_cutoff_day_offset, cancel_cutoff_time_kst, guest_daily_capacity,
 updated_by_account_id, created_at, updated_at
)
SELECT CONCAT('SH', LPAD(c.id,9,'0')), LEFT(CONCAT(c.name,' 시즌방'),80),
 p.is_active, p.daily_capacity, p.capacity_limited,
 p.open_day_of_week, p.open_time_kst, p.open_offset_days, p.booking_window_days, p.window_count_version,
 p.cancel_cutoff_day_offset, p.cancel_cutoff_time_kst, p.guest_daily_capacity,
 p.updated_by_account_id, p.created_at, p.updated_at
FROM crews c JOIN season_house_policies p ON p.crew_id=c.id
WHERE NOT EXISTS (SELECT 1 FROM season_houses h WHERE h.public_code=CONCAT('SH',LPAD(c.id,9,'0')));

INSERT INTO season_house_crews (
 season_house_id, crew_id, role, status, guaranteed_capacity, badge_color,
 teaching_enabled, guest_enabled, guest_approval_mode, guest_per_night_fee_krw, joined_at
)
SELECT h.id, c.id, 'OWNER','ACTIVE',0,'BLUE',
 p.teaching_enabled,p.guest_enabled,p.guest_approval_mode,p.guest_per_night_fee_krw,c.created_at
FROM crews c JOIN season_house_policies p ON p.crew_id=c.id
JOIN season_houses h ON h.public_code=CONCAT('SH',LPAD(c.id,9,'0'))
WHERE NOT EXISTS (SELECT 1 FROM season_house_crews l WHERE l.crew_id=c.id AND l.status='ACTIVE');

UPDATE reservation_days d
JOIN season_houses h ON h.public_code=CONCAT('SH',LPAD(d.crew_id,9,'0'))
SET d.season_house_id=h.id, d.updated_at=d.updated_at WHERE d.season_house_id IS NULL;
UPDATE reservations r JOIN reservation_days d ON d.id=r.reservation_day_id
SET r.booking_crew_id=d.crew_id, r.updated_at=r.updated_at WHERE r.booking_crew_id IS NULL;
COMMIT;
