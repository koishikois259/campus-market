CREATE TABLE market_order (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    product_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    buyer_id BIGINT NOT NULL,
    seller_id BIGINT NOT NULL,
    request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    reserved_at_utc DATETIME(6) NOT NULL,
    snapshot JSON NOT NULL,
    progress JSON NOT NULL,
    status VARCHAR(24) NOT NULL,
    deadline_utc DATETIME(6),
    CONSTRAINT fk_order_product FOREIGN KEY (product_id) REFERENCES market_product (id),
    CONSTRAINT fk_order_buyer FOREIGN KEY (buyer_id) REFERENCES market_user (id),
    CONSTRAINT fk_order_seller FOREIGN KEY (seller_id) REFERENCES market_user (id),
    CONSTRAINT uq_reservation_request UNIQUE (buyer_id, request_id),
    INDEX ix_order_seller (seller_id, reserved_at_utc),
    INDEX ix_order_buyer (buyer_id, reserved_at_utc),
    INDEX ix_order_deadline (deadline_utc)
) ENGINE=InnoDB;
