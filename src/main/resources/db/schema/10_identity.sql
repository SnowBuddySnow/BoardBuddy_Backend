-- Identity and authentication. Managed declaratively by Atlas.

CREATE TABLE signup_policy (
    id BIGINT NOT NULL,
    regular_enabled TINYINT(1) NOT NULL DEFAULT 0,
    student_enabled TINYINT(1) NOT NULL DEFAULT 1,
    phone_070_enabled TINYINT(1) NOT NULL DEFAULT 0,
    version BIGINT NOT NULL DEFAULT 0,
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT chk_signup_policy_singleton CHECK (id = 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `accounts` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `public_code` char(11) COLLATE utf8mb4_unicode_ci NOT NULL,
  `status` varchar(30) COLLATE utf8mb4_unicode_ci NOT NULL,
  `user_type` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'GENERAL',
  `university_verification_status` varchar(30) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'NOT_VERIFIED',
  `version` bigint NOT NULL DEFAULT '0',
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  `is_platform_admin` tinyint(1) NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_accounts_public_code` (`public_code`),
  KEY `idx_accounts_user_type` (`user_type`),
  CONSTRAINT `chk_accounts_status` CHECK ((`status` in (_utf8mb4'PENDING_PROFILE',_utf8mb4'ACTIVE',_utf8mb4'SUSPENDED',_utf8mb4'DELETED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
-- Only SHA-256 token hashes are stored. A session row serializes rotation and revocation.
CREATE TABLE refresh_sessions (
    id VARCHAR(36) NOT NULL,
    account_id BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    revoked_at DATETIME(6) NULL,
    -- WEB or NATIVE. Native app sessions roll for longer; existing rows are browser sessions.
    client_type VARCHAR(16) NOT NULL DEFAULT 'WEB',
    PRIMARY KEY (id),
    KEY idx_refresh_sessions_account (account_id),
    CONSTRAINT fk_refresh_session_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE refresh_tokens (
    token_hash VARCHAR(64) NOT NULL,
    session_id VARCHAR(36) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    consumed_at DATETIME(6) NULL,
    PRIMARY KEY (token_hash),
    KEY idx_refresh_tokens_session (session_id),
    KEY idx_refresh_tokens_expiry (expires_at),
    CONSTRAINT fk_refresh_token_session FOREIGN KEY (session_id) REFERENCES refresh_sessions (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `social_identities` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `account_id` bigint NOT NULL,
  `provider` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL,
  `provider_user_id` varchar(120) COLLATE utf8mb4_unicode_ci NOT NULL,
  `email` varchar(150) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `profile_image_url` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_social_identities_provider_user` (`provider`,`provider_user_id`),
  UNIQUE KEY `uq_social_identities_account_provider` (`account_id`,`provider`),
  KEY `idx_social_identities_account` (`account_id`),
  CONSTRAINT `fk_social_identities_account` FOREIGN KEY (`account_id`) REFERENCES `accounts` (`id`),
  CONSTRAINT `chk_social_identities_provider` CHECK ((`provider` in (_utf8mb4'KAKAO',_utf8mb4'NAVER',_utf8mb4'APPLE')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
-- Append-only: one row per consent or withdrawal. The latest row of a kind is the current choice.
CREATE TABLE account_consents (
    id BIGINT NOT NULL AUTO_INCREMENT,
    account_id BIGINT NOT NULL,
    kind VARCHAR(40) NOT NULL,
    agreed TINYINT(1) NOT NULL,
    document_version VARCHAR(20) NULL,
    recorded_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_account_consents_account (account_id, id),
    CONSTRAINT fk_account_consents_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE verified_phone_identities (
    id BIGINT NOT NULL AUTO_INCREMENT,
    account_id BIGINT NOT NULL,
    normalized_phone_number VARCHAR(20) NOT NULL,
    verified_at DATETIME(6) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_verified_phone_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT uq_verified_phone_account UNIQUE (account_id),
    CONSTRAINT uq_verified_phone_number UNIQUE (normalized_phone_number)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE phone_verification_challenges (
    id CHAR(36) NOT NULL,
    purpose VARCHAR(30) NOT NULL DEFAULT 'ACCOUNT_SIGNUP',
    -- Nullable for unauthenticated external guests; intentionally retained as an audit identifier after account consolidation.
    requested_account_id BIGINT NULL,
    guest_invitation_id VARCHAR(36) NULL,
    normalized_phone_number VARCHAR(20) NOT NULL,
    code_hash CHAR(64) NOT NULL,
    failed_attempts INT NOT NULL DEFAULT 0,
    expires_at DATETIME(6) NOT NULL,
    verified_at DATETIME(6) NULL,
    consumed_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    version BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    INDEX idx_phone_challenge_account_created (requested_account_id, created_at),
    INDEX idx_phone_challenge_number_created (normalized_phone_number, created_at),
    INDEX idx_phone_challenge_guest_invite (guest_invitation_id),
    CONSTRAINT chk_phone_challenge_purpose CHECK (purpose IN ('ACCOUNT_SIGNUP', 'GUEST_SEASON_BOOKING')),
    CONSTRAINT chk_phone_challenge_actor CHECK (
        (purpose = 'ACCOUNT_SIGNUP' AND requested_account_id IS NOT NULL)
        OR purpose = 'GUEST_SEASON_BOOKING'
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Sign in with Apple nonces that were already used. A nonce is issued statelessly (HMAC-signed, ten
-- minutes) and recorded here only when an identity token bound to it is accepted, so the same token
-- cannot be replayed to open a second session. Expired rows are removed on the next sign-in.
CREATE TABLE apple_sign_in_used_nonces (
    nonce_hash CHAR(64) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    PRIMARY KEY (nonce_hash),
    KEY idx_apple_sign_in_used_nonces_expiry (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Apple refresh tokens, one per account and client ID (iOS bundle ID or web Services ID). They are
-- kept only so account deletion can revoke the Apple authorization; using one needs the private key
-- that signs the client secret, which is not stored in the database.
CREATE TABLE apple_sign_in_tokens (
    account_id BIGINT NOT NULL,
    client_id VARCHAR(255) NOT NULL,
    refresh_token VARCHAR(512) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (account_id, client_id),
    CONSTRAINT fk_apple_sign_in_tokens_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Apple refresh tokens of erased accounts that still have to be revoked with Apple. Erasure moves an
-- account's tokens here in its own transaction, so a failed or interrupted call to Apple after the
-- commit is retried instead of losing the token. A row is deleted once Apple confirms the revocation;
-- after MAX attempts it stays for an operator to review. No foreign key: the account is gone.
CREATE TABLE apple_sign_in_revocations (
    id BIGINT NOT NULL AUTO_INCREMENT,
    client_id VARCHAR(255) NOT NULL,
    refresh_token VARCHAR(512) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    next_attempt_at DATETIME(6) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_apple_sign_in_revocations_due (attempts, next_attempt_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- One-time codes that hand a sign-in finished on the Web (Kakao, Naver, signup) to the native app.
-- The app sends only the SHA-256 of a secret verifier (PKCE S256) when it opens the browser and the
-- verifier itself when it redeems, so an app that intercepts the redirect cannot use the code.
CREATE TABLE native_login_handoffs (
    code_hash CHAR(64) NOT NULL,
    account_id BIGINT NOT NULL,
    code_challenge VARCHAR(64) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    consumed_at DATETIME(6) NULL,
    PRIMARY KEY (code_hash),
    KEY idx_native_login_handoffs_expiry (expires_at),
    CONSTRAINT fk_native_login_handoffs_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
