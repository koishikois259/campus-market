CREATE ALIAS IF NOT EXISTS UTC_TIMESTAMP
    FOR "cn.campusmarket.demo.desktop.DesktopSqlFunctions.utcTimestamp";

CREATE TABLE market_user (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    email VARCHAR(254) NOT NULL,
    email_verified_at TIMESTAMP(6) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT uq_market_user_email UNIQUE (email)
);

CREATE TABLE email_verification_history (
    email VARCHAR(254) NOT NULL PRIMARY KEY,
    last_sent_at_utc TIMESTAMP(6),
    code_mac VARBINARY(32),
    failed_attempts INT NOT NULL DEFAULT 0,
    verified BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE TABLE market_user_role (
    user_id BIGINT NOT NULL,
    role_name VARCHAR(24) NOT NULL,
    PRIMARY KEY (user_id, role_name),
    CONSTRAINT fk_market_user_role_user
        FOREIGN KEY (user_id) REFERENCES market_user (id) ON DELETE CASCADE,
    CONSTRAINT ck_market_user_role_name
        CHECK (role_name IN ('DELIVERY_AGENT', 'ADMIN'))
);

CREATE TABLE market_product (
    id CHAR(36) NOT NULL PRIMARY KEY,
    seller_id BIGINT NOT NULL,
    version BIGINT NOT NULL,
    status VARCHAR(24) NOT NULL,
    title VARCHAR(100),
    description VARCHAR(2000),
    category VARCHAR(60),
    item_condition VARCHAR(20),
    wear_notes VARCHAR(500),
    images TEXT NOT NULL,
    available_quantity INT,
    active_trade_count INT NOT NULL DEFAULT 0,
    relist_remaining_limit INT,
    reservations_restricted BOOLEAN NOT NULL DEFAULT FALSE,
    trade_type VARCHAR(12),
    unit_price DECIMAL(12, 2),
    after_sale VARCHAR(16),
    confirmation_mode VARCHAR(16),
    acceptance_mode VARCHAR(16) NOT NULL DEFAULT 'REQUIRED',
    payment_methods TEXT NOT NULL,
    delivery_methods TEXT NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT fk_product_seller FOREIGN KEY (seller_id) REFERENCES market_user (id),
    CONSTRAINT ck_product_stock CHECK (available_quantity >= 0 AND active_trade_count >= 0),
    CONSTRAINT ck_product_relist_limit
        CHECK (relist_remaining_limit IS NULL
            OR (relist_remaining_limit >= 0 AND available_quantity <= relist_remaining_limit)),
    CONSTRAINT ck_market_product_acceptance CHECK (
        acceptance_mode = 'REQUIRED'
        OR (acceptance_mode = 'SKIPPED'
            AND confirmation_mode IS NOT NULL AND confirmation_mode = 'SKIPPED')
    )
);

CREATE INDEX ix_product_status_created ON market_product (status, created_at DESC, id DESC);
CREATE INDEX ix_product_seller_status ON market_product (seller_id, status, created_at DESC, id DESC);
CREATE INDEX ix_product_status_cat_price ON market_product (status, category, unit_price);

CREATE TABLE market_product_review (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    product_id CHAR(36) NOT NULL,
    reviewed_version BIGINT NOT NULL,
    reviewer_id BIGINT NOT NULL,
    outcome VARCHAR(12) NOT NULL,
    reason VARCHAR(500),
    reviewed_at_utc TIMESTAMP(6) NOT NULL,
    CONSTRAINT fk_review_product FOREIGN KEY (product_id) REFERENCES market_product (id),
    CONSTRAINT fk_review_admin FOREIGN KEY (reviewer_id) REFERENCES market_user (id),
    CONSTRAINT uq_product_review_version UNIQUE (product_id, reviewed_version)
);

CREATE TABLE market_order (
    id CHAR(36) PRIMARY KEY,
    product_id CHAR(36) NOT NULL,
    buyer_id BIGINT NOT NULL,
    seller_id BIGINT NOT NULL,
    request_id CHAR(36) NOT NULL,
    reserved_at_utc TIMESTAMP(6) NOT NULL,
    snapshot TEXT NOT NULL,
    progress TEXT NOT NULL,
    status VARCHAR(24) NOT NULL,
    deadline_utc TIMESTAMP(6),
    CONSTRAINT fk_order_product FOREIGN KEY (product_id) REFERENCES market_product (id),
    CONSTRAINT fk_order_buyer FOREIGN KEY (buyer_id) REFERENCES market_user (id),
    CONSTRAINT fk_order_seller FOREIGN KEY (seller_id) REFERENCES market_user (id),
    CONSTRAINT uq_reservation_request UNIQUE (buyer_id, request_id)
);

CREATE INDEX ix_order_seller ON market_order (seller_id, reserved_at_utc);
CREATE INDEX ix_order_buyer ON market_order (buyer_id, reserved_at_utc);
CREATE INDEX ix_order_deadline ON market_order (deadline_utc);

CREATE TABLE order_cancellation (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_id CHAR(36) NOT NULL,
    requester BIGINT NOT NULL,
    reason VARCHAR(500) NOT NULL,
    requested_at_utc TIMESTAMP(6) NOT NULL,
    responder BIGINT,
    decision VARCHAR(16) NOT NULL,
    answered_at_utc TIMESTAMP(6),
    CONSTRAINT fk_cancellation_order FOREIGN KEY (order_id) REFERENCES market_order (id)
);

CREATE INDEX ix_cancellation_order ON order_cancellation (order_id, id);

CREATE TABLE order_payment (
    order_id CHAR(36) PRIMARY KEY,
    amount DECIMAL(22, 2) NOT NULL,
    captured_at_utc TIMESTAMP(6),
    capture_state VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    refund_state VARCHAR(16) NOT NULL DEFAULT 'NONE',
    settlement_state VARCHAR(16) NOT NULL DEFAULT 'NONE',
    refund_reason VARCHAR(500),
    last_failure VARCHAR(100),
    CONSTRAINT fk_payment_order FOREIGN KEY (order_id) REFERENCES market_order (id),
    CONSTRAINT ck_payment_amount CHECK (amount > 0)
);

CREATE TABLE simulated_fund_effect (
    order_id CHAR(36) NOT NULL,
    operation VARCHAR(16) NOT NULL,
    amount DECIMAL(22, 2) NOT NULL,
    occurred_at_utc TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (order_id, operation),
    CONSTRAINT fk_effect_payment FOREIGN KEY (order_id) REFERENCES order_payment (order_id)
);

CREATE TABLE delivery_task (
    order_id CHAR(36) PRIMARY KEY,
    assignee BIGINT NOT NULL,
    assigned_by BIGINT NOT NULL,
    assigned_at_utc TIMESTAMP(6) NOT NULL,
    picked_at_utc TIMESTAMP(6),
    handed_at_utc TIMESTAMP(6),
    status VARCHAR(16) NOT NULL,
    CONSTRAINT fk_delivery_order FOREIGN KEY (order_id) REFERENCES market_order (id),
    CONSTRAINT fk_delivery_assignee FOREIGN KEY (assignee) REFERENCES market_user (id),
    CONSTRAINT fk_delivery_admin FOREIGN KEY (assigned_by) REFERENCES market_user (id)
);

CREATE INDEX ix_delivery_assignee ON delivery_task (assignee, assigned_at_utc);

CREATE TABLE delivery_issue (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_id CHAR(36) NOT NULL,
    reported_by BIGINT NOT NULL,
    reason VARCHAR(500) NOT NULL,
    reported_at_utc TIMESTAMP(6) NOT NULL,
    goods_state VARCHAR(20) NOT NULL,
    verified_by BIGINT,
    verification_note VARCHAR(500),
    verified_at_utc TIMESTAMP(6),
    buyer_agreed_at_utc TIMESTAMP(6),
    seller_agreed_at_utc TIMESTAMP(6),
    resolution VARCHAR(16) NOT NULL DEFAULT 'OPEN',
    resolved_at_utc TIMESTAMP(6),
    resolved_by BIGINT,
    resolution_note VARCHAR(500),
    CONSTRAINT fk_delivery_issue_order FOREIGN KEY (order_id) REFERENCES market_order (id)
);

CREATE INDEX ix_issue_order ON delivery_issue (order_id, id);

CREATE TABLE after_sale_request (
    id CHAR(36) NOT NULL PRIMARY KEY,
    order_id CHAR(36) NOT NULL,
    submission_id CHAR(36) NOT NULL,
    quantity INT NOT NULL,
    amount DECIMAL(22, 2) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    submitted_at_utc TIMESTAMP(6) NOT NULL,
    status VARCHAR(24) NOT NULL,
    refunded_at_utc TIMESTAMP(6),
    refund_failure VARCHAR(100),
    relist_product_id CHAR(36),
    reply_reminded_at_utc TIMESTAMP(6),
    CONSTRAINT fk_after_sale_order FOREIGN KEY (order_id) REFERENCES market_order (id),
    CONSTRAINT fk_after_sale_relist FOREIGN KEY (relist_product_id) REFERENCES market_product (id),
    CONSTRAINT uq_after_sale_submission UNIQUE (order_id, submission_id),
    CONSTRAINT uq_after_sale_order_id UNIQUE (order_id, id),
    CONSTRAINT ck_after_sale_quantity CHECK (quantity > 0 AND amount > 0)
);

CREATE INDEX ix_after_sale_reply ON after_sale_request (status, submitted_at_utc);

CREATE TABLE after_sale_activity (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    request_id CHAR(36) NOT NULL,
    actor_id BIGINT,
    action VARCHAR(32) NOT NULL,
    note VARCHAR(500),
    occurred_at_utc TIMESTAMP(6) NOT NULL,
    CONSTRAINT fk_activity_request FOREIGN KEY (request_id) REFERENCES after_sale_request (id),
    CONSTRAINT fk_activity_actor FOREIGN KEY (actor_id) REFERENCES market_user (id)
);

CREATE INDEX ix_after_sale_activity ON after_sale_activity (request_id, id);

CREATE TABLE simulated_return_fund_effect (
    order_id CHAR(36) NOT NULL,
    request_id CHAR(36) NOT NULL,
    operation VARCHAR(16) NOT NULL,
    amount DECIMAL(22, 2) NOT NULL,
    occurred_at_utc TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (order_id, request_id, operation),
    CONSTRAINT fk_return_funds_payment FOREIGN KEY (order_id) REFERENCES order_payment (order_id),
    CONSTRAINT fk_return_funds_request FOREIGN KEY (order_id, request_id)
        REFERENCES after_sale_request (order_id, id),
    CONSTRAINT ck_return_funds_amount CHECK (amount > 0),
    CONSTRAINT ck_return_funds_operation CHECK (operation IN ('REFUND', 'SELLER_RETURN'))
);

CREATE TABLE market_report (
    id CHAR(36) NOT NULL PRIMARY KEY,
    reporter_id BIGINT NOT NULL,
    product_id CHAR(36),
    order_id CHAR(36),
    category VARCHAR(32) NOT NULL,
    description VARCHAR(500) NOT NULL,
    evidence TEXT NOT NULL,
    submitted_at_utc TIMESTAMP(6) NOT NULL,
    reviewed_by BIGINT,
    reviewed_at_utc TIMESTAMP(6),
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
    )
);

CREATE INDEX ix_report_pending ON market_report (reviewed_at_utc, submitted_at_utc, id);
CREATE INDEX ix_report_reporter ON market_report (reporter_id, submitted_at_utc, id);

CREATE TABLE account_restriction (
    id CHAR(36) NOT NULL PRIMARY KEY,
    user_id BIGINT NOT NULL,
    imposed_by BIGINT NOT NULL,
    imposed_at_utc TIMESTAMP(6) NOT NULL,
    ends_at_utc TIMESTAMP(6) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    ended_by BIGINT,
    ended_at_utc TIMESTAMP(6),
    end_reason VARCHAR(500),
    CONSTRAINT fk_restriction_user FOREIGN KEY (user_id) REFERENCES market_user (id),
    CONSTRAINT fk_restriction_admin FOREIGN KEY (imposed_by) REFERENCES market_user (id),
    CONSTRAINT fk_restriction_ended_by FOREIGN KEY (ended_by) REFERENCES market_user (id),
    CONSTRAINT ck_restriction_period CHECK (ends_at_utc > imposed_at_utc)
);

CREATE INDEX ix_restriction_active ON account_restriction (user_id, ended_at_utc, ends_at_utc);

CREATE TABLE operation_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    occurred_at_utc TIMESTAMP(6) NOT NULL,
    actor_id BIGINT,
    action VARCHAR(48) NOT NULL,
    subject_type VARCHAR(24) NOT NULL,
    subject_id VARCHAR(36),
    order_id CHAR(36),
    result VARCHAR(16) NOT NULL,
    reason VARCHAR(500),
    business_result BOOLEAN NOT NULL
);

CREATE INDEX ix_log_time ON operation_log (occurred_at_utc, id);
CREATE INDEX ix_log_actor ON operation_log (actor_id, occurred_at_utc, id);
CREATE INDEX ix_log_action ON operation_log (action, occurred_at_utc, id);
CREATE INDEX ix_log_order ON operation_log (order_id, occurred_at_utc, id);
