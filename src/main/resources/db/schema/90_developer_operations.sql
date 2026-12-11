-- Developer-issued agent credentials and append-only operation evidence. No bearer secrets.
CREATE TABLE developer_agent_grants (
    id VARCHAR(36) NOT NULL,
    developer_account_id BIGINT NOT NULL,
    agent_name VARCHAR(100) NOT NULL,
    token_hash VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    scopes VARCHAR(500) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    revoked_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_developer_agent_token (token_hash),
    KEY idx_developer_agent_owner (developer_account_id, created_at),
    CONSTRAINT fk_developer_agent_owner FOREIGN KEY (developer_account_id) REFERENCES accounts(id)
);

CREATE TABLE developer_operation_audits (
    id BIGINT NOT NULL AUTO_INCREMENT,
    developer_account_id BIGINT NOT NULL,
    agent_grant_id VARCHAR(36) NULL,
    operation VARCHAR(80) NOT NULL,
    resource_type VARCHAR(30) NOT NULL,
    resource_id VARCHAR(100) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    before_state TEXT NULL,
    after_state TEXT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_developer_audit_actor (developer_account_id, id),
    KEY idx_developer_audit_grant (agent_grant_id, id),
    CONSTRAINT fk_developer_audit_actor FOREIGN KEY (developer_account_id) REFERENCES accounts(id),
    CONSTRAINT fk_developer_audit_grant FOREIGN KEY (agent_grant_id) REFERENCES developer_agent_grants(id)
);
