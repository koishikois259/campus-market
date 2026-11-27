ALTER TABLE email_verification_history
    MODIFY last_sent_at_utc DATETIME(6) NULL,
    ADD COLUMN code_mac BINARY(32) NULL,
    ADD COLUMN failed_attempts TINYINT UNSIGNED NOT NULL DEFAULT 0,
    ADD COLUMN verified BOOLEAN NOT NULL DEFAULT FALSE;
