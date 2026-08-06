CREATE TABLE event_organizer_group_invite_links (
    id BIGINT NOT NULL AUTO_INCREMENT,
    public_code CHAR(11) NOT NULL,
    event_organizer_group_id BIGINT NOT NULL,
    created_by_account_id BIGINT NOT NULL,
    proposed_role VARCHAR(30) NOT NULL,
    eligibility_policy VARCHAR(50) NOT NULL,
    token_hash CHAR(64) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    max_uses INT NULL,
    used_count INT NOT NULL DEFAULT 0,
    revoked_at DATETIME(6) NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_organizer_invite_links_public_code UNIQUE (public_code),
    CONSTRAINT uq_organizer_invite_links_token_hash UNIQUE (token_hash),
    KEY idx_organizer_invite_links_group_created (event_organizer_group_id, created_at),
    CONSTRAINT fk_organizer_invite_links_group
        FOREIGN KEY (event_organizer_group_id) REFERENCES event_organizer_groups (id) ON DELETE CASCADE,
    CONSTRAINT fk_organizer_invite_links_creator
        FOREIGN KEY (created_by_account_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT chk_organizer_invite_links_role
        CHECK (proposed_role IN ('EVENT_GROUP_MANAGER', 'EVENT_GROUP_VIEWER')),
    CONSTRAINT chk_organizer_invite_links_policy
        CHECK (eligibility_policy IN ('ASSIGNED_EVENT_MANAGER_ONLY', 'CREW_LEADERS_OR_EVENT_MANAGERS')),
    CONSTRAINT chk_organizer_invite_links_max_uses CHECK (max_uses IS NULL OR max_uses BETWEEN 1 AND 100),
    CONSTRAINT chk_organizer_invite_links_used_count CHECK (used_count >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
