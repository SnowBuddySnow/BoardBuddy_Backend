CREATE TABLE `schools` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(100) COLLATE utf8mb4_unicode_ci NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_schools_name` (`name`)
) ENGINE=InnoDB AUTO_INCREMENT=7 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `crews` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(50) COLLATE utf8mb4_unicode_ci NOT NULL,
  `university_name` varchar(100) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'Deprecated legacy crew school string; use affiliated_school_id',
  `affiliated_school_id` bigint DEFAULT NULL,
  `is_kusbf_associated` tinyint(1) NOT NULL DEFAULT '1',
  `status` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL,
  `reservation_open_day` varchar(10) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `reservation_open_time` time DEFAULT NULL,
  `reservation_open_offset_days` int DEFAULT NULL,
  `daily_capacity` int NOT NULL,
  `capacity_limited` tinyint(1) NOT NULL DEFAULT '1',
  `reservation_period_limit_days` int NOT NULL DEFAULT '7',
  `crew_pin_hash` varchar(120) COLLATE utf8mb4_unicode_ci NOT NULL,
  `profile_image_url` varchar(500) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_crews_affiliated_school_name` (`affiliated_school_id`,`name`),
  KEY `idx_crews_affiliated_school` (`affiliated_school_id`),
  KEY `idx_crews_kusbf_associated` (`is_kusbf_associated`),
  CONSTRAINT `fk_crews_affiliated_school` FOREIGN KEY (`affiliated_school_id`) REFERENCES `schools` (`id`),
  CONSTRAINT `chk_crews_daily_capacity` CHECK ((`daily_capacity` > 0)),
  CONSTRAINT `chk_crews_open_day` CHECK (((`reservation_open_day` is null) or (`reservation_open_day` in (_utf8mb4'SUNDAY',_utf8mb4'MONDAY',_utf8mb4'TUESDAY',_utf8mb4'WEDNESDAY',_utf8mb4'THURSDAY',_utf8mb4'FRIDAY',_utf8mb4'SATURDAY')))),
  CONSTRAINT `chk_crews_period_limit` CHECK ((`reservation_period_limit_days` >= 0)),
  CONSTRAINT `chk_crews_status` CHECK ((`status` in (_utf8mb4'ACTIVE',_utf8mb4'INACTIVE',_utf8mb4'ARCHIVED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `account_profiles` (
  `account_id` bigint NOT NULL,
  `display_name` varchar(50) COLLATE utf8mb4_unicode_ci NOT NULL,
  `email` varchar(150) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `school_id` bigint DEFAULT NULL,
  `student_number` varchar(30) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `gender` varchar(10) COLLATE utf8mb4_unicode_ci NOT NULL,
  `phone_number` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`account_id`),
  UNIQUE KEY `uq_account_profiles_school_student` (`school_id`,`student_number`),
  KEY `idx_account_profiles_school_id` (`school_id`),
  CONSTRAINT `fk_account_profiles_account` FOREIGN KEY (`account_id`) REFERENCES `accounts` (`id`),
  CONSTRAINT `fk_account_profiles_school` FOREIGN KEY (`school_id`) REFERENCES `schools` (`id`),
  CONSTRAINT `chk_account_profiles_gender` CHECK (((`gender` is null) or (`gender` in (_utf8mb4'MALE',_utf8mb4'FEMALE'))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `guests` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(50) COLLATE utf8mb4_unicode_ci NOT NULL,
  `phone_number` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_guests_name_phone` (`name`,`phone_number`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `event_organizer_groups` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(100) COLLATE utf8mb4_unicode_ci NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`)
) ENGINE=InnoDB AUTO_INCREMENT=2 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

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

CREATE TABLE crew_event_manager_assignments (
    id BIGINT NOT NULL AUTO_INCREMENT,
    crew_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    granted_by_account_id BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_cpma_crew FOREIGN KEY (crew_id) REFERENCES crews (id) ON DELETE CASCADE,
    CONSTRAINT fk_cpma_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT fk_cpma_granted_by FOREIGN KEY (granted_by_account_id) REFERENCES accounts (id) ON DELETE RESTRICT,
    CONSTRAINT uq_crew_event_manager_assignment UNIQUE (crew_id, account_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `crew_memberships` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `account_id` bigint NOT NULL,
  `crew_id` bigint NOT NULL,
  `role` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL,
  `status` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL,
  `joined_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `left_at` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  `active_key` tinyint GENERATED ALWAYS AS ((case when (`status` = _utf8mb4'ACTIVE') then 1 else NULL end)) STORED,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_crew_memberships_active_account` (`account_id`,`active_key`),
  UNIQUE KEY `uq_crew_memberships_active_crew_account` (`crew_id`,`account_id`,`active_key`),
  KEY `idx_crew_memberships_crew_status` (`crew_id`,`status`),
  CONSTRAINT `fk_crew_memberships_account` FOREIGN KEY (`account_id`) REFERENCES `accounts` (`id`),
  CONSTRAINT `fk_crew_memberships_crew` FOREIGN KEY (`crew_id`) REFERENCES `crews` (`id`),
  CONSTRAINT `chk_crew_memberships_role` CHECK ((`role` in (_utf8mb4'CREW_MEMBER',_utf8mb4'CREW_MANAGER',_utf8mb4'CREW_CAPTAIN'))),
  CONSTRAINT `chk_crew_memberships_status` CHECK ((`status` in (_utf8mb4'ACTIVE',_utf8mb4'LEFT',_utf8mb4'REMOVED')))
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
    title VARCHAR(100) NOT NULL,
    description TEXT NULL,
    activity_type VARCHAR(50) NULL,
    planning_mode VARCHAR(30) NOT NULL DEFAULT 'MANAGER_PLANNED',
    starts_at DATETIME(6) NOT NULL,
    ends_at DATETIME(6) NULL,
    location_name VARCHAR(200) NULL,
    location_address VARCHAR(500) NULL,
    capacity INT NOT NULL,
    is_kusbf_associated TINYINT(1) NOT NULL DEFAULT 1,
    crew_member_limit INT NULL,
    status VARCHAR(20) NOT NULL,
    visibility_type VARCHAR(20) NOT NULL,
    join_policy VARCHAR(20) NOT NULL,
    created_by_user_id BIGINT NOT NULL,
    organizer_group_id BIGINT NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    chat_url VARCHAR(1000) NULL,
    chat_passcode VARCHAR(100) NULL,
    chat_instructions VARCHAR(1000) NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_pe_organizer_group FOREIGN KEY (organizer_group_id) REFERENCES event_organizer_groups (id) ON DELETE CASCADE,
    CONSTRAINT chk_events_planning_mode CHECK (planning_mode IN ('MANAGER_PLANNED', 'MEMBER_PLANNED')),
    CONSTRAINT chk_events_crew_member_limit CHECK (crew_member_limit IS NULL OR crew_member_limit > 0),
    CONSTRAINT fk_pe_created_by FOREIGN KEY (created_by_user_id) REFERENCES accounts (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE event_groups (
    id BIGINT NOT NULL AUTO_INCREMENT,
    event_id BIGINT NOT NULL,
    group_number INT NOT NULL,
    capacity INT NOT NULL,
    status VARCHAR(20) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_event_groups_event FOREIGN KEY (event_id) REFERENCES events (id),
    CONSTRAINT uq_event_groups_event_number UNIQUE (event_id, group_number),
    CONSTRAINT chk_event_groups_capacity CHECK (capacity > 0),
    CONSTRAINT chk_event_groups_status CHECK (status IN ('OPEN', 'FULL', 'CLOSED', 'CANCELED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `reservation_days` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `crew_id` bigint NOT NULL,
  `reservation_date` date NOT NULL,
  `capacity_limited` tinyint(1) NOT NULL,
  `capacity` int NOT NULL,
  `version` bigint NOT NULL DEFAULT '0',
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_reservation_days_crew_date` (`crew_id`,`reservation_date`),
  KEY `idx_reservation_days_date` (`reservation_date`),
  CONSTRAINT `fk_reservation_days_crew` FOREIGN KEY (`crew_id`) REFERENCES `crews` (`id`),
  CONSTRAINT `chk_reservation_days_capacity` CHECK ((`capacity` > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE attendance_records (
    id BIGINT NOT NULL AUTO_INCREMENT,
    event_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    status VARCHAR(30) NOT NULL,
    marked_at DATETIME(6) NULL,
    marked_by_account_id BIGINT NULL,
    note VARCHAR(500) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_attendance_event FOREIGN KEY (event_id) REFERENCES events (id) ON DELETE CASCADE,
    CONSTRAINT fk_attendance_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT fk_attendance_marker FOREIGN KEY (marked_by_account_id) REFERENCES accounts (id),
    CONSTRAINT uq_attendance_event_account UNIQUE (event_id, account_id),
    CONSTRAINT chk_attendance_status CHECK (status IN ('EXPECTED', 'ATTENDED', 'NO_SHOW', 'EXCUSED', 'CANCELED_IN_TIME', 'CANCELED_LATE'))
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

CREATE TABLE event_participants (
    id BIGINT NOT NULL AUTO_INCREMENT,
    event_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL,
    payment_status VARCHAR(20) NULL,
    manager_memo VARCHAR(1000) NULL,
    joined_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    cancelled_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_pp_event FOREIGN KEY (event_id) REFERENCES events (id) ON DELETE CASCADE,
    CONSTRAINT fk_pp_user FOREIGN KEY (user_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT chk_event_participants_payment_status CHECK (payment_status IS NULL OR payment_status IN ('UNPAID', 'PAID')),
    CONSTRAINT uq_pp_event_user UNIQUE (event_id, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE manager_action_logs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    manager_account_id BIGINT NOT NULL,
    target_account_id BIGINT NULL,
    event_id BIGINT NULL,
    action_type VARCHAR(50) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_manager_logs_manager FOREIGN KEY (manager_account_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT fk_manager_logs_target FOREIGN KEY (target_account_id) REFERENCES accounts (id) ON DELETE SET NULL,
    CONSTRAINT fk_manager_logs_event FOREIGN KEY (event_id) REFERENCES events (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `membership_applications` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `account_id` bigint NOT NULL,
  `crew_id` bigint NOT NULL,
  `status` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL,
  `processed_by_membership_id` bigint DEFAULT NULL,
  `processed_at` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  `pending_key` tinyint GENERATED ALWAYS AS ((case when (`status` = _utf8mb4'PENDING') then 1 else NULL end)) STORED,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_membership_applications_pending` (`account_id`,`crew_id`,`pending_key`),
  KEY `fk_membership_applications_processor` (`processed_by_membership_id`),
  KEY `idx_membership_applications_crew_status` (`crew_id`,`status`,`created_at`),
  CONSTRAINT `fk_membership_applications_account` FOREIGN KEY (`account_id`) REFERENCES `accounts` (`id`),
  CONSTRAINT `fk_membership_applications_crew` FOREIGN KEY (`crew_id`) REFERENCES `crews` (`id`),
  CONSTRAINT `fk_membership_applications_processor` FOREIGN KEY (`processed_by_membership_id`) REFERENCES `crew_memberships` (`id`),
  CONSTRAINT `chk_membership_applications_status` CHECK ((`status` in (_utf8mb4'PENDING',_utf8mb4'APPROVED',_utf8mb4'REJECTED',_utf8mb4'CANCELED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `reservations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `reservation_day_id` bigint NOT NULL,
  `participant_account_id` bigint DEFAULT NULL,
  `guest_id` bigint DEFAULT NULL,
  `requested_by_account_id` bigint NOT NULL,
  `status` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL,
  `payment_status` varchar(20) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `manager_memo` varchar(1000) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `teaching_requested` tinyint(1) NOT NULL DEFAULT '0',
  `waitlist_position` int DEFAULT NULL,
  `confirmed_at` datetime(6) DEFAULT NULL,
  `waiting_at` datetime(6) DEFAULT NULL,
  `promoted_at` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `updated_at` datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  `canceled_at` datetime(6) DEFAULT NULL,
  `active_participant_key` tinyint GENERATED ALWAYS AS ((case when ((`status` <> _utf8mb4'CANCELED') and (`participant_account_id` is not null)) then 1 else NULL end)) STORED,
  `active_guest_key` tinyint GENERATED ALWAYS AS ((case when ((`status` <> _utf8mb4'CANCELED') and (`guest_id` is not null)) then 1 else NULL end)) STORED,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uq_reservations_active_day_account` (`reservation_day_id`,`participant_account_id`,`active_participant_key`),
  UNIQUE KEY `uq_reservations_active_day_guest` (`reservation_day_id`,`guest_id`,`active_guest_key`),
  KEY `idx_reservations_day_status_created` (`reservation_day_id`,`status`,`created_at`),
  KEY `idx_reservations_requested_by` (`requested_by_account_id`,`created_at`),
  KEY `idx_reservations_day_status_waitlist` (`reservation_day_id`,`status`,`waitlist_position`,`created_at`),
  KEY `idx_reservations_active_participant` (`participant_account_id`,`active_participant_key`),
  KEY `idx_reservations_active_guest` (`guest_id`,`active_guest_key`),
  CONSTRAINT `fk_reservations_day` FOREIGN KEY (`reservation_day_id`) REFERENCES `reservation_days` (`id`),
  CONSTRAINT `fk_reservations_guest` FOREIGN KEY (`guest_id`) REFERENCES `guests` (`id`),
  CONSTRAINT `fk_reservations_participant_account` FOREIGN KEY (`participant_account_id`) REFERENCES `accounts` (`id`),
  CONSTRAINT `fk_reservations_requested_by` FOREIGN KEY (`requested_by_account_id`) REFERENCES `accounts` (`id`),
  CONSTRAINT `chk_reservations_participant` CHECK ((((`participant_account_id` is not null) and (`guest_id` is null)) or ((`participant_account_id` is null) and (`guest_id` is not null)))),
  CONSTRAINT `chk_reservations_payment_status` CHECK (((`payment_status` is null) or (`payment_status` in (_utf8mb4'UNPAID',_utf8mb4'PAID')))),
  CONSTRAINT `chk_reservations_status` CHECK ((`status` in (_utf8mb4'CONFIRMED',_utf8mb4'WAITING',_utf8mb4'CANCELED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE restrictions (
    id BIGINT NOT NULL AUTO_INCREMENT,
    account_id BIGINT NOT NULL,
    type VARCHAR(30) NOT NULL,
    reason VARCHAR(200) NOT NULL,
    starts_at DATETIME(6) NOT NULL,
    ends_at DATETIME(6) NOT NULL,
    status VARCHAR(20) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_restrictions_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT chk_restrictions_type CHECK (type IN ('EVENT_JOIN')),
    CONSTRAINT chk_restrictions_status CHECK (status IN ('ACTIVE', 'EXPIRED', 'REVOKED')),
    CONSTRAINT chk_restrictions_period CHECK (starts_at < ends_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE strikes (
    id BIGINT NOT NULL AUTO_INCREMENT,
    account_id BIGINT NOT NULL,
    event_id BIGINT NOT NULL,
    reason VARCHAR(100) NOT NULL,
    severity INT NOT NULL,
    status VARCHAR(20) NOT NULL,
    expires_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_strikes_account FOREIGN KEY (account_id) REFERENCES accounts (id) ON DELETE CASCADE,
    CONSTRAINT fk_strikes_event FOREIGN KEY (event_id) REFERENCES events (id) ON DELETE CASCADE,
    CONSTRAINT chk_strikes_status CHECK (status IN ('ACTIVE', 'EXCUSED', 'EXPIRED', 'REVOKED')),
    CONSTRAINT chk_strikes_severity CHECK (severity > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE event_members (
    id BIGINT NOT NULL AUTO_INCREMENT,
    event_id BIGINT NOT NULL,
    event_group_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    school_id BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL,
    joined_at DATETIME(6) NOT NULL,
    left_at DATETIME(6) NULL,
    active_key TINYINT GENERATED ALWAYS AS (CASE WHEN status = 'JOINED' THEN 1 ELSE NULL END) STORED,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_event_members_event FOREIGN KEY (event_id) REFERENCES events (id),
    CONSTRAINT fk_event_members_group FOREIGN KEY (event_group_id) REFERENCES event_groups (id),
    CONSTRAINT fk_event_members_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    CONSTRAINT fk_event_members_school FOREIGN KEY (school_id) REFERENCES schools (id),
    CONSTRAINT uq_event_members_active_event_account UNIQUE (event_id, account_id, active_key),
    CONSTRAINT chk_event_members_status CHECK (status IN ('JOINED', 'LEFT', 'REMOVED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
