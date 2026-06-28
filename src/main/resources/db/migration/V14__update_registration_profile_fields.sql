ALTER TABLE account_profiles
    DROP COLUMN birth_date,
    ADD COLUMN email VARCHAR(150) NULL AFTER display_name,
    ADD COLUMN school_email VARCHAR(150) NULL AFTER student_number,
    MODIFY COLUMN gender VARCHAR(10) NOT NULL;
