ALTER TABLE party_organizer_group_memberships
    ADD COLUMN crew_id BIGINT NULL AFTER account_id;

UPDATE party_organizer_group_memberships membership
JOIN crew_memberships crew_membership
  ON crew_membership.account_id = membership.account_id
 AND crew_membership.status = 'ACTIVE'
SET membership.crew_id = crew_membership.crew_id;

ALTER TABLE party_organizer_group_memberships
    ADD CONSTRAINT fk_pogm_crew FOREIGN KEY (crew_id) REFERENCES crews (id) ON DELETE RESTRICT;

CREATE INDEX idx_pogm_group_crew ON party_organizer_group_memberships (party_organizer_group_id, crew_id);

CREATE TABLE party_organizer_group_crews (
    id BIGINT NOT NULL AUTO_INCREMENT,
    party_organizer_group_id BIGINT NOT NULL,
    crew_id BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_pogc_group FOREIGN KEY (party_organizer_group_id) REFERENCES party_organizer_groups (id) ON DELETE CASCADE,
    CONSTRAINT fk_pogc_crew FOREIGN KEY (crew_id) REFERENCES crews (id) ON DELETE RESTRICT,
    CONSTRAINT uq_pogc_group_crew UNIQUE (party_organizer_group_id, crew_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT IGNORE INTO party_organizer_group_crews (party_organizer_group_id, crew_id)
SELECT DISTINCT party_organizer_group_id, crew_id
FROM party_organizer_group_memberships
WHERE crew_id IS NOT NULL;

CREATE TABLE party_organizer_group_invitations (
    id BIGINT NOT NULL AUTO_INCREMENT,
    party_organizer_group_id BIGINT NOT NULL,
    invited_account_id BIGINT NOT NULL,
    invited_crew_id BIGINT NOT NULL,
    invited_by_account_id BIGINT NOT NULL,
    proposed_role VARCHAR(20) NOT NULL,
    status VARCHAR(20) NOT NULL,
    responded_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    pending_key TINYINT GENERATED ALWAYS AS (CASE WHEN status = 'PENDING' THEN 1 ELSE NULL END) STORED,
    PRIMARY KEY (id),
    CONSTRAINT fk_pogi_group FOREIGN KEY (party_organizer_group_id) REFERENCES party_organizer_groups (id) ON DELETE CASCADE,
    CONSTRAINT fk_pogi_invited_account FOREIGN KEY (invited_account_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT fk_pogi_invited_crew FOREIGN KEY (invited_crew_id) REFERENCES crews (id) ON DELETE RESTRICT,
    CONSTRAINT fk_pogi_inviter FOREIGN KEY (invited_by_account_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT chk_pogi_role CHECK (proposed_role IN ('EDITOR', 'VIEWER')),
    CONSTRAINT chk_pogi_status CHECK (status IN ('PENDING', 'ACCEPTED', 'DECLINED', 'REVOKED')),
    CONSTRAINT uq_pogi_pending_group_account UNIQUE (party_organizer_group_id, invited_account_id, pending_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_pogi_invited_status ON party_organizer_group_invitations (invited_account_id, status, created_at);
