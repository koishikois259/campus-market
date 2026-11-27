package cn.campusmarket.user.application;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Builds a keyed verification value so a database dump does not reveal six-digit codes. */
public final class HmacVerificationCode {
    private static final String ALGORITHM = "HmacSHA256";
    private final SecretKeySpec key;

    public HmacVerificationCode(byte[] secret) {
        if (secret.length < 32) {
            throw new IllegalArgumentException(
                    "Email verification key must contain at least 32 bytes");
        }
        key = new SecretKeySpec(secret, ALGORITHM);
    }

    byte[] sign(String normalizedEmail, String code) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            mac.update(normalizedEmail.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) 0);
            return mac.doFinal(code.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Could not compute email verification value", failure);
        }
    }

    boolean matches(String normalizedEmail, String code, byte[] expected) {
        return code != null
                && code.length() == 6
                && code.chars().allMatch(digit -> digit >= '0' && digit <= '9')
                && MessageDigest.isEqual(expected, sign(normalizedEmail, code));
    }
}
