package com.fleetpro.gps;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fleetpro.fleet.vehicle.Vehicle;
import com.fleetpro.fleet.vehicle.VehicleRepository;
import com.fleetpro.fleet.vehicle.VehicleStatus;
import com.fleetpro.gps.DemoGpsGenerator.DemoInput;
import com.fleetpro.gps.LiveSnapshot.Counts;
import com.fleetpro.gps.LiveSnapshot.LiveVehicle;
import com.fleetpro.gps.LiveSnapshot.Source;
import com.fleetpro.settings.SettingsService;
import com.fleetpro.traccar.TraccarClient;
import com.fleetpro.traccar.TraccarException;

/**
 * Builds the live fleet picture: registered vehicles joined with Traccar devices by device id.
 * Traccar devices not yet registered are included so a Traccar-only fleet works immediately.
 * Traccar responses are cached for {@link #CACHE_TTL} so several open dashboards cause one upstream call.
 */
@Service
public class LiveService {

    static final int REFRESH_SECONDS = 15;
    static final Duration CACHE_TTL = Duration.ofSeconds(10);

    private final GpsService gps;
    private final TraccarClient traccar;
    private final VehicleRepository vehicles;
    private final SettingsService settings;
    private final Clock clock;

    private record Cached(Instant at, List<GpsDeviceDto> devices) {
    }

    private volatile Cached cache;

    @Autowired
    public LiveService(GpsService gps, TraccarClient traccar, VehicleRepository vehicles, SettingsService settings) {
        this(gps, traccar, vehicles, settings, Clock.systemUTC());
    }

    LiveService(GpsService gps, TraccarClient traccar, VehicleRepository vehicles, SettingsService settings,
            Clock clock) {
        this.gps = gps;
        this.traccar = traccar;
        this.vehicles = vehicles;
        this.settings = settings;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public LiveSnapshot snapshot() {
        OffsetDateTime now = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC);
        List<Vehicle> fleet = vehicles.findAll(Sort.by("registrationNumber")).stream()
                .filter(v -> v.getStatus() != VehicleStatus.INACTIVE)
                .toList();

        if (!traccar.isConfigured()) {
            if (settings.general().demoMode()) {
                List<DemoInput> input = fleet.stream().map(v -> new DemoInput(v.getId(), v.getRegistrationNumber(),
                        v.getName(), v.getDriver() == null ? null : v.getDriver().getName())).toList();
                List<LiveVehicle> demo = DemoGpsGenerator.generate(input, now);
                return new LiveSnapshot(Source.DEMO,
                        "Demo mode: positions are simulated, not real GPS data. Configure Traccar in Settings for live tracking.",
                        now, REFRESH_SECONDS, Counts.of(demo), demo);
            }
            return unavailable(fleet, now, "GPS tracking is not configured. An administrator can connect Traccar "
                    + "in Settings, or enable demo mode.");
        }

        List<GpsDeviceDto> devices;
        try {
            devices = devices(now.toInstant());
        } catch (TraccarException e) {
            return unavailable(fleet, now, e.getMessage() + ". Showing registered vehicles without live positions.");
        }

        Map<Long, GpsDeviceDto> byDevice = devices.stream()
                .collect(Collectors.toMap(GpsDeviceDto::id, Function.identity(), (a, b) -> a));
        Set<Long> linked = new HashSet<>();
        List<LiveVehicle> result = new ArrayList<>();
        for (Vehicle v : fleet) {
            String driver = v.getDriver() == null ? null : v.getDriver().getName();
            Long deviceId = v.getTraccarDeviceId();
            if (deviceId == null) {
                result.add(new LiveVehicle(v.getId(), null, v.getRegistrationNumber(), v.getName(), driver,
                        LiveStatus.NO_GPS, null, null, null, null, null, null, false));
                continue;
            }
            linked.add(deviceId);
            GpsDeviceDto device = byDevice.get(deviceId);
            if (device == null) {
                result.add(new LiveVehicle(v.getId(), deviceId, v.getRegistrationNumber(), v.getName(), driver,
                        LiveStatus.UNKNOWN, null, null, null, null, "GPS device not found in Traccar", null, false));
            } else {
                result.add(toLive(v.getId(), v.getRegistrationNumber(), v.getName(), driver, device));
            }
        }
        for (GpsDeviceDto device : devices) {
            if (!linked.contains(device.id())) {
                result.add(toLive(null, null, device.name(), null, device));
            }
        }
        result.sort(Comparator.comparing(LiveService::label, String.CASE_INSENSITIVE_ORDER));
        return new LiveSnapshot(Source.LIVE, null, now, REFRESH_SECONDS, Counts.of(result), result);
    }

    private List<GpsDeviceDto> devices(Instant now) {
        Cached current = cache;
        if (current != null && current.at().plus(CACHE_TTL).isAfter(now)) {
            return current.devices();
        }
        List<GpsDeviceDto> fresh = gps.getVehicles();
        cache = new Cached(now, fresh);
        return fresh;
    }

    private static LiveSnapshot unavailable(List<Vehicle> fleet, OffsetDateTime now, String message) {
        List<LiveVehicle> list = fleet.stream()
                .map(v -> new LiveVehicle(v.getId(), v.getTraccarDeviceId(), v.getRegistrationNumber(), v.getName(),
                        v.getDriver() == null ? null : v.getDriver().getName(),
                        v.getTraccarDeviceId() == null ? LiveStatus.NO_GPS : LiveStatus.UNKNOWN,
                        null, null, null, null, null, null, false))
                .toList();
        return new LiveSnapshot(Source.UNAVAILABLE, message, now, REFRESH_SECONDS, Counts.of(list), list);
    }

    private static LiveVehicle toLive(Long vehicleId, String registration, String name, String driver,
            GpsDeviceDto device) {
        GpsPositionDto p = device.position();
        LiveStatus status = switch (device.status()) {
            case MOVING -> LiveStatus.MOVING;
            case PARKED -> LiveStatus.PARKED;
            case OFFLINE -> LiveStatus.OFFLINE;
            case UNKNOWN -> LiveStatus.UNKNOWN;
        };
        return new LiveVehicle(vehicleId, device.id(), registration, name, driver, status,
                p == null ? null : p.speedKmh(), p == null ? null : p.latitude(), p == null ? null : p.longitude(),
                p == null ? null : p.course(), p == null ? null : p.address(),
                p != null && p.fixTime() != null ? p.fixTime() : device.lastUpdate(), false);
    }

    private static String label(LiveVehicle v) {
        return v.registrationNumber() != null ? v.registrationNumber() : v.name() == null ? "" : v.name();
    }
}
