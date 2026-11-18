package cn.campusmarket.user.domain;

import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Validates and normalizes addresses for the configured campus email domains. */
public final class SchoolEmailPolicy {
    private static final int MAX_EMAIL_LENGTH = 254;
    private static final int MAX_LOCAL_PART_LENGTH = 64;
    private static final int MAX_DOMAIN_LENGTH = 253;
    private static final String LOCAL_ATOM = "[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+";
    private static final String DOMAIN_LABEL = "[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?";
    private static final Pattern LOCAL_PART =
            Pattern.compile(LOCAL_ATOM + "(?:\\." + LOCAL_ATOM + ")*");
    private static final Pattern DOMAIN =
            Pattern.compile(DOMAIN_LABEL + "(?:\\." + DOMAIN_LABEL + ")+");

    private final Set<String> allowedDomains;

    public SchoolEmailPolicy(Set<String> allowedDomains) {
        Objects.requireNonNull(allowedDomains, "Allowed domains are required");
        if (allowedDomains.isEmpty()) {
            throw new IllegalArgumentException("At least one school email domain is required");
        }
        this.allowedDomains =
                allowedDomains.stream()
                        .map(SchoolEmailPolicy::normalizeConfiguredDomain)
                        .collect(Collectors.toUnmodifiableSet());
    }

    public String normalizeAndValidate(String rawEmail) {
        if (rawEmail == null) {
            throw new IllegalArgumentException("Email is required");
        }
        String email = rawEmail.strip();
        int separator = email.indexOf('@');
        if (email.length() > MAX_EMAIL_LENGTH
                || separator < 1
                || separator > MAX_LOCAL_PART_LENGTH) {
            throw new IllegalArgumentException("Invalid email address");
        }
        String localPart = email.substring(0, separator);
        String domain = email.substring(separator + 1);
        if (!LOCAL_PART.matcher(localPart).matches() || !isValidDomain(domain)) {
            throw new IllegalArgumentException("Invalid email address");
        }
        String normalizedDomain = domain.toLowerCase(Locale.ROOT);
        if (!allowedDomains.contains(normalizedDomain)) {
            throw new IllegalArgumentException("Email domain is not allowed");
        }
        return localPart.toLowerCase(Locale.ROOT) + "@" + normalizedDomain;
    }

    private static String normalizeConfiguredDomain(String rawDomain) {
        String domain = Objects.requireNonNull(rawDomain, "School domain is required").strip();
        if (!isValidDomain(domain)) {
            throw new IllegalArgumentException("Invalid school email domain");
        }
        return domain.toLowerCase(Locale.ROOT);
    }

    private static boolean isValidDomain(String domain) {
        return domain.length() <= MAX_DOMAIN_LENGTH && DOMAIN.matcher(domain).matches();
    }
}
