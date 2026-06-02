ALTER TABLE reservations DROP INDEX uq_reservations_day_account;
ALTER TABLE reservations DROP INDEX uq_reservations_day_guest;

ALTER TABLE reservations
    ADD COLUMN waitlist_position INT NULL AFTER teaching_requested,
    ADD COLUMN confirmed_at DATETIME(6) NULL AFTER waitlist_position,
    ADD COLUMN waiting_at DATETIME(6) NULL AFTER confirmed_at,
    ADD COLUMN promoted_at DATETIME(6) NULL AFTER waiting_at,
    ADD COLUMN active_participant_key TINYINT GENERATED ALWAYS AS (
        CASE
            WHEN status <> 'CANCELED' AND participant_account_id IS NOT NULL THEN 1
            ELSE NULL
        END
    ) STORED AFTER canceled_at,
    ADD COLUMN active_guest_key TINYINT GENERATED ALWAYS AS (
        CASE
            WHEN status <> 'CANCELED' AND guest_id IS NOT NULL THEN 1
            ELSE NULL
        END
    ) STORED AFTER active_participant_key;

UPDATE reservations
SET confirmed_at = created_at
WHERE status = 'CONFIRMED';

UPDATE reservations
SET waiting_at = created_at
WHERE status = 'WAITING';

UPDATE reservations r
JOIN (
    SELECT
        id,
        ROW_NUMBER() OVER (PARTITION BY reservation_day_id ORDER BY created_at, id) AS position
    FROM reservations
    WHERE status = 'WAITING'
) ranked ON ranked.id = r.id
SET r.waitlist_position = ranked.position;

ALTER TABLE reservations
    ADD CONSTRAINT uq_reservations_active_day_account UNIQUE (
        reservation_day_id,
        participant_account_id,
        active_participant_key
    ),
    ADD CONSTRAINT uq_reservations_active_day_guest UNIQUE (
        reservation_day_id,
        guest_id,
        active_guest_key
    );

CREATE INDEX idx_reservations_day_status_waitlist ON reservations (reservation_day_id, status, waitlist_position, created_at);
CREATE INDEX idx_reservations_active_participant ON reservations (participant_account_id, active_participant_key);
CREATE INDEX idx_reservations_active_guest ON reservations (guest_id, active_guest_key);
