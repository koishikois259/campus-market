package cn.campusmarket.user.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import cn.campusmarket.user.application.EmailCodeIssuer.LatestVerificationLookup;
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

    @Test
    void preparesSixDigitsAndLooksUpTheNormalizedEmail() {
        var issuer =
                issuerWith(
                        email -> {
                            assertEquals(EMAIL, email);
                            return Optional.empty();
                        });
        var prepared = issuer.prepare(" Reader@STUDENTS.EXAMPLE.EDU ");

        assertEquals(EMAIL, prepared.email());
        assertEquals("000042", prepared.code());
        assertEquals(NOW, prepared.preparedAt());
        assertFalse(prepared.toString().contains(prepared.code()));
    }

    @Test
    void rejectsOutsideDomainBeforeLookingUpVerification() {
        var issuer =
                issuerWith(
                        email -> {
                            throw new AssertionError("Invalid email reached the lookup");
                        });
        assertThrows(IllegalArgumentException.class, () -> issuer.prepare("reader@outside.edu"));
    }

    @Test
    void deniesResendBeforeSixtySeconds() {
        var issuer = issuerWith(email -> Optional.of(NOW.minusMillis(59_999)));
        assertThrows(IllegalStateException.class, () -> issuer.prepare(EMAIL));
    }

    @Test
    void preparesResendAtSixtySeconds() {
        var issuer = issuerWith(email -> Optional.of(NOW.minusSeconds(60)));
        assertEquals(NOW, issuer.prepare(EMAIL).preparedAt());
    }

    private static EmailCodeIssuer issuerWith(LatestVerificationLookup lookup) {
        return new EmailCodeIssuer(
                new SchoolEmailPolicy(Set.of("students.example.edu")),
                lookup,
                Clock.fixed(NOW, ZoneOffset.UTC),
                new FixedRandom());
    }

    private static final class FixedRandom extends SecureRandom {
        @Override
        public int nextInt(int bound) {
            assertEquals(1_000_000, bound);
            return 42;
        }
    }
}
