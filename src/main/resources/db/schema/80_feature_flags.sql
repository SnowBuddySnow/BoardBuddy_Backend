-- Desired state only. Atlas applies this with the normal backup/plan/convergence workflow.
-- No seeds: a row is created only when an operator changes an effective value.
CREATE TABLE feature_flags (
    flag_key VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    enabled BOOLEAN NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (flag_key),
    CONSTRAINT ck_feature_flag_key CHECK (REGEXP_LIKE(flag_key, '^[a-z][a-z0-9]*(-[a-z0-9]+)*$', 'c')),
    CONSTRAINT ck_feature_flag_enabled CHECK (enabled IN (0, 1))
);

CREATE TABLE feature_flag_audit_logs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    flag_key VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    previous_enabled BOOLEAN NOT NULL,
    new_enabled BOOLEAN NOT NULL,
    changed_by BIGINT NOT NULL,
    reason VARCHAR(500) NOT NULL,
    recorded_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY idx_feature_flag_audit_recent (flag_key, recorded_at DESC, id DESC),
    CONSTRAINT fk_feature_flag_audit_flag FOREIGN KEY (flag_key) REFERENCES feature_flags (flag_key),
    CONSTRAINT ck_feature_flag_transition CHECK (previous_enabled <> new_enabled),
    CONSTRAINT ck_feature_flag_audit_values CHECK (previous_enabled IN (0, 1) AND new_enabled IN (0, 1)),
    CONSTRAINT ck_feature_flag_reason CHECK (CHAR_LENGTH(TRIM(reason)) > 0 AND CHAR_LENGTH(reason) = CHAR_LENGTH(TRIM(reason)))
);
