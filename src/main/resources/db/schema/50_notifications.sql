-- Notification messages, audiences, delivery, and preferences. Managed declaratively by Atlas.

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
CREATE INDEX idx_notification_receipts_account_created ON notification_receipts (account_id, created_at, notification_id);
CREATE TABLE notification_crew_targets (
    id BIGINT NOT NULL AUTO_INCREMENT,
    notification_id BIGINT NOT NULL,
    crew_id BIGINT NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_notification_crew_target (notification_id, crew_id),
    CONSTRAINT fk_notification_crew_target_message FOREIGN KEY (notification_id) REFERENCES notification_messages (id) ON DELETE CASCADE,
    CONSTRAINT fk_notification_crew_target_crew FOREIGN KEY (crew_id) REFERENCES crews (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
