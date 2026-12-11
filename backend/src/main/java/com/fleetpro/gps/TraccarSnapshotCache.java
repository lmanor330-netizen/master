package com.fleetpro.gps;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.fleetpro.tenant.TenantContext;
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
    /** Latest snapshot per organization; one entry per organization with a GPS server. */
    private final Map<Long, Snapshot> current = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Long, Object> locks = new java.util.concurrent.ConcurrentHashMap<>();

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

    /**
     * A snapshot of the current organization's GPS server, at most {@link #TTL} old. Concurrent requests of the
     * same organization share one upstream fetch; other organizations are not blocked. Throws
     * {@link com.fleetpro.traccar.TraccarException} on failure.
     */
    public Snapshot get() {
        long org = TenantContext.current();
        Snapshot s = current.get(org);
        if (s != null && s.fetchedAt().plus(TTL).isAfter(clock.instant())) {
            return s;
        }
        synchronized (lock(org)) {
            s = current.get(org);
            if (s != null && s.fetchedAt().plus(TTL).isAfter(clock.instant())) {
                return s;
            }
            return fetch(org);
        }
    }

    /** Always fetches (manual synchronization). */
    public Snapshot refresh() {
        long org = TenantContext.current();
        synchronized (lock(org)) {
            return fetch(org);
        }
    }

    /**
     * Drops the current organization's snapshot, for example after a device was created or deleted. Outside an
     * organization (tests, platform tasks) all snapshots are dropped.
     */
    public void invalidate() {
        long org = TenantContext.current();
        if (org > 0) {
            current.remove(org);
        } else {
            current.clear();
        }
    }

    private Object lock(long org) {
        return locks.computeIfAbsent(org, k -> new Object());
    }

    private Snapshot fetch(long org) {
        List<TraccarDevice> devices = traccar.getDevices();
        Map<Long, TraccarPosition> positions = traccar.getLatestPositions().stream()
                .collect(Collectors.toMap(TraccarPosition::deviceId, Function.identity(),
                        (a, b) -> a.id() >= b.id() ? a : b));
        Snapshot s = new Snapshot(clock.instant(), devices, positions);
        if (org > 0) {
            current.put(org, s);
        }
        return s;
    }
}
