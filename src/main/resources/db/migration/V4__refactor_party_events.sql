DROP TABLE IF EXISTS party_members;
DROP TABLE IF EXISTS parties;

CREATE TABLE party_global_policy (
    id BIGINT NOT NULL,
    default_group_capacity INT NOT NULL,
    max_group_capacity INT NOT NULL,
    max_members_per_school_per_group INT NOT NULL,
    max_joins_per_day INT NOT NULL,
    max_joins_per_season INT NOT NULL,
    no_show_restriction_days INT NOT NULL,
    late_cancel_cutoff_hours INT NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT chk_party_policy_capacity CHECK (default_group_capacity > 0 AND max_group_capacity > 0 AND default_group_capacity <= max_group_capacity),
    CONSTRAINT chk_party_policy_school_cap CHECK (max_members_per_school_per_group > 0 AND max_members_per_school_per_group <= max_group_capacity),
    CONSTRAINT chk_party_policy_join_limits CHECK (max_joins_per_day > 0 AND max_joins_per_season > 0),
    CONSTRAINT chk_party_policy_restriction CHECK (no_show_restriction_days > 0 AND late_cancel_cutoff_hours >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO party_global_policy (
    id,
    default_group_capacity,
    max_group_capacity,
    max_members_per_school_per_group,
    max_joins_per_day,
    max_joins_per_season,
    no_show_restriction_days,
    late_cancel_cutoff_hours
) VALUES (1, 10, 15, 4, 1, 3, 14, 24);

CREATE TABLE party_events (
    id BIGINT NOT NULL AUTO_INCREMENT,
    created_by_manager_account_id BIGINT NOT NULL,
    title VARCHAR(100) NOT NULL,
    description TEXT NULL,
    starts_at DATETIME(6) NOT NULL,
    location_name VARCHAR(200) NOT NULL,
    status VARCHAR(20) NOT NULL,
    group_capacity INT NOT NULL,
    max_members_per_school_per_group INT NOT NULL,
    max_joins_per_day INT NOT NULL,
    max_joins_per_season INT NOT NULL,
    no_show_restriction_days INT NOT NULL,
    late_cancel_cutoff_hours INT NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    opened_at DATETIME(6) NULL,
    canceled_at DATETIME(6) NULL,
    completed_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_party_events_manager FOREIGN KEY (created_by_manager_account_id) REFERENCES accounts (id),
    CONSTRAINT chk_party_events_status CHECK (status IN ('DRAFT', 'OPEN', 'CLOSED', 'CANCELED', 'COMPLETED')),
    CONSTRAINT chk_party_events_capacity CHECK (group_capacity > 0 AND max_members_per_school_per_group > 0),
    CONSTRAINT chk_party_events_join_limits CHECK (max_joins_per_day > 0 AND max_joins_per_season > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE party_groups (
    id BIGINT NOT NULL AUTO_INCREMENT,
    party_event_id BIGINT NOT NULL,
    group_number INT NOT NULL,
    capacity INT NOT NULL,
    status VARCHAR(20) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_party_groups_event FOREIGN KEY (party_event_id) REFERENCES party_events (id),
    CONSTRAINT uq_party_groups_event_number UNIQUE (party_event_id, group_number),
    CONSTRAINT chk_party_groups_capacity CHECK (capacity > 0),
    CONSTRAINT chk_party_groups_status CHECK (status IN ('OPEN', 'FULL', 'CLOSED', 'CANCELED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE party_members (
    id BIGINT NOT NULL AUTO_INCREMENT,
    party_event_id BIGINT NOT NULL,
    party_group_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    school_id BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL,
    joined_at DATETIME(6) NOT NULL,
    left_at DATETIME(6) NULL,
    active_key TINYINT GENERATED ALWAYS AS (CASE WHEN status = 'JOINED' THEN 1 ELSE NULL END) STORED,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_party_members_event FOREIGN KEY (party_event_id) REFERENCES party_events (id),
    CONSTRAINT fk_party_members_group FOREIGN KEY (party_group_id) REFERENCES party_groups (id),
    CONSTRAINT fk_party_members_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    CONSTRAINT fk_party_members_school FOREIGN KEY (school_id) REFERENCES schools (id),
    CONSTRAINT uq_party_members_active_event_account UNIQUE (party_event_id, account_id, active_key),
    CONSTRAINT chk_party_members_status CHECK (status IN ('JOINED', 'LEFT', 'REMOVED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE party_contacts (
    id BIGINT NOT NULL AUTO_INCREMENT,
    party_event_id BIGINT NOT NULL,
    type VARCHAR(30) NOT NULL,
    contact_value VARCHAR(500) NOT NULL,
    note VARCHAR(500) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_party_contacts_event FOREIGN KEY (party_event_id) REFERENCES party_events (id),
    CONSTRAINT uq_party_contacts_event UNIQUE (party_event_id),
    CONSTRAINT chk_party_contacts_type CHECK (type IN ('KAKAO_OPEN_CHAT', 'KAKAO_INVITE_LINK', 'PHONE'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE attendance_records (
    id BIGINT NOT NULL AUTO_INCREMENT,
    party_event_id BIGINT NOT NULL,
    party_group_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    status VARCHAR(30) NOT NULL,
    marked_at DATETIME(6) NULL,
    marked_by_account_id BIGINT NULL,
    note VARCHAR(500) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_attendance_event FOREIGN KEY (party_event_id) REFERENCES party_events (id),
    CONSTRAINT fk_attendance_group FOREIGN KEY (party_group_id) REFERENCES party_groups (id),
    CONSTRAINT fk_attendance_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    CONSTRAINT fk_attendance_marker FOREIGN KEY (marked_by_account_id) REFERENCES accounts (id),
    CONSTRAINT uq_attendance_party_event_account UNIQUE (party_event_id, account_id),
    CONSTRAINT chk_attendance_status CHECK (status IN ('EXPECTED', 'ATTENDED', 'NO_SHOW', 'EXCUSED', 'CANCELED_IN_TIME', 'CANCELED_LATE'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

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
    CONSTRAINT fk_strikes_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    CONSTRAINT fk_strikes_event FOREIGN KEY (party_event_id) REFERENCES party_events (id),
    CONSTRAINT chk_strikes_status CHECK (status IN ('ACTIVE', 'EXCUSED', 'EXPIRED', 'REVOKED')),
    CONSTRAINT chk_strikes_severity CHECK (severity > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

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
    CONSTRAINT fk_restrictions_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    CONSTRAINT chk_restrictions_type CHECK (type IN ('PARTY_JOIN')),
    CONSTRAINT chk_restrictions_status CHECK (status IN ('ACTIVE', 'EXPIRED', 'REVOKED')),
    CONSTRAINT chk_restrictions_period CHECK (starts_at < ends_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE manager_action_logs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    manager_account_id BIGINT NOT NULL,
    target_account_id BIGINT NULL,
    party_event_id BIGINT NULL,
    action_type VARCHAR(50) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_manager_logs_manager FOREIGN KEY (manager_account_id) REFERENCES accounts (id),
    CONSTRAINT fk_manager_logs_target FOREIGN KEY (target_account_id) REFERENCES accounts (id),
    CONSTRAINT fk_manager_logs_event FOREIGN KEY (party_event_id) REFERENCES party_events (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_party_events_status_starts_at ON party_events (status, starts_at);
CREATE INDEX idx_party_events_manager ON party_events (created_by_manager_account_id, created_at);
CREATE INDEX idx_party_groups_event_status ON party_groups (party_event_id, status);
CREATE INDEX idx_party_members_event_status ON party_members (party_event_id, status);
CREATE INDEX idx_party_members_group_status ON party_members (party_group_id, status);
CREATE INDEX idx_party_members_account_status ON party_members (account_id, status);
CREATE INDEX idx_attendance_account_status ON attendance_records (account_id, status);
CREATE INDEX idx_strikes_account_status ON strikes (account_id, status);
CREATE INDEX idx_restrictions_account_type_status ON restrictions (account_id, type, status, starts_at, ends_at);
