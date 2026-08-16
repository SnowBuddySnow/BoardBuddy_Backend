CREATE TABLE event_participant_consent_drafts (
    id BIGINT NOT NULL AUTO_INCREMENT,
    event_participant_id BIGINT NOT NULL,
    consent_item_id BIGINT NOT NULL,
    agreed BOOLEAN NULL,
    response_text TEXT NULL,
    document_version INT NOT NULL,
    content_hash CHAR(64) NOT NULL,
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_event_consent_drafts_participant
        FOREIGN KEY (event_participant_id) REFERENCES event_participants (id) ON DELETE CASCADE,
    CONSTRAINT fk_event_consent_drafts_item
        FOREIGN KEY (consent_item_id) REFERENCES event_consent_items (id) ON DELETE CASCADE,
    CONSTRAINT uq_event_consent_drafts_response
        UNIQUE (event_participant_id, consent_item_id),
    CONSTRAINT chk_event_consent_drafts_version CHECK (document_version > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
