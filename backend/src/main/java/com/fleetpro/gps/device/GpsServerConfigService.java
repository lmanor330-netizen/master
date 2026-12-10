package com.fleetpro.gps.device;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fleetpro.common.BadRequestException;
import com.fleetpro.config.GpsProperties;
import com.fleetpro.settings.SettingsService;
import com.fleetpro.settings.TraccarSettingsService;

/**
 * Device connection settings: where trackers and phones send their data. Deliberately separate from the
 * Traccar REST API URL, which only the backend uses.
 *
 * <p>Precedence for each value: saved on the Settings page, then environment ({@link GpsProperties}), then
 * derived from the host of the Traccar REST URL (marked as {@link Source#DERIVED} so the UI can say so).
 */
@Service
public class GpsServerConfigService {

    static final String DEVICE_HOST = "gps.deviceHost";
    static final String CLIENT_URL = "gps.clientUrl";
    static final String PORTS = "gps.protocolPorts";

    private static final Pattern HOST = Pattern.compile(
            "(?=.{1,253}$)([A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)(\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*");
    private static final Pattern PROTOCOL = Pattern.compile("[a-z0-9]{2,40}");

    public enum Source { SETTINGS, ENVIRONMENT, DERIVED, NONE }

    /** Non-secret connection details shown to users who connect devices. */
    public record ServerInfo(String deviceHost, Source deviceHostSource, String clientUrl, Source clientUrlSource,
            Map<String, Integer> portOverrides, boolean gpsServerConfigured) {
    }

    public record ProtocolPort(String protocol, int port, boolean overridden) {
    }

    private final SettingsService settings;
    private final TraccarSettingsService traccar;
    private final GpsProperties environment;
    private final DeviceCatalog catalog;

    public GpsServerConfigService(SettingsService settings, TraccarSettingsService traccar, GpsProperties environment,
            DeviceCatalog catalog) {
        this.settings = settings;
        this.traccar = traccar;
        this.environment = environment;
        this.catalog = catalog;
    }

    @Transactional(readOnly = true)
    public ServerInfo info() {
        Map<String, Integer> overrides = overrides();
        String restHost = restHost();
        String host;
        Source hostSource;
        Optional<String> savedHost = settings.get(DEVICE_HOST);
        if (savedHost.isPresent()) {
            host = savedHost.get();
            hostSource = Source.SETTINGS;
        } else if (environment.deviceHost() != null) {
            host = environment.deviceHost();
            hostSource = Source.ENVIRONMENT;
        } else if (restHost != null) {
            host = restHost;
            hostSource = Source.DERIVED;
        } else {
            host = null;
            hostSource = Source.NONE;
        }
        String clientUrl;
        Source clientSource;
        Optional<String> savedUrl = settings.get(CLIENT_URL);
        if (savedUrl.isPresent()) {
            clientUrl = savedUrl.get();
            clientSource = Source.SETTINGS;
        } else if (environment.clientUrl() != null) {
            clientUrl = environment.clientUrl();
            clientSource = Source.ENVIRONMENT;
        } else if (host != null) {
            // Traccar Client talks the OsmAnd protocol over HTTP on that protocol's port.
            clientUrl = "http://" + host + ":" + port("osmand", overrides);
            clientSource = Source.DERIVED;
        } else {
            clientUrl = null;
            clientSource = Source.NONE;
        }
        return new ServerInfo(host, hostSource, clientUrl, clientSource, overrides, restHost != null);
    }

    /** Port of a protocol on the GPS server: an override if set, otherwise Traccar's default. */
    @Transactional(readOnly = true)
    public Integer portFor(String protocol) {
        return protocol == null ? null : port(protocol, overrides());
    }

    @Transactional(readOnly = true)
    public List<ProtocolPort> protocols() {
        Map<String, Integer> overrides = overrides();
        return catalog.defaultPorts().entrySet().stream()
                .map(e -> new ProtocolPort(e.getKey(), overrides.getOrDefault(e.getKey(), e.getValue()),
                        overrides.containsKey(e.getKey())))
                .toList();
    }

    /** Saves the device connection settings; blank values remove the saved value. Administrators only. */
    @Transactional
    public ServerInfo save(String deviceHost, String clientUrl, String protocolPorts, String user) {
        String host = blankToNull(deviceHost);
        if (host != null) {
            host = host.toLowerCase(Locale.ROOT);
            if (host.contains("://") || host.contains("/") || !HOST.matcher(host).matches()) {
                throw new BadRequestException("Device server must be a host name or IP address only, "
                        + "for example gps.example.com (no http:// and no port)");
            }
        }
        String url = blankToNull(clientUrl);
        if (url != null) {
            validateClientUrl(url);
        }
        String ports = blankToNull(protocolPorts);
        if (ports != null) {
            ports = format(parsePorts(ports));
        }
        store(DEVICE_HOST, host, user);
        store(CLIENT_URL, url, user);
        store(PORTS, ports, user);
        return info();
    }

    private void store(String key, String value, String user) {
        if (value == null) {
            if (settings.get(key).isPresent()) {
                settings.delete(key);
            }
        } else {
            settings.put(key, value, user);
        }
    }

    static void validateClientUrl(String url) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Phone app server URL is not a valid URL");
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                || uri.getHost() == null) {
            throw new BadRequestException("Phone app server URL must look like http://gps.example.com:5055");
        }
        if (uri.getRawUserInfo() != null) {
            throw new BadRequestException("Phone app server URL must not contain a user name or password");
        }
    }

    private Map<String, Integer> overrides() {
        String raw = settings.get(PORTS).orElse(environment.protocolPorts());
        if (raw == null) {
            return Map.of();
        }
        try {
            return parsePorts(raw);
        } catch (BadRequestException e) {
            return Map.of(); // an invalid environment value must not break the device pages
        }
    }

    Map<String, Integer> parsePorts(String raw) {
        Map<String, Integer> result = new LinkedHashMap<>();
        for (String part : raw.split("[,;\\s]+")) {
            if (part.isBlank()) {
                continue;
            }
            String[] kv = part.split("[=:]", 2);
            String protocol = kv[0].trim().toLowerCase(Locale.ROOT);
            if (kv.length != 2 || !PROTOCOL.matcher(protocol).matches()) {
                throw new BadRequestException("Port overrides must look like teltonika=5027,gt06=5023");
            }
            if (!catalog.isKnownProtocol(protocol)) {
                throw new BadRequestException("Unknown GPS protocol '" + protocol + "'");
            }
            int port;
            try {
                port = Integer.parseInt(kv[1].trim());
            } catch (NumberFormatException e) {
                throw new BadRequestException("Port for " + protocol + " must be a number");
            }
            if (port < 1 || port > 65535) {
                throw new BadRequestException("Port for " + protocol + " must be between 1 and 65535");
            }
            result.put(protocol, port);
        }
        return result;
    }

    private static String format(Map<String, Integer> ports) {
        return ports.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue())
                .reduce((a, b) -> a + "," + b).orElse(null);
    }

    private Integer port(String protocol, Map<String, Integer> overrides) {
        Integer override = overrides.get(protocol);
        return override != null ? override : catalog.defaultPorts().get(protocol);
    }

    private String restHost() {
        String url = traccar.connection().properties().url();
        if (url == null) {
            return null;
        }
        try {
            return URI.create(url).getHost();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
