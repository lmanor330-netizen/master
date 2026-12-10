package com.fleetpro.gps;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.fleetpro.traccar.TraccarClient;
import com.fleetpro.traccar.dto.TraccarDevice;
import com.fleetpro.traccar.dto.TraccarPosition;

/**
 * All devices and their latest positions, fetched from Traccar in two batched calls and shared for
 * {@link #TTL} by live tracking, the device pages and synchronization. Concurrent callers wait for one
 * fetch instead of starting their own, so many open browsers never multiply upstream requests.
 */
@Component
public class TraccarSnapshotCache {

    public static final Duration TTL = Duration.ofSeconds(10);

    /** One consistent view of the GPS server. */
    public record Snapshot(Instant fetchedAt, List<TraccarDevice> devices, Map<Long, TraccarPosition> positions) {

        public Map<Long, TraccarDevice> devicesById() {
            return devices.stream().collect(Collectors.toMap(TraccarDevice::id, Function.identity(), (a, b) -> a));
        }
    }

    private final TraccarClient traccar;
    private final Clock clock;
    private volatile Snapshot current;

    @Autowired
    public TraccarSnapshotCache(TraccarClient traccar) {
        this(traccar, Clock.systemUTC());
    }

    TraccarSnapshotCache(TraccarClient traccar, Clock clock) {
        this.traccar = traccar;
        this.clock = clock;
    }

    public boolean isConfigured() {
        return traccar.isConfigured();
    }

    /** A snapshot at most {@link #TTL} old. Throws {@link com.fleetpro.traccar.TraccarException} on failure. */
    public Snapshot get() {
        Snapshot s = current;
        if (s != null && s.fetchedAt().plus(TTL).isAfter(clock.instant())) {
            return s;
        }
        synchronized (this) {
            s = current;
            if (s != null && s.fetchedAt().plus(TTL).isAfter(clock.instant())) {
                return s;
            }
            return fetch();
        }
    }

    /** Always fetches (manual synchronization). */
    public synchronized Snapshot refresh() {
        return fetch();
    }

    /** Drops the cached snapshot, for example after a device was created or deleted. */
    public void invalidate() {
        current = null;
    }

    private Snapshot fetch() {
        List<TraccarDevice> devices = traccar.getDevices();
        Map<Long, TraccarPosition> positions = traccar.getLatestPositions().stream()
                .collect(Collectors.toMap(TraccarPosition::deviceId, Function.identity(),
                        (a, b) -> a.id() >= b.id() ? a : b));
        Snapshot s = new Snapshot(clock.instant(), devices, positions);
        current = s;
        return s;
    }
}
