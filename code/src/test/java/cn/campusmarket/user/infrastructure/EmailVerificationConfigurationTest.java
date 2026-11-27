package cn.campusmarket.user.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import cn.campusmarket.user.application.EmailCodeIssuer;
import cn.campusmarket.user.application.EmailCodeIssuer.LatestVerificationLookup;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

class EmailVerificationConfigurationTest {
    private static final String DOMAINS_VARIABLE = "CAMPUS_MARKET_SCHOOL_EMAIL_DOMAINS";

    @Test
    void readsCommaSeparatedDomainsFromEnvironment() {
        try (var context =
                contextWith(Map.of(DOMAINS_VARIABLE, "students.example.edu, STAFF.EXAMPLE.EDU "))) {
            context.refresh();
            EmailCodeIssuer issuer = context.getBean(EmailCodeIssuer.class);
            assertEquals(
                    "reader@staff.example.edu", issuer.prepare("Reader@STAFF.EXAMPLE.EDU").email());
            assertEquals(
                    "reader@students.example.edu",
                    issuer.prepare("reader@students.example.edu").email());
        }
    }

    @Test
    void omitsIssuerWhenDomainsAreNotConfigured() {
        try (var context = contextWith(Map.of())) {
            context.refresh();
            assertFalse(context.getBeanProvider(EmailCodeIssuer.class).iterator().hasNext());
        }
    }

    @Test
    void failsStartupWhenDomainConfigurationIsMalformed() {
        try (var context = contextWith(Map.of(DOMAINS_VARIABLE, "students.example.edu,"))) {
            assertThrows(BeanCreationException.class, context::refresh);
        }
    }

    private static AnnotationConfigApplicationContext contextWith(Map<String, Object> variables) {
        var context = new AnnotationConfigApplicationContext();
        var sources = context.getEnvironment().getPropertySources();
        sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        sources.replace(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(
                        StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, variables));
        context.register(EmailVerificationConfiguration.class);
        context.registerBean(LatestVerificationLookup.class, () -> email -> Optional.empty());
        return context;
    }
}
