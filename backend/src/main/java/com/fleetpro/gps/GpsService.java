package com.fleetpro.gps;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.fleetpro.traccar.TraccarClient;
import com.fleetpro.traccar.dto.TraccarDevice;
import com.fleetpro.traccar.dto.TraccarPosition;

/** Combines Traccar devices and positions into FleetPro vehicle views. */
@Service
public class GpsService {

    static final double KNOTS_TO_KMH = 1.852;
    /** Below this speed a vehicle without a motion flag is considered parked (GPS jitter). */
    static final double MOVING_THRESHOLD_KMH = 5.0;

    private final TraccarClient traccarClient;

    public GpsService(TraccarClient traccarClient) {
        this.traccarClient = traccarClient;
    }

    public List<GpsDeviceDto> getVehicles() {
        List<TraccarDevice> devices = traccarClient.getDevices();
        Map<Long, TraccarPosition> positionsByDevice = latestPositionsByDevice();
        return devices.stream()
                .map(device -> toVehicle(device, positionsByDevice.get(device.id())))
                .sorted(Comparator.comparing(GpsDeviceDto::name, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)))
                .toList();
    }

    public GpsDeviceDto getVehicle(long id) {
        TraccarDevice device = traccarClient.getDevice(id).orElseThrow(() -> new GpsDeviceNotFoundException(id));
        return toVehicle(device, findPosition(device).orElse(null));
    }

    public List<GpsPositionDto> getLatestPositions() {
        return traccarClient.getLatestPositions().stream()
                .map(GpsService::toPosition)
                .sorted(Comparator.comparingLong(GpsPositionDto::vehicleId))
                .toList();
    }

    public GpsPositionDto getLatestPosition(long vehicleId) {
        TraccarDevice device = traccarClient.getDevice(vehicleId)
                .orElseThrow(() -> new GpsDeviceNotFoundException(vehicleId));
        return findPosition(device).map(GpsService::toPosition).orElse(null);
    }

    private Optional<TraccarPosition> findPosition(TraccarDevice device) {
        Long positionId = device.positionId();
        if (positionId == null || positionId <= 0) {
            return Optional.empty();
        }
        return traccarClient.getPosition(positionId);
    }

    private Map<Long, TraccarPosition> latestPositionsByDevice() {
        return traccarClient.getLatestPositions().stream()
                .collect(Collectors.toMap(
                        TraccarPosition::deviceId,
                        Function.identity(),
                        (a, b) -> a.id() >= b.id() ? a : b));
    }

    static GpsDeviceDto toVehicle(TraccarDevice device, TraccarPosition position) {
        GpsPositionDto positionDto = (position == null) ? null : toPosition(position);
        boolean disabled = Boolean.TRUE.equals(device.disabled());
        return new GpsDeviceDto(
                device.id(),
                device.name(),
                device.uniqueId(),
                device.category(),
                device.model(),
                disabled,
                device.status(),
                deriveStatus(device, position),
                device.lastUpdate(),
                positionDto);
    }

    static GpsPositionDto toPosition(TraccarPosition p) {
        return new GpsPositionDto(
                p.deviceId(),
                p.latitude(),
                p.longitude(),
                knotsToKmh(p.speed()),
                p.course(),
                p.altitude(),
                p.address(),
                Boolean.TRUE.equals(p.valid()),
                p.fixTime(),
                p.serverTime());
    }

    static GpsStatus deriveStatus(TraccarDevice device, TraccarPosition position) {
        if (Boolean.TRUE.equals(device.disabled()) || !"online".equalsIgnoreCase(device.status())) {
            return GpsStatus.OFFLINE;
        }
        if (position == null) {
            return GpsStatus.UNKNOWN;
        }
        Object motion = position.attributes().get("motion");
        boolean moving = motion instanceof Boolean m ? m : knotsToKmh(position.speed()) >= MOVING_THRESHOLD_KMH;
        if (moving) {
            return GpsStatus.MOVING;
        }
        // Idling needs a real ignition reading; it is never inferred.
        return Boolean.TRUE.equals(position.attributes().get("ignition")) ? GpsStatus.IDLING : GpsStatus.PARKED;
    }

    public static double knotsToKmh(Double knots) {
        if (knots == null || knots.isNaN() || knots < 0) {
            return 0.0;
        }
        return Math.round(knots * KNOTS_TO_KMH * 10.0) / 10.0;
    }
}
