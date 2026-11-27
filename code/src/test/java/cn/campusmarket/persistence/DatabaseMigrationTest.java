package cn.campusmarket.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import cn.campusmarket.CampusMarketApplication;
import cn.campusmarket.user.application.EmailCodeIssuer;
import cn.campusmarket.user.infrastructure.JdbcEmailVerificationHistory;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

@EnabledIfEnvironmentVariable(
        named = "CAMPUS_MARKET_TEST_DB_URL",
        matches = "jdbc:mysql://(?:localhost|127\\.0\\.0\\.1):[0-9]+/campus_market_test")
class DatabaseMigrationTest {
    private static final String INSERT_USER =
            "INSERT INTO market_user (email, email_verified_at) VALUES (?, CURRENT_TIMESTAMP)";
    private static final String FIND_USER_ID = "SELECT id FROM market_user WHERE email = ?";
    private static final String DELETE_USER = "DELETE FROM market_user WHERE email = ?";
    private static final String DELETE_VERIFICATION_HISTORY =
            "DELETE FROM email_verification_history WHERE email = ?";
    private static final String SEED_VERIFICATION_HISTORY =
            "INSERT INTO email_verification_history (email, last_sent_at_utc) VALUES (?, ?)";
    private static final String UPDATE_VERIFICATION_HISTORY =
            "UPDATE email_verification_history SET last_sent_at_utc = ? WHERE email = ?";

    @Test
    void migratesDatabaseAndKeepsUserAfterRestart() {
        String email = UUID.randomUUID() + "@example.edu";
        String databaseUrl = System.getenv("CAMPUS_MARKET_TEST_DB_URL");
        Long userId;

        try (var app = startApplication(databaseUrl)) {
            JdbcTemplate jdbc = app.getBean(JdbcTemplate.class);
            assertEquals(1, jdbc.update(INSERT_USER, email));
            userId = jdbc.queryForObject(FIND_USER_ID, Long.class, email);
            assertNotNull(userId);
            assertThrows(
                    DuplicateKeyException.class,
                    () -> jdbc.update(INSERT_USER, email.toUpperCase(Locale.ROOT)));
        }

        try (var restarted = startApplication(databaseUrl)) {
            JdbcTemplate jdbc = restarted.getBean(JdbcTemplate.class);
            try {
                assertEquals(userId, jdbc.queryForObject(FIND_USER_ID, Long.class, email));
            } finally {
                jdbc.update(DELETE_USER, email);
            }
        }
    }

    @Test
    void keepsLatestSendAcrossRestartAndUsesItToRejectResend() {
        String email = UUID.randomUUID() + "@example.edu";
        String databaseUrl = System.getenv("CAMPUS_MARKET_TEST_DB_URL");
        Instant latestSend = Instant.parse("2025-01-02T03:04:05.123456Z");

        try (var app = startApplication(databaseUrl)) {
            var history = app.getBean(JdbcEmailVerificationHistory.class);
            assertEquals(Optional.empty(), history.findLastSentAt(email));
            app.getBean(JdbcTemplate.class)
                    .update(
                            SEED_VERIFICATION_HISTORY,
                            email,
                            LocalDateTime.ofInstant(latestSend, ZoneOffset.UTC));
        }

        try (var restarted = startApplication(databaseUrl)) {
            var history = restarted.getBean(JdbcEmailVerificationHistory.class);
            var issuer = restarted.getBean(EmailCodeIssuer.class);
            try {
                assertEquals(Optional.of(latestSend), history.findLastSentAt(email));
                assertEquals(email, issuer.prepare(email).email());
                assertEquals(Optional.of(latestSend), history.findLastSentAt(email));

                restarted
                        .getBean(JdbcTemplate.class)
                        .update(
                                UPDATE_VERIFICATION_HISTORY,
                                LocalDateTime.now(ZoneOffset.UTC),
                                email);
                String mixedCaseEmail = " " + email.toUpperCase(Locale.ROOT) + " ";
                assertThrows(IllegalStateException.class, () -> issuer.prepare(mixedCaseEmail));
            } finally {
                restarted.getBean(JdbcTemplate.class).update(DELETE_VERIFICATION_HISTORY, email);
            }
        }
    }

    private ConfigurableApplicationContext startApplication(String databaseUrl) {
        return new SpringApplicationBuilder(CampusMarketApplication.class)
                .web(WebApplicationType.NONE)
                .run(
                        "--spring.datasource.url=" + databaseUrl,
                        "--spring.datasource.username=${CAMPUS_MARKET_TEST_DB_USER}",
                        "--spring.datasource.password=${CAMPUS_MARKET_TEST_DB_PASSWORD}",
                        "--campus.market.school.email.domains=example.edu");
    }
}
