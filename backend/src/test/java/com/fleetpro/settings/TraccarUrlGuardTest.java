package com.fleetpro.settings;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** GPS server URLs entered by organization administrators cannot reach internal infrastructure. */
class TraccarUrlGuardTest {

    private final TraccarUrlGuard guard = new TraccarUrlGuard(false);

    @ParameterizedTest
    @ValueSource(strings = {
            "http://127.0.0.1:8082", "http://localhost:8082", "http://LOCALHOST", "http://app.localhost",
            "http://169.254.169.254/latest/meta-data", "http://10.0.0.5:8082", "http://172.16.3.4", "http://192.168.1.10",
            "http://100.64.0.1", "http://0.0.0.0:8082", "http://[::1]:8082", "http://[fd00::1]", "http://[::ffff:127.0.0.1]",
            "http://metadata.google.internal", "http://printer.local", "ftp://gps.example.com",
            "file:///etc/passwd", "http://user:pass@8.8.8.8", "http://", "not a url"})
    void rejectsPrivateInternalAndMalformedUrls(String url) {
        assertThatThrownBy(() -> guard.check(url)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://8.8.8.8:8082", "https://1.1.1.1", "https://[2606:4700:4700::1111]:8082"})
    void acceptsPublicAddresses(String url) {
        assertThatCode(() -> guard.check(url)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://127.0.0.1:8082", "http://10.0.0.5:8082"})
    void privateHostsAllowedOnlyWhenExplicitlyEnabled(String url) {
        assertThatCode(() -> new TraccarUrlGuard(true).check(url)).doesNotThrowAnyException();
    }
}
