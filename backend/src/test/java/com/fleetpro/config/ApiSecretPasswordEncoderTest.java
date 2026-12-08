package com.fleetpro.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ApiSecretPasswordEncoderTest {

    private final ApiSecretPasswordEncoder encoder = new ApiSecretPasswordEncoder();

    @Test
    void matchesOnlyTheOriginalSecret() {
        String encoded = encoder.encode("a-long-random-secret");

        assertThat(encoder.matches("a-long-random-secret", encoded)).isTrue();
        assertThat(encoder.matches("a-long-random-secreT", encoded)).isFalse();
        assertThat(encoder.matches("", encoded)).isFalse();
        assertThat(encoder.matches(null, encoded)).isFalse();
    }

    @Test
    void encodingIsSaltedAndNeverContainsTheSecret() {
        String first = encoder.encode("a-long-random-secret");
        String second = encoder.encode("a-long-random-secret");

        assertThat(first).isNotEqualTo(second).doesNotContain("a-long-random-secret");
        assertThat(encoder.matches("a-long-random-secret", second)).isTrue();
    }

    @Test
    void malformedEncodedValuesNeverMatch() {
        assertThat(encoder.matches("x", null)).isFalse();
        assertThat(encoder.matches("x", "")).isFalse();
        assertThat(encoder.matches("x", "no-separator")).isFalse();
        assertThat(encoder.matches("x", "zz$abc")).isFalse();
        assertThat(encoder.matches("x", "00$not base64!")).isFalse();
    }
}
