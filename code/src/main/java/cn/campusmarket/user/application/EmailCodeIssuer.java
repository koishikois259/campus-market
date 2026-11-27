package cn.campusmarket.user.application;

import cn.campusmarket.user.domain.EmailVerification;
import cn.campusmarket.user.domain.SchoolEmailPolicy;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/** Prepares a verification code after checking the recipient and resend interval. */
public final class EmailCodeIssuer {
    private static final int CODE_SPACE = 1_000_000;

    private final SchoolEmailPolicy emailPolicy;
    private final LatestVerificationLookup lookup;
    private final Clock clock;
    private final SecureRandom random;

    public EmailCodeIssuer(
            SchoolEmailPolicy emailPolicy,
            LatestVerificationLookup lookup,
            Clock clock,
            SecureRandom random) {
        this.emailPolicy = Objects.requireNonNull(emailPolicy, "School email policy is required");
        this.lookup = Objects.requireNonNull(lookup, "Verification history lookup is required");
        this.clock = Objects.requireNonNull(clock, "Clock is required");
        this.random = Objects.requireNonNull(random, "Secure random source is required");
    }

    /**
     * Looks up the most recent verification for the normalized email before generating a code. The
     * caller must coordinate this operation with recording and sending the new code.
     */
    public PreparedEmailCode prepare(String rawEmail) {
        String email = normalizeRecipient(rawEmail);
        return prepareForRecipient(email, lookup.findLastSentAt(email));
    }

    String normalizeRecipient(String rawEmail) {
        return emailPolicy.normalizeAndValidate(rawEmail);
    }

    PreparedEmailCode prepareForRecipient(String email, Optional<Instant> lastSentAt) {
        Instant now = clock.instant();
        if (lastSentAt.isPresent() && !new EmailVerification(lastSentAt.get()).canResendAt(now)) {
            throw new IllegalStateException("Verification code was sent less than 60 seconds ago");
        }
        String code = String.format(Locale.ROOT, "%06d", random.nextInt(CODE_SPACE));
        return new PreparedEmailCode(email, code, now);
    }

    @FunctionalInterface
    public interface LatestVerificationLookup {
        Optional<Instant> findLastSentAt(String normalizedEmail);
    }

    /** Internal delivery data; do not use it as an HTTP response or persistent record. */
    public record PreparedEmailCode(String email, String code, Instant preparedAt) {
        @Override
        public String toString() {
            return "PreparedEmailCode[preparedAt=" + preparedAt + "]";
        }
    }
}
