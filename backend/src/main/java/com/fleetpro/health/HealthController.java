package com.fleetpro.health;

import java.time.Instant;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fleetpro.traccar.TraccarClient;

/**
 * Public liveness ({@code /api/health}) and readiness ({@code /api/health/ready}) endpoints.
 * Liveness It reports whether Traccar is configured but does not
 * call Traccar, so it stays fast and reveals no fleet data or configuration values.
 */
@RestController
public class HealthController {

    private final TraccarClient traccarClient;
    private final JdbcTemplate jdbc;

    public HealthController(TraccarClient traccarClient, JdbcTemplate jdbc) {
        this.traccarClient = traccarClient;
        this.jdbc = jdbc;
    }

    @GetMapping("/api/health")
    public HealthResponse health() {
        return new HealthResponse("UP", "fleetpro-backend", traccarClient.isConfigured(), Instant.now());
    }

    /**
     * Readiness: 200 when the database answers, otherwise 503. Use it for load-balancer or uptime checks that
     * should fail while the database is unreachable. No error details are returned.
     */
    @GetMapping("/api/health/ready")
    public ResponseEntity<ReadyResponse> ready() {
        boolean database;
        try {
            Integer one = jdbc.queryForObject("SELECT 1", Integer.class);
            database = one != null && one == 1;
        } catch (RuntimeException e) {
            database = false;
        }
        return ResponseEntity.status(database ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE)
                .body(new ReadyResponse(database ? "UP" : "DOWN", database, Instant.now()));
    }

    public record ReadyResponse(String status, boolean database, Instant timestamp) {
    }

    public record HealthResponse(String status, String service, boolean traccarConfigured, Instant timestamp) {
    }
}
