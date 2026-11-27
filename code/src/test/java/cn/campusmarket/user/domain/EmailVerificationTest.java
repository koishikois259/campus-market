package cn.campusmarket.user.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.campusmarket.user.domain.EmailVerification.Result;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class EmailVerificationTest {
    private static final Instant ISSUED_AT = Instant.parse("2026-11-09T08:00:00Z");

    private final EmailVerification verification = new EmailVerification(ISSUED_AT);

    @Test
    void allowsResendAtExactlySixtySeconds() {
        assertFalse(verification.canResendAt(ISSUED_AT.plusMillis(59_999)));
        assertTrue(verification.canResendAt(ISSUED_AT.plusSeconds(60)));
    }

    @Test
    void acceptsCorrectCodeJustBeforeFiveMinutes() {
        assertEquals(
                Result.VERIFIED, verification.recordAttempt(ISSUED_AT.plusMillis(299_999), true));
    }

    @Test
    void rejectsCorrectCodeAtExactlyFiveMinutes() {
        assertEquals(Result.EXPIRED, verification.recordAttempt(ISSUED_AT.plusSeconds(300), true));
    }

    @Test
    void invalidatesCodeOnFifthWrongAttempt() {
        for (int attempt = 1; attempt <= 4; attempt++) {
            assertEquals(
                    Result.WRONG_CODE,
                    verification.recordAttempt(ISSUED_AT.plusSeconds(attempt), false));
        }
        assertEquals(
                Result.ATTEMPTS_EXHAUSTED,
                verification.recordAttempt(ISSUED_AT.plusSeconds(5), false));
        assertEquals(
                Result.ATTEMPTS_EXHAUSTED,
                verification.recordAttempt(ISSUED_AT.plusSeconds(6), true));
    }

    @Test
    void permitsCorrectFifthAttemptAndPreventsReuse() {
        for (int attempt = 1; attempt <= 4; attempt++) {
            verification.recordAttempt(ISSUED_AT.plusSeconds(attempt), false);
        }
        assertEquals(Result.VERIFIED, verification.recordAttempt(ISSUED_AT.plusSeconds(5), true));
        assertEquals(
                Result.ALREADY_VERIFIED,
                verification.recordAttempt(ISSUED_AT.plusSeconds(6), true));
    }
}
