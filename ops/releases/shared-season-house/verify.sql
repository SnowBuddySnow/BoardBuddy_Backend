-- Run while writes remain paused. Every result must be 0; otherwise STOP before contract.
-- Crews without a season house are valid; every legacy reservation day still needs a policy.
SELECT 'reservation_crews_without_policy', COUNT(DISTINCT d.crew_id) FROM reservation_days d LEFT JOIN season_house_policies p ON p.crew_id=d.crew_id WHERE p.crew_id IS NULL;
-- Some deployments retain this earlier table. Never contract away unreviewed announcement data.
SET @legacy_announcement_check = IF(
 (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='stay_announcements') > 0,
 'SELECT ''unmigrated_legacy_stay_announcements'', COUNT(*) FROM stay_announcements',
 'SELECT ''unmigrated_legacy_stay_announcements'', 0'
);
PREPARE legacy_announcement_check FROM @legacy_announcement_check;
EXECUTE legacy_announcement_check;
DEALLOCATE PREPARE legacy_announcement_check;
SELECT 'unrepresentable_crew_ids', COUNT(*) FROM season_house_policies WHERE crew_id > 999999999;
SELECT 'house_count_difference', ABS((SELECT COUNT(*) FROM season_house_policies)-(SELECT COUNT(*) FROM season_houses));
SELECT 'link_count_difference', ABS((SELECT COUNT(*) FROM season_house_policies)-(SELECT COUNT(*) FROM season_house_crews));
SELECT 'missing_or_changed_policies', COUNT(*)
FROM season_house_policies p JOIN crews c ON c.id=p.crew_id
LEFT JOIN season_houses h ON h.public_code=CONCAT('SH',LPAD(c.id,9,'0'))
LEFT JOIN season_house_crews l ON l.crew_id=c.id AND l.season_house_id=h.id AND l.status='ACTIVE'
WHERE h.id IS NULL OR l.id IS NULL OR NOT (
 h.name <=> LEFT(CONCAT(c.name,' 시즌방'),80) AND h.is_active <=> p.is_active AND
 h.daily_capacity <=> p.daily_capacity AND h.capacity_limited <=> p.capacity_limited AND
 h.open_day_of_week <=> p.open_day_of_week AND h.open_time_kst <=> p.open_time_kst AND
 h.open_offset_days <=> p.open_offset_days AND h.booking_window_days <=> p.booking_window_days AND
 h.window_count_version <=> p.window_count_version AND h.cancel_cutoff_day_offset <=> p.cancel_cutoff_day_offset AND
 h.cancel_cutoff_time_kst <=> p.cancel_cutoff_time_kst AND h.guest_daily_capacity <=> p.guest_daily_capacity AND
 h.updated_by_account_id <=> p.updated_by_account_id AND h.created_at <=> p.created_at AND h.updated_at <=> p.updated_at AND
 l.role='OWNER' AND l.guaranteed_capacity=0 AND l.badge_color='BLUE' AND
 l.teaching_enabled <=> p.teaching_enabled AND l.guest_enabled <=> p.guest_enabled AND
 l.guest_approval_mode <=> p.guest_approval_mode AND l.guest_per_night_fee_krw <=> p.guest_per_night_fee_krw);
SELECT 'missing_or_changed_day_mappings',COUNT(*) FROM reservation_days d
LEFT JOIN season_houses h ON h.public_code=CONCAT('SH',LPAD(d.crew_id,9,'0'))
WHERE h.id IS NULL OR NOT(d.season_house_id <=> h.id);
SELECT 'missing_or_changed_booking_crews',COUNT(*) FROM reservations r JOIN reservation_days d ON d.id=r.reservation_day_id
WHERE NOT(r.booking_crew_id <=> d.crew_id);
