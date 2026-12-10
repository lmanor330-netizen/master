package com.fleetpro.support;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.json.JsonMapper;

/**
 * A stateful, in-process simulation of the Traccar REST API used by the GPS device tests. It is NOT a real
 * Traccar server: it reproduces the documented behaviour FleetPro relies on (Basic auth, device CRUD with
 * unique identifiers, "Write access denied" for read-only users as HTTP 400, latest positions, session and
 * server flags, permissions) and lets a test inject failures.
 */
public final class SimulatedTraccar implements AutoCloseable {

    public static final String EMAIL = "fleet-integration@test.invalid";
    public static final String PASSWORD = "simulated-traccar-password-7";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HttpServer server;
    private final String expectedAuth;
    private final AtomicLong ids = new AtomicLong(100);
    private final AtomicLong positionIds = new AtomicLong(5000);

    /** Devices by id, in creation order. */
    public final Map<Long, Map<String, Object>> devices = new ConcurrentHashMap<>();
    /** Latest position per device id. */
    public final Map<Long, Map<String, Object>> positions = new ConcurrentHashMap<>();
    /** Every reported position per device, answered for {@code GET /api/positions?deviceId&from&to}. */
    public final Map<Long, List<Map<String, Object>>> history = new ConcurrentHashMap<>();
    public final List<String> log = new CopyOnWriteArrayList<>();
    public final List<Map<String, Object>> permissionGrants = new CopyOnWriteArrayList<>();
    public final AtomicInteger requests = new AtomicInteger();
    private final AtomicInteger inFlight = new AtomicInteger();

    // User / server flags (GET /api/session, /api/server)
    public volatile boolean administrator = false;
    public volatile boolean readonly = false;
    public volatile boolean deviceReadonly = false;
    public volatile int deviceLimit = -1;
    public volatile boolean serverReadonly = false;

    // Failure injection
    /** Every request answers 503 (server down). */
    public volatile boolean unavailable = false;
    /** The next N device creations answer 500 after (failCreateAfterSave) or before saving. */
    public final AtomicInteger failNextCreates = new AtomicInteger();
    /** When true, an injected create failure happens after the device was saved (lost response). */
    public volatile boolean failCreateAfterSave = false;
    /** Milliseconds to wait before answering (timeouts). */
    public volatile long delayMs = 0;

    public SimulatedTraccar() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(8));
        expectedAuth = "Basic " + Base64.getEncoder()
                .encodeToString((EMAIL + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8));
        server.createContext("/api/", this::handle);
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    // ------------------------------------------------------------------ test helpers

    /** Adds a device directly on the "server" (as if created in the Traccar web UI). Returns its id. */
    public long addDevice(String name, String uniqueId) {
        long id = ids.incrementAndGet();
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("id", id);
        d.put("name", name);
        d.put("uniqueId", uniqueId);
        d.put("status", "unknown");
        d.put("disabled", false);
        d.put("lastUpdate", null);
        d.put("positionId", 0);
        d.put("groupId", 0);
        d.put("phone", "");
        d.put("model", "");
        d.put("contact", "");
        d.put("category", null);
        d.put("attributes", new HashMap<>(Map.of("note", "set in Traccar")));
        devices.put(id, d);
        return id;
    }

    public long idOf(String uniqueId) {
        return devices.values().stream().filter(d -> uniqueId.equals(d.get("uniqueId")))
                .mapToLong(d -> ((Number) d.get("id")).longValue()).findFirst()
                .orElseThrow(() -> new IllegalStateException("No simulated device " + uniqueId));
    }

    /** Marks a device online/offline with its last communication time. */
    public void setStatus(long deviceId, String status, OffsetDateTime lastUpdate) {
        Map<String, Object> d = devices.get(deviceId);
        d.put("status", status);
        d.put("lastUpdate", lastUpdate == null ? null : lastUpdate.toString());
    }

    /** Reports a position for a device (and marks it online now). */
    public void report(long deviceId, double lat, double lon, boolean valid, OffsetDateTime fixTime,
            Double speedKnots, Double accuracy, Map<String, Object> attributes) {
        long pid = positionIds.incrementAndGet();
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", pid);
        p.put("deviceId", deviceId);
        p.put("protocol", "osmand");
        p.put("deviceTime", fixTime.toString());
        p.put("fixTime", fixTime.toString());
        p.put("serverTime", OffsetDateTime.now(ZoneOffset.UTC).toString());
        p.put("valid", valid);
        p.put("latitude", lat);
        p.put("longitude", lon);
        p.put("altitude", 10.0);
        p.put("speed", speedKnots == null ? 0.0 : speedKnots);
        p.put("course", 90.0);
        p.put("address", null);
        p.put("accuracy", accuracy == null ? 0.0 : accuracy);
        p.put("attributes", attributes == null ? Map.of() : attributes);
        positions.put(deviceId, p);
        history.computeIfAbsent(deviceId, k -> new CopyOnWriteArrayList<>()).add(p);
        Map<String, Object> d = devices.get(deviceId);
        d.put("positionId", pid);
        setStatus(deviceId, "online", OffsetDateTime.now(ZoneOffset.UTC));
    }

    @Override
    public void close() {
        server.stop(0);
    }

    // ------------------------------------------------------------------ HTTP

    /** Waits until requests still being answered (for example slow ones from a timeout test) are done. */
    public void awaitIdle() throws InterruptedException {
        long until = System.currentTimeMillis() + 10_000;
        while (inFlight.get() > 0 && System.currentTimeMillis() < until) {
            Thread.sleep(20);
        }
    }

    private void handle(HttpExchange ex) throws IOException {
        inFlight.incrementAndGet();
        try {
            handleRequest(ex);
        } finally {
            inFlight.decrementAndGet();
        }
    }

    private void handleRequest(HttpExchange ex) throws IOException {
        requests.incrementAndGet();
        String method = ex.getRequestMethod();
        String path = ex.getRequestURI().getPath();
        Map<String, List<String>> query = query(ex.getRequestURI().getRawQuery());
        log.add(method + " " + path + (query.isEmpty() ? "" : "?" + ex.getRequestURI().getRawQuery()));
        try {
            if (delayMs > 0) {
                Thread.sleep(delayMs);
            }
            if (unavailable) {
                send(ex, 503, "Service Unavailable");
                return;
            }
            if (!expectedAuth.equals(ex.getRequestHeaders().getFirst("Authorization"))) {
                send(ex, 401, "HTTP 401 Unauthorized");
                return;
            }
            route(ex, method, path, query);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            send(ex, 500, e.toString());
        }
    }

    private void route(HttpExchange ex, String method, String path, Map<String, List<String>> query)
            throws IOException {
        if (path.equals("/api/session") && method.equals("GET")) {
            json(ex, 200, Map.of("id", 7, "name", "FleetPro integration", "email", EMAIL,
                    "administrator", administrator, "readonly", readonly, "deviceReadonly", deviceReadonly,
                    "deviceLimit", deviceLimit));
            return;
        }
        if (path.equals("/api/server") && method.equals("GET")) {
            json(ex, 200, Map.of("id", 1, "readonly", serverReadonly, "deviceReadonly", false,
                    "version", "6.x-simulated"));
            return;
        }
        if (path.equals("/api/permissions") && method.equals("POST")) {
            if (!writable()) {
                send(ex, 400, "SecurityException: Write access denied");
                return;
            }
            permissionGrants.add(readBody(ex));
            send(ex, 204, "");
            return;
        }
        if (path.equals("/api/positions") && method.equals("GET")) {
            List<Map<String, Object>> result = new ArrayList<>();
            if (query.containsKey("deviceId") && query.containsKey("from") && query.containsKey("to")) {
                OffsetDateTime from = OffsetDateTime.parse(query.get("from").getFirst());
                OffsetDateTime to = OffsetDateTime.parse(query.get("to").getFirst());
                for (String id : query.get("deviceId")) {
                    for (Map<String, Object> p : history.getOrDefault(Long.parseLong(id), List.of())) {
                        OffsetDateTime t = OffsetDateTime.parse((String) p.get("fixTime"));
                        if (!t.isBefore(from) && !t.isAfter(to)) {
                            result.add(p);
                        }
                    }
                }
            } else if (query.containsKey("deviceId")) {
                for (String id : query.get("deviceId")) {
                    Map<String, Object> p = positions.get(Long.parseLong(id));
                    if (p != null) {
                        result.add(p);
                    }
                }
            } else if (query.containsKey("id")) {
                for (String id : query.get("id")) {
                    positions.values().stream().filter(p -> String.valueOf(p.get("id")).equals(id))
                            .forEach(result::add);
                }
            } else {
                result.addAll(positions.values());
            }
            json(ex, 200, result);
            return;
        }
        if (path.equals("/api/devices")) {
            switch (method) {
                case "GET" -> {
                    List<Map<String, Object>> result = devices.values().stream()
                            .filter(d -> !query.containsKey("uniqueId")
                                    || query.get("uniqueId").contains(String.valueOf(d.get("uniqueId"))))
                            .filter(d -> !query.containsKey("id")
                                    || query.get("id").contains(String.valueOf(d.get("id"))))
                            .sorted((a, b) -> Long.compare(((Number) a.get("id")).longValue(),
                                    ((Number) b.get("id")).longValue()))
                            .toList();
                    json(ex, 200, result);
                }
                case "POST" -> create(ex);
                default -> send(ex, 405, "");
            }
            return;
        }
        if (path.startsWith("/api/devices/")) {
            long id = Long.parseLong(path.substring("/api/devices/".length()));
            Map<String, Object> existing = devices.get(id);
            if (existing == null) {
                send(ex, 404, "");
                return;
            }
            if (!writable()) {
                send(ex, 400, "SecurityException: Write access denied");
                return;
            }
            switch (method) {
                case "PUT" -> {
                    Map<String, Object> body = readBody(ex);
                    String uniqueId = String.valueOf(body.get("uniqueId"));
                    boolean clash = devices.values().stream().anyMatch(d -> !d.get("id").equals(existing.get("id"))
                            && uniqueId.equals(d.get("uniqueId")));
                    if (clash) {
                        send(ex, 400, "Duplicate entry '" + uniqueId + "' for key 'uniqueid'");
                        return;
                    }
                    existing.putAll(body);
                    existing.put("id", id);
                    json(ex, 200, existing);
                }
                case "DELETE" -> {
                    devices.remove(id);
                    positions.remove(id);
                    send(ex, 204, "");
                }
                default -> send(ex, 405, "");
            }
            return;
        }
        send(ex, 404, "");
    }

    private boolean writable() {
        return administrator || !(readonly || deviceReadonly || serverReadonly);
    }

    private void create(HttpExchange ex) throws IOException {
        if (!writable() || (deviceLimit >= 0 && !administrator && devices.size() >= deviceLimit)) {
            send(ex, 400, "SecurityException: Write access denied");
            return;
        }
        Map<String, Object> body = readBody(ex);
        String uniqueId = String.valueOf(body.get("uniqueId"));
        if (devices.values().stream().anyMatch(d -> uniqueId.equals(d.get("uniqueId")))) {
            send(ex, 400, "Duplicate entry '" + uniqueId + "' for key 'uniqueid'");
            return;
        }
        boolean fail = failNextCreates.getAndUpdate(n -> Math.max(0, n - 1)) > 0;
        if (fail && !failCreateAfterSave) {
            send(ex, 500, "Simulated failure before saving");
            return;
        }
        long id = addDevice(String.valueOf(body.get("name")), uniqueId);
        Map<String, Object> d = devices.get(id);
        for (String key : List.of("phone", "model", "category")) {
            if (body.get(key) != null) {
                d.put(key, body.get(key));
            }
        }
        d.put("attributes", new HashMap<>());
        if (fail) {
            send(ex, 500, "Simulated failure after saving");
            return;
        }
        json(ex, 200, d);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> readBody(HttpExchange ex) throws IOException {
        byte[] bytes = ex.getRequestBody().readAllBytes();
        return bytes.length == 0 ? new HashMap<>() : JSON.readValue(bytes, LinkedHashMap.class);
    }

    private static Map<String, List<String>> query(String raw) {
        Map<String, List<String>> result = new HashMap<>();
        if (raw == null || raw.isEmpty()) {
            return result;
        }
        for (String part : raw.split("&")) {
            String[] kv = part.split("=", 2);
            String key = URLDecoder.decode(kv[0], StandardCharsets.UTF_8);
            String value = kv.length > 1 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "";
            result.computeIfAbsent(key, k -> new ArrayList<>()).add(value);
        }
        return result;
    }

    private static void json(HttpExchange ex, int status, Object body) throws IOException {
        byte[] bytes = JSON.writeValueAsBytes(body);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static void send(HttpExchange ex, int status, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "text/plain");
        if (status == 204) {
            ex.sendResponseHeaders(204, -1);
            ex.close();
            return;
        }
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }
}
