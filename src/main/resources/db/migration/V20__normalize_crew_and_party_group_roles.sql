ALTER TABLE crew_memberships DROP CHECK chk_crew_memberships_role;

UPDATE crew_memberships
SET role = CASE role
    WHEN 'MEMBER' THEN 'CREW_MEMBER'
    WHEN 'MANAGER' THEN 'CREW_MANAGER'
    WHEN 'PRESIDENT' THEN 'CREW_CAPTAIN'
    WHEN 'DEV' THEN 'CREW_CAPTAIN'
    ELSE role
END;

ALTER TABLE crew_memberships
    ADD CONSTRAINT chk_crew_memberships_role
        CHECK (role IN ('CREW_MEMBER', 'CREW_MANAGER', 'CREW_CAPTAIN'));

UPDATE party_organizer_group_memberships
SET role = CASE role
    WHEN 'OWNER' THEN 'PARTY_GROUP_OWNER'
    WHEN 'EDITOR' THEN 'PARTY_GROUP_MANAGER'
    WHEN 'VIEWER' THEN 'PARTY_GROUP_VIEWER'
    ELSE role
END;

ALTER TABLE party_organizer_group_invitations DROP CHECK chk_pogi_role;

UPDATE party_organizer_group_invitations
SET proposed_role = CASE proposed_role
    WHEN 'EDITOR' THEN 'PARTY_GROUP_MANAGER'
    WHEN 'VIEWER' THEN 'PARTY_GROUP_VIEWER'
    ELSE proposed_role
END;

ALTER TABLE party_organizer_group_invitations
    ADD CONSTRAINT chk_pogi_role
        CHECK (proposed_role IN ('PARTY_GROUP_MANAGER', 'PARTY_GROUP_VIEWER'));

CREATE TABLE crew_party_manager_assignments (
    id BIGINT NOT NULL AUTO_INCREMENT,
    crew_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    granted_by_account_id BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_cpma_crew FOREIGN KEY (crew_id) REFERENCES crews (id) ON DELETE CASCADE,
    CONSTRAINT fk_cpma_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT fk_cpma_granted_by FOREIGN KEY (granted_by_account_id) REFERENCES accounts (id) ON DELETE RESTRICT,
    CONSTRAINT uq_crew_party_manager_assignment UNIQUE (crew_id, account_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO crew_party_manager_assignments (crew_id, account_id, granted_by_account_id)
SELECT crew_id, account_id, account_id
FROM crew_memberships
WHERE status = 'ACTIVE' AND role IN ('CREW_MANAGER', 'CREW_CAPTAIN');

CREATE TABLE crew_role_permissions (
    crew_role VARCHAR(30) NOT NULL,
    permission_code VARCHAR(80) NOT NULL,
    PRIMARY KEY (crew_role, permission_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO crew_role_permissions (crew_role, permission_code) VALUES
    ('CREW_MANAGER', 'RESERVATIONS_MANAGE'),
    ('CREW_CAPTAIN', 'RESERVATIONS_MANAGE'),
    ('CREW_CAPTAIN', 'CREW_MEMBERS_MANAGE'),
    ('CREW_CAPTAIN', 'CREW_PARTY_MANAGERS_ASSIGN'),
    ('PARTY_MANAGER', 'PARTIES_CREATE'),
    ('PARTY_MANAGER', 'PARTY_GROUPS_CREATE');

CREATE TABLE party_group_role_permissions (
    party_group_role VARCHAR(40) NOT NULL,
    permission_code VARCHAR(80) NOT NULL,
    PRIMARY KEY (party_group_role, permission_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO party_group_role_permissions (party_group_role, permission_code) VALUES
    ('PARTY_GROUP_OWNER', 'PARTIES_MANAGE'),
    ('PARTY_GROUP_OWNER', 'PARTY_GROUPS_MANAGE'),
    ('PARTY_GROUP_OWNER', 'PARTY_GROUPS_VIEW'),
    ('PARTY_GROUP_MANAGER', 'PARTIES_MANAGE'),
    ('PARTY_GROUP_MANAGER', 'PARTY_GROUPS_VIEW'),
    ('PARTY_GROUP_VIEWER', 'PARTY_GROUPS_VIEW');
