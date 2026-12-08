package com.fleetpro.traccar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import com.fleetpro.config.TraccarClientConfig;
import com.fleetpro.config.TraccarProperties;
import com.sun.net.httpserver.HttpServer;

/**
 * Exercises the real JDK HTTP client configuration against a local fake Traccar server
 * to prove the configured timeouts are applied.
 */
class TraccarClientTimeoutTest {

    private HttpServer server;
    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void tearDown() {
        release.countDown();
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void slowTraccarResponseTriggersReadTimeout() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/devices", exchange -> {
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.start();

        TraccarClient client = clientFor("http://127.0.0.1:" + server.getAddress().getPort(), Duration.ofMillis(300));

        long start = System.nanoTime();
        assertThatThrownBy(client::getDevices).isInstanceOf(TraccarException.Timeout.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
    }

    @Test
    void fastTraccarResponseSucceeds() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/positions", exchange -> {
            byte[] body = TraccarTestData.json("positions.json").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();

        TraccarClient client = clientFor("http://127.0.0.1:" + server.getAddress().getPort(), Duration.ofSeconds(2));

        assertThat(client.getLatestPositions()).hasSize(3);
    }

    @Test
    void closedPortMapsToUnavailable() throws IOException {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        TraccarClient client = clientFor("http://127.0.0.1:" + port, Duration.ofSeconds(1));

        assertThatThrownBy(client::getDevices).isInstanceOf(TraccarException.Unavailable.class);
    }

    private static TraccarClient clientFor(String url, Duration readTimeout) {
        TraccarProperties properties = TraccarTestData.configuredProperties(url, Duration.ofSeconds(1), readTimeout);
        return new TraccarClient(TraccarClientConfig.configure(RestClient.builder(), properties).build(), properties);
    }
}
