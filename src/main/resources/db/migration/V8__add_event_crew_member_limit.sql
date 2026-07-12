ALTER TABLE events
    ADD COLUMN crew_member_limit INT NULL AFTER capacity,
    ADD CONSTRAINT chk_events_crew_member_limit
        CHECK (crew_member_limit IS NULL OR crew_member_limit > 0);
