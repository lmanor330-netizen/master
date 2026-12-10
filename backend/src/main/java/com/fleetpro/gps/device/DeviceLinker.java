package com.fleetpro.gps.device;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.fleetpro.common.ConflictException;
import com.fleetpro.fleet.vehicle.Vehicle;
import com.fleetpro.fleet.vehicle.VehicleRepository;

/**
 * Links GPS devices to vehicles. One device per vehicle and one vehicle per device; every change is
 * recorded in {@code gps_device_assignment} so past trips stay attributable. {@code vehicle.traccar_device_id},
 * which live tracking joins on, is kept in step here and nowhere else.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class DeviceLinker {

    private final GpsDeviceRepository devices;
    private final GpsDeviceAssignmentRepository assignments;
    private final GpsDeviceEventRepository events;
    private final VehicleRepository vehicles;

    public DeviceLinker(GpsDeviceRepository devices, GpsDeviceAssignmentRepository assignments,
            GpsDeviceEventRepository events, VehicleRepository vehicles) {
        this.devices = devices;
        this.assignments = assignments;
        this.events = events;
        this.vehicles = vehicles;
    }

    /**
     * Links {@code device} to {@code vehicle}. If the vehicle already has another device, that device is
     * unlinked when {@code replaceExisting} is true, otherwise the call is refused.
     */
    public void link(GpsDevice device, Vehicle vehicle, boolean replaceExisting, String actor) {
        if (device.getVehicle() != null && Objects.equals(device.getVehicle().getId(), vehicle.getId())) {
            syncVehicleColumn(device);
            return;
        }
        GpsDevice current = devices.findByVehicleId(vehicle.getId())
                .filter(d -> !d.getId().equals(device.getId()))
                .orElse(null);
        if (current != null && !current.isArchived()) {
            if (!replaceExisting) {
                throw new ConflictException("Vehicle " + vehicle.getRegistrationNumber() + " already has GPS device "
                        + current.getName() + ". Choose Replace device on the vehicle, or pick another vehicle.");
            }
            unlink(current, actor, "Replaced by " + device.getName());
        } else if (current != null) {
            unlink(current, actor, null);
        }
        if (vehicle.getTraccarDeviceId() != null
                && !Objects.equals(vehicle.getTraccarDeviceId(), device.getTraccarDeviceId())
                && current == null) {
            // A link set before device records existed (or by an older client).
            if (!replaceExisting) {
                throw new ConflictException("Vehicle " + vehicle.getRegistrationNumber()
                        + " already has a GPS device. Choose Replace device on the vehicle, or pick another vehicle.");
            }
            vehicle.setTraccarDeviceId(null);
            vehicles.flush();
        }
        if (device.getVehicle() != null) {
            unlink(device, actor, null);
        }
        device.setVehicle(vehicle);
        devices.flush();
        syncVehicleColumn(device);
        assignments.save(new GpsDeviceAssignment(device.getId(), vehicle.getId(), now(), actor));
        events.save(new GpsDeviceEvent(device.getOrganizationId(), device.getId(), "LINKED", true,
                "Linked to vehicle " + vehicle.getRegistrationNumber(), actor));
    }

    /** Removes the device from its vehicle, keeping the assignment history. */
    public void unlink(GpsDevice device, String actor, String reason) {
        Vehicle vehicle = device.getVehicle();
        if (vehicle == null) {
            return;
        }
        if (device.getTraccarDeviceId() != null
                && Objects.equals(vehicle.getTraccarDeviceId(), device.getTraccarDeviceId())) {
            vehicle.setTraccarDeviceId(null);
        }
        device.setVehicle(null);
        assignments.findFirstByDeviceIdAndUnassignedAtIsNull(device.getId()).ifPresent(a -> a.close(now(), actor));
        vehicles.flush();
        devices.flush();
        events.save(new GpsDeviceEvent(device.getOrganizationId(), device.getId(), "UNLINKED", true,
                "Unlinked from vehicle " + vehicle.getRegistrationNumber() + (reason == null ? "" : ". " + reason),
                actor));
    }

    /** Copies the device's Traccar id onto its vehicle (after registration, or after a re-link). */
    public void syncVehicleColumn(GpsDevice device) {
        Vehicle vehicle = device.getVehicle();
        Long traccarId = device.getTraccarDeviceId();
        if (vehicle == null || traccarId == null || Objects.equals(vehicle.getTraccarDeviceId(), traccarId)) {
            return;
        }
        vehicles.findByTraccarDeviceId(traccarId)
                .filter(other -> !other.getId().equals(vehicle.getId()))
                .ifPresent(other -> other.setTraccarDeviceId(null));
        vehicles.flush();
        vehicle.setTraccarDeviceId(traccarId);
        vehicles.flush();
    }

    private static OffsetDateTime now() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }
}
