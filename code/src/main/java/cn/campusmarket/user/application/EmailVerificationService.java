package cn.campusmarket.user.application;

import cn.campusmarket.user.domain.EmailVerification;
import java.time.Clock;
import java.util.Optional;
import org.springframework.transaction.annotation.Transactional;

/** Coordinates the send and verify use cases without exposing codes to the caller. */
public class EmailVerificationService {
    private final EmailCodeIssuer issuer;
    private final EmailVerificationStore store;
    private final EmailCodeSender sender;
    private final HmacVerificationCode codes;
    private final Clock clock;

    public EmailVerificationService(
            EmailCodeIssuer issuer,
            EmailVerificationStore store,
            EmailCodeSender sender,
            HmacVerificationCode codes,
            Clock clock) {
        this.issuer = issuer;
        this.store = store;
        this.sender = sender;
        this.codes = codes;
        this.clock = clock;
    }

    @Transactional
    public void requestCode(String rawEmail) {
        String email = issuer.normalizeRecipient(rawEmail);
        var lastSentAt = store.lockAndFindLastSentAt(email);
        var prepared = issuer.prepareForRecipient(email, lastSentAt);
        byte[] codeMac = codes.sign(email, prepared.code());

        sender.send(email, prepared.code());
        store.saveChallenge(email, clock.instant(), codeMac);
    }

    /** Returns empty when the email has no issued challenge. */
    @Transactional
    public Optional<EmailVerification.Result> verify(String rawEmail, String submittedCode) {
        return verifyWithinTransaction(rawEmail, submittedCode).result();
    }

    /** The caller keeps the challenge update and subsequent account write in one transaction. */
    VerificationAttempt verifyWithinTransaction(String rawEmail, String submittedCode) {
        String email = issuer.normalizeRecipient(rawEmail);
        var result =
                store.findChallengeForUpdate(email)
                        .map(
                                challenge -> {
                                    EmailVerification state = challenge.state();
                                    var outcome =
                                            state.recordAttempt(
                                                    clock.instant(),
                                                    codes.matches(
                                                            email,
                                                            submittedCode,
                                                            challenge.codeMac()));
                                    store.saveAttempt(email, state);
                                    return outcome;
                                });
        return new VerificationAttempt(email, result);
    }

    record VerificationAttempt(String email, Optional<EmailVerification.Result> result) {}
}
