ALTER TABLE market_product
    ADD COLUMN relist_remaining_limit INT,
    ADD CONSTRAINT ck_product_relist_limit
        CHECK (relist_remaining_limit IS NULL OR
            (relist_remaining_limit >= 0 AND available_quantity <= relist_remaining_limit));

CREATE TABLE after_sale_request (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    order_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    submission_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    quantity INT NOT NULL,
    amount DECIMAL(22, 2) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    submitted_at_utc DATETIME(6) NOT NULL,
    status VARCHAR(24) NOT NULL,
    refunded_at_utc DATETIME(6),
    refund_failure VARCHAR(100),
    relist_product_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin,
    CONSTRAINT fk_after_sale_order FOREIGN KEY (order_id) REFERENCES market_order (id),
    CONSTRAINT fk_after_sale_relist FOREIGN KEY (relist_product_id) REFERENCES market_product (id),
    CONSTRAINT uq_after_sale_submission UNIQUE (order_id, submission_id),
    CONSTRAINT uq_after_sale_order_id UNIQUE (order_id, id),
    CONSTRAINT ck_after_sale_quantity CHECK (quantity > 0 AND amount > 0),
    INDEX ix_after_sale_reply (status, submitted_at_utc)
) ENGINE=InnoDB;

CREATE TABLE after_sale_activity (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    actor_id BIGINT,
    action VARCHAR(32) NOT NULL,
    note VARCHAR(500),
    occurred_at_utc DATETIME(6) NOT NULL,
    CONSTRAINT fk_activity_request FOREIGN KEY (request_id) REFERENCES after_sale_request (id),
    CONSTRAINT fk_activity_actor FOREIGN KEY (actor_id) REFERENCES market_user (id),
    INDEX ix_after_sale_activity (request_id, id)
) ENGINE=InnoDB;

CREATE TABLE simulated_return_fund_effect (
    order_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    operation VARCHAR(16) NOT NULL,
    amount DECIMAL(22, 2) NOT NULL,
    occurred_at_utc DATETIME(6) NOT NULL DEFAULT (UTC_TIMESTAMP(6)),
    PRIMARY KEY (order_id, request_id, operation),
    CONSTRAINT fk_return_funds_payment FOREIGN KEY (order_id) REFERENCES order_payment (order_id),
    CONSTRAINT fk_return_funds_request FOREIGN KEY (order_id, request_id)
        REFERENCES after_sale_request (order_id, id),
    CONSTRAINT ck_return_funds_amount CHECK (amount > 0),
    CONSTRAINT ck_return_funds_operation CHECK (operation IN ('REFUND', 'SELLER_RETURN'))
) ENGINE=InnoDB;
