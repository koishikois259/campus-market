package cn.campusmarket.user.application;

import cn.campusmarket.user.application.EmailCodeIssuer.LatestVerificationLookup;
import cn.campusmarket.user.domain.EmailVerification;
import java.time.Instant;
import java.util.Optional;

/**
 * Persistence operations for one current email challenge. Locking methods require a transaction.
 */
public interface EmailVerificationStore extends LatestVerificationLookup {
    Optional<Instant> lockAndFindLastSentAt(String normalizedEmail);

    Optional<StoredChallenge> findChallengeForUpdate(String normalizedEmail);

    void saveChallenge(String normalizedEmail, Instant sentAt, byte[] codeMac);

    void saveAttempt(String normalizedEmail, EmailVerification state);

    record StoredChallenge(EmailVerification state, byte[] codeMac) {}
}
