package com.fleetpro.auth;

import java.nio.charset.StandardCharsets;

import com.fleetpro.common.BadRequestException;

/** Password rules for user accounts. BCrypt only uses the first 72 bytes, so longer input is refused. */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 10;
    public static final int MAX_BYTES = 72;

    private PasswordPolicy() {
    }

    public static void check(String password) {
        if (password == null || password.length() < MIN_LENGTH) {
            throw new BadRequestException("Password must be at least " + MIN_LENGTH + " characters");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new BadRequestException("Password must be at most " + MAX_BYTES + " bytes");
        }
        if (password.isBlank()) {
            throw new BadRequestException("Password must not be blank");
        }
    }
}
