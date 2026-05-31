CREATE TABLE parties (
    id BIGINT NOT NULL AUTO_INCREMENT,
    host_account_id BIGINT NOT NULL,
    title VARCHAR(100) NOT NULL,
    description TEXT NULL,
    starts_at DATETIME(6) NOT NULL,
    location_name VARCHAR(200) NOT NULL,
    capacity INT NOT NULL DEFAULT 10,
    status VARCHAR(20) NOT NULL,
    join_policy VARCHAR(20) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    canceled_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_parties_host_account FOREIGN KEY (host_account_id) REFERENCES accounts (id),
    CONSTRAINT chk_parties_capacity CHECK (capacity > 0),
    CONSTRAINT chk_parties_status CHECK (status IN ('OPEN', 'FULL', 'CANCELED', 'COMPLETED')),
    CONSTRAINT chk_parties_join_policy CHECK (join_policy IN ('OPEN_JOIN', 'APPROVAL', 'INVITE_ONLY'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE party_members (
    id BIGINT NOT NULL AUTO_INCREMENT,
    party_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    role VARCHAR(20) NOT NULL,
    status VARCHAR(20) NOT NULL,
    joined_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    left_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    active_key TINYINT GENERATED ALWAYS AS (CASE WHEN status = 'JOINED' THEN 1 ELSE NULL END) STORED,
    PRIMARY KEY (id),
    CONSTRAINT fk_party_members_party FOREIGN KEY (party_id) REFERENCES parties (id),
    CONSTRAINT fk_party_members_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    CONSTRAINT uq_party_members_active_account UNIQUE (party_id, account_id, active_key),
    CONSTRAINT chk_party_members_role CHECK (role IN ('HOST', 'MEMBER')),
    CONSTRAINT chk_party_members_status CHECK (status IN ('JOINED', 'LEFT', 'REMOVED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_parties_status_starts_at ON parties (status, starts_at);
CREATE INDEX idx_parties_host_account ON parties (host_account_id, created_at);
CREATE INDEX idx_party_members_party_status ON party_members (party_id, status);
CREATE INDEX idx_party_members_account_status ON party_members (account_id, status);
