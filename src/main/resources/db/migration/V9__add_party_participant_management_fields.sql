ALTER TABLE party_participants
    ADD COLUMN payment_status VARCHAR(20) NULL AFTER status,
    ADD COLUMN manager_memo VARCHAR(1000) NULL AFTER payment_status,
    ADD CONSTRAINT chk_party_participants_payment_status
        CHECK (payment_status IS NULL OR payment_status IN ('UNPAID', 'PAID'));
