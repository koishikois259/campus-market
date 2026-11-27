CREATE TABLE order_cancellation (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    requester BIGINT NOT NULL,
    reason VARCHAR(500) NOT NULL,
    requested_at_utc DATETIME(6) NOT NULL,
    responder BIGINT,
    decision VARCHAR(16) NOT NULL,
    answered_at_utc DATETIME(6),
    CONSTRAINT fk_cancellation_order FOREIGN KEY (order_id) REFERENCES market_order (id),
    INDEX ix_cancellation_order (order_id, id)
) ENGINE=InnoDB;
