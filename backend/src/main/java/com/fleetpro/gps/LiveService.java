package com.fleetpro.gps;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
import com.fleetpro.config.GpsProperties;
import com.fleetpro.gps.TraccarSnapshotCache.Snapshot;
import com.fleetpro.gps.device.GpsDevice;
import com.fleetpro.gps.device.GpsDeviceRepository;
import com.fleetpro.gps.device.OrganizationContext;
import com.fleetpro.settings.SettingsService;
import com.fleetpro.traccar.TraccarException;
import com.fleetpro.traccar.dto.TraccarDevice;
import com.fleetpro.traccar.dto.TraccarPosition;

/**
 * Builds the live fleet picture: registered vehicles joined with Traccar devices by device id.
 * Traccar devices not linked to a vehicle are included so a Traccar-only fleet works immediately; devices
 * removed from FleetPro (archived) are left out. Traccar data comes from {@link TraccarSnapshotCache}, so
 * several open dashboards cause one pair of upstream calls per cache period.
 */
@Service
public class LiveService {

    static final int REFRESH_SECONDS = 15;

    private final TraccarSnapshotCache cache;
    private final VehicleRepository vehicles;
    private final GpsDeviceRepository devices;
    private final OrganizationContext organization;
    private final SettingsService settings;
    private final Duration staleAfter;
    private final Clock clock;

    @Autowired
    public LiveService(TraccarSnapshotCache cache, VehicleRepository vehicles, GpsDeviceRepository devices,
            OrganizationContext organization, SettingsService settings, GpsProperties gps) {
        this(cache, vehicles, devices, organization, settings, gps.staleAfter(), Clock.systemUTC());
    }

    LiveService(TraccarSnapshotCache cache, VehicleRepository vehicles, GpsDeviceRepository devices,
            OrganizationContext organization, SettingsService settings, Duration staleAfter, Clock clock) {
        this.cache = cache;
        this.vehicles = vehicles;
        this.devices = devices;
        this.organization = organization;
        this.settings = settings;
        this.staleAfter = staleAfter;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public LiveSnapshot snapshot() {
        OffsetDateTime now = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC);
        List<Vehicle> all = vehicles.findAll(Sort.by("registrationNumber"));
        List<Vehicle> fleet = all.stream().filter(v -> v.getStatus() != VehicleStatus.INACTIVE).toList();

        if (!cache.isConfigured()) {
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

        Snapshot snapshot;
        try {
            snapshot = cache.get();
        } catch (TraccarException e) {
            return unavailable(fleet, now, e.getMessage() + ". Showing registered vehicles without live positions.");
        }

        Map<Long, GpsDevice> managed = new HashMap<>();
        Map<Long, GpsDevice> pendingByVehicle = new HashMap<>();
        Set<Long> archived = new HashSet<>();
        for (GpsDevice d : devices.findAllForOrganization(organization.currentOrganizationId())) {
            if (d.getTraccarDeviceId() == null) {
                if (!d.isArchived() && d.getVehicle() != null) {
                    pendingByVehicle.put(d.getVehicle().getId(), d);
                }
                continue;
            }
            if (d.isArchived()) {
                archived.add(d.getTraccarDeviceId());
            } else {
                managed.put(d.getTraccarDeviceId(), d);
            }
        }
        Map<Long, TraccarDevice> byDevice = snapshot.devicesById();
        Set<Long> linked = new HashSet<>();
        all.forEach(v -> {
            if (v.getTraccarDeviceId() != null) {
                linked.add(v.getTraccarDeviceId());
            }
        });
        List<LiveVehicle> result = new ArrayList<>();
        for (Vehicle v : fleet) {
            String driver = v.getDriver() == null ? null : v.getDriver().getName();
            Long deviceId = v.getTraccarDeviceId();
            if (deviceId == null) {
                GpsDevice pending = pendingByVehicle.get(v.getId());
                result.add(new LiveVehicle(v.getId(), null, v.getRegistrationNumber(), v.getName(), driver,
                        LiveStatus.NO_GPS, null, null, null, null, null, null, false,
                        pending == null ? null : pending.getId(), pending == null ? null : pending.getName(), null,
                        null, false, null, null, null, null));
                continue;
            }
            GpsDevice record = managed.get(deviceId);
            TraccarDevice device = byDevice.get(deviceId);
            if (device == null) {
                result.add(new LiveVehicle(v.getId(), deviceId, v.getRegistrationNumber(), v.getName(), driver,
                        LiveStatus.UNKNOWN, null, null, null, null, "GPS device not found on the GPS server", null,
                        false, record == null ? null : record.getId(), record == null ? null : record.getName(),
                        "unknown", null, false, null, null, null, null));
            } else {
                result.add(toLive(v.getId(), v.getRegistrationNumber(), v.getName(), driver, device,
                        snapshot.positions().get(deviceId), record, now));
            }
        }
        for (TraccarDevice device : snapshot.devices()) {
            if (!linked.contains(device.id()) && !archived.contains(device.id())) {
                GpsDevice record = managed.get(device.id());
                result.add(toLive(null, null, record != null ? record.getName() : device.name(), null, device,
                        snapshot.positions().get(device.id()), record, now));
            }
        }
        result.sort(Comparator.comparing(LiveService::label, String.CASE_INSENSITIVE_ORDER));
        return new LiveSnapshot(Source.LIVE, null, now, REFRESH_SECONDS, Counts.of(result), result);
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

    private LiveVehicle toLive(Long vehicleId, String registration, String name, String driver,
            TraccarDevice device, TraccarPosition position, GpsDevice record, OffsetDateTime now) {
        GpsDeviceDto dto = GpsService.toVehicle(device, position);
        GpsPositionDto p = dto.position();
        LiveStatus status = switch (dto.status()) {
            case MOVING -> LiveStatus.MOVING;
            case PARKED -> LiveStatus.PARKED;
            case IDLING -> LiveStatus.IDLING;
            case OFFLINE -> LiveStatus.OFFLINE;
            case UNKNOWN -> LiveStatus.UNKNOWN;
        };
        if (p == null && device.lastUpdate() == null) {
            // Registered but has never reported: nothing to show on the map yet.
            status = LiveStatus.NO_GPS;
        }
        OffsetDateTime fix = p == null ? null : p.fixTime();
        boolean stale = fix != null && fix.plus(staleAfter).isBefore(now);
        Map<String, Object> attributes = position == null ? Map.of() : position.attributes();
        Double accuracy = position == null || position.accuracy() == null || position.accuracy() <= 0 ? null
                : position.accuracy();
        return new LiveVehicle(vehicleId, device.id(), registration, name, driver, status,
                p == null ? null : p.speedKmh(), p == null ? null : p.latitude(), p == null ? null : p.longitude(),
                p == null ? null : p.course(), p == null ? null : p.address(),
                device.lastUpdate() != null ? device.lastUpdate() : fix, false,
                record == null ? null : record.getId(), record != null ? record.getName() : device.name(),
                device.status() == null ? "unknown" : device.status().toLowerCase(java.util.Locale.ROOT), fix, stale,
                accuracy, attributes.get("ignition") instanceof Boolean b ? b : null,
                number(attributes.get("batteryLevel")), number(attributes.get("battery")), number(attributes.get("fuel")));
    }

    private static Double number(Object value) {
        return value instanceof Number n && Double.isFinite(n.doubleValue()) ? n.doubleValue() : null;
    }

    private static String label(LiveVehicle v) {
        return v.registrationNumber() != null ? v.registrationNumber() : v.name() == null ? "" : v.name();
    }
}
