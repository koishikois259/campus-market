CREATE TABLE order_payment (
    order_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    amount DECIMAL(22, 2) NOT NULL,
    captured_at_utc DATETIME(6),
    capture_state VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    refund_state VARCHAR(16) NOT NULL DEFAULT 'NONE',
    settlement_state VARCHAR(16) NOT NULL DEFAULT 'NONE',
    refund_reason VARCHAR(500),
    last_failure VARCHAR(100),
    CONSTRAINT fk_payment_order FOREIGN KEY (order_id) REFERENCES market_order (id),
    CONSTRAINT ck_payment_amount CHECK (amount > 0)
) ENGINE=InnoDB;

CREATE TABLE simulated_fund_effect (
    order_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    operation VARCHAR(16) NOT NULL,
    amount DECIMAL(22, 2) NOT NULL,
    occurred_at_utc DATETIME(6) NOT NULL DEFAULT (UTC_TIMESTAMP(6)),
    PRIMARY KEY (order_id, operation),
    CONSTRAINT fk_effect_payment FOREIGN KEY (order_id) REFERENCES order_payment (order_id)
) ENGINE=InnoDB;
