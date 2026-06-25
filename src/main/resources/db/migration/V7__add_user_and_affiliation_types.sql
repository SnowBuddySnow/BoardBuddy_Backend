ALTER TABLE accounts
    ADD COLUMN user_type VARCHAR(20) NOT NULL DEFAULT 'GENERAL' AFTER status,
    ADD COLUMN university_verification_status VARCHAR(30) NOT NULL DEFAULT 'NOT_VERIFIED' AFTER user_type;

ALTER TABLE crews
    ADD COLUMN is_kusbf_associated TINYINT(1) NOT NULL DEFAULT 1 AFTER affiliated_school_id;

ALTER TABLE party_events
    ADD COLUMN is_kusbf_associated TINYINT(1) NOT NULL DEFAULT 1 AFTER capacity;

CREATE INDEX idx_accounts_user_type ON accounts (user_type);
CREATE INDEX idx_crews_kusbf_associated ON crews (is_kusbf_associated);
CREATE INDEX idx_party_events_kusbf_associated ON party_events (is_kusbf_associated);
