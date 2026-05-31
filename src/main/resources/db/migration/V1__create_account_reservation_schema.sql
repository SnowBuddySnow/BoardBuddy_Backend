CREATE TABLE accounts (
    id BIGINT NOT NULL AUTO_INCREMENT,
    status VARCHAR(30) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT chk_accounts_status CHECK (status IN ('PENDING_PROFILE', 'ACTIVE', 'SUSPENDED', 'DELETED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE social_identities (
    id BIGINT NOT NULL AUTO_INCREMENT,
    account_id BIGINT NOT NULL,
    provider VARCHAR(20) NOT NULL,
    provider_user_id VARCHAR(120) NOT NULL,
    email VARCHAR(150) NULL,
    profile_image_url VARCHAR(500) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_social_identities_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    CONSTRAINT uq_social_identities_provider_user UNIQUE (provider, provider_user_id),
    CONSTRAINT uq_social_identities_account_provider UNIQUE (account_id, provider),
    CONSTRAINT chk_social_identities_provider CHECK (provider IN ('KAKAO', 'NAVER'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE account_profiles (
    account_id BIGINT NOT NULL,
    display_name VARCHAR(50) NOT NULL,
    birth_date DATE NULL,
    school_name VARCHAR(100) NULL,
    student_number VARCHAR(30) NULL,
    gender VARCHAR(10) NULL,
    phone_number VARCHAR(20) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (account_id),
    CONSTRAINT fk_account_profiles_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    CONSTRAINT uq_account_profiles_school_student UNIQUE (school_name, student_number),
    CONSTRAINT chk_account_profiles_gender CHECK (gender IS NULL OR gender IN ('MALE', 'FEMALE'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE crews (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(50) NOT NULL,
    university_name VARCHAR(100) NOT NULL,
    status VARCHAR(20) NOT NULL,
    reservation_open_day VARCHAR(10) NULL,
    reservation_open_time TIME NULL,
    reservation_open_offset_days INT NULL,
    daily_capacity INT NOT NULL,
    capacity_limited BOOLEAN NOT NULL DEFAULT TRUE,
    reservation_period_limit_days INT NOT NULL DEFAULT 7,
    crew_pin_hash VARCHAR(120) NOT NULL,
    profile_image_url VARCHAR(500) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_crews_university_name UNIQUE (university_name, name),
    CONSTRAINT chk_crews_status CHECK (status IN ('ACTIVE', 'INACTIVE', 'ARCHIVED')),
    CONSTRAINT chk_crews_open_day CHECK (
        reservation_open_day IS NULL
        OR reservation_open_day IN ('SUNDAY', 'MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY')
    ),
    CONSTRAINT chk_crews_daily_capacity CHECK (daily_capacity > 0),
    CONSTRAINT chk_crews_period_limit CHECK (reservation_period_limit_days >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE crew_memberships (
    id BIGINT NOT NULL AUTO_INCREMENT,
    account_id BIGINT NOT NULL,
    crew_id BIGINT NOT NULL,
    role VARCHAR(20) NOT NULL,
    status VARCHAR(20) NOT NULL,
    joined_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    left_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    active_key TINYINT GENERATED ALWAYS AS (CASE WHEN status = 'ACTIVE' THEN 1 ELSE NULL END) STORED,
    PRIMARY KEY (id),
    CONSTRAINT fk_crew_memberships_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    CONSTRAINT fk_crew_memberships_crew FOREIGN KEY (crew_id) REFERENCES crews (id),
    CONSTRAINT uq_crew_memberships_active_account UNIQUE (account_id, active_key),
    CONSTRAINT uq_crew_memberships_active_crew_account UNIQUE (crew_id, account_id, active_key),
    CONSTRAINT chk_crew_memberships_role CHECK (role IN ('MEMBER', 'MANAGER', 'PRESIDENT', 'DEV')),
    CONSTRAINT chk_crew_memberships_status CHECK (status IN ('ACTIVE', 'LEFT', 'REMOVED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE membership_applications (
    id BIGINT NOT NULL AUTO_INCREMENT,
    account_id BIGINT NOT NULL,
    crew_id BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL,
    processed_by_membership_id BIGINT NULL,
    processed_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    pending_key TINYINT GENERATED ALWAYS AS (CASE WHEN status = 'PENDING' THEN 1 ELSE NULL END) STORED,
    PRIMARY KEY (id),
    CONSTRAINT fk_membership_applications_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    CONSTRAINT fk_membership_applications_crew FOREIGN KEY (crew_id) REFERENCES crews (id),
    CONSTRAINT fk_membership_applications_processor FOREIGN KEY (processed_by_membership_id) REFERENCES crew_memberships (id),
    CONSTRAINT uq_membership_applications_pending UNIQUE (account_id, crew_id, pending_key),
    CONSTRAINT chk_membership_applications_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE guests (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(50) NOT NULL,
    phone_number VARCHAR(20) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_guests_name_phone UNIQUE (name, phone_number)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE reservation_days (
    id BIGINT NOT NULL AUTO_INCREMENT,
    crew_id BIGINT NOT NULL,
    reservation_date DATE NOT NULL,
    capacity_limited BOOLEAN NOT NULL,
    capacity INT NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_reservation_days_crew FOREIGN KEY (crew_id) REFERENCES crews (id),
    CONSTRAINT uq_reservation_days_crew_date UNIQUE (crew_id, reservation_date),
    CONSTRAINT chk_reservation_days_capacity CHECK (capacity > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE reservations (
    id BIGINT NOT NULL AUTO_INCREMENT,
    reservation_day_id BIGINT NOT NULL,
    participant_account_id BIGINT NULL,
    guest_id BIGINT NULL,
    requested_by_account_id BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL,
    teaching_requested BOOLEAN NOT NULL DEFAULT FALSE,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    canceled_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_reservations_day FOREIGN KEY (reservation_day_id) REFERENCES reservation_days (id),
    CONSTRAINT fk_reservations_participant_account FOREIGN KEY (participant_account_id) REFERENCES accounts (id),
    CONSTRAINT fk_reservations_guest FOREIGN KEY (guest_id) REFERENCES guests (id),
    CONSTRAINT fk_reservations_requested_by FOREIGN KEY (requested_by_account_id) REFERENCES accounts (id),
    CONSTRAINT uq_reservations_day_account UNIQUE (reservation_day_id, participant_account_id),
    CONSTRAINT uq_reservations_day_guest UNIQUE (reservation_day_id, guest_id),
    CONSTRAINT chk_reservations_status CHECK (status IN ('CONFIRMED', 'WAITING', 'CANCELED')),
    CONSTRAINT chk_reservations_participant CHECK (
        (participant_account_id IS NOT NULL AND guest_id IS NULL)
        OR (participant_account_id IS NULL AND guest_id IS NOT NULL)
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_social_identities_account ON social_identities (account_id);
CREATE INDEX idx_account_profiles_school ON account_profiles (school_name);
CREATE INDEX idx_crew_memberships_crew_status ON crew_memberships (crew_id, status);
CREATE INDEX idx_membership_applications_crew_status ON membership_applications (crew_id, status, created_at);
CREATE INDEX idx_reservation_days_date ON reservation_days (reservation_date);
CREATE INDEX idx_reservations_day_status_created ON reservations (reservation_day_id, status, created_at);
CREATE INDEX idx_reservations_requested_by ON reservations (requested_by_account_id, created_at);
