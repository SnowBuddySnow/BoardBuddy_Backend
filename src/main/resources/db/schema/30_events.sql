-- Events, organizer groups, consent, attendance, and trust. Managed declaratively by Atlas.

CREATE TABLE `event_organizer_groups` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `public_code` char(11) COLLATE utf8mb4_unicode_ci NOT NULL,
  `name` varchar(100) COLLATE utf8mb4_unicode_ci NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_event_organizer_groups_public_code` (`public_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE event_global_policy (
    id BIGINT NOT NULL,
    default_group_capacity INT NOT NULL,
    max_group_capacity INT NOT NULL,
    max_members_per_school_per_group INT NOT NULL,
    max_joins_per_day INT NOT NULL,
    max_joins_per_season INT NOT NULL,
    no_show_restriction_days INT NOT NULL,
    late_cancel_cutoff_hours INT NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT chk_event_policy_capacity CHECK (default_group_capacity > 0 AND max_group_capacity > 0 AND default_group_capacity <= max_group_capacity),
    CONSTRAINT chk_event_policy_school_cap CHECK (max_members_per_school_per_group > 0 AND max_members_per_school_per_group <= max_group_capacity),
    CONSTRAINT chk_event_policy_join_limits CHECK (max_joins_per_day > 0 AND max_joins_per_season > 0),
    CONSTRAINT chk_event_policy_restriction CHECK (no_show_restriction_days > 0 AND late_cancel_cutoff_hours >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE `event_organizer_group_crews` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `event_organizer_group_id` bigint NOT NULL,
  `crew_id` bigint NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_pogc_group_crew` (`event_organizer_group_id`,`crew_id`),
  KEY `fk_pogc_crew` (`crew_id`),
  CONSTRAINT `fk_pogc_crew` FOREIGN KEY (`crew_id`) REFERENCES `crews` (`id`) ON DELETE RESTRICT,
  CONSTRAINT `fk_pogc_group` FOREIGN KEY (`event_organizer_group_id`) REFERENCES `event_organizer_groups` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE `event_organizer_group_invitations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `public_code` char(11) COLLATE utf8mb4_unicode_ci NOT NULL,
  `event_organizer_group_id` bigint NOT NULL,
  `invited_account_id` bigint NOT NULL,
  `invited_crew_id` bigint NOT NULL,
  `invited_by_account_id` bigint NOT NULL,
  `proposed_role` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL,
  `status` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL,
  `responded_at` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  `pending_key` tinyint GENERATED ALWAYS AS ((case when (`status` = _utf8mb4'PENDING') then 1 else NULL end)) STORED,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_event_organizer_group_invitations_public_code` (`public_code`),
  UNIQUE KEY `uq_pogi_pending_group_account` (`event_organizer_group_id`,`invited_account_id`,`pending_key`),
  KEY `fk_pogi_invited_crew` (`invited_crew_id`),
  KEY `fk_pogi_inviter` (`invited_by_account_id`),
  KEY `idx_pogi_invited_status` (`invited_account_id`,`status`,`created_at`),
  CONSTRAINT `fk_pogi_group` FOREIGN KEY (`event_organizer_group_id`) REFERENCES `event_organizer_groups` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_pogi_invited_account` FOREIGN KEY (`invited_account_id`) REFERENCES `accounts` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_pogi_invited_crew` FOREIGN KEY (`invited_crew_id`) REFERENCES `crews` (`id`) ON DELETE RESTRICT,
  CONSTRAINT `fk_pogi_inviter` FOREIGN KEY (`invited_by_account_id`) REFERENCES `accounts` (`id`) ON DELETE CASCADE,
  CONSTRAINT `chk_pogi_role` CHECK ((`proposed_role` in (_utf8mb4'EVENT_GROUP_MANAGER',_utf8mb4'EVENT_GROUP_VIEWER'))),
  CONSTRAINT `chk_pogi_status` CHECK ((`status` in (_utf8mb4'PENDING',_utf8mb4'ACCEPTED',_utf8mb4'DECLINED',_utf8mb4'REVOKED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE `event_organizer_group_memberships` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `event_organizer_group_id` bigint NOT NULL,
  `account_id` bigint NOT NULL,
  `crew_id` bigint DEFAULT NULL,
  `role` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_pogm_group_account` (`event_organizer_group_id`,`account_id`),
  KEY `idx_pogm_account` (`account_id`),
  KEY `fk_pogm_crew` (`crew_id`),
  KEY `idx_pogm_group_crew` (`event_organizer_group_id`,`crew_id`),
  CONSTRAINT `fk_pogm_account` FOREIGN KEY (`account_id`) REFERENCES `accounts` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_pogm_crew` FOREIGN KEY (`crew_id`) REFERENCES `crews` (`id`) ON DELETE RESTRICT,
  CONSTRAINT `fk_pogm_group` FOREIGN KEY (`event_organizer_group_id`) REFERENCES `event_organizer_groups` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE events (
    id BIGINT NOT NULL AUTO_INCREMENT,
    public_code CHAR(11) NOT NULL,
    title VARCHAR(100) NOT NULL,
    description TEXT NULL,
    activity_type VARCHAR(50) NULL,
    planning_mode VARCHAR(30) NOT NULL DEFAULT 'MANAGER_PLANNED',
    application_starts_at DATETIME(6) NULL,
    starts_at DATETIME(6) NOT NULL,
    ends_at DATETIME(6) NULL,
    location_name VARCHAR(200) NULL,
    location_address VARCHAR(500) NULL,
    capacity INT NOT NULL,
    is_kusbf_associated TINYINT(1) NOT NULL DEFAULT 1,
    crew_member_limit INT NULL,
    consent_window_minutes INT NULL,
    payment_required TINYINT(1) NOT NULL DEFAULT 0,
    participation_fee DECIMAL(12,2) NULL,
    payment_currency CHAR(3) NULL,
    bank_name VARCHAR(100) NULL,
    bank_account_number VARCHAR(100) NULL,
    bank_account_holder VARCHAR(100) NULL,
    payment_deadline_at DATETIME(6) NULL,
    payment_instructions TEXT NULL,
    refund_policy TEXT NULL,
    status VARCHAR(20) NOT NULL,
    visibility_type VARCHAR(20) NOT NULL,
    join_policy VARCHAR(20) NOT NULL,
    created_by_user_id BIGINT NOT NULL,
    organizer_group_id BIGINT NOT NULL,
    host_crew_id BIGINT NULL,
    show_on_season_calendar TINYINT(1) NOT NULL DEFAULT 0,
    parent_event_id BIGINT NULL,
    capacity_limited TINYINT(1) NOT NULL DEFAULT 1,
    groupize_enabled TINYINT(1) NOT NULL DEFAULT 0,
    groupize_revision BIGINT NOT NULL DEFAULT 0,
    version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    chat_url VARCHAR(1000) NULL,
    chat_passcode VARCHAR(100) NULL,
    chat_instructions VARCHAR(1000) NULL,
    allow_non_member_applications TINYINT(1) NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uq_events_public_code UNIQUE (public_code),
    KEY idx_events_parent (parent_event_id),
    KEY idx_events_season_calendar (host_crew_id, show_on_season_calendar, starts_at),
    CONSTRAINT fk_events_parent FOREIGN KEY (parent_event_id) REFERENCES events (id) ON DELETE RESTRICT,
    CONSTRAINT fk_events_host_crew FOREIGN KEY (host_crew_id) REFERENCES crews (id) ON DELETE CASCADE,
    CONSTRAINT fk_pe_organizer_group FOREIGN KEY (organizer_group_id) REFERENCES event_organizer_groups (id) ON DELETE CASCADE,
    CONSTRAINT chk_events_planning_mode CHECK (planning_mode IN ('MANAGER_PLANNED', 'MEMBER_PLANNED')),
    CONSTRAINT chk_events_application_start CHECK (application_starts_at IS NULL OR application_starts_at < starts_at),
    CONSTRAINT chk_events_crew_member_limit CHECK (crew_member_limit IS NULL OR crew_member_limit > 0),
    CONSTRAINT chk_events_consent_window CHECK (consent_window_minutes IS NULL OR consent_window_minutes BETWEEN 1 AND 1440),
    CONSTRAINT chk_events_payment_policy CHECK (
        (payment_required = 0
            AND participation_fee IS NULL
            AND payment_currency IS NULL
            AND bank_name IS NULL
            AND bank_account_number IS NULL
            AND bank_account_holder IS NULL)
        OR
        (payment_required = 1
            AND participation_fee > 0
            AND payment_currency IS NOT NULL
            AND bank_name IS NOT NULL
            AND bank_account_number IS NOT NULL
            AND bank_account_holder IS NOT NULL)
    ),
    CONSTRAINT fk_pe_created_by FOREIGN KEY (created_by_user_id) REFERENCES accounts (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE event_crew_invitations (
    id BIGINT NOT NULL AUTO_INCREMENT,
    event_id BIGINT NOT NULL,
    crew_id BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL,
    active_slot TINYINT GENERATED ALWAYS AS (CASE WHEN status IN ('PENDING', 'ACCEPTED') THEN 1 ELSE NULL END) VIRTUAL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_event_crew_invitation (event_id, crew_id),
    UNIQUE KEY uq_event_crew_invitation_active (event_id, active_slot),
    KEY idx_event_crew_invitation_incoming (crew_id, status, id),
    CONSTRAINT fk_event_crew_invitation_event FOREIGN KEY (event_id) REFERENCES events (id) ON DELETE CASCADE,
    CONSTRAINT fk_event_crew_invitation_crew FOREIGN KEY (crew_id) REFERENCES crews (id) ON DELETE CASCADE,
    CONSTRAINT chk_event_crew_invitation_status CHECK (status IN ('PENDING', 'ACCEPTED', 'DECLINED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE event_allowed_crews (
    id BIGINT NOT NULL AUTO_INCREMENT,
    event_id BIGINT NOT NULL,
    crew_id BIGINT NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_peac_event FOREIGN KEY (event_id) REFERENCES events (id) ON DELETE CASCADE,
    CONSTRAINT fk_peac_crew FOREIGN KEY (crew_id) REFERENCES crews (id) ON DELETE CASCADE,
    CONSTRAINT uq_peac_event_crew UNIQUE (event_id, crew_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE event_contacts (
    id BIGINT NOT NULL AUTO_INCREMENT,
    event_id BIGINT NOT NULL,
    type VARCHAR(30) NOT NULL,
    contact_value VARCHAR(500) NOT NULL,
    note VARCHAR(500) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_event_contacts_event FOREIGN KEY (event_id) REFERENCES events (id),
    CONSTRAINT uq_event_contacts_event UNIQUE (event_id),
    CONSTRAINT chk_event_contacts_type CHECK (type IN ('KAKAO_OPEN_CHAT', 'KAKAO_INVITE_LINK', 'PHONE'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
-- One phone identity owns the masked suffix and coordinates SMS quota reservations.
CREATE TABLE event_guest_phones (
    fingerprint VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    last_digits VARCHAR(4) NOT NULL,
    PRIMARY KEY (fingerprint)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Event-local link revisions are immutable apart from revocation.
CREATE TABLE event_guest_links (
    event_id BIGINT NOT NULL,
    revision BIGINT NOT NULL,
    token_hash VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    issued_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    optional_question VARCHAR(160) NULL,
    revoked_at DATETIME(6) NULL,
    active_slot TINYINT GENERATED ALWAYS AS (CASE WHEN revoked_at IS NULL THEN 1 ELSE NULL END) VIRTUAL,
    PRIMARY KEY (event_id, revision),
    UNIQUE KEY uq_event_guest_link_hash (token_hash),
    UNIQUE KEY uq_event_guest_link_active (event_id, active_slot),
    CONSTRAINT fk_event_guest_link_event FOREIGN KEY (event_id) REFERENCES events (id) ON DELETE CASCADE,
    CONSTRAINT chk_event_guest_link_revision CHECK (revision > 0),
    CONSTRAINT chk_event_guest_link_expiry CHECK (expires_at > issued_at),
    CONSTRAINT chk_event_guest_link_revoked CHECK (revoked_at IS NULL OR revoked_at >= issued_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- The event-local link revision fixes the question originally shown to the applicant.
CREATE TABLE event_guest_applications (
    event_id BIGINT NOT NULL,
    application_number BIGINT NOT NULL,
    public_code VARCHAR(11) NOT NULL,
    link_revision BIGINT NOT NULL,
    phone_fingerprint VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    name VARCHAR(100) NULL,
    school VARCHAR(120) NULL,
    crew VARCHAR(120) NULL,
    answer VARCHAR(500) NULL,
    privacy_version INT NOT NULL,
    PRIMARY KEY (event_id, application_number),
    UNIQUE KEY uq_event_guest_application_code (public_code),
    UNIQUE KEY uq_event_guest_application_phone (event_id, phone_fingerprint),
    KEY idx_event_guest_application_link (event_id, link_revision),
    KEY idx_event_guest_application_phone (phone_fingerprint),
    CONSTRAINT fk_event_guest_application_link FOREIGN KEY (event_id, link_revision)
        REFERENCES event_guest_links (event_id, revision) ON DELETE CASCADE,
    CONSTRAINT fk_event_guest_application_phone FOREIGN KEY (phone_fingerprint)
        REFERENCES event_guest_phones (fingerprint),
    CONSTRAINT chk_event_guest_application_number CHECK (application_number > 0),
    CONSTRAINT chk_event_guest_application_privacy CHECK (privacy_version > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Each transition is appended once. Revision 1 is the submission and the latest revision is the current status.
CREATE TABLE event_guest_application_states (
    event_id BIGINT NOT NULL,
    application_number BIGINT NOT NULL,
    revision BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL,
    changed_at DATETIME(6) NOT NULL,
    changed_by_account_id BIGINT NULL,
    PRIMARY KEY (event_id, application_number, revision),
    KEY idx_event_guest_state_status (event_id, status, application_number, revision),
    KEY idx_event_guest_state_actor (changed_by_account_id),
    CONSTRAINT fk_event_guest_state_application FOREIGN KEY (event_id, application_number)
        REFERENCES event_guest_applications (event_id, application_number) ON DELETE CASCADE,
    CONSTRAINT fk_event_guest_state_actor FOREIGN KEY (changed_by_account_id) REFERENCES accounts (id) ON DELETE SET NULL,
    CONSTRAINT chk_event_guest_state_revision CHECK (revision > 0),
    CONSTRAINT chk_event_guest_state_status CHECK (status IN ('JOINED','PENDING','CANCELLED','REMOVED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE event_guest_phone_challenges (
    id CHAR(36) NOT NULL,
    event_id BIGINT NOT NULL,
    link_revision BIGINT NULL,
    application_number BIGINT NULL,
    phone_fingerprint VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    code_hash VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    created_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    failed_attempts INT NOT NULL DEFAULT 0,
    proof_hash VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    proof_expires_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_event_guest_proof_hash (proof_hash),
    KEY idx_event_guest_phone_created (phone_fingerprint, created_at),
    KEY idx_event_guest_event_created (event_id, created_at),
    KEY idx_event_guest_challenge_created (created_at),
    KEY idx_event_guest_challenge_link (event_id, link_revision),
    KEY idx_event_guest_challenge_application (event_id, application_number),
    CONSTRAINT fk_event_guest_challenge_phone FOREIGN KEY (phone_fingerprint)
        REFERENCES event_guest_phones (fingerprint),
    CONSTRAINT fk_event_guest_challenge_link FOREIGN KEY (event_id, link_revision)
        REFERENCES event_guest_links (event_id, revision) ON DELETE CASCADE,
    CONSTRAINT fk_event_guest_challenge_application FOREIGN KEY (event_id, application_number)
        REFERENCES event_guest_applications (event_id, application_number) ON DELETE CASCADE,
    CONSTRAINT chk_event_guest_challenge_scope CHECK ((link_revision IS NULL) <> (application_number IS NULL)),
    CONSTRAINT chk_event_guest_challenge_attempts CHECK (failed_attempts >= 0),
    CONSTRAINT chk_event_guest_challenge_expiry CHECK (expires_at > created_at),
    CONSTRAINT chk_event_guest_challenge_proof CHECK (
        (proof_hash IS NULL AND proof_expires_at IS NULL)
        OR (proof_hash IS NOT NULL AND proof_expires_at IS NOT NULL AND code_hash IS NULL)
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE event_consent_items (
    id BIGINT NOT NULL AUTO_INCREMENT,
    public_code CHAR(11) NOT NULL,
    event_id BIGINT NOT NULL,
    category VARCHAR(60) NOT NULL,
    title VARCHAR(200) NOT NULL,
    content TEXT NOT NULL,
    content_hash CHAR(64) NOT NULL,
    response_type VARCHAR(30) NOT NULL DEFAULT 'CHECKBOX',
    is_required TINYINT(1) NOT NULL,
    display_order INT NOT NULL,
    document_version INT NOT NULL DEFAULT 1,
    created_by_account_id BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_event_consent_items_public_code UNIQUE (public_code),
    CONSTRAINT fk_event_consent_items_event
        FOREIGN KEY (event_id) REFERENCES events (id) ON DELETE CASCADE,
    CONSTRAINT fk_event_consent_items_creator
        FOREIGN KEY (created_by_account_id) REFERENCES accounts (id) ON DELETE RESTRICT,
    CONSTRAINT uq_event_consent_items_order UNIQUE (event_id, display_order),
    CONSTRAINT chk_event_consent_items_order CHECK (display_order >= 0),
    CONSTRAINT chk_event_consent_items_version CHECK (document_version > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE event_participants (
    id BIGINT NOT NULL AUTO_INCREMENT,
    public_code CHAR(11) NOT NULL,
    event_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL,
    payment_status VARCHAR(20) NULL,
    manager_memo VARCHAR(1000) NULL,
    joined_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    cancelled_at DATETIME(6) NULL,
    consent_target_status VARCHAR(20) NULL,
    consent_due_at DATETIME(6) NULL,
    consent_completed_at DATETIME(6) NULL,
    cancellation_reason VARCHAR(50) NULL,
    payment_credit_participant_id BIGINT NULL,
    declared_school_name VARCHAR(120) NULL,
    declared_crew_name VARCHAR(120) NULL,
    converted_from_non_member_id BIGINT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_event_participants_public_code UNIQUE (public_code),
    KEY idx_participant_payment_credit (payment_credit_participant_id),
    CONSTRAINT fk_participant_payment_credit FOREIGN KEY (payment_credit_participant_id) REFERENCES event_participants (id) ON DELETE RESTRICT,
    KEY idx_event_participants_account_joined (user_id, joined_at),
    KEY idx_event_participants_consent_expiry (status, consent_due_at),
    CONSTRAINT fk_pp_event FOREIGN KEY (event_id) REFERENCES events (id) ON DELETE CASCADE,
    CONSTRAINT fk_pp_user FOREIGN KEY (user_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT chk_event_participants_payment_status CHECK (payment_status IS NULL OR payment_status IN ('UNPAID', 'PAID')),
    CONSTRAINT chk_event_participants_consent_target CHECK (consent_target_status IS NULL OR consent_target_status IN ('JOINED', 'PENDING')),
    CONSTRAINT uq_pp_event_user UNIQUE (event_id, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE event_participant_consents (
    id BIGINT NOT NULL AUTO_INCREMENT,
    event_participant_id BIGINT NOT NULL,
    consent_item_id BIGINT NOT NULL,
    agreed TINYINT(1) NULL,
    response_text TEXT NULL,
    document_version INT NOT NULL,
    title_snapshot VARCHAR(200) NOT NULL,
    content_snapshot TEXT NOT NULL,
    content_hash CHAR(64) NOT NULL,
    responded_at DATETIME(6) NOT NULL,
    ip_address VARCHAR(45) NULL,
    user_agent VARCHAR(500) NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_event_participant_consents_participant
        FOREIGN KEY (event_participant_id) REFERENCES event_participants (id) ON DELETE CASCADE,
    CONSTRAINT fk_event_participant_consents_item
        FOREIGN KEY (consent_item_id) REFERENCES event_consent_items (id) ON DELETE RESTRICT,
    CONSTRAINT uq_event_participant_consents_response
        UNIQUE (event_participant_id, consent_item_id),
    CONSTRAINT chk_event_participant_consents_version CHECK (document_version > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE attendance_records (
    id BIGINT NOT NULL AUTO_INCREMENT,
    public_code CHAR(11) NOT NULL,
    event_participant_id BIGINT NOT NULL,
    status VARCHAR(30) NOT NULL,
    marked_at DATETIME(6) NULL,
    marked_by_account_id BIGINT NULL,
    note VARCHAR(500) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_attendance_records_public_code UNIQUE (public_code),
    CONSTRAINT fk_attendance_participant FOREIGN KEY (event_participant_id) REFERENCES event_participants (id) ON DELETE CASCADE,
    CONSTRAINT fk_attendance_marker FOREIGN KEY (marked_by_account_id) REFERENCES accounts (id),
    CONSTRAINT uq_attendance_participant UNIQUE (event_participant_id),
    CONSTRAINT chk_attendance_status CHECK (status IN ('EXPECTED', 'ATTENDED', 'NO_SHOW', 'EXCUSED', 'CANCELED_IN_TIME', 'CANCELED_LATE'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE manager_action_logs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    public_code CHAR(11) NOT NULL,
    manager_account_id BIGINT NOT NULL,
    target_account_id BIGINT NULL,
    event_id BIGINT NULL,
    season_house_id BIGINT NULL,
    action_type VARCHAR(50) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_manager_action_logs_public_code UNIQUE (public_code),
    KEY idx_manager_logs_manager_created (manager_account_id, created_at),
    KEY idx_manager_logs_target_created (target_account_id, created_at),
    KEY idx_manager_logs_house_created (season_house_id, created_at),
    CONSTRAINT fk_manager_logs_manager FOREIGN KEY (manager_account_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT fk_manager_logs_target FOREIGN KEY (target_account_id) REFERENCES accounts (id) ON DELETE SET NULL,
    CONSTRAINT fk_manager_logs_event FOREIGN KEY (event_id) REFERENCES events (id) ON DELETE CASCADE,
    CONSTRAINT fk_manager_logs_season_house FOREIGN KEY (season_house_id) REFERENCES season_houses (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE restrictions (
    id BIGINT NOT NULL AUTO_INCREMENT,
    public_code CHAR(11) NOT NULL,
    account_id BIGINT NOT NULL,
    type VARCHAR(30) NOT NULL,
    reason VARCHAR(200) NOT NULL,
    starts_at DATETIME(6) NOT NULL,
    ends_at DATETIME(6) NOT NULL,
    status VARCHAR(20) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_restrictions_public_code UNIQUE (public_code),
    KEY idx_restrictions_account_created (account_id, created_at),
    KEY idx_restrictions_active_window (account_id, status, type, starts_at, ends_at),
    CONSTRAINT fk_restrictions_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT chk_restrictions_type CHECK (type IN ('EVENT_JOIN')),
    CONSTRAINT chk_restrictions_status CHECK (status IN ('ACTIVE', 'EXPIRED', 'REVOKED')),
    CONSTRAINT chk_restrictions_period CHECK (starts_at < ends_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE strikes (
    id BIGINT NOT NULL AUTO_INCREMENT,
    public_code CHAR(11) NOT NULL,
    account_id BIGINT NOT NULL,
    event_id BIGINT NOT NULL,
    reason VARCHAR(100) NOT NULL,
    severity INT NOT NULL,
    status VARCHAR(20) NOT NULL,
    expires_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_strikes_public_code UNIQUE (public_code),
    KEY idx_strikes_account_created (account_id, created_at),
    CONSTRAINT fk_strikes_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT fk_strikes_event FOREIGN KEY (event_id) REFERENCES events (id) ON DELETE CASCADE,
    CONSTRAINT chk_strikes_status CHECK (status IN ('ACTIVE', 'EXCUSED', 'EXPIRED', 'REVOKED')),
    CONSTRAINT chk_strikes_severity CHECK (severity > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE event_organizer_group_invite_links (
    id BIGINT NOT NULL AUTO_INCREMENT,
    public_code CHAR(11) NOT NULL,
    event_organizer_group_id BIGINT NOT NULL,
    created_by_account_id BIGINT NOT NULL,
    proposed_role VARCHAR(30) NOT NULL,
    eligibility_policy VARCHAR(50) NOT NULL,
    token_hash CHAR(64) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    max_uses INT NULL,
    used_count INT NOT NULL DEFAULT 0,
    revoked_at DATETIME(6) NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_organizer_invite_links_public_code UNIQUE (public_code),
    CONSTRAINT uq_organizer_invite_links_token_hash UNIQUE (token_hash),
    KEY idx_organizer_invite_links_group_created (event_organizer_group_id, created_at),
    CONSTRAINT fk_organizer_invite_links_group
        FOREIGN KEY (event_organizer_group_id) REFERENCES event_organizer_groups (id) ON DELETE CASCADE,
    CONSTRAINT fk_organizer_invite_links_creator
        FOREIGN KEY (created_by_account_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT chk_organizer_invite_links_role
        CHECK (proposed_role IN ('EVENT_GROUP_MANAGER', 'EVENT_GROUP_VIEWER')),
    CONSTRAINT chk_organizer_invite_links_policy
        CHECK (eligibility_policy IN ('ASSIGNED_EVENT_MANAGER_ONLY', 'CREW_LEADERS_OR_EVENT_MANAGERS')),
    CONSTRAINT chk_organizer_invite_links_max_uses CHECK (max_uses IS NULL OR max_uses BETWEEN 1 AND 100),
    CONSTRAINT chk_organizer_invite_links_used_count CHECK (used_count >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE event_participant_consent_drafts (
    id BIGINT NOT NULL AUTO_INCREMENT,
    event_participant_id BIGINT NOT NULL,
    consent_item_id BIGINT NOT NULL,
    agreed BOOLEAN NULL,
    response_text TEXT NULL,
    document_version INT NOT NULL,
    content_hash CHAR(64) NOT NULL,
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_event_consent_drafts_participant
        FOREIGN KEY (event_participant_id) REFERENCES event_participants (id) ON DELETE CASCADE,
    CONSTRAINT fk_event_consent_drafts_item
        FOREIGN KEY (consent_item_id) REFERENCES event_consent_items (id) ON DELETE CASCADE,
    CONSTRAINT uq_event_consent_drafts_response
        UNIQUE (event_participant_id, consent_item_id),
    CONSTRAINT chk_event_consent_drafts_version CHECK (document_version > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE event_group_assignments (
    id BIGINT NOT NULL AUTO_INCREMENT,
    parent_event_id BIGINT NOT NULL,
    child_event_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    placement_locked TINYINT(1) NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uq_group_assignment_parent_account UNIQUE (parent_event_id, account_id),
    KEY idx_group_assignment_child (child_event_id),
    KEY idx_group_assignment_account (account_id),
    CONSTRAINT fk_group_assignment_parent FOREIGN KEY (parent_event_id) REFERENCES events (id) ON DELETE RESTRICT,
    CONSTRAINT fk_group_assignment_child FOREIGN KEY (child_event_id) REFERENCES events (id) ON DELETE RESTRICT,
    CONSTRAINT fk_group_assignment_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Event Renewal v2: Non-member profiles, unified non-member event participations, consent responses, OTP challenges, and student conversion tokens.
CREATE TABLE non_member_profiles (
    id BIGINT NOT NULL AUTO_INCREMENT,
    public_code CHAR(11) NOT NULL,
    normalized_phone_number VARCHAR(20) NULL,
    phone_fingerprint VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    phone_last_digits VARCHAR(4) NULL,
    phone_verified_at DATETIME(6) NULL,
    name VARCHAR(100) NULL,
    affiliated_school_id BIGINT NULL,
    affiliated_school_name VARCHAR(120) NULL,
    affiliated_crew_name VARCHAR(120) NULL,
    converted_account_id BIGINT NULL,
    converted_at DATETIME(6) NULL,
    redacted_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uq_non_member_profiles_public_code (public_code),
    UNIQUE KEY uq_non_member_profiles_phone (normalized_phone_number),
    UNIQUE KEY uq_non_member_profiles_fingerprint (phone_fingerprint),
    UNIQUE KEY uq_non_member_profiles_converted_account (converted_account_id),
    KEY idx_non_member_profiles_school (affiliated_school_id),
    CONSTRAINT fk_non_member_profiles_school FOREIGN KEY (affiliated_school_id) REFERENCES schools (id) ON DELETE SET NULL,
    CONSTRAINT fk_non_member_profiles_converted_account FOREIGN KEY (converted_account_id) REFERENCES accounts (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE event_non_member_participants (
    id BIGINT NOT NULL AUTO_INCREMENT,
    public_code CHAR(11) NOT NULL,
    event_id BIGINT NOT NULL,
    non_member_id BIGINT NOT NULL,
    declared_school_name VARCHAR(120) NOT NULL,
    declared_crew_name VARCHAR(120) NOT NULL,
    status VARCHAR(20) NOT NULL,
    payment_status VARCHAR(20) NULL,
    manager_memo VARCHAR(1000) NULL,
    privacy_version INT NOT NULL DEFAULT 1,
    joined_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    cancelled_at DATETIME(6) NULL,
    cancellation_reason VARCHAR(50) NULL,
    converted_participant_id BIGINT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uq_enmp_public_code (public_code),
    UNIQUE KEY uq_enmp_event_non_member (event_id, non_member_id),
    UNIQUE KEY uq_enmp_converted_participant (converted_participant_id),
    KEY idx_enmp_event_status (event_id, status),
    KEY idx_enmp_non_member (non_member_id),
    CONSTRAINT fk_enmp_event FOREIGN KEY (event_id) REFERENCES events (id) ON DELETE CASCADE,
    CONSTRAINT fk_enmp_non_member FOREIGN KEY (non_member_id) REFERENCES non_member_profiles (id) ON DELETE RESTRICT,
    CONSTRAINT fk_enmp_converted_participant FOREIGN KEY (converted_participant_id) REFERENCES event_participants (id) ON DELETE SET NULL,
    CONSTRAINT chk_enmp_status CHECK (status IN ('JOINED', 'PENDING', 'CANCELLED', 'REMOVED')),
    CONSTRAINT chk_enmp_payment_status CHECK (payment_status IS NULL OR payment_status IN ('UNPAID', 'PAID')),
    CONSTRAINT chk_enmp_privacy CHECK (privacy_version > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE event_non_member_consents (
    id BIGINT NOT NULL AUTO_INCREMENT,
    event_non_member_participant_id BIGINT NOT NULL,
    consent_item_id BIGINT NOT NULL,
    agreed TINYINT(1) NULL,
    response_text TEXT NULL,
    document_version INT NOT NULL,
    title_snapshot VARCHAR(200) NOT NULL,
    content_snapshot TEXT NOT NULL,
    content_hash CHAR(64) NOT NULL,
    responded_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_enmc_participant_item (event_non_member_participant_id, consent_item_id),
    KEY idx_enmc_item (consent_item_id),
    CONSTRAINT fk_enmc_participant FOREIGN KEY (event_non_member_participant_id) REFERENCES event_non_member_participants (id) ON DELETE CASCADE,
    CONSTRAINT fk_enmc_item FOREIGN KEY (consent_item_id) REFERENCES event_consent_items (id) ON DELETE RESTRICT,
    CONSTRAINT chk_enmc_version CHECK (document_version > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE non_member_phone_challenges (
    id CHAR(36) NOT NULL,
    event_id BIGINT NOT NULL,
    purpose VARCHAR(20) NOT NULL,
    receipt_code CHAR(11) NULL,
    normalized_phone_number VARCHAR(20) NOT NULL,
    phone_fingerprint VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    code_hash VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    created_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    failed_attempts INT NOT NULL DEFAULT 0,
    proof_hash VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    proof_expires_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_nmpc_proof_hash (proof_hash),
    KEY idx_nmpc_phone_created (phone_fingerprint, created_at),
    KEY idx_nmpc_event_created (event_id, created_at),
    CONSTRAINT fk_nmpc_event FOREIGN KEY (event_id) REFERENCES events (id) ON DELETE CASCADE,
    CONSTRAINT chk_nmpc_purpose CHECK (purpose IN ('EVENT_APPLY', 'EVENT_LOOKUP')),
    CONSTRAINT chk_nmpc_attempts CHECK (failed_attempts >= 0),
    CONSTRAINT chk_nmpc_expiry CHECK (expires_at > created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE non_member_conversion_tokens (
    token_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    non_member_id BIGINT NOT NULL,
    normalized_phone_number VARCHAR(20) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    consumed_at DATETIME(6) NULL,
    consumed_by_account_id BIGINT NULL,
    PRIMARY KEY (token_hash),
    KEY idx_nmct_non_member (non_member_id),
    KEY idx_nmct_expiry (expires_at),
    CONSTRAINT fk_nmct_non_member FOREIGN KEY (non_member_id) REFERENCES non_member_profiles (id) ON DELETE CASCADE,
    CONSTRAINT fk_nmct_account FOREIGN KEY (consumed_by_account_id) REFERENCES accounts (id) ON DELETE SET NULL,
    CONSTRAINT chk_nmct_expiry CHECK (expires_at > created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
