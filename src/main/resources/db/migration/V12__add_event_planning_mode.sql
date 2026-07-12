ALTER TABLE events
    ADD COLUMN planning_mode VARCHAR(30) NOT NULL DEFAULT 'MANAGER_PLANNED' AFTER activity_type,
    ADD CONSTRAINT chk_events_planning_mode
        CHECK (planning_mode IN ('MANAGER_PLANNED', 'MEMBER_PLANNED'));
