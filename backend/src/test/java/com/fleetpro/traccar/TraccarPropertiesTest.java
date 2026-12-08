package com.fleetpro.traccar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import com.fleetpro.config.TraccarProperties;

class TraccarPropertiesTest {

    @Test
    void toStringMasksCredentials() {
        TraccarProperties p = TraccarTestData.configuredProperties();

        assertThat(p.toString())
                .contains(TraccarTestData.URL)
                .doesNotContain(TraccarTestData.PASSWORD)
                .doesNotContain(TraccarTestData.EMAIL);
    }

    @Test
    void blankValuesMeanNotConfigured() {
        TraccarProperties p = new TraccarProperties(" ", "", null, null, null);

        assertThat(p.isConfigured()).isFalse();
        assertThat(p.connectTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(p.readTimeout()).isEqualTo(Duration.ofSeconds(10));
    }

    @Test
    void trailingSlashIsRemoved() {
        TraccarProperties p = new TraccarProperties("https://gps.example.com/", "a@b.c", "pw", null, null);

        assertThat(p.url()).isEqualTo("https://gps.example.com");
        assertThat(p.isConfigured()).isTrue();
    }

    @Test
    void urlWithEmbeddedCredentialsIsRejectedWithoutEchoingThem() {
        assertThatThrownBy(() -> new TraccarProperties("https://user:hunter2@gps.example.com", "a@b.c", "pw", null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("hunter2");
    }

    @Test
    void nonHttpUrlIsRejected() {
        assertThatThrownBy(() -> new TraccarProperties("ftp://gps.example.com", "a@b.c", "pw", null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nonPositiveTimeoutIsRejected() {
        assertThatThrownBy(() -> new TraccarProperties(null, null, null, Duration.ZERO, null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
