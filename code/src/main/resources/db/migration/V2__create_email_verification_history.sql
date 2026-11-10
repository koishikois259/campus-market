CREATE TABLE email_verification_history (
    email VARCHAR(254) NOT NULL PRIMARY KEY,
    last_sent_at_utc DATETIME(6) NOT NULL
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_ci;
