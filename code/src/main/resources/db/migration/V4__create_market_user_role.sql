CREATE TABLE market_user_role (
    user_id BIGINT NOT NULL,
    role_name VARCHAR(24) NOT NULL,
    PRIMARY KEY (user_id, role_name),
    CONSTRAINT fk_market_user_role_user
        FOREIGN KEY (user_id) REFERENCES market_user (id) ON DELETE CASCADE,
    CONSTRAINT ck_market_user_role_name
        CHECK (role_name IN ('DELIVERY_AGENT', 'ADMIN'))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_cs;
