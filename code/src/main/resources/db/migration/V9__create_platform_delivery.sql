CREATE TABLE delivery_task (
    order_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    assignee BIGINT NOT NULL,
    assigned_by BIGINT NOT NULL,
    assigned_at_utc DATETIME(6) NOT NULL,
    picked_at_utc DATETIME(6),
    handed_at_utc DATETIME(6),
    status VARCHAR(16) NOT NULL,
    CONSTRAINT fk_delivery_order FOREIGN KEY (order_id) REFERENCES market_order (id),
    CONSTRAINT fk_delivery_assignee FOREIGN KEY (assignee) REFERENCES market_user (id),
    CONSTRAINT fk_delivery_admin FOREIGN KEY (assigned_by) REFERENCES market_user (id),
    INDEX ix_delivery_assignee (assignee, assigned_at_utc)
) ENGINE=InnoDB;

CREATE TABLE delivery_issue (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    reported_by BIGINT NOT NULL,
    reason VARCHAR(500) NOT NULL,
    reported_at_utc DATETIME(6) NOT NULL,
    goods_state VARCHAR(20) NOT NULL,
    verified_by BIGINT,
    verification_note VARCHAR(500),
    verified_at_utc DATETIME(6),
    buyer_agreed_at_utc DATETIME(6),
    seller_agreed_at_utc DATETIME(6),
    resolution VARCHAR(16) NOT NULL DEFAULT 'OPEN',
    resolved_at_utc DATETIME(6),
    resolved_by BIGINT,
    resolution_note VARCHAR(500),
    CONSTRAINT fk_delivery_issue_order FOREIGN KEY (order_id) REFERENCES market_order (id),
    INDEX ix_issue_order (order_id, id)
) ENGINE=InnoDB;
