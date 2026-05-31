CREATE TABLE schools (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(100) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_schools_name UNIQUE (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE account_profiles
    ADD COLUMN school_id BIGINT NULL AFTER birth_date,
    ADD CONSTRAINT fk_account_profiles_school FOREIGN KEY (school_id) REFERENCES schools (id);

ALTER TABLE account_profiles DROP INDEX uq_account_profiles_school_student;

ALTER TABLE account_profiles
    ADD CONSTRAINT uq_account_profiles_school_student UNIQUE (school_id, student_number);

ALTER TABLE account_profiles
    MODIFY school_name VARCHAR(100) NULL COMMENT 'Deprecated legacy school string; use school_id';

CREATE INDEX idx_account_profiles_school_id ON account_profiles (school_id);

ALTER TABLE crews
    ADD COLUMN affiliated_school_id BIGINT NULL AFTER university_name,
    ADD CONSTRAINT fk_crews_affiliated_school FOREIGN KEY (affiliated_school_id) REFERENCES schools (id);

ALTER TABLE crews DROP INDEX uq_crews_university_name;

ALTER TABLE crews
    MODIFY university_name VARCHAR(100) NULL COMMENT 'Deprecated legacy crew school string; use affiliated_school_id';

ALTER TABLE crews
    ADD CONSTRAINT uq_crews_affiliated_school_name UNIQUE (affiliated_school_id, name);

CREATE INDEX idx_crews_affiliated_school ON crews (affiliated_school_id);
