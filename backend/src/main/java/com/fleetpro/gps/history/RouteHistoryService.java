package com.fleetpro.gps.history;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fleetpro.common.BadRequestException;
import com.fleetpro.common.NotFoundException;
import com.fleetpro.fleet.vehicle.Vehicle;
import com.fleetpro.fleet.vehicle.VehicleRepository;
import com.fleetpro.gps.device.GpsDevice;
import com.fleetpro.gps.device.GpsDeviceRepository;
import com.fleetpro.settings.SettingsService;
import com.fleetpro.tenant.TenantContext;
import com.fleetpro.traccar.TraccarClient;
import com.fleetpro.traccar.TraccarException;
import com.fleetpro.traccar.dto.TraccarPosition;

/**
 * Route history from the positions the GPS server stored. Nothing is interpolated or invented: points the device
 * marked invalid, (0, 0) fixes and physically impossible jumps are left out and counted. Ranges are bounded and
 * long routes are thinned for the map (the table and CSV keep every point).
 */
@Service
public class RouteHistoryService {

    /** Below this speed a vehicle counts as stopped. */
    static final double STOPPED_KMH = 3;
    /** Jumps implying more than this are GPS glitches. */
    static final double MAX_PLAUSIBLE_KMH = 300;
    /** Gaps longer than this are not counted as moving time. */
    static final Duration MAX_GAP = Duration.ofMinutes(10);
    static final double KNOTS_TO_KMH = 1.852;

    public enum Source { LIVE, UNAVAILABLE }

    public record RoutePoint(OffsetDateTime time, double latitude, double longitude, Double speedKmh, Double course,
            Boolean ignition, Double accuracy, String address) {
    }

    public record Stop(OffsetDateTime start, OffsetDateTime end, long durationSeconds, double latitude,
            double longitude, String address, Boolean ignition) {
    }

    public record IgnitionEvent(OffsetDateTime time, boolean on, double latitude, double longitude) {
    }

    /**
     * @param distanceKm       straight lines between the kept GPS points
     * @param serverDistanceKm difference of the GPS server's own odometer ({@code totalDistance}) when it reports one
     */
    public record Summary(double distanceKm, Double serverDistanceKm, long durationSeconds, long movingSeconds,
            long stoppedSeconds, Double maxSpeedKmh, Double averageMovingSpeedKmh, int stopCount,
            OffsetDateTime firstFix, OffsetDateTime lastFix) {
    }

    public record RouteHistory(Source source, String message, Long vehicleId, String vehicleLabel, Long gpsDeviceId,
            OffsetDateTime from, OffsetDateTime to, int minStopMinutes, int receivedPoints, int totalPoints,
            int discardedPoints, int returnedPoints, boolean downsampled, Summary summary, RoutePoint start,
            RoutePoint end, List<RoutePoint> points, List<Stop> stops, List<IgnitionEvent> ignitionEvents) {
    }

    /** Cleaned points of one request, kept briefly so paging the table and exporting do not refetch. */
    record Loaded(Instant loadedAt, int received, int discarded, List<RoutePoint> points, Double serverDistance) {
    }

    private record Target(Long vehicleId, String label, Long gpsDeviceId, long traccarDeviceId) {
    }

    private final TraccarClient traccar;
    private final VehicleRepository vehicles;
    private final GpsDeviceRepository devices;
    private final SettingsService settings;
    private final int maxDays;
    private final int maxMapPoints;
    private final Map<String, Loaded> recent = new LinkedHashMap<>(8, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Loaded> eldest) {
            return size() > 4;
        }
    };

    public RouteHistoryService(TraccarClient traccar, VehicleRepository vehicles, GpsDeviceRepository devices,
            SettingsService settings, @Value("${fleetpro.history.max-days:7}") int maxDays,
            @Value("${fleetpro.history.max-map-points:3000}") int maxMapPoints) {
        this.traccar = traccar;
        this.vehicles = vehicles;
        this.devices = devices;
        this.settings = settings;
        this.maxDays = maxDays;
        this.maxMapPoints = maxMapPoints;
    }

    public int maxDays() {
        return maxDays;
    }

    @Transactional(readOnly = true)
    public RouteHistory history(Long vehicleId, Long gpsDeviceId, OffsetDateTime from, OffsetDateTime to,
            Integer minStopMinutes) {
        checkRange(from, to);
        int minStop = minStopMinutes == null ? 5 : Math.max(1, Math.min(240, minStopMinutes));
        Target target = target(vehicleId, gpsDeviceId);
        OffsetDateTime f = from.withOffsetSameInstant(ZoneOffset.UTC);
        OffsetDateTime t = to.withOffsetSameInstant(ZoneOffset.UTC);
        String unavailable = unavailableReason(target);
        if (unavailable != null) {
            return empty(target, f, t, minStop, unavailable);
        }
        Loaded loaded;
        try {
            loaded = load(target.traccarDeviceId(), f.toInstant(), t.toInstant());
        } catch (TraccarException e) {
            return empty(target, f, t, minStop, "Route history could not be read from the GPS server: "
                    + e.getMessage());
        }
        List<RoutePoint> points = loaded.points();
        List<Stop> stops = stops(points, Duration.ofMinutes(minStop));
        List<IgnitionEvent> ignition = ignitionEvents(points);
        Summary summary = summary(points, stops, loaded.serverDistance());
        List<RoutePoint> map = downsample(points, stops, maxMapPoints);
        String message = points.isEmpty()
                ? "The GPS server has no valid positions for this vehicle in the selected period."
                : null;
        return new RouteHistory(Source.LIVE, message, target.vehicleId(), target.label(), target.gpsDeviceId(), f, t,
                minStop, loaded.received(), points.size(), loaded.discarded(), map.size(), map.size() < points.size(),
                summary, points.isEmpty() ? null : points.getFirst(), points.isEmpty() ? null : points.getLast(), map,
                stops, ignition);
    }

    /** Every kept point, oldest first, for the table and CSV export. */
    @Transactional(readOnly = true)
    public List<RoutePoint> points(Long vehicleId, Long gpsDeviceId, OffsetDateTime from, OffsetDateTime to) {
        checkRange(from, to);
        Target target = target(vehicleId, gpsDeviceId);
        String unavailable = unavailableReason(target);
        if (unavailable != null) {
            throw new BadRequestException(unavailable);
        }
        return load(target.traccarDeviceId(), from.toInstant(), to.toInstant()).points();
    }

    public String label(Long vehicleId, Long gpsDeviceId) {
        return target(vehicleId, gpsDeviceId).label();
    }

    private void checkRange(OffsetDateTime from, OffsetDateTime to) {
        if (from == null || to == null) {
            throw new BadRequestException("Choose the start and end of the period.");
        }
        if (!from.isBefore(to)) {
            throw new BadRequestException("The start of the period must be before its end.");
        }
        if (Duration.between(from, to).compareTo(Duration.ofDays(maxDays)) > 0) {
            throw new BadRequestException("Choose a period of at most " + maxDays + " days.");
        }
    }

    /** The vehicle or device, which the tenant filter restricts to the current organization. */
    private Target target(Long vehicleId, Long gpsDeviceId) {
        if (vehicleId != null) {
            Vehicle v = vehicles.findById(vehicleId).orElseThrow(() -> new NotFoundException("Vehicle", vehicleId));
            GpsDevice d = devices.findByVehicleId(vehicleId).orElse(null);
            if (v.getTraccarDeviceId() == null) {
                return new Target(v.getId(), v.getRegistrationNumber(), d == null ? null : d.getId(), -1);
            }
            return new Target(v.getId(), v.getRegistrationNumber(), d == null ? null : d.getId(),
                    v.getTraccarDeviceId());
        }
        if (gpsDeviceId != null) {
            GpsDevice d = devices.findById(gpsDeviceId)
                    .filter(x -> x.getOrganizationId() == TenantContext.current())
                    .orElseThrow(() -> new NotFoundException("GPS device", gpsDeviceId));
            return new Target(d.getVehicle() == null ? null : d.getVehicle().getId(),
                    d.getVehicle() == null ? d.getName() : d.getVehicle().getRegistrationNumber(), d.getId(),
                    d.getTraccarDeviceId() == null ? -1 : d.getTraccarDeviceId());
        }
        throw new BadRequestException("Choose a vehicle or GPS device.");
    }

    private String unavailableReason(Target target) {
        if (!traccar.isConfigured()) {
            return settings.general().demoMode()
                    ? "Route history is not available in demo mode: demo positions are simulated and no history is recorded."
                    : "GPS tracking is not configured, so there is no route history.";
        }
        if (target.traccarDeviceId() < 0) {
            return "This vehicle has no GPS device registered on the GPS server, so there is no route history.";
        }
        return null;
    }

    private RouteHistory empty(Target target, OffsetDateTime from, OffsetDateTime to, int minStop, String message) {
        return new RouteHistory(Source.UNAVAILABLE, message, target.vehicleId(), target.label(), target.gpsDeviceId(),
                from, to, minStop, 0, 0, 0, 0, false, null, null, null, List.of(), List.of(), List.of());
    }

    private Loaded load(long deviceId, Instant from, Instant to) {
        String key = TenantContext.current() + ":" + deviceId + ":" + from + ":" + to;
        synchronized (recent) {
            Loaded l = recent.get(key);
            if (l != null && l.loadedAt().plusSeconds(120).isAfter(Instant.now())) {
                return l;
            }
        }
        List<TraccarPosition> raw = new ArrayList<>(traccar.getRoute(deviceId, from, to));
        Loaded loaded = clean(raw);
        synchronized (recent) {
            recent.put(key, loaded);
        }
        return loaded;
    }

    /** Package-private for tests. */
    static Loaded clean(List<TraccarPosition> raw) {
        raw.sort(Comparator.comparing(RouteHistoryService::time, Comparator.nullsFirst(Comparator.naturalOrder())));
        List<RoutePoint> kept = new ArrayList<>(raw.size());
        int discarded = 0;
        TraccarPosition last = null;
        Double firstOdometer = null;
        Double lastOdometer = null;
        for (TraccarPosition p : raw) {
            OffsetDateTime time = time(p);
            boolean usable = time != null && !Boolean.FALSE.equals(p.valid())
                    && Math.abs(p.latitude()) <= 90 && Math.abs(p.longitude()) <= 180
                    && !(p.latitude() == 0 && p.longitude() == 0);
            if (usable && last != null) {
                long seconds = Duration.between(time(last), time).toSeconds();
                double km = distanceKm(last.latitude(), last.longitude(), p.latitude(), p.longitude());
                if (seconds <= 0 ? km > 0.5 : km / (seconds / 3600.0) > MAX_PLAUSIBLE_KMH) {
                    usable = false;
                }
            }
            if (!usable) {
                discarded++;
                continue;
            }
            Object ign = p.attributes().get("ignition");
            Object odo = p.attributes().get("totalDistance");
            if (odo instanceof Number n && Double.isFinite(n.doubleValue())) {
                if (firstOdometer == null) {
                    firstOdometer = n.doubleValue();
                }
                lastOdometer = n.doubleValue();
            }
            kept.add(new RoutePoint(time, p.latitude(), p.longitude(),
                    p.speed() == null ? null : round(p.speed() * KNOTS_TO_KMH, 1), p.course(),
                    ign instanceof Boolean b ? b : null,
                    p.accuracy() == null || p.accuracy() <= 0 ? null : p.accuracy(), blankToNull(p.address())));
            last = p;
        }
        Double serverKm = firstOdometer != null && lastOdometer != null && lastOdometer >= firstOdometer
                ? round((lastOdometer - firstOdometer) / 1000.0, 2) : null;
        return new Loaded(Instant.now(), raw.size(), discarded, List.copyOf(kept), serverKm);
    }

    static List<Stop> stops(List<RoutePoint> points, Duration minimum) {
        List<Stop> stops = new ArrayList<>();
        int i = 0;
        while (i < points.size()) {
            if (!stopped(points.get(i))) {
                i++;
                continue;
            }
            int j = i;
            while (j + 1 < points.size() && stopped(points.get(j + 1))) {
                j++;
            }
            RoutePoint first = points.get(i);
            // The stop ends when the vehicle is next seen moving (or at the last stopped point).
            OffsetDateTime end = j + 1 < points.size() ? points.get(j + 1).time() : points.get(j).time();
            long seconds = Duration.between(first.time(), end).toSeconds();
            if (seconds >= minimum.toSeconds()) {
                Boolean ign = null;
                for (int k = i; k <= j; k++) {
                    if (points.get(k).ignition() != null) {
                        ign = points.get(k).ignition();
                    }
                }
                stops.add(new Stop(first.time(), end, seconds, first.latitude(), first.longitude(), first.address(),
                        ign));
            }
            i = j + 1;
        }
        return stops;
    }

    private static boolean stopped(RoutePoint p) {
        return p.speedKmh() != null && p.speedKmh() < STOPPED_KMH;
    }

    static List<IgnitionEvent> ignitionEvents(List<RoutePoint> points) {
        List<IgnitionEvent> events = new ArrayList<>();
        Boolean state = null;
        for (RoutePoint p : points) {
            if (p.ignition() == null) {
                continue;
            }
            if (state != null && !state.equals(p.ignition())) {
                events.add(new IgnitionEvent(p.time(), p.ignition(), p.latitude(), p.longitude()));
            }
            state = p.ignition();
        }
        return events;
    }

    static Summary summary(List<RoutePoint> points, List<Stop> stops, Double serverKm) {
        if (points.isEmpty()) {
            return new Summary(0, serverKm, 0, 0, 0, null, null, 0, null, null);
        }
        double km = 0;
        long moving = 0;
        Double max = null;
        for (int i = 1; i < points.size(); i++) {
            RoutePoint a = points.get(i - 1);
            RoutePoint b = points.get(i);
            km += distanceKm(a.latitude(), a.longitude(), b.latitude(), b.longitude());
            Duration gap = Duration.between(a.time(), b.time());
            if (a.speedKmh() != null && a.speedKmh() >= STOPPED_KMH && gap.compareTo(MAX_GAP) <= 0) {
                moving += gap.toSeconds();
            }
        }
        for (RoutePoint p : points) {
            if (p.speedKmh() != null && (max == null || p.speedKmh() > max)) {
                max = p.speedKmh();
            }
        }
        long total = Duration.between(points.getFirst().time(), points.getLast().time()).toSeconds();
        long stopped = stops.stream().mapToLong(Stop::durationSeconds).sum();
        Double avg = moving > 0 ? round(km / (moving / 3600.0), 1) : null;
        return new Summary(round(km, 2), serverKm, total, moving, stopped, max, avg, stops.size(),
                points.getFirst().time(), points.getLast().time());
    }

    /** At most {@code max} points for the map, always keeping the ends, stop boundaries and ignition changes. */
    static List<RoutePoint> downsample(List<RoutePoint> points, List<Stop> stops, int max) {
        if (points.size() <= max) {
            return points;
        }
        java.util.Set<OffsetDateTime> keep = new java.util.HashSet<>();
        stops.forEach(s -> {
            keep.add(s.start());
            keep.add(s.end());
        });
        int stride = (int) Math.ceil(points.size() / (double) max);
        List<RoutePoint> out = new ArrayList<>(max + keep.size() + 2);
        Boolean ign = null;
        for (int i = 0; i < points.size(); i++) {
            RoutePoint p = points.get(i);
            boolean ignitionChange = p.ignition() != null && ign != null && !ign.equals(p.ignition());
            if (p.ignition() != null) {
                ign = p.ignition();
            }
            if (i == 0 || i == points.size() - 1 || i % stride == 0 || ignitionChange || keep.contains(p.time())) {
                out.add(p);
            }
        }
        return out;
    }

    static double distanceKm(double lat1, double lon1, double lat2, double lon2) {
        double r = 6371.0088;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2) + Math.cos(Math.toRadians(lat1))
                * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * r * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    private static OffsetDateTime time(TraccarPosition p) {
        OffsetDateTime t = p.fixTime() != null ? p.fixTime() : p.deviceTime();
        return t == null ? null : t.withOffsetSameInstant(ZoneOffset.UTC);
    }

    private static double round(double v, int digits) {
        double f = Math.pow(10, digits);
        return Math.round(v * f) / f;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
