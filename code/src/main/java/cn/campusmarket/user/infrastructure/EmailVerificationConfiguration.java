package cn.campusmarket.user.infrastructure;

import cn.campusmarket.user.application.AccountSignInService;
import cn.campusmarket.user.application.EmailCodeIssuer;
import cn.campusmarket.user.application.EmailCodeIssuer.LatestVerificationLookup;
import cn.campusmarket.user.application.EmailCodeSender;
import cn.campusmarket.user.application.EmailVerificationService;
import cn.campusmarket.user.application.EmailVerificationStore;
import cn.campusmarket.user.application.HmacVerificationCode;
import cn.campusmarket.user.application.UserAccountStore;
import cn.campusmarket.user.domain.SchoolEmailPolicy;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Connects the email domain configuration with the application use case. */
@Configuration(proxyBeanMethods = false)
public class EmailVerificationConfiguration {
    private static final String DOMAINS_PROPERTY = "campus.market.school.email.domains";
    private static final String KEY_PROPERTY = "campus.market.email.verification.key";

    @Bean
    Clock emailVerificationClock() {
        return Clock.tick(Clock.systemUTC(), Duration.ofNanos(1_000));
    }

    @Bean
    @ConditionalOnProperty(name = DOMAINS_PROPERTY)
    EmailCodeIssuer emailCodeIssuer(
            @Value("${" + DOMAINS_PROPERTY + "}") String configuredDomains,
            LatestVerificationLookup lookup,
            Clock clock) {
        Set<String> domains = new HashSet<>(Arrays.asList(configuredDomains.split(",", -1)));
        return new EmailCodeIssuer(
                new SchoolEmailPolicy(domains), lookup, clock, new SecureRandom());
    }

    @Bean
    @ConditionalOnProperty(name = {DOMAINS_PROPERTY, KEY_PROPERTY})
    EmailVerificationService emailVerificationService(
            EmailCodeIssuer issuer,
            EmailVerificationStore store,
            EmailCodeSender sender,
            Clock clock,
            @Value("${" + KEY_PROPERTY + "}") String configuredKey) {
        byte[] secret;
        try {
            secret = Base64.getDecoder().decode(configuredKey);
        } catch (IllegalArgumentException failure) {
            throw new IllegalArgumentException("Email verification key must be Base64");
        }
        return new EmailVerificationService(
                issuer, store, sender, new HmacVerificationCode(secret), clock);
    }

    @Bean
    @ConditionalOnProperty(name = {DOMAINS_PROPERTY, KEY_PROPERTY})
    AccountSignInService accountSignInService(
            EmailVerificationService verification, UserAccountStore accounts) {
        return new AccountSignInService(verification, accounts);
    }
}
