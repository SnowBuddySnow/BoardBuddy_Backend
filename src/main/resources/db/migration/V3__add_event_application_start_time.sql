ALTER TABLE events
    ADD COLUMN application_starts_at DATETIME(6) NULL AFTER planning_mode;

ALTER TABLE events
    ADD CONSTRAINT chk_events_application_start
        CHECK (application_starts_at IS NULL OR application_starts_at < starts_at);
