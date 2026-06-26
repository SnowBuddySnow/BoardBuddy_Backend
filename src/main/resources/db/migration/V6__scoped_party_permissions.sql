-- Drop old party-related tables that are no longer aligned with the simplified scoped permission model
DROP TABLE IF EXISTS attendance_records;
DROP TABLE IF EXISTS strikes;
DROP TABLE IF EXISTS manager_action_logs;
DROP TABLE IF EXISTS party_contacts;
DROP TABLE IF EXISTS party_event_allowed_crews;
DROP TABLE IF EXISTS party_participants;
DROP TABLE IF EXISTS party_members;
DROP TABLE IF EXISTS party_groups;
DROP TABLE IF EXISTS party_events;
DROP TABLE IF EXISTS party_organizer_group_memberships;
DROP TABLE IF EXISTS party_organizer_groups;
DROP TABLE IF EXISTS party_global_policy;
DROP TABLE IF EXISTS restrictions;

SET @drop_is_platform_admin = (
    SELECT IF(
        COUNT(*) > 0,
        'ALTER TABLE accounts DROP COLUMN is_platform_admin',
        'SELECT 1'
    )
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'accounts'
      AND COLUMN_NAME = 'is_platform_admin'
);
PREPARE drop_is_platform_admin_stmt FROM @drop_is_platform_admin;
EXECUTE drop_is_platform_admin_stmt;
DEALLOCATE PREPARE drop_is_platform_admin_stmt;

-- Add Platform Admin flag to accounts table
ALTER TABLE accounts ADD COLUMN is_platform_admin TINYINT(1) NOT NULL DEFAULT 0;

-- Create party_organizer_groups table
CREATE TABLE party_organizer_groups (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(100) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Create party_organizer_group_memberships table
CREATE TABLE party_organizer_group_memberships (
    id BIGINT NOT NULL AUTO_INCREMENT,
    party_organizer_group_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    role VARCHAR(20) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_pogm_group FOREIGN KEY (party_organizer_group_id) REFERENCES party_organizer_groups (id) ON DELETE CASCADE,
    CONSTRAINT fk_pogm_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT uq_pogm_group_account UNIQUE (party_organizer_group_id, account_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Create party_events table
CREATE TABLE party_events (
    id BIGINT NOT NULL AUTO_INCREMENT,
    title VARCHAR(100) NOT NULL,
    description TEXT NULL,
    activity_type VARCHAR(50) NULL,
    starts_at DATETIME(6) NOT NULL,
    ends_at DATETIME(6) NULL,
    location_name VARCHAR(200) NULL,
    location_address VARCHAR(500) NULL,
    capacity INT NOT NULL,
    status VARCHAR(20) NOT NULL,
    visibility_type VARCHAR(20) NOT NULL,
    join_policy VARCHAR(20) NOT NULL,
    created_by_user_id BIGINT NOT NULL,
    organizer_group_id BIGINT NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_pe_organizer_group FOREIGN KEY (organizer_group_id) REFERENCES party_organizer_groups (id) ON DELETE CASCADE,
    CONSTRAINT fk_pe_created_by FOREIGN KEY (created_by_user_id) REFERENCES accounts (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Create party_participants table
CREATE TABLE party_participants (
    id BIGINT NOT NULL AUTO_INCREMENT,
    party_event_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL,
    joined_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    cancelled_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_pp_party_event FOREIGN KEY (party_event_id) REFERENCES party_events (id) ON DELETE CASCADE,
    CONSTRAINT fk_pp_user FOREIGN KEY (user_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT uq_pp_party_user UNIQUE (party_event_id, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Create party_event_allowed_crews table
CREATE TABLE party_event_allowed_crews (
    id BIGINT NOT NULL AUTO_INCREMENT,
    party_event_id BIGINT NOT NULL,
    crew_id BIGINT NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_peac_party_event FOREIGN KEY (party_event_id) REFERENCES party_events (id) ON DELETE CASCADE,
    CONSTRAINT fk_peac_crew FOREIGN KEY (crew_id) REFERENCES crews (id) ON DELETE CASCADE,
    CONSTRAINT uq_peac_party_crew UNIQUE (party_event_id, crew_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Create party_contacts table
CREATE TABLE party_contacts (
    id BIGINT NOT NULL AUTO_INCREMENT,
    party_event_id BIGINT NOT NULL,
    type VARCHAR(30) NOT NULL,
    contact_value VARCHAR(500) NOT NULL,
    note VARCHAR(500) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_party_contacts_event FOREIGN KEY (party_event_id) REFERENCES party_events (id) ON DELETE CASCADE,
    CONSTRAINT uq_party_contacts_event UNIQUE (party_event_id),
    CONSTRAINT chk_party_contacts_type CHECK (type IN ('KAKAO_OPEN_CHAT', 'KAKAO_INVITE_LINK', 'PHONE'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Create attendance_records table
CREATE TABLE attendance_records (
    id BIGINT NOT NULL AUTO_INCREMENT,
    party_event_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    status VARCHAR(30) NOT NULL,
    marked_at DATETIME(6) NULL,
    marked_by_account_id BIGINT NULL,
    note VARCHAR(500) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_attendance_event FOREIGN KEY (party_event_id) REFERENCES party_events (id) ON DELETE CASCADE,
    CONSTRAINT fk_attendance_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT fk_attendance_marker FOREIGN KEY (marked_by_account_id) REFERENCES accounts (id),
    CONSTRAINT uq_attendance_party_event_account UNIQUE (party_event_id, account_id),
    CONSTRAINT chk_attendance_status CHECK (status IN ('EXPECTED', 'ATTENDED', 'NO_SHOW', 'EXCUSED', 'CANCELED_IN_TIME', 'CANCELED_LATE'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Create strikes table
CREATE TABLE strikes (
    id BIGINT NOT NULL AUTO_INCREMENT,
    account_id BIGINT NOT NULL,
    party_event_id BIGINT NOT NULL,
    reason VARCHAR(100) NOT NULL,
    severity INT NOT NULL,
    status VARCHAR(20) NOT NULL,
    expires_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_strikes_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT fk_strikes_event FOREIGN KEY (party_event_id) REFERENCES party_events (id) ON DELETE CASCADE,
    CONSTRAINT chk_strikes_status CHECK (status IN ('ACTIVE', 'EXCUSED', 'EXPIRED', 'REVOKED')),
    CONSTRAINT chk_strikes_severity CHECK (severity > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Create restrictions table
CREATE TABLE restrictions (
    id BIGINT NOT NULL AUTO_INCREMENT,
    account_id BIGINT NOT NULL,
    type VARCHAR(30) NOT NULL,
    reason VARCHAR(200) NOT NULL,
    starts_at DATETIME(6) NOT NULL,
    ends_at DATETIME(6) NOT NULL,
    status VARCHAR(20) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_restrictions_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT chk_restrictions_type CHECK (type IN ('PARTY_JOIN')),
    CONSTRAINT chk_restrictions_status CHECK (status IN ('ACTIVE', 'EXPIRED', 'REVOKED')),
    CONSTRAINT chk_restrictions_period CHECK (starts_at < ends_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Create manager_action_logs table
CREATE TABLE manager_action_logs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    manager_account_id BIGINT NOT NULL,
    target_account_id BIGINT NULL,
    party_event_id BIGINT NULL,
    action_type VARCHAR(50) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_manager_logs_manager FOREIGN KEY (manager_account_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT fk_manager_logs_target FOREIGN KEY (target_account_id) REFERENCES accounts (id) ON DELETE SET NULL,
    CONSTRAINT fk_manager_logs_event FOREIGN KEY (party_event_id) REFERENCES party_events (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Seed default organizer group "Joint Party TF"
INSERT INTO party_organizer_groups (id, name) VALUES (1, 'Joint Party TF');

-- Create indexes
CREATE INDEX idx_party_events_status_starts_at ON party_events (status, starts_at);
CREATE INDEX idx_party_participants_event_status ON party_participants (party_event_id, status);
CREATE INDEX idx_party_participants_user_status ON party_participants (user_id, status);
CREATE INDEX idx_pogm_account ON party_organizer_group_memberships (account_id);
CREATE INDEX idx_attendance_account_status ON attendance_records (account_id, status);
CREATE INDEX idx_strikes_account_status ON strikes (account_id, status);
CREATE INDEX idx_restrictions_account_type_status ON restrictions (account_id, type, status, starts_at, ends_at);
