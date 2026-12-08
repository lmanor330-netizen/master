package com.fleetpro.support;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;

import com.fleetpro.traccar.TraccarTestData;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/** A local stand-in for a Traccar server: checks Basic credentials and serves the test fixtures. */
public final class FakeTraccar implements AutoCloseable {

    public static final String EMAIL = "fleet-reader@test.invalid";
    public static final String PASSWORD = "fake-traccar-password-1";

    private final HttpServer server;
    public final AtomicInteger requests = new AtomicInteger();

    public FakeTraccar() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String expected = "Basic " + Base64.getEncoder()
                .encodeToString((EMAIL + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8));
        server.createContext("/api/", exchange -> {
            requests.incrementAndGet();
            if (!expected.equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                send(exchange, 401, "{\"error\":\"unauthorized\"}");
                return;
            }
            String path = exchange.getRequestURI().getPath();
            switch (path) {
                case "/api/devices" -> send(exchange, 200, TraccarTestData.json("devices.json"));
                case "/api/positions" -> send(exchange, 200, TraccarTestData.json("positions.json"));
                default -> send(exchange, 404, "{}");
            }
        });
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
