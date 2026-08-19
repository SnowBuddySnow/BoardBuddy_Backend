-- Cross-domain read projections. Managed declaratively by Atlas.

CREATE VIEW crew_overview_view AS
SELECT c.id AS crew_id, c.name AS crew_name, s.id AS school_id, s.name AS school_name,
       c.status, c.daily_capacity, c.capacity_limited, c.reservation_period_limit_days,
       c.reservation_open_day, c.reservation_open_time, c.reservation_open_offset_days
FROM crews c
LEFT JOIN schools s ON s.id = c.affiliated_school_id;
CREATE VIEW reservation_day_capacity_view AS
SELECT d.id AS reservation_day_id, d.crew_id, d.reservation_date,
       c.capacity_limited, c.daily_capacity AS capacity,
       d.created_at, d.updated_at
FROM reservation_days d
JOIN crews c ON c.id = d.crew_id;
CREATE VIEW account_contact_view AS
SELECT p.account_id, p.display_name, p.email AS contact_email,
       v.normalized_phone_number AS verified_phone_number,
       p.school_id, p.student_number, p.gender
FROM account_profiles p
LEFT JOIN verified_phone_identities v ON v.account_id = p.account_id;
CREATE VIEW attendance_overview_view AS
SELECT a.id AS attendance_id, p.event_id, p.user_id AS account_id,
       a.status, a.marked_at, a.marked_by_account_id, a.note
FROM attendance_records a
JOIN event_participants p ON p.id = a.event_participant_id;
