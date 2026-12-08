package com.fleetpro.settings;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import com.fleetpro.common.BadRequestException;
import com.fleetpro.config.TraccarClientConfig;
import com.fleetpro.config.TraccarProperties;
import com.fleetpro.traccar.TraccarClient;
import com.fleetpro.traccar.TraccarException;

/**
 * Decides which Traccar connection is in effect and lets administrators change it at runtime.
 *
 * <p>Order of precedence: settings saved from the Settings page (password encrypted with
 * {@link SecretCipher}), then the {@code TRACCAR_*} environment variables. The password is never
 * returned to the browser, and changing the URL requires re-entering the password so that saved
 * credentials can never be sent to a different server.
 */
@Service
public class TraccarSettingsService {

    private static final Logger log = LoggerFactory.getLogger(TraccarSettingsService.class);

    static final String URL = "traccar.url";
    static final String EMAIL = "traccar.email";
    static final String PASSWORD = "traccar.password";

    public enum Source { DATABASE, ENVIRONMENT, NONE }

    /** What the Settings page shows. Never contains the password. */
    public record TraccarSettingsView(Source source, String url, String email, boolean passwordSet,
            boolean encryptionAvailable, boolean environmentConfigured, String problem) {
    }

    public record ConnectionTestResult(boolean success, String message, Integer deviceCount, long durationMs) {
    }

    private record Effective(Source source, TraccarProperties properties, String problem) {
    }

    private final SettingsService settings;
    private final SecretCipher cipher;
    private final TraccarProperties environment;
    private volatile TraccarClient.Connection connection;
    private volatile Effective effective;

    public TraccarSettingsService(SettingsService settings, SecretCipher cipher, TraccarProperties environment) {
        this.settings = settings;
        this.cipher = cipher;
        this.environment = environment;
    }

    /** Current connection for {@link TraccarClient}; rebuilt only after settings change. */
    public TraccarClient.Connection connection() {
        TraccarClient.Connection current = connection;
        if (current == null) {
            synchronized (this) {
                current = connection;
                if (current == null) {
                    Effective e = resolve();
                    current = new TraccarClient.Connection(build(e.properties()), e.properties());
                    connection = current;
                    effective = e;
                    log.info("Traccar connection source: {} ({})", e.source(), e.properties());
                }
            }
        }
        return current;
    }

    @Transactional(readOnly = true)
    public TraccarSettingsView view() {
        connection();
        Effective e = effective;
        TraccarProperties p = e.properties();
        boolean passwordSet = e.source() == Source.DATABASE
                ? settings.get(PASSWORD).isPresent()
                : p.password() != null;
        return new TraccarSettingsView(e.source(), p.url(), p.email(), passwordSet, cipher.isAvailable(),
                environment.isConfigured(), e.problem());
    }

    /**
     * Saves URL, email and (optionally) password. A blank password keeps the saved one, but only if
     * the URL is unchanged.
     */
    @Transactional
    public TraccarSettingsView save(String url, String email, String password, String user) {
        if (!cipher.isAvailable()) {
            throw new BadRequestException("Set FLEETPRO_ENCRYPTION_KEY on the server before saving Traccar "
                    + "settings here, or configure the TRACCAR_* environment variables instead");
        }
        TraccarProperties candidate = candidate(url, email, password, true);
        settings.put(URL, candidate.url(), user);
        settings.put(EMAIL, candidate.email(), user);
        if (password != null && !password.isEmpty()) {
            settings.put(PASSWORD, cipher.encrypt(password), user);
        }
        reset();
        log.info("Traccar settings updated by {}", user);
        return view();
    }

    /** Removes saved settings so the environment variables apply again. */
    @Transactional
    public TraccarSettingsView clear(String user) {
        for (String key : List.of(URL, EMAIL, PASSWORD)) {
            if (settings.get(key).isPresent()) {
                settings.delete(key);
            }
        }
        reset();
        log.info("Traccar settings cleared by {}", user);
        return view();
    }

    /**
     * Tests a connection with the given values (blank password = saved password, only for the saved URL),
     * or with the current settings when all values are blank. The result never contains upstream details.
     */
    @Transactional(readOnly = true)
    public ConnectionTestResult test(String url, String email, String password) {
        TraccarProperties props;
        if (isBlank(url) && isBlank(email) && isBlank(password)) {
            props = connection().properties();
            if (!props.isConfigured()) {
                return new ConnectionTestResult(false, "Traccar is not configured", null, 0);
            }
        } else {
            props = candidate(url, email, password, false);
        }
        TraccarClient client = new TraccarClient(build(props), props);
        long start = System.nanoTime();
        try {
            int devices = client.getDevices().size();
            return new ConnectionTestResult(true, "Connected. " + devices + " device(s) visible to this user.",
                    devices, elapsed(start));
        } catch (TraccarException e) {
            return new ConnectionTestResult(false, e.getMessage(), null, elapsed(start));
        }
    }

    private TraccarProperties candidate(String url, String email, String password, boolean forSave) {
        if (isBlank(url) || isBlank(email)) {
            throw new BadRequestException("Traccar URL and email are required");
        }
        String effectivePassword = password;
        if (isBlank(password)) {
            TraccarProperties current = connection().properties();
            String normalized = url.trim().replaceAll("/+$", "");
            if (current.password() == null || !Objects.equals(current.url(), normalized)) {
                throw new BadRequestException("Enter the Traccar password (required when the URL changes)");
            }
            if (forSave && effective.source() != Source.DATABASE) {
                throw new BadRequestException("Enter the Traccar password to save these settings");
            }
            effectivePassword = current.password();
        }
        try {
            return new TraccarProperties(url, email, effectivePassword, environment.connectTimeout(),
                    environment.readTimeout());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(e.getMessage()); // messages never echo the URL or credentials
        }
    }

    private Effective resolve() {
        Optional<String> url = settings.get(URL);
        if (url.isPresent()) {
            try {
                String password = settings.get(PASSWORD).map(cipher::decrypt).orElse(null);
                return new Effective(Source.DATABASE, new TraccarProperties(url.get(), settings.get(EMAIL).orElse(null),
                        password, environment.connectTimeout(), environment.readTimeout()), null);
            } catch (IllegalStateException | IllegalArgumentException e) {
                log.warn("Saved Traccar settings cannot be used: {}", e.getMessage());
                return new Effective(Source.DATABASE, new TraccarProperties(url.get(), settings.get(EMAIL).orElse(null),
                        null, environment.connectTimeout(), environment.readTimeout()),
                        "The saved Traccar password cannot be decrypted (FLEETPRO_ENCRYPTION_KEY missing or changed). "
                                + "Enter the password again.");
            }
        }
        if (environment.isConfigured()) {
            return new Effective(Source.ENVIRONMENT, environment, null);
        }
        return new Effective(Source.NONE, environment, null);
    }

    private synchronized void reset() {
        connection = null;
        effective = null;
    }

    private static RestClient build(TraccarProperties properties) {
        return TraccarClientConfig.configure(RestClient.builder(), properties).build();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static long elapsed(long start) {
        return (System.nanoTime() - start) / 1_000_000;
    }
}
