package cn.campusmarket.user.application;

import cn.campusmarket.user.domain.EmailVerification;
import cn.campusmarket.user.domain.UserAccount;
import java.util.Optional;
import org.springframework.transaction.annotation.Transactional;

/** Proves email ownership before creating or returning an account. */
public class AccountSignInService {
    private final EmailVerificationService verification;
    private final UserAccountStore accounts;

    public AccountSignInService(EmailVerificationService verification, UserAccountStore accounts) {
        this.verification = verification;
        this.accounts = accounts;
    }

    @Transactional
    public SignInResult signInOrRegister(String rawEmail, String submittedCode) {
        var attempt = verification.verifyWithinTransaction(rawEmail, submittedCode);
        var account =
                attempt.result()
                        .filter(result -> result == EmailVerification.Result.VERIFIED)
                        .map(result -> accounts.findOrCreateVerifiedAccount(attempt.email()));
        return new SignInResult(attempt.result(), account);
    }

    public record SignInResult(
            Optional<EmailVerification.Result> verification, Optional<UserAccount> account) {}
}
