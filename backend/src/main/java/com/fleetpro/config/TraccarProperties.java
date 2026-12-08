package com.fleetpro.config;

import java.net.URI;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/**
 * Traccar connection settings, bound from environment variables
 * ({@code TRACCAR_URL}, {@code TRACCAR_EMAIL}, {@code TRACCAR_PASSWORD}, ...).
 *
 * <p>{@link #toString()} masks the credentials so this object is safe to log.
 */
@ConfigurationProperties(prefix = "traccar")
public record TraccarProperties(
        String url,
        String email,
        String password,
        Duration connectTimeout,
        Duration readTimeout) {

    public TraccarProperties {
        url = trimToNull(url);
        email = trimToNull(email);
        password = StringUtils.hasText(password) ? password : null;
        connectTimeout = (connectTimeout == null) ? Duration.ofSeconds(5) : connectTimeout;
        readTimeout = (readTimeout == null) ? Duration.ofSeconds(10) : readTimeout;

        if (url != null) {
            validateUrl(url);
            url = url.replaceAll("/+$", "");
        }
        if (connectTimeout.isNegative() || connectTimeout.isZero()) {
            throw new IllegalArgumentException("traccar.connect-timeout must be positive");
        }
        if (readTimeout.isNegative() || readTimeout.isZero()) {
            throw new IllegalArgumentException("traccar.read-timeout must be positive");
        }
    }

    /** True when URL, email and password are all present. */
    public boolean isConfigured() {
        return url != null && email != null && password != null;
    }

    private static void validateUrl(String value) {
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("TRACCAR_URL is not a valid URL");
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            throw new IllegalArgumentException("TRACCAR_URL must start with http:// or https://");
        }
        if (uri.getHost() == null) {
            throw new IllegalArgumentException("TRACCAR_URL must include a host name");
        }
        if (uri.getRawUserInfo() != null) {
            // Credentials embedded in the URL would end up in logs and error messages.
            throw new IllegalArgumentException(
                    "TRACCAR_URL must not contain credentials; use TRACCAR_EMAIL and TRACCAR_PASSWORD");
        }
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    @Override
    public String toString() {
        return "TraccarProperties[url=" + url
                + ", email=" + (email == null ? "<unset>" : "<set>")
                + ", password=" + (password == null ? "<unset>" : "<set>")
                + ", connectTimeout=" + connectTimeout
                + ", readTimeout=" + readTimeout + "]";
    }
}
