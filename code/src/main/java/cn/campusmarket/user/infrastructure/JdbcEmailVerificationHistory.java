package cn.campusmarket.user.infrastructure;

import cn.campusmarket.user.application.EmailCodeIssuer.LatestVerificationLookup;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Stores the most recent successful send time for each normalized address. */
@Repository
public class JdbcEmailVerificationHistory implements LatestVerificationLookup {
  private static final String FIND_LAST_SEND = """
      SELECT last_sent_at_utc
      FROM email_verification_history
      WHERE email = ?
      """;
  private static final String RECORD_SEND = """
      INSERT INTO email_verification_history (email, last_sent_at_utc)
      VALUES (?, ?)
      ON DUPLICATE KEY UPDATE last_sent_at_utc = GREATEST(last_sent_at_utc, ?)
      """;

  private final JdbcTemplate jdbc;

  public JdbcEmailVerificationHistory(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<Instant> findLastSentAt(String normalizedEmail) {
    return jdbc.query(
        FIND_LAST_SEND,
        rows -> {
          if (!rows.next()) {
            return Optional.empty();
          }
          var utc = rows.getObject("last_sent_at_utc", LocalDateTime.class);
          return Optional.of(utc.toInstant(ZoneOffset.UTC));
        },
        normalizedEmail);
  }

  /** Records a successful send; an older timestamp cannot overwrite a newer one. */
  public void recordSent(String normalizedEmail, Instant sentAt) {
    var utc = LocalDateTime.ofInstant(sentAt.truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
    jdbc.update(RECORD_SEND, normalizedEmail, utc, utc);
  }
}
