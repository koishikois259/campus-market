ALTER TABLE market_product ADD COLUMN reservations_restricted BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE market_report (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    reporter_id BIGINT NOT NULL,
    product_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin,
    order_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin,
    category VARCHAR(32) NOT NULL,
    description VARCHAR(500) NOT NULL,
    evidence JSON NOT NULL,
    submitted_at_utc DATETIME(6) NOT NULL,
    reviewed_by BIGINT,
    reviewed_at_utc DATETIME(6),
    decision VARCHAR(32),
    decision_reason VARCHAR(500),
    CONSTRAINT fk_report_reporter FOREIGN KEY (reporter_id) REFERENCES market_user (id),
    CONSTRAINT fk_report_product FOREIGN KEY (product_id) REFERENCES market_product (id),
    CONSTRAINT fk_report_order FOREIGN KEY (order_id) REFERENCES market_order (id),
    CONSTRAINT fk_report_reviewer FOREIGN KEY (reviewed_by) REFERENCES market_user (id),
    CONSTRAINT ck_report_target CHECK ((product_id IS NULL) <> (order_id IS NULL)),
    CONSTRAINT ck_report_review CHECK (
        (reviewed_by IS NULL AND reviewed_at_utc IS NULL
            AND decision IS NULL AND decision_reason IS NULL)
        OR (reviewed_by IS NOT NULL AND reviewed_at_utc IS NOT NULL
            AND decision IS NOT NULL AND decision_reason IS NOT NULL)
    ),
    INDEX ix_report_pending (reviewed_at_utc, submitted_at_utc, id),
    INDEX ix_report_reporter (reporter_id, submitted_at_utc, id)
) ENGINE=InnoDB;

CREATE TABLE account_restriction (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    user_id BIGINT NOT NULL,
    imposed_by BIGINT NOT NULL,
    imposed_at_utc DATETIME(6) NOT NULL,
    ends_at_utc DATETIME(6) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    ended_by BIGINT,
    ended_at_utc DATETIME(6),
    end_reason VARCHAR(500),
    CONSTRAINT fk_restriction_user FOREIGN KEY (user_id) REFERENCES market_user (id),
    CONSTRAINT fk_restriction_admin FOREIGN KEY (imposed_by) REFERENCES market_user (id),
    CONSTRAINT fk_restriction_ended_by FOREIGN KEY (ended_by) REFERENCES market_user (id),
    CONSTRAINT ck_restriction_period CHECK (ends_at_utc > imposed_at_utc),
    INDEX ix_restriction_active (user_id, ended_at_utc, ends_at_utc)
) ENGINE=InnoDB;

CREATE TABLE operation_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    occurred_at_utc DATETIME(6) NOT NULL,
    actor_id BIGINT,
    action VARCHAR(48) NOT NULL,
    subject_type VARCHAR(24) NOT NULL,
    subject_id VARCHAR(36) CHARACTER SET ascii COLLATE ascii_bin,
    order_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin,
    result VARCHAR(16) NOT NULL,
    reason VARCHAR(500),
    business_result BOOLEAN NOT NULL,
    INDEX ix_log_time (occurred_at_utc, id),
    INDEX ix_log_actor (actor_id, occurred_at_utc, id),
    INDEX ix_log_action (action, occurred_at_utc, id),
    INDEX ix_log_order (order_id, occurred_at_utc, id)
) ENGINE=InnoDB;

ALTER TABLE after_sale_request ADD COLUMN reply_reminded_at_utc DATETIME(6);
