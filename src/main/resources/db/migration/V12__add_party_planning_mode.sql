ALTER TABLE party_events
    ADD COLUMN planning_mode VARCHAR(30) NOT NULL DEFAULT 'MANAGER_PLANNED' AFTER activity_type,
    ADD CONSTRAINT chk_party_events_planning_mode
        CHECK (planning_mode IN ('MANAGER_PLANNED', 'MEMBER_PLANNED'));
