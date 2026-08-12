ALTER TABLE event_consent_items
    ADD COLUMN response_type VARCHAR(30) NOT NULL DEFAULT 'CHECKBOX' AFTER content_hash;

ALTER TABLE event_participant_consents
    MODIFY COLUMN agreed BOOLEAN NULL,
    ADD COLUMN response_text TEXT NULL AFTER agreed;
