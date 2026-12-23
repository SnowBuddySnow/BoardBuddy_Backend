-- Notification messages, audiences, channels, and receipts. Managed declaratively by Atlas.

CREATE TABLE notification_messages (
    id BIGINT NOT NULL AUTO_INCREMENT,
    public_code CHAR(11) NOT NULL,
    type VARCHAR(60) NOT NULL,
    sender_type VARCHAR(20) NOT NULL,
    sender_account_id BIGINT NULL,
    context_crew_id BIGINT NULL,
    context_season_house_id BIGINT NULL,
    context_date DATE NULL,
    title VARCHAR(120) NOT NULL,
    body VARCHAR(1000) NOT NULL,
    action_url VARCHAR(500) NULL,
    published_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_notification_messages_public_code UNIQUE (public_code),
    CONSTRAINT fk_notification_sender FOREIGN KEY (sender_account_id) REFERENCES accounts (id),
    CONSTRAINT fk_notification_context_crew FOREIGN KEY (context_crew_id) REFERENCES crews (id) ON DELETE CASCADE,
    CONSTRAINT fk_notification_context_season_house FOREIGN KEY (context_season_house_id) REFERENCES season_houses (id) ON DELETE CASCADE,
    CONSTRAINT chk_notification_sender CHECK (sender_type IN ('DEVELOPER', 'SYSTEM', 'MANAGER')),
    CONSTRAINT chk_notification_context_pair CHECK (
        (context_date IS NULL AND context_crew_id IS NULL AND context_season_house_id IS NULL)
        OR (context_date IS NOT NULL AND (context_crew_id IS NOT NULL OR context_season_house_id IS NOT NULL))
    )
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

CREATE TABLE notification_crew_targets (
    id BIGINT NOT NULL AUTO_INCREMENT,
    notification_id BIGINT NOT NULL,
    crew_id BIGINT NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_notification_crew_target (notification_id, crew_id),
    CONSTRAINT fk_notification_crew_target_message FOREIGN KEY (notification_id) REFERENCES notification_messages (id) ON DELETE CASCADE,
    CONSTRAINT fk_notification_crew_target_crew FOREIGN KEY (crew_id) REFERENCES crews (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE notification_message_channels (
    notification_id BIGINT NOT NULL,
    channel VARCHAR(20) NOT NULL,
    PRIMARY KEY (notification_id, channel),
    CONSTRAINT fk_notification_channel_message FOREIGN KEY (notification_id) REFERENCES notification_messages (id) ON DELETE CASCADE,
    CONSTRAINT chk_notification_channel CHECK (channel IN ('IN_APP', 'WEB_PUSH', 'MOBILE_PUSH', 'KAKAO'))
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

CREATE INDEX idx_notifications_feed ON notification_messages (published_at DESC, id DESC);
CREATE INDEX idx_notifications_context ON notification_messages (context_crew_id, context_date, id DESC);
CREATE INDEX idx_notifications_context_house ON notification_messages (context_season_house_id, context_date, id DESC);
CREATE INDEX idx_notification_account_targets_account ON notification_account_targets (account_id, notification_id);
CREATE INDEX idx_notification_receipts_account_created ON notification_receipts (account_id, created_at, notification_id);

-- Native app installations that can receive MOBILE_PUSH. One row per app installation; a push
-- token belongs to at most one installation. Rows are deleted on unregister and account erasure.
-- secret_hash is the SHA-256 of a secret issued to the installation on first registration; later
-- registrations of the same installation must present it, so another account cannot take it over.
CREATE TABLE notification_devices (
    id BIGINT NOT NULL AUTO_INCREMENT,
    account_id BIGINT NOT NULL,
    installation_id VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    platform VARCHAR(10) NOT NULL,
    provider VARCHAR(10) NOT NULL,
    push_token VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    secret_hash CHAR(64) NOT NULL,
    app_version VARCHAR(20) NULL,
    registered_at DATETIME(6) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_notification_devices_installation UNIQUE (installation_id),
    CONSTRAINT uq_notification_devices_token UNIQUE (provider, push_token),
    KEY idx_notification_devices_account_registered (account_id, registered_at),
    CONSTRAINT fk_notification_devices_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT chk_notification_devices_platform CHECK (platform IN ('IOS', 'ANDROID')),
    CONSTRAINT chk_notification_devices_provider CHECK (provider IN ('EXPO', 'FCM', 'APNS'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_notification_devices_account ON notification_devices (account_id);

-- This outbox commits with an explicitly opted-in message. Fan-out happens at publication.
CREATE TABLE notification_push_outbox (
    notification_id BIGINT NOT NULL,
    due_at DATETIME(6) NOT NULL,
    PRIMARY KEY (notification_id),
    KEY idx_push_outbox_due (due_at),
    CONSTRAINT fk_push_outbox_message FOREIGN KEY (notification_id) REFERENCES notification_messages (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- One entry per device. Keep a registration snapshot, never a second copy of the push token.
CREATE TABLE notification_push_deliveries (
    notification_id BIGINT NOT NULL,
    device_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    registered_at DATETIME(6) NOT NULL,
    due_at DATETIME(6) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    ticket_id VARCHAR(128) NULL,
    PRIMARY KEY (notification_id, device_id),
    KEY idx_push_delivery_due (due_at),
    KEY idx_push_delivery_device (device_id),
    KEY idx_push_delivery_account (account_id),
    CONSTRAINT fk_push_delivery_message FOREIGN KEY (notification_id) REFERENCES notification_messages (id) ON DELETE CASCADE,
    CONSTRAINT fk_push_delivery_device FOREIGN KEY (device_id) REFERENCES notification_devices (id) ON DELETE CASCADE,
    CONSTRAINT fk_push_delivery_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
