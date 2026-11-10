package cn.campusmarket.user.infrastructure;

import cn.campusmarket.user.application.EmailCodeIssuer;
import cn.campusmarket.user.application.EmailCodeIssuer.LatestVerificationLookup;
import cn.campusmarket.user.domain.SchoolEmailPolicy;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Arrays;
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

  @Bean
  @ConditionalOnProperty(name = DOMAINS_PROPERTY)
  EmailCodeIssuer emailCodeIssuer(
      @Value("${" + DOMAINS_PROPERTY + "}") String configuredDomains,
      LatestVerificationLookup lookup) {
    Set<String> domains = new HashSet<>(Arrays.asList(configuredDomains.split(",", -1)));
    return new EmailCodeIssuer(
        new SchoolEmailPolicy(domains), lookup, Clock.systemUTC(), new SecureRandom());
  }
}
