package com.fleetpro.fleet.vehicle;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fleetpro.common.BadRequestException;
import com.fleetpro.common.ConflictException;
import com.fleetpro.common.NotFoundException;
import com.fleetpro.common.PageResponse;
import com.fleetpro.common.Sorting;
import com.fleetpro.common.Specs;
import com.fleetpro.common.Text;
import com.fleetpro.fleet.Refs.DriverRef;
import com.fleetpro.fleet.driver.Driver;
import com.fleetpro.fleet.driver.DriverAssignment;
import com.fleetpro.fleet.driver.DriverRepository;
import com.fleetpro.gps.device.DeviceLinker;
import com.fleetpro.gps.device.GpsDevice;
import com.fleetpro.gps.device.GpsDeviceRepository;
import com.fleetpro.gps.device.OrganizationContext;
import com.fleetpro.gps.device.RegistrationStatus;

import jakarta.persistence.EntityManager;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

@Service
@Transactional
public class VehicleService {

    /** Client sort keys for the list endpoint, mapped to entity properties. */
    static final Map<String, String> SORTS = Map.of("registrationNumber", "registrationNumber", "name", "name",
            "type", "vehicleType", "odometer", "odometerKm", "status", "status", "make", "make");

    private final VehicleRepository vehicles;

    @org.springframework.beans.factory.annotation.Autowired
    private com.fleetpro.organization.SubscriptionService subscriptions;
    private final DriverRepository drivers;
    private final EntityManager em;
    private final GpsDeviceRepository gpsDevices;
    private final DeviceLinker linker;
    private final OrganizationContext organization;

    private final com.fleetpro.fleet.driver.DriverAssignmentRepository assignments;

    public VehicleService(VehicleRepository vehicles, DriverRepository drivers, EntityManager em,
            GpsDeviceRepository gpsDevices, DeviceLinker linker, OrganizationContext organization,
            com.fleetpro.fleet.driver.DriverAssignmentRepository assignments) {
        this.assignments = assignments;
        this.vehicles = vehicles;
        this.drivers = drivers;
        this.em = em;
        this.gpsDevices = gpsDevices;
        this.linker = linker;
        this.organization = organization;
    }

    public record VehicleRequest(
            @NotBlank @Size(max = 30) String registrationNumber,
            @Size(max = 100) String name,
            @NotNull VehicleType vehicleType,
            @Size(max = 60) String make,
            @Size(max = 60) String model,
            @Min(1950) @Max(2100) Integer manufactureYear,
            @NotNull FuelType fuelType,
            @DecimalMin("0") BigDecimal capacityTonnes,
            @DecimalMin("0") BigDecimal odometerKm,
            @Positive Long traccarDeviceId,
            Long driverId,
            VehicleStatus status,
            @Size(max = 1000) String notes,
            Long gpsDeviceId,
            Boolean replaceDevice,
            @jakarta.validation.Valid VehicleDetails details) {

        /** Without GPS device fields (older clients and internal callers). */
        public VehicleRequest(String registrationNumber, String name, VehicleType vehicleType, String make,
                String model, Integer manufactureYear, FuelType fuelType, BigDecimal capacityTonnes,
                BigDecimal odometerKm, Long traccarDeviceId, Long driverId, VehicleStatus status, String notes) {
            this(registrationNumber, name, vehicleType, make, model, manufactureYear, fuelType, capacityTonnes,
                    odometerKm, traccarDeviceId, driverId, status, notes, null, null, null);
        }

        public VehicleRequest(String registrationNumber, String name, VehicleType vehicleType, String make,
                String model, Integer manufactureYear, FuelType fuelType, BigDecimal capacityTonnes,
                BigDecimal odometerKm, Long traccarDeviceId, Long driverId, VehicleStatus status, String notes,
                Long gpsDeviceId, Boolean replaceDevice) {
            this(registrationNumber, name, vehicleType, make, model, manufactureYear, fuelType, capacityTonnes,
                    odometerKm, traccarDeviceId, driverId, status, notes, gpsDeviceId, replaceDevice, null);
        }
    }

    /** Ownership, registration and insurance. Omitted in a request = unchanged. */
    public record VehicleDetails(
            OwnershipType ownershipType,
            @Size(max = 150) String ownerName,
            @Size(max = 40) String chassisNumber,
            @Size(max = 40) String engineNumber,
            java.time.LocalDate registrationDate,
            java.time.LocalDate registrationExpiry,
            @Size(max = 120) String insuranceProvider,
            @Size(max = 60) String insurancePolicyNumber,
            java.time.LocalDate insuranceExpiry,
            java.time.LocalDate purchaseDate,
            @DecimalMin("0") BigDecimal purchasePrice) {

        static VehicleDetails of(Vehicle v) {
            return new VehicleDetails(v.getOwnershipType(), v.getOwnerName(), v.getChassisNumber(),
                    v.getEngineNumber(), v.getRegistrationDate(), v.getRegistrationExpiry(), v.getInsuranceProvider(),
                    v.getInsurancePolicyNumber(), v.getInsuranceExpiry(), v.getPurchaseDate(), v.getPurchasePrice());
        }
    }

    /** A period in which a driver drove the vehicle. */
    public record AssignmentView(long id, long vehicleId, String registrationNumber, long driverId, String driverName,
            java.time.OffsetDateTime assignedAt, java.time.OffsetDateTime unassignedAt, String assignedBy) {
        public static AssignmentView of(DriverAssignment a) {
            return new AssignmentView(a.getId(), a.getVehicle().getId(), a.getVehicle().getRegistrationNumber(),
                    a.getDriver().getId(), a.getDriver().getName(), a.getAssignedAt(), a.getUnassignedAt(),
                    a.getAssignedBy());
        }
    }

    public record VehicleResponse(long id, String registrationNumber, String name, VehicleType vehicleType,
            String make, String model, Integer manufactureYear, FuelType fuelType, BigDecimal capacityTonnes,
            BigDecimal odometerKm, Long traccarDeviceId, DriverRef driver, VehicleStatus status, String notes,
            GpsDeviceRef gpsDevice, VehicleDetails details, boolean archived, java.time.OffsetDateTime archivedAt) {
    }

    /** The FleetPro GPS device fitted to a vehicle. */
    public record GpsDeviceRef(long id, String name, String uniqueId, String deviceType, String registrationStatus) {
    }

    public record VehicleOption(long id, String registrationNumber, String name, Long traccarDeviceId,
            Long driverId, VehicleStatus status, Long gpsDeviceId, String gpsDeviceName) {
    }

    @Transactional(readOnly = true)
    public PageResponse<VehicleResponse> list(String q, VehicleStatus status, VehicleType type, Boolean hasGps,
            Integer page, Integer size, String sort) {
        return list(q, status, type, hasGps, false, page, size, sort);
    }

    /** {@code archived}: false (default) lists current vehicles, true only archived ones. */
    @Transactional(readOnly = true)
    public PageResponse<VehicleResponse> list(String q, VehicleStatus status, VehicleType type, Boolean hasGps,
            boolean archived, Integer page, Integer size, String sort) {
        Specification<Vehicle> gps = hasGps == null ? null
                : (root, cq, cb) -> hasGps ? cb.isNotNull(root.get("traccarDeviceId"))
                        : cb.isNull(root.get("traccarDeviceId"));
        var spec = Specs.<Vehicle>all(Specs.search(q, "registrationNumber", "name", "make", "model"),
                Specs.equal("status", status), Specs.equal("vehicleType", type), gps,
                Specs.equal("archived", archived));
        var result = vehicles.findAll(spec, PageResponse.request(page, size,
                Sorting.parse(sort, SORTS, Sort.by("registrationNumber"))));
        Map<Long, GpsDevice> byVehicle = devicesByVehicle();
        return PageResponse.of(result, v -> toResponse(v, byVehicle.get(v.getId())));
    }

    @Transactional(readOnly = true)
    public List<VehicleOption> options() {
        Map<Long, GpsDevice> byVehicle = devicesByVehicle();
        return vehicles.findAll(Sort.by("registrationNumber")).stream()
                .filter(v -> !v.isArchived())
                .map(v -> {
                    GpsDevice d = byVehicle.get(v.getId());
                    return new VehicleOption(v.getId(), v.getRegistrationNumber(), v.getName(), v.getTraccarDeviceId(),
                            v.getDriver() == null ? null : v.getDriver().getId(), v.getStatus(),
                            d == null ? null : d.getId(), d == null ? null : d.getName());
                })
                .toList();
    }

    @Transactional(readOnly = true)
    public VehicleResponse get(long id) {
        return toResponse(require(id));
    }

    public VehicleResponse create(VehicleRequest request) {
        return create(request, null);
    }

    public VehicleResponse create(VehicleRequest request, String actor) {
        subscriptions.checkCanAdd(com.fleetpro.organization.SubscriptionService.Resource.VEHICLES, 1);
        Vehicle vehicle = new Vehicle();
        apply(vehicle, request);
        Driver driver = vehicle.getDriver();
        vehicle.setDriver(null);
        vehicle = vehicles.saveAndFlush(vehicle);
        assignDriver(vehicle, driver, actor);
        applyDevice(vehicle, request, actor);
        return toResponse(vehicle);
    }

    public VehicleResponse update(long id, VehicleRequest request) {
        return update(id, request, null);
    }

    public VehicleResponse update(long id, VehicleRequest request, String actor) {
        Vehicle vehicle = require(id);
        if (vehicle.isArchived()) {
            throw new ConflictException("Vehicle " + vehicle.getRegistrationNumber() + " is archived. Restore it "
                    + "before editing.");
        }
        Long previousDevice = vehicle.getTraccarDeviceId();
        Driver previousDriver = vehicle.getDriver();
        apply(vehicle, request);
        Driver newDriver = vehicle.getDriver();
        vehicle.setDriver(previousDriver);
        assignDriver(vehicle, newDriver, actor);
        vehicle.setTraccarDeviceId(previousDevice); // device links change only through applyDevice
        vehicles.flush();
        applyDevice(vehicle, request, actor);
        return toResponse(vehicle);
    }

    /**
     * Applies the requested GPS device: {@code gpsDeviceId} (a FleetPro device) wins; otherwise the legacy
     * {@code traccarDeviceId}, which is mapped to a FleetPro device record (created if needed so older clients
     * keep working); neither means no device. Links go through {@link DeviceLinker} so history is kept.
     */
    private void applyDevice(Vehicle vehicle, VehicleRequest r, String actor) {
        GpsDevice current = gpsDevices.findByVehicleId(vehicle.getId()).filter(d -> !d.isArchived()).orElse(null);
        GpsDevice target = null;
        if (r.gpsDeviceId() != null) {
            target = gpsDevices.findById(r.gpsDeviceId())
                    .filter(d -> d.getOrganizationId() == organization.currentOrganizationId() && !d.isArchived())
                    .orElseThrow(() -> new BadRequestException("Selected GPS device does not exist"));
            if (target.getRegistrationStatus() == RegistrationStatus.DISCOVERED) {
                throw new ConflictException("Import GPS device " + target.getName() + " on the GPS Devices page first");
            }
        } else if (r.traccarDeviceId() != null) {
            target = legacyDevice(vehicle, r.traccarDeviceId(), actor);
        }
        if (target != null && target.getVehicle() != null && !target.getVehicle().getId().equals(vehicle.getId())) {
            if (!Boolean.TRUE.equals(r.replaceDevice())) {
                throw new ConflictException("GPS device " + target.getName() + " is already linked to "
                        + target.getVehicle().getRegistrationNumber());
            }
            linker.unlink(target, actor, "Moved to " + vehicle.getRegistrationNumber());
        }
        if (target == null) {
            if (current != null) {
                linker.unlink(current, actor, null);
            } else if (vehicle.getTraccarDeviceId() != null) {
                vehicle.setTraccarDeviceId(null);
            }
            return;
        }
        linker.link(target, vehicle, true, actor);
    }

    private GpsDevice legacyDevice(Vehicle vehicle, Long traccarDeviceId, String actor) {
        GpsDevice existing = gpsDevices.findByTraccarDeviceId(traccarDeviceId).orElse(null);
        if (existing != null) {
            if (existing.isArchived()) {
                existing.setArchivedAt(null);
            }
            if (existing.getRegistrationStatus() == RegistrationStatus.DISCOVERED) {
                existing.setRegistrationStatus(RegistrationStatus.REGISTERED);
                existing.setRegisteredAt(java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC));
            }
            return existing;
        }
        GpsDevice d = new GpsDevice();
        d.setName(vehicle.getRegistrationNumber());
        d.setTraccarDeviceId(traccarDeviceId);
        d.setRegistrationStatus(RegistrationStatus.REGISTERED);
        d.setRegisteredAt(java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC));
        d.setCreatedBy(actor);
        return gpsDevices.saveAndFlush(d);
    }

    private Map<Long, GpsDevice> devicesByVehicle() {
        Map<Long, GpsDevice> map = new java.util.HashMap<>();
        gpsDevices.findActiveForOrganization(organization.currentOrganizationId()).forEach(d -> {
            if (d.getVehicle() != null) {
                map.put(d.getVehicle().getId(), d);
            }
        });
        return map;
    }

    /**
     * Changes the vehicle's driver and keeps the assignment history: the open period is closed and a new one
     * opened. No change if the driver is the same.
     */
    private void assignDriver(Vehicle vehicle, Driver driver, String actor) {
        Driver current = vehicle.getDriver();
        if (current == null ? driver == null : driver != null && current.getId().equals(driver.getId())) {
            return;
        }
        java.time.OffsetDateTime now = java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC);
        assignments.findByVehicleIdAndUnassignedAtIsNull(vehicle.getId()).forEach(a -> a.setUnassignedAt(now));
        vehicle.setDriver(driver);
        if (driver != null) {
            assignments.save(new com.fleetpro.fleet.driver.DriverAssignment(vehicle, driver, now, actor));
        }
    }

    @Transactional(readOnly = true)
    public List<AssignmentView> assignments(long vehicleId) {
        require(vehicleId);
        return assignments.findByVehicleIdOrderByAssignedAtDesc(vehicleId).stream().map(AssignmentView::of).toList();
    }

    /**
     * Archives a vehicle: hidden from lists and pickers, history kept for reports. The driver is unassigned and
     * the GPS device unlinked (both recorded in their histories).
     */
    public VehicleResponse archive(long id, String actor) {
        Vehicle vehicle = require(id);
        if (vehicle.isArchived()) {
            return toResponse(vehicle);
        }
        assignDriver(vehicle, null, actor);
        gpsDevices.findByVehicleId(vehicle.getId()).filter(d -> !d.isArchived())
                .ifPresent(d -> linker.unlink(d, actor, "Vehicle archived"));
        vehicle.setArchived(true);
        vehicle.setArchivedAt(java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC));
        vehicle.setStatus(VehicleStatus.INACTIVE);
        return toResponse(vehicle);
    }

    public VehicleResponse restore(long id) {
        Vehicle vehicle = require(id);
        if (vehicle.isArchived()) {
            subscriptions.checkCanAdd(com.fleetpro.organization.SubscriptionService.Resource.VEHICLES, 1);
        }
        vehicle.setArchived(false);
        vehicle.setArchivedAt(null);
        return toResponse(vehicle);
    }

    /** Deletes a vehicle without history; one with history must be archived (its records stay in reports). */
    public void delete(long id) {
        Vehicle vehicle = require(id);
        List<String> usage = new ArrayList<>();
        count("Trip", "trip(s)", id, usage);
        count("FuelEntry", "fuel record(s)", id, usage);
        count("Expense", "expense(s)", id, usage);
        count("MaintenanceRecord", "maintenance record(s)", id, usage);
        if (!usage.isEmpty()) {
            throw new ConflictException("Vehicle " + vehicle.getRegistrationNumber() + " has " + String.join(", ", usage)
                    + ". Archive it instead of deleting it; its history stays in reports.");
        }
        assignments.deleteAll(assignments.findByVehicleId(id));
        vehicles.delete(vehicle);
    }

    public Vehicle require(long id) {
        return vehicles.findById(id).orElseThrow(() -> new NotFoundException("Vehicle", id));
    }

    /** For other services: loads a vehicle referenced by a request, as a 400 if it is missing. */
    public Vehicle requireReference(Long id) {
        if (id == null) {
            throw new BadRequestException("Vehicle is required");
        }
        return vehicles.findById(id).orElseThrow(() -> new BadRequestException("Selected vehicle does not exist"));
    }

    private void count(String entity, String label, long vehicleId, List<String> usage) {
        Long n = em.createQuery("select count(e) from " + entity + " e where e.vehicle.id = :id", Long.class)
                .setParameter("id", vehicleId).getSingleResult();
        if (n > 0) {
            usage.add(n + " " + label);
        }
    }

    private void apply(Vehicle v, VehicleRequest r) {
        String registration = Text.identifier(r.registrationNumber());
        vehicles.findByRegistrationNumberIgnoreCase(registration)
                .filter(other -> !other.getId().equals(v.getId()))
                .ifPresent(other -> {
                    throw new ConflictException("A vehicle with registration " + registration + " already exists");
                });
        if (r.traccarDeviceId() != null && r.gpsDeviceId() == null && !Boolean.TRUE.equals(r.replaceDevice())) {
            vehicles.findByTraccarDeviceId(r.traccarDeviceId())
                    .filter(other -> !other.getId().equals(v.getId()))
                    .ifPresent(other -> {
                        throw new ConflictException("GPS device " + r.traccarDeviceId() + " is already linked to "
                                + other.getRegistrationNumber());
                    });
        }
        Driver driver = null;
        if (r.driverId() != null) {
            driver = drivers.findById(r.driverId())
                    .orElseThrow(() -> new BadRequestException("Selected driver does not exist"));
            vehicles.findByDriverId(driver.getId())
                    .filter(other -> !other.getId().equals(v.getId()))
                    .ifPresent(other -> {
                        throw new ConflictException("Driver is already assigned to " + other.getRegistrationNumber()
                                + ". Unassign them there first.");
                    });
        }
        v.setRegistrationNumber(registration);
        v.setName(Text.clean(r.name()));
        v.setVehicleType(r.vehicleType());
        v.setMake(Text.clean(r.make()));
        v.setModel(Text.clean(r.model()));
        v.setManufactureYear(r.manufactureYear());
        v.setFuelType(r.fuelType());
        v.setCapacityTonnes(r.capacityTonnes());
        v.setOdometerKm(r.odometerKm());
        v.setDriver(driver);
        v.setStatus(r.status() == null ? VehicleStatus.ACTIVE : r.status());
        v.setNotes(Text.clean(r.notes()));
        VehicleDetails d = r.details();
        if (d != null) {
            v.setOwnershipType(d.ownershipType());
            v.setOwnerName(Text.clean(d.ownerName()));
            v.setChassisNumber(Text.clean(d.chassisNumber()));
            v.setEngineNumber(Text.clean(d.engineNumber()));
            v.setRegistrationDate(d.registrationDate());
            v.setRegistrationExpiry(d.registrationExpiry());
            v.setInsuranceProvider(Text.clean(d.insuranceProvider()));
            v.setInsurancePolicyNumber(Text.clean(d.insurancePolicyNumber()));
            v.setInsuranceExpiry(d.insuranceExpiry());
            v.setPurchaseDate(d.purchaseDate());
            v.setPurchasePrice(d.purchasePrice());
        }
    }

    private VehicleResponse toResponse(Vehicle v) {
        return toResponse(v, gpsDevices.findByVehicleId(v.getId()).filter(d -> !d.isArchived()).orElse(null));
    }

    static VehicleResponse toResponse(Vehicle v, GpsDevice device) {
        GpsDeviceRef ref = device == null ? null : new GpsDeviceRef(device.getId(), device.getName(),
                device.getUniqueId(), device.getDeviceType() == null ? null : device.getDeviceType().name(),
                device.getRegistrationStatus().name());
        return new VehicleResponse(v.getId(), v.getRegistrationNumber(), v.getName(), v.getVehicleType(), v.getMake(),
                v.getModel(), v.getManufactureYear(), v.getFuelType(), v.getCapacityTonnes(), v.getOdometerKm(),
                v.getTraccarDeviceId(), DriverRef.of(v.getDriver()), v.getStatus(), v.getNotes(), ref,
                VehicleDetails.of(v), v.isArchived(), v.getArchivedAt());
    }
}
