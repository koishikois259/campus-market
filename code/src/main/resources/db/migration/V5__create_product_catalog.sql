CREATE TABLE market_product (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    seller_id BIGINT NOT NULL,
    version BIGINT NOT NULL,
    status VARCHAR(24) NOT NULL,
    title VARCHAR(100),
    description VARCHAR(2000),
    category VARCHAR(60),
    item_condition VARCHAR(20),
    wear_notes VARCHAR(500),
    images JSON NOT NULL,
    available_quantity INT,
    active_trade_count INT NOT NULL DEFAULT 0,
    trade_type VARCHAR(12),
    unit_price DECIMAL(12, 2),
    after_sale VARCHAR(16),
    confirmation_mode VARCHAR(16),
    payment_methods JSON NOT NULL,
    delivery_methods JSON NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT fk_product_seller FOREIGN KEY (seller_id) REFERENCES market_user (id),
    CONSTRAINT ck_product_stock CHECK (available_quantity >= 0 AND active_trade_count >= 0),
    INDEX ix_product_status_created (status, created_at DESC, id DESC),
    INDEX ix_product_seller_status_created (seller_id, status, created_at DESC, id DESC),
    INDEX ix_product_status_category_price (status, category, unit_price)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_ci;

CREATE TABLE market_product_review (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    product_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    reviewed_version BIGINT NOT NULL,
    reviewer_id BIGINT NOT NULL,
    outcome VARCHAR(12) NOT NULL,
    reason VARCHAR(500),
    reviewed_at_utc DATETIME(6) NOT NULL,
    CONSTRAINT fk_review_product FOREIGN KEY (product_id) REFERENCES market_product (id),
    CONSTRAINT fk_review_admin FOREIGN KEY (reviewer_id) REFERENCES market_user (id),
    CONSTRAINT uq_product_review_version UNIQUE (product_id, reviewed_version)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_ci;
