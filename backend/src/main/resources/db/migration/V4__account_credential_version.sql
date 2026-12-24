ALTER TABLE user_accounts
    ADD COLUMN credential_version BIGINT NOT NULL DEFAULT 0;
