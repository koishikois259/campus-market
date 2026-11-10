package cn.campusmarket.user.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import cn.campusmarket.user.domain.EmailVerification;
import cn.campusmarket.user.domain.SchoolEmailPolicy;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class EmailCodeIssuerTest {
  private static final Instant NOW = Instant.parse("2026-11-10T08:00:00Z");
  private static final String EMAIL = "reader@students.example.edu";
  private final EmailCodeIssuer issuer =
      new EmailCodeIssuer(
          new SchoolEmailPolicy(Set.of("students.example.edu")),
          Clock.fixed(NOW, ZoneOffset.UTC),
          new FixedRandom());

  @Test
  void preparesSixDigitsAndLooksUpTheNormalizedEmail() {
    var prepared =
        issuer.prepare(
            " Reader@STUDENTS.EXAMPLE.EDU ",
            email -> {
              assertEquals(EMAIL, email);
              return Optional.empty();
            });

    assertEquals(EMAIL, prepared.email());
    assertEquals("000042", prepared.code());
    assertEquals(NOW, prepared.preparedAt());
    assertFalse(prepared.toString().contains(prepared.code()));
  }

  @Test
  void rejectsOutsideDomainBeforeLookingUpVerification() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            issuer.prepare(
                "reader@outside.edu",
                email -> {
                  throw new AssertionError("Invalid email reached the lookup");
                }));
  }

  @Test
  void deniesResendBeforeSixtySeconds() {
    var previous = new EmailVerification(NOW.minusMillis(59_999));
    assertThrows(
        IllegalStateException.class, () -> issuer.prepare(EMAIL, email -> Optional.of(previous)));
  }

  @Test
  void preparesResendAtSixtySeconds() {
    var previous = new EmailVerification(NOW.minusSeconds(60));
    assertEquals(NOW, issuer.prepare(EMAIL, email -> Optional.of(previous)).preparedAt());
  }

  private static final class FixedRandom extends SecureRandom {
    @Override
    public int nextInt(int bound) {
      assertEquals(1_000_000, bound);
      return 42;
    }
  }
}
