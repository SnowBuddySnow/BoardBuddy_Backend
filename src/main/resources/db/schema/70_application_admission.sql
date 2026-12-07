-- Processing admission is separate from reservation capacity and capacity waitlists.
CREATE TABLE application_admission_scopes (
    scope_key VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    last_sequence BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (scope_key)
);

CREATE TABLE application_admission_entries (
    scope_key VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    principal_key VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    sequence_number BIGINT NOT NULL,
    status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    lease_until BIGINT NULL,
    last_seen BIGINT NOT NULL,
    PRIMARY KEY (scope_key, principal_key),
    UNIQUE KEY uq_admission_sequence (scope_key, sequence_number),
    KEY idx_admission_order (scope_key, status, sequence_number),
    KEY idx_admission_idle (scope_key, status, last_seen),
    KEY idx_admission_retention (scope_key, last_seen),
    CONSTRAINT fk_admission_scope FOREIGN KEY (scope_key) REFERENCES application_admission_scopes(scope_key)
);
