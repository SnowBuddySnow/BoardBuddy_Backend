-- Additive, repeatable migration for installations created before school
-- email verification was introduced. Fresh installations receive this table
-- from db/schema/20_organization.sql, so IF NOT EXISTS makes the migration a
-- safe no-op there.
CREATE TABLE IF NOT EXISTS school_email_verification_challenges (
  id char(36) COLLATE utf8mb4_unicode_ci NOT NULL,
  account_id bigint NOT NULL,
  school_id bigint NOT NULL,
  email varchar(150) COLLATE utf8mb4_unicode_ci NOT NULL,
  code_hash char(64) COLLATE utf8mb4_unicode_ci NOT NULL,
  token_hash char(64) COLLATE utf8mb4_unicode_ci NOT NULL,
  failed_attempts int NOT NULL DEFAULT '0',
  expires_at datetime(6) NOT NULL,
  verified_at datetime(6) DEFAULT NULL,
  consumed_at datetime(6) DEFAULT NULL,
  version bigint NOT NULL DEFAULT '0',
  created_at datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uq_school_email_challenge_token_hash (token_hash),
  KEY idx_school_email_challenge_account_created (account_id,created_at),
  KEY idx_school_email_challenge_expiry (expires_at),
  KEY idx_school_email_challenge_school (school_id),
  CONSTRAINT fk_school_email_challenge_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE,
  CONSTRAINT fk_school_email_challenge_school FOREIGN KEY (school_id) REFERENCES schools (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
