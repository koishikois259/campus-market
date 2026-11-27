package cn.campusmarket.user.infrastructure;

import cn.campusmarket.user.application.EmailVerificationStore;
import cn.campusmarket.user.domain.EmailVerification;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Stores the current challenge and uses its email primary key to serialize updates. */
@Repository
public class JdbcEmailVerificationHistory implements EmailVerificationStore {
    private static final String FIND_LAST_SEND =
            """
            SELECT last_sent_at_utc
            FROM email_verification_history
            WHERE email = ?
            """;
    private static final String ENSURE_LOCK_ROW =
            """
            INSERT INTO email_verification_history (email)
            VALUES (?)
            ON DUPLICATE KEY UPDATE email = email
            """;
    private static final String FIND_CHALLENGE_FOR_UPDATE =
            """
            SELECT last_sent_at_utc, code_mac, failed_attempts, verified
            FROM email_verification_history
            WHERE email = ?
            FOR UPDATE
            """;
    private static final String SAVE_CHALLENGE =
            """
            UPDATE email_verification_history
            SET last_sent_at_utc = ?, code_mac = ?, failed_attempts = 0, verified = FALSE
            WHERE email = ?
            """;
    private static final String SAVE_ATTEMPT =
            """
            UPDATE email_verification_history SET failed_attempts = ?, verified = ?
            WHERE email = ?
            """;

    private final JdbcTemplate jdbc;

    public JdbcEmailVerificationHistory(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Instant> findLastSentAt(String normalizedEmail) {
        return queryLastSentAt(FIND_LAST_SEND, normalizedEmail);
    }

    @Override
    public Optional<Instant> lockAndFindLastSentAt(String normalizedEmail) {
        jdbc.update(ENSURE_LOCK_ROW, normalizedEmail);
        return queryLastSentAt(FIND_LAST_SEND + "FOR UPDATE", normalizedEmail);
    }

    private Optional<Instant> queryLastSentAt(String sql, String normalizedEmail) {
        return jdbc.query(
                sql,
                rows -> {
                    if (!rows.next()) {
                        return Optional.empty();
                    }
                    var utc = rows.getObject("last_sent_at_utc", LocalDateTime.class);
                    return Optional.ofNullable(utc).map(time -> time.toInstant(ZoneOffset.UTC));
                },
                normalizedEmail);
    }

    @Override
    public Optional<StoredChallenge> findChallengeForUpdate(String normalizedEmail) {
        return jdbc.query(
                FIND_CHALLENGE_FOR_UPDATE,
                rows -> {
                    if (!rows.next()) {
                        return Optional.empty();
                    }
                    byte[] codeMac = rows.getBytes("code_mac");
                    if (codeMac == null) {
                        return Optional.empty();
                    }
                    var utc = rows.getObject("last_sent_at_utc", LocalDateTime.class);
                    var state =
                            EmailVerification.restore(
                                    utc.toInstant(ZoneOffset.UTC),
                                    rows.getInt("failed_attempts"),
                                    rows.getBoolean("verified"));
                    return Optional.of(new StoredChallenge(state, codeMac));
                },
                normalizedEmail);
    }

    @Override
    public void saveChallenge(String normalizedEmail, Instant sentAt, byte[] codeMac) {
        var utc = LocalDateTime.ofInstant(sentAt.truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
        jdbc.update(SAVE_CHALLENGE, utc, codeMac, normalizedEmail);
    }

    @Override
    public void saveAttempt(String normalizedEmail, EmailVerification state) {
        jdbc.update(SAVE_ATTEMPT, state.failedAttempts(), state.isVerified(), normalizedEmail);
    }
}
