package com.fleetpro.health;

import java.time.Instant;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fleetpro.traccar.TraccarClient;

/**
 * Public liveness endpoint. It reports whether Traccar is configured but does not
 * call Traccar, so it stays fast and reveals no fleet data or configuration values.
 */
@RestController
public class HealthController {

    private final TraccarClient traccarClient;

    public HealthController(TraccarClient traccarClient) {
        this.traccarClient = traccarClient;
    }

    @GetMapping("/api/health")
    public HealthResponse health() {
        return new HealthResponse("UP", "fleetpro-backend", traccarClient.isConfigured(), Instant.now());
    }

    public record HealthResponse(String status, String service, boolean traccarConfigured, Instant timestamp) {
    }
}
