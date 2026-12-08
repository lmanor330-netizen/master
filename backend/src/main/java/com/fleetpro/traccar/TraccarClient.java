package com.fleetpro.traccar;

import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.List;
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

    private <T> List<T> execute(String operation, Function<RestClient, List<T>> call) {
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
            if (status == HttpStatus.UNAUTHORIZED.value() || status == HttpStatus.FORBIDDEN.value()) {
                throw new TraccarException.AuthenticationFailed();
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
