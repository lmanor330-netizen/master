package com.fleetpro.traccar;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import com.fleetpro.config.TraccarProperties;

public final class TraccarTestData {

    public static final String URL = "https://traccar.test.invalid";
    public static final String EMAIL = "api-user@test.invalid";
    public static final String PASSWORD = "s3cr3t-Test-Password!";

    private TraccarTestData() {
    }

    public static TraccarProperties configuredProperties() {
        return configuredProperties(URL, Duration.ofSeconds(2), Duration.ofSeconds(2));
    }

    public static TraccarProperties configuredProperties(String url, Duration connect, Duration read) {
        return new TraccarProperties(url, EMAIL, PASSWORD, connect, read);
    }

    public static String json(String name) {
        try (InputStream in = TraccarTestData.class.getResourceAsStream("/traccar/" + name)) {
            if (in == null) {
                throw new IllegalStateException("Missing test resource " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
