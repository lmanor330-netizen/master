package com.fleetpro.settings;

import java.util.List;
import java.util.Objects;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Value;

import com.fleetpro.tenant.TenantContext;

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

    /** Connection and its origin for one organization; rebuilt only after that organization's settings change. */
    private record State(TraccarClient.Connection connection, Effective effective) {
    }

    private final SettingsService settings;
    private final SecretCipher cipher;
    private final TraccarProperties environment;
    private final TraccarUrlGuard urlGuard;
    private final long environmentOrganization;
    private final Map<Long, State> states = new ConcurrentHashMap<>();
    private final State noOrganization;

    public TraccarSettingsService(SettingsService settings, SecretCipher cipher, TraccarProperties environment,
            TraccarUrlGuard urlGuard,
            @Value("${fleetpro.traccar.environment-organization:1}") long environmentOrganization) {
        this.settings = settings;
        this.cipher = cipher;
        this.environment = environment;
        this.urlGuard = urlGuard;
        this.environmentOrganization = environmentOrganization;
        this.noOrganization = noOrganization();
    }

    /**
     * Connection of the current organization for {@link TraccarClient}. Each organization uses the server saved in
     * its own settings. The {@code TRACCAR_*} environment variables apply only to one organization
     * ({@code fleetpro.traccar.environment-organization}, the original company), so two companies can never share
     * a GPS server account by accident.
     */
    public TraccarClient.Connection connection() {
        return state().connection();
    }

    private State state() {
        long org = TenantContext.current();
        if (org <= 0) {
            return noOrganization;
        }
        return states.computeIfAbsent(org, id -> {
            Effective e = resolve(id);
            log.info("Traccar connection source for organization {}: {} ({})", id, e.source(), e.properties());
            return new State(new TraccarClient.Connection(build(e.properties()), e.properties()), e);
        });
    }

    private State noOrganization() {
        TraccarProperties none = new TraccarProperties(null, null, null, environment.connectTimeout(),
                environment.readTimeout());
        return new State(new TraccarClient.Connection(build(none), none), new Effective(Source.NONE, none, null));
    }

    @Transactional(readOnly = true)
    public TraccarSettingsView view() {
        Effective e = state().effective();
        TraccarProperties p = e.properties();
        boolean passwordSet = e.source() == Source.DATABASE
                ? settings.get(PASSWORD).isPresent()
                : p.password() != null;
        return new TraccarSettingsView(e.source(), p.url(), p.email(), passwordSet, cipher.isAvailable(),
                environmentApplies(), e.problem());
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
            if (forSave && state().effective().source() != Source.DATABASE) {
                throw new BadRequestException("Enter the Traccar password to save these settings");
            }
            effectivePassword = current.password();
        }
        try {
            TraccarProperties candidate = new TraccarProperties(url, email, effectivePassword,
                    environment.connectTimeout(), environment.readTimeout());
            urlGuard.check(candidate.url());
            return candidate;
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(e.getMessage()); // messages never echo the URL or credentials
        }
    }

    private boolean environmentApplies() {
        return environment.isConfigured() && TenantContext.current() == environmentOrganization;
    }

    private Effective resolve(long organizationId) {
        Optional<String> url = settings.get(URL);
        if (url.isPresent()) {
            try {
                // Checked again when loaded: the host name may now resolve to a private address.
                urlGuard.check(url.get());
            } catch (IllegalArgumentException e) {
                log.warn("Saved Traccar URL is not allowed for organization {}: {}", organizationId, e.getMessage());
                return new Effective(Source.DATABASE, new TraccarProperties(null, settings.get(EMAIL).orElse(null),
                        null, environment.connectTimeout(), environment.readTimeout()),
                        "The saved GPS server URL is no longer allowed: " + e.getMessage()
                                + ". Enter a different URL.");
            }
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
        if (environment.isConfigured() && organizationId == environmentOrganization) {
            return new Effective(Source.ENVIRONMENT, environment, null);
        }
        return new Effective(Source.NONE, new TraccarProperties(null, null, null, environment.connectTimeout(),
                environment.readTimeout()), null);
    }

    private void reset() {
        states.remove(TenantContext.current());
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
