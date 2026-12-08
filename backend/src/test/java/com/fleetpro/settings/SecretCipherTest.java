package com.fleetpro.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class SecretCipherTest {

    private static final String KEY = "0123456789abcdef0123456789abcdef-test";

    @Test
    void roundTripsAndRandomisesCiphertext() {
        SecretCipher cipher = new SecretCipher(KEY);
        String a = cipher.encrypt("traccar-password");
        String b = cipher.encrypt("traccar-password");

        assertThat(a).startsWith("v1:").isNotEqualTo(b).doesNotContain("traccar-password");
        assertThat(cipher.decrypt(a)).isEqualTo("traccar-password");
        assertThat(cipher.decrypt(b)).isEqualTo("traccar-password");
    }

    @Test
    void wrongKeyOrTamperingIsDetectedWithoutLeakingDetails() {
        String stored = new SecretCipher(KEY).encrypt("traccar-password");
        SecretCipher other = new SecretCipher("another-key-another-key-another-key!!");

        assertThatThrownBy(() -> other.decrypt(stored))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Stored secret cannot be decrypted with the current key")
                .hasNoCause();
        String tampered = stored.substring(0, stored.length() - 4) + "AAAA";
        assertThatThrownBy(() -> new SecretCipher(KEY).decrypt(tampered)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void missingOrShortKeyDisablesEncryption() {
        assertThat(new SecretCipher("").isAvailable()).isFalse();
        assertThat(new SecretCipher("too-short").isAvailable()).isFalse();
        assertThatThrownBy(() -> new SecretCipher(null).encrypt("x"))
                .hasMessageContaining("FLEETPRO_ENCRYPTION_KEY");
    }
}
