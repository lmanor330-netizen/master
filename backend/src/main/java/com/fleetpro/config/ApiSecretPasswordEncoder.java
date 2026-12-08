package com.fleetpro.config;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Password encoder for the single API secret, which comes from an environment variable and
 * is only ever held in process memory.
 *
 * <p>HTTP Basic checks the password on <em>every</em> request. A deliberately slow hash such as
 * BCrypt costs tens to hundreds of milliseconds of CPU per request, which on a small instance
 * (for example Render's free tier with 0.1 CPU) slows every legitimate call and lets anyone burn
 * the whole CPU budget by sending random credentials. Slow hashing protects low-entropy passwords
 * in a leaked database; here there is no stored hash to leak and the secret should be long and
 * random, so a salted SHA-256 digest compared in constant time is sufficient.
 */
final class ApiSecretPasswordEncoder implements PasswordEncoder {

    private static final int SALT_BYTES = 16;
    private static final String SEPARATOR = "$";

    private final SecureRandom random = new SecureRandom();

    @Override
    public String encode(CharSequence rawPassword) {
        byte[] salt = new byte[SALT_BYTES];
        random.nextBytes(salt);
        return HexFormat.of().formatHex(salt) + SEPARATOR
                + Base64.getEncoder().encodeToString(digest(salt, rawPassword));
    }

    @Override
    public boolean matches(CharSequence rawPassword, String encodedPassword) {
        if (rawPassword == null || encodedPassword == null) {
            return false;
        }
        int sep = encodedPassword.indexOf(SEPARATOR);
        if (sep <= 0) {
            return false;
        }
        try {
            byte[] salt = HexFormat.of().parseHex(encodedPassword, 0, sep);
            byte[] expected = Base64.getDecoder().decode(encodedPassword.substring(sep + 1));
            return MessageDigest.isEqual(expected, digest(salt, rawPassword));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static byte[] digest(byte[] salt, CharSequence rawPassword) {
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            sha256.update(salt);
            sha256.update(rawPassword.toString().getBytes(StandardCharsets.UTF_8));
            return sha256.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
