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
) ENGINE=InnoDB AUTO_INCREMENT=2 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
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
  CONSTRAINT `chk_social_identities_provider` CHECK ((`provider` in (_utf8mb4'KAKAO',_utf8mb4'NAVER')))
) ENGINE=InnoDB AUTO_INCREMENT=2 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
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
    -- Intentionally retained as an audit identifier after an empty pending account is consolidated/deleted.
    requested_account_id BIGINT NOT NULL,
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
    INDEX idx_phone_challenge_number_created (normalized_phone_number, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE notification_messages (
    id BIGINT NOT NULL AUTO_INCREMENT,
    public_code CHAR(11) NOT NULL,
    type VARCHAR(60) NOT NULL,
    sender_type VARCHAR(20) NOT NULL,
    sender_account_id BIGINT NULL,
    title VARCHAR(120) NOT NULL,
    body VARCHAR(1000) NOT NULL,
    action_url VARCHAR(500) NULL,
    published_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_notification_messages_public_code UNIQUE (public_code),
    CONSTRAINT fk_notification_sender FOREIGN KEY (sender_account_id) REFERENCES accounts (id),
    CONSTRAINT chk_notification_sender CHECK (sender_type IN ('DEVELOPER', 'SYSTEM', 'MANAGER'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE notification_global_targets (
    notification_id BIGINT NOT NULL,
    PRIMARY KEY (notification_id),
    CONSTRAINT fk_notification_global_target_message FOREIGN KEY (notification_id) REFERENCES notification_messages (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE notification_account_targets (
    id BIGINT NOT NULL AUTO_INCREMENT,
    notification_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_notification_account_target (notification_id, account_id),
    CONSTRAINT fk_notification_account_target_message FOREIGN KEY (notification_id) REFERENCES notification_messages (id) ON DELETE CASCADE,
    CONSTRAINT fk_notification_account_target_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE notification_message_channels (
    notification_id BIGINT NOT NULL,
    channel VARCHAR(20) NOT NULL,
    PRIMARY KEY (notification_id, channel),
    CONSTRAINT fk_notification_channel_message FOREIGN KEY (notification_id) REFERENCES notification_messages (id) ON DELETE CASCADE,
    CONSTRAINT chk_notification_channel CHECK (channel IN ('IN_APP', 'WEB_PUSH', 'MOBILE_PUSH', 'EMAIL', 'KAKAO'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE notification_receipts (
    notification_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    read_at DATETIME(6) NULL,
    dismissed_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (notification_id, account_id),
    CONSTRAINT fk_notification_receipt_message FOREIGN KEY (notification_id) REFERENCES notification_messages (id) ON DELETE CASCADE,
    CONSTRAINT fk_notification_receipt_account FOREIGN KEY (account_id) REFERENCES accounts (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE notification_devices (
    id BIGINT NOT NULL AUTO_INCREMENT,
    account_id BIGINT NOT NULL,
    platform VARCHAR(20) NOT NULL,
    push_token VARCHAR(700) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    last_seen_at DATETIME(6) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_notification_device_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    CONSTRAINT uq_notification_device_token UNIQUE (push_token),
    CONSTRAINT chk_notification_device_platform CHECK (platform IN ('WEB', 'IOS', 'ANDROID'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE notification_preferences (
    account_id BIGINT NOT NULL,
    notification_type VARCHAR(60) NOT NULL,
    channel VARCHAR(20) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    PRIMARY KEY (account_id, notification_type, channel),
    CONSTRAINT fk_notification_preference_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    CONSTRAINT chk_notification_preference_channel CHECK (channel IN ('IN_APP', 'WEB_PUSH', 'MOBILE_PUSH', 'EMAIL', 'KAKAO'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE notification_deliveries (
    id BIGINT NOT NULL AUTO_INCREMENT,
    notification_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    device_id BIGINT NULL,
    channel VARCHAR(20) NOT NULL,
    status VARCHAR(20) NOT NULL,
    attempt_count INT NOT NULL DEFAULT 0,
    provider_message_id VARCHAR(255) NULL,
    last_error VARCHAR(1000) NULL,
    sent_at DATETIME(6) NULL,
    delivered_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_notification_delivery_message FOREIGN KEY (notification_id) REFERENCES notification_messages (id) ON DELETE CASCADE,
    CONSTRAINT fk_notification_delivery_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    CONSTRAINT fk_notification_delivery_device FOREIGN KEY (device_id) REFERENCES notification_devices (id) ON DELETE SET NULL,
    CONSTRAINT chk_notification_delivery_channel CHECK (channel IN ('IN_APP', 'WEB_PUSH', 'MOBILE_PUSH', 'EMAIL', 'KAKAO')),
    CONSTRAINT chk_notification_delivery_status CHECK (status IN ('PENDING', 'SENT', 'DELIVERED', 'FAILED', 'SKIPPED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE INDEX idx_notifications_feed ON notification_messages (published_at DESC, id DESC);
CREATE INDEX idx_notification_account_targets_account ON notification_account_targets (account_id, notification_id);
CREATE INDEX idx_notification_deliveries_pending ON notification_deliveries (status, created_at);
