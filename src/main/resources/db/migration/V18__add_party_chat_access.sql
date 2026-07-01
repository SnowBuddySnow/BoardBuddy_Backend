ALTER TABLE party_events
    ADD COLUMN chat_url VARCHAR(1000),
    ADD COLUMN chat_passcode VARCHAR(100),
    ADD COLUMN chat_instructions VARCHAR(1000);
