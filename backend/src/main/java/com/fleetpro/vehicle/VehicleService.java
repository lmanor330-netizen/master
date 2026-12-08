package com.fleetpro.vehicle;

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
public class VehicleService {

    static final double KNOTS_TO_KMH = 1.852;
    /** Below this speed a vehicle without a motion flag is considered parked (GPS jitter). */
    static final double MOVING_THRESHOLD_KMH = 5.0;

    private final TraccarClient traccarClient;

    public VehicleService(TraccarClient traccarClient) {
        this.traccarClient = traccarClient;
    }

    public List<VehicleDto> getVehicles() {
        List<TraccarDevice> devices = traccarClient.getDevices();
        Map<Long, TraccarPosition> positionsByDevice = latestPositionsByDevice();
        return devices.stream()
                .map(device -> toVehicle(device, positionsByDevice.get(device.id())))
                .sorted(Comparator.comparing(VehicleDto::name, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)))
                .toList();
    }

    public VehicleDto getVehicle(long id) {
        TraccarDevice device = traccarClient.getDevice(id).orElseThrow(() -> new VehicleNotFoundException(id));
        return toVehicle(device, findPosition(device).orElse(null));
    }

    public List<VehiclePositionDto> getLatestPositions() {
        return traccarClient.getLatestPositions().stream()
                .map(VehicleService::toPosition)
                .sorted(Comparator.comparingLong(VehiclePositionDto::vehicleId))
                .toList();
    }

    public VehiclePositionDto getLatestPosition(long vehicleId) {
        TraccarDevice device = traccarClient.getDevice(vehicleId)
                .orElseThrow(() -> new VehicleNotFoundException(vehicleId));
        return findPosition(device).map(VehicleService::toPosition).orElse(null);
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

    static VehicleDto toVehicle(TraccarDevice device, TraccarPosition position) {
        VehiclePositionDto positionDto = (position == null) ? null : toPosition(position);
        boolean disabled = Boolean.TRUE.equals(device.disabled());
        return new VehicleDto(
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

    static VehiclePositionDto toPosition(TraccarPosition p) {
        return new VehiclePositionDto(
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

    static VehicleStatus deriveStatus(TraccarDevice device, TraccarPosition position) {
        if (Boolean.TRUE.equals(device.disabled()) || !"online".equalsIgnoreCase(device.status())) {
            return VehicleStatus.OFFLINE;
        }
        if (position == null) {
            return VehicleStatus.UNKNOWN;
        }
        Object motion = position.attributes().get("motion");
        if (motion instanceof Boolean moving) {
            return moving ? VehicleStatus.MOVING : VehicleStatus.PARKED;
        }
        return knotsToKmh(position.speed()) >= MOVING_THRESHOLD_KMH ? VehicleStatus.MOVING : VehicleStatus.PARKED;
    }

    static double knotsToKmh(Double knots) {
        if (knots == null || knots.isNaN() || knots < 0) {
            return 0.0;
        }
        return Math.round(knots * KNOTS_TO_KMH * 10.0) / 10.0;
    }
}
