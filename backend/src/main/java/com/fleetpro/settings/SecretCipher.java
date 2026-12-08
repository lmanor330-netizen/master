package com.fleetpro.settings;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * AES-256-GCM encryption for secrets stored in the database (the Traccar password).
 * The key is derived (SHA-256) from {@code FLEETPRO_ENCRYPTION_KEY}, which must be at least
 * {@value #MIN_KEY_LENGTH} characters, e.g. {@code openssl rand -base64 32}. Without it, secrets
 * cannot be saved from the UI and the Traccar environment variables are used instead.
 */
@Component
public class SecretCipher {

    static final int MIN_KEY_LENGTH = 32;
    private static final Logger log = LoggerFactory.getLogger(SecretCipher.class);
    private static final String PREFIX = "v1:";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public SecretCipher(@Value("${fleetpro.encryption-key:}") String keyMaterial) {
        if (keyMaterial == null || keyMaterial.isBlank()) {
            key = null;
        } else if (keyMaterial.length() < MIN_KEY_LENGTH) {
            log.warn("FLEETPRO_ENCRYPTION_KEY is shorter than {} characters and is ignored.", MIN_KEY_LENGTH);
            key = null;
        } else {
            key = new SecretKeySpec(sha256(keyMaterial), "AES");
        }
    }

    public boolean isAvailable() {
        return key != null;
    }

    public String encrypt(String plaintext) {
        requireKey();
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(encrypted, 0, out, iv.length, encrypted.length);
            return PREFIX + Base64.getEncoder().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Encryption failed", e);
        }
    }

    /** @throws IllegalStateException if the key is missing, wrong or the value was tampered with */
    public String decrypt(String stored) {
        requireKey();
        if (stored == null || !stored.startsWith(PREFIX)) {
            throw new IllegalStateException("Unsupported encrypted value");
        }
        try {
            byte[] in = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, in, 0, IV_BYTES));
            return new String(cipher.doFinal(in, IV_BYTES, in.length - IV_BYTES), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            // Deliberately no cause: it adds nothing useful and must never carry key material.
            throw new IllegalStateException("Stored secret cannot be decrypted with the current key");
        }
    }

    private void requireKey() {
        if (key == null) {
            throw new IllegalStateException("FLEETPRO_ENCRYPTION_KEY is not configured");
        }
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
