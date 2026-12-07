-- Waiting room for application bursts. It meters throughput only: event capacity checks and
-- reservation-day serialization still decide every outcome, and no seat is allocated here.

-- One row per queue. Only the batch admitter locks it, with SKIP LOCKED, so polls never wait.
CREATE TABLE application_admission_scopes (
    scope_key VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (scope_key)
);

-- The auto-increment id is the arrival sequence. queue_order is a random key below 2^40 for
-- arrivals before opening (shuffled at the opening instant) and 2^40 + id afterwards.
CREATE TABLE application_admission_entries (
    id BIGINT NOT NULL AUTO_INCREMENT,
    scope_key VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    principal_key VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    queue_order BIGINT NOT NULL,
    opens_at BIGINT NULL,
    status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    lease_until BIGINT NULL,
    last_seen BIGINT NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_admission_principal (scope_key, principal_key),
    KEY idx_admission_order (scope_key, status, queue_order),
    KEY idx_admission_lease (scope_key, status, lease_until),
    KEY idx_admission_idle (scope_key, status, last_seen),
    KEY idx_admission_retention (scope_key, last_seen)
);
