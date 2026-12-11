package com.fleetpro.traccar;

import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import com.fleetpro.config.TraccarProperties;
import com.fleetpro.traccar.dto.TraccarDevice;
import com.fleetpro.traccar.dto.TraccarPosition;
import com.fleetpro.traccar.dto.TraccarServerInfo;
import com.fleetpro.traccar.dto.TraccarUser;

/**
 * Thin client for the Traccar REST API.
 *
 * <p>Every call translates transport and HTTP failures into a {@link TraccarException}
 * subtype. Logs contain the endpoint, status and duration only: never credentials,
 * request headers or response bodies.
 */
public class TraccarClient {

    private static final Logger log = LoggerFactory.getLogger(TraccarClient.class);

    private static final ParameterizedTypeReference<List<TraccarDevice>> DEVICE_LIST =
            new ParameterizedTypeReference<>() { };
    private static final ParameterizedTypeReference<List<TraccarPosition>> POSITION_LIST =
            new ParameterizedTypeReference<>() { };
    private static final ParameterizedTypeReference<List<Map<String, Object>>> RAW_LIST =
            new ParameterizedTypeReference<>() { };

    /** A configured HTTP client together with the settings it was built from. */
    public record Connection(RestClient restClient, TraccarProperties properties) {
        public Connection {
            Objects.requireNonNull(restClient);
            Objects.requireNonNull(properties);
        }
    }

    private final Supplier<Connection> connection;

    /** Fixed connection (tests, connection checks). */
    public TraccarClient(RestClient restClient, TraccarProperties properties) {
        Connection fixed = new Connection(restClient, properties);
        this.connection = () -> fixed;
    }

    /** Connection looked up on every call, so settings changed at runtime take effect immediately. */
    public TraccarClient(Supplier<Connection> connection) {
        this.connection = Objects.requireNonNull(connection);
    }

    public boolean isConfigured() {
        return connection.get().properties().isConfigured();
    }

    /** {@code GET /api/devices}: all devices visible to the configured Traccar user. */
    public List<TraccarDevice> getDevices() {
        return execute("GET /api/devices", rest ->
                rest.get().uri("/api/devices").retrieve().body(DEVICE_LIST));
    }

    /** {@code GET /api/devices?id=}: a single device, if it exists and is visible. */
    public Optional<TraccarDevice> getDevice(long deviceId) {
        List<TraccarDevice> devices = execute("GET /api/devices?id", rest ->
                rest.get()
                        .uri(uri -> uri.path("/api/devices").queryParam("id", deviceId).build())
                        .retrieve()
                        .body(DEVICE_LIST));
        return devices.stream().filter(d -> d.id() == deviceId).findFirst();
    }

    /** {@code GET /api/positions}: the latest known position of every visible device. */
    public List<TraccarPosition> getLatestPositions() {
        return execute("GET /api/positions", rest ->
                rest.get().uri("/api/positions").retrieve().body(POSITION_LIST));
    }

    /** {@code GET /api/positions?id=}: a single position by its id. */
    public Optional<TraccarPosition> getPosition(long positionId) {
        List<TraccarPosition> positions = execute("GET /api/positions?id", rest ->
                rest.get()
                        .uri(uri -> uri.path("/api/positions").queryParam("id", positionId).build())
                        .retrieve()
                        .body(POSITION_LIST));
        return positions.stream().filter(p -> p.id() == positionId).findFirst();
    }

    /** {@code GET /api/devices?uniqueId=}: devices with this identifier that the integration user can see. */
    public Optional<TraccarDevice> findByUniqueId(String uniqueId) {
        List<TraccarDevice> devices = execute("GET /api/devices?uniqueId", rest ->
                rest.get()
                        .uri(uri -> uri.path("/api/devices").queryParam("uniqueId", uniqueId).build())
                        .retrieve()
                        .body(DEVICE_LIST));
        return devices.stream().filter(d -> uniqueId.equals(d.uniqueId())).findFirst();
    }

    /** {@code GET /api/positions?deviceId=}: the latest position of one device (none if it never reported). */
    public Optional<TraccarPosition> getLatestPosition(long deviceId) {
        List<TraccarPosition> positions = execute("GET /api/positions?deviceId", rest ->
                rest.get()
                        .uri(uri -> uri.path("/api/positions").queryParam("deviceId", deviceId).build())
                        .retrieve()
                        .body(POSITION_LIST));
        return positions.stream().filter(p -> p.deviceId() == deviceId).findFirst();
    }

    /**
     * {@code GET /api/positions?deviceId=&from=&to=}: the positions one device reported in a time range, as stored
     * by the GPS server. Callers must bound the range; the server returns every stored point in it.
     */
    public List<TraccarPosition> getRoute(long deviceId, java.time.Instant from, java.time.Instant to) {
        return execute("GET /api/positions?from&to", rest ->
                rest.get()
                        .uri(uri -> uri.path("/api/positions").queryParam("deviceId", deviceId)
                                .queryParam("from", from.toString()).queryParam("to", to.toString()).build())
                        .retrieve()
                        .body(POSITION_LIST));
    }

    /**
     * {@code POST /api/devices}. Traccar links the new device to the user that created it. The caller should
     * first check {@link #findByUniqueId(String)} so a retried registration adopts the existing device.
     */
    public TraccarDevice createDevice(DeviceFields fields) {
        Map<String, Object> body = new LinkedHashMap<>();
        fields.applyTo(body);
        return executeOne("POST /api/devices", true, rest ->
                rest.post().uri("/api/devices").body(body).retrieve().body(TraccarDevice.class));
    }

    /**
     * {@code PUT /api/devices/{id}}. Traccar replaces the whole device, so the current device is read first
     * and only FleetPro-managed fields are changed; attributes, groups and calendars set elsewhere are kept.
     */
    public TraccarDevice updateDevice(long deviceId, DeviceFields fields) {
        List<Map<String, Object>> current = execute("GET /api/devices?id", rest ->
                rest.get()
                        .uri(uri -> uri.path("/api/devices").queryParam("id", deviceId).build())
                        .retrieve()
                        .body(RAW_LIST));
        Map<String, Object> body = current.stream()
                .filter(d -> d.get("id") instanceof Number n && n.longValue() == deviceId)
                .findFirst()
                .map(LinkedHashMap::new)
                .orElseThrow(TraccarException.DeviceNotFound::new);
        fields.applyTo(body);
        return executeOne("PUT /api/devices/{id}", true, rest ->
                rest.put().uri("/api/devices/{id}", deviceId).body(body).retrieve().body(TraccarDevice.class));
    }

    /** {@code DELETE /api/devices/{id}}: removes the device and, on the Traccar server, its position history. */
    public void deleteDevice(long deviceId) {
        executeOne("DELETE /api/devices/{id}", true, rest -> {
            rest.delete().uri("/api/devices/{id}", deviceId).retrieve().toBodilessEntity();
            return Boolean.TRUE;
        });
    }

    /** {@code POST /api/permissions}: lets another Traccar user see a device (for example a read-only account). */
    public void grantDeviceToUser(long userId, long deviceId) {
        executeOne("POST /api/permissions", true, rest -> {
            rest.post().uri("/api/permissions").body(Map.of("userId", userId, "deviceId", deviceId))
                    .retrieve().toBodilessEntity();
            return Boolean.TRUE;
        });
    }

    /** {@code GET /api/session}: the integration user and its permission flags. */
    public TraccarUser getSessionUser() {
        return executeOne("GET /api/session", false, rest ->
                rest.get().uri("/api/session").retrieve().body(TraccarUser.class));
    }

    /** {@code GET /api/server}: server-wide flags such as read-only mode. */
    public TraccarServerInfo getServerInfo() {
        return executeOne("GET /api/server", false, rest ->
                rest.get().uri("/api/server").retrieve().body(TraccarServerInfo.class));
    }

    /** Fields FleetPro manages on a Traccar device. Null values are left unchanged on update. */
    public record DeviceFields(String name, String uniqueId, String phone, String model, String category) {

        void applyTo(Map<String, Object> body) {
            if (name != null) {
                body.put("name", name);
            }
            if (uniqueId != null) {
                body.put("uniqueId", uniqueId);
            }
            if (phone != null) {
                body.put("phone", phone.isEmpty() ? null : phone);
            }
            if (model != null) {
                body.put("model", model.isEmpty() ? null : model);
            }
            if (category != null) {
                body.put("category", category);
            }
        }
    }

    private <T> T executeOne(String operation, boolean write, Function<RestClient, T> call) {
        List<T> result = execute(operation, write, rest -> {
            T value = call.apply(rest);
            if (value == null) {
                throw new TraccarException.BadResponse("GPS tracking service returned an empty response");
            }
            return List.of(value);
        });
        return result.get(0);
    }

    private <T> List<T> execute(String operation, Function<RestClient, List<T>> call) {
        return execute(operation, false, call);
    }

    private <T> List<T> execute(String operation, boolean write, Function<RestClient, List<T>> call) {
        Connection current = connection.get();
        if (!current.properties().isConfigured()) {
            throw new TraccarException.NotConfigured();
        }
        long start = System.nanoTime();
        try {
            List<T> result = call.apply(current.restClient());
            log.debug("Traccar {} succeeded in {} ms ({} items)",
                    operation, elapsedMs(start), result == null ? 0 : result.size());
            return result == null ? List.of() : result;
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            log.warn("Traccar {} failed with HTTP {} after {} ms", operation, status, elapsedMs(start));
            if (status == HttpStatus.UNAUTHORIZED.value()) {
                throw new TraccarException.AuthenticationFailed();
            }
            if (status == HttpStatus.FORBIDDEN.value()) {
                throw write ? new TraccarException.PermissionDenied() : new TraccarException.AuthenticationFailed();
            }
            if (status == HttpStatus.NOT_FOUND.value() && write) {
                throw new TraccarException.DeviceNotFound();
            }
            if (status == HttpStatus.BAD_REQUEST.value()) {
                // Traccar answers 400 with the exception message for permission and storage errors
                // (ResourceErrorHandler). The body is classified here and never logged or returned.
                throw classifyBadRequest(e.getResponseBodyAsString());
            }
            if (status == HttpStatus.BAD_GATEWAY.value() || status == HttpStatus.SERVICE_UNAVAILABLE.value()
                    || status == HttpStatus.GATEWAY_TIMEOUT.value()) {
                // A proxy or load balancer in front of Traccar: the server itself is not reachable.
                throw new TraccarException.Unavailable();
            }
            throw new TraccarException.BadResponse("GPS tracking service returned an error");
        } catch (ResourceAccessException e) {
            if (isTimeout(e)) {
                log.warn("Traccar {} timed out after {} ms", operation, elapsedMs(start));
                throw new TraccarException.Timeout();
            }
            log.warn("Traccar {} could not connect after {} ms: {}",
                    operation, elapsedMs(start), rootCauseType(e));
            throw new TraccarException.Unavailable();
        } catch (RestClientException e) {
            // Typically a malformed or unexpected JSON body.
            log.warn("Traccar {} returned an unreadable response after {} ms: {}",
                    operation, elapsedMs(start), rootCauseType(e));
            throw new TraccarException.BadResponse("GPS tracking service returned an invalid response");
        }
    }

    /** Maps the text of a Traccar 400 response to a specific failure. Package-private for tests. */
    static TraccarException classifyBadRequest(String body) {
        String text = body == null ? "" : body.toLowerCase(Locale.ROOT);
        if (text.contains("access denied") || text.contains("access required") || text.contains("restricted")
                || text.contains("readonly") || text.contains("read-only")) {
            return new TraccarException.PermissionDenied();
        }
        if (text.contains("duplicate") || text.contains("unique")) {
            return new TraccarException.DuplicateIdentifier();
        }
        return new TraccarException.InvalidRequest();
    }

    private static boolean isTimeout(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof HttpTimeoutException
                    || t instanceof SocketTimeoutException
                    || t instanceof InterruptedIOException) {
                return true;
            }
        }
        return false;
    }

    /** Class name of the root cause only: exception messages may echo URLs or bodies. */
    private static String rootCauseType(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getClass().getSimpleName();
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
