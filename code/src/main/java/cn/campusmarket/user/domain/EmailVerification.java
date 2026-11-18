package cn.campusmarket.user.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/** Owns the lifetime, retry limit, and single use of one issued email verification code. */
public final class EmailVerification {
    private static final Duration VALIDITY = Duration.ofMinutes(5);
    private static final Duration RESEND_INTERVAL = Duration.ofSeconds(60);
    private static final int MAX_FAILED_ATTEMPTS = 5;

    private final Instant issuedAt;
    private int failedAttempts;
    private boolean verified;

    public EmailVerification(Instant issuedAt) {
        this(issuedAt, 0, false);
    }

    private EmailVerification(Instant issuedAt, int failedAttempts, boolean verified) {
        this.issuedAt = Objects.requireNonNull(issuedAt, "Issue time is required");
        this.failedAttempts = failedAttempts;
        this.verified = verified;
    }

    /** Reconstitutes a challenge from its persisted state. */
    public static EmailVerification restore(
            Instant issuedAt, int failedAttempts, boolean verified) {
        if (failedAttempts < 0
                || failedAttempts > MAX_FAILED_ATTEMPTS
                || (verified && failedAttempts == MAX_FAILED_ATTEMPTS)) {
            throw new IllegalArgumentException("Invalid stored email verification state");
        }
        return new EmailVerification(issuedAt, failedAttempts, verified);
    }

    public int failedAttempts() {
        return failedAttempts;
    }

    public boolean isVerified() {
        return verified;
    }

    /** Determines whether enough time has passed since this code was sent. */
    public boolean canResendAt(Instant now) {
        return !now.isBefore(issuedAt.plus(RESEND_INTERVAL));
    }

    /** Applies the result of a server-side code comparison without holding the code itself. */
    public Result recordAttempt(Instant now, boolean codeMatches) {
        if (now.isBefore(issuedAt)) {
            throw new IllegalArgumentException("Verification cannot precede code issuance");
        }
        if (verified) {
            return Result.ALREADY_VERIFIED;
        }
        if (failedAttempts >= MAX_FAILED_ATTEMPTS) {
            return Result.ATTEMPTS_EXHAUSTED;
        }
        if (!now.isBefore(issuedAt.plus(VALIDITY))) {
            return Result.EXPIRED;
        }
        if (codeMatches) {
            verified = true;
            return Result.VERIFIED;
        }
        failedAttempts++;
        return failedAttempts == MAX_FAILED_ATTEMPTS
                ? Result.ATTEMPTS_EXHAUSTED
                : Result.WRONG_CODE;
    }

    public enum Result {
        VERIFIED,
        WRONG_CODE,
        ATTEMPTS_EXHAUSTED,
        EXPIRED,
        ALREADY_VERIFIED
    }
}
