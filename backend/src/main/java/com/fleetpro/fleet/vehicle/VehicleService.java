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
import com.fleetpro.fleet.driver.DriverRepository;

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
    private final DriverRepository drivers;
    private final EntityManager em;

    public VehicleService(VehicleRepository vehicles, DriverRepository drivers, EntityManager em) {
        this.vehicles = vehicles;
        this.drivers = drivers;
        this.em = em;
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
            @Size(max = 1000) String notes) {
    }

    public record VehicleResponse(long id, String registrationNumber, String name, VehicleType vehicleType,
            String make, String model, Integer manufactureYear, FuelType fuelType, BigDecimal capacityTonnes,
            BigDecimal odometerKm, Long traccarDeviceId, DriverRef driver, VehicleStatus status, String notes) {
    }

    public record VehicleOption(long id, String registrationNumber, String name, Long traccarDeviceId,
            Long driverId, VehicleStatus status) {
    }

    @Transactional(readOnly = true)
    public PageResponse<VehicleResponse> list(String q, VehicleStatus status, VehicleType type, Boolean hasGps,
            Integer page, Integer size, String sort) {
        Specification<Vehicle> gps = hasGps == null ? null
                : (root, cq, cb) -> hasGps ? cb.isNotNull(root.get("traccarDeviceId"))
                        : cb.isNull(root.get("traccarDeviceId"));
        var spec = Specs.<Vehicle>all(Specs.search(q, "registrationNumber", "name", "make", "model"),
                Specs.equal("status", status), Specs.equal("vehicleType", type), gps);
        return PageResponse.of(vehicles.findAll(spec, PageResponse.request(page, size, Sorting.parse(sort, SORTS, Sort.by("registrationNumber")))),
                VehicleService::toResponse);
    }

    @Transactional(readOnly = true)
    public List<VehicleOption> options() {
        return vehicles.findAll(Sort.by("registrationNumber")).stream()
                .map(v -> new VehicleOption(v.getId(), v.getRegistrationNumber(), v.getName(), v.getTraccarDeviceId(),
                        v.getDriver() == null ? null : v.getDriver().getId(), v.getStatus()))
                .toList();
    }

    @Transactional(readOnly = true)
    public VehicleResponse get(long id) {
        return toResponse(require(id));
    }

    public VehicleResponse create(VehicleRequest request) {
        Vehicle vehicle = new Vehicle();
        apply(vehicle, request);
        return toResponse(vehicles.save(vehicle));
    }

    public VehicleResponse update(long id, VehicleRequest request) {
        Vehicle vehicle = require(id);
        apply(vehicle, request);
        return toResponse(vehicle);
    }

    /** Refuses to delete a vehicle with history; such vehicles should be set to INACTIVE instead. */
    public void delete(long id) {
        Vehicle vehicle = require(id);
        List<String> usage = new ArrayList<>();
        count("Trip", "trip(s)", id, usage);
        count("FuelEntry", "fuel record(s)", id, usage);
        count("Expense", "expense(s)", id, usage);
        count("MaintenanceRecord", "maintenance record(s)", id, usage);
        if (!usage.isEmpty()) {
            throw new ConflictException("Vehicle " + vehicle.getRegistrationNumber() + " has " + String.join(", ", usage)
                    + ". Set its status to Inactive instead of deleting it.");
        }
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
        if (r.traccarDeviceId() != null) {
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
        v.setTraccarDeviceId(r.traccarDeviceId());
        v.setDriver(driver);
        v.setStatus(r.status() == null ? VehicleStatus.ACTIVE : r.status());
        v.setNotes(Text.clean(r.notes()));
    }

    static VehicleResponse toResponse(Vehicle v) {
        return new VehicleResponse(v.getId(), v.getRegistrationNumber(), v.getName(), v.getVehicleType(), v.getMake(),
                v.getModel(), v.getManufactureYear(), v.getFuelType(), v.getCapacityTonnes(), v.getOdometerKm(),
                v.getTraccarDeviceId(), DriverRef.of(v.getDriver()), v.getStatus(), v.getNotes());
    }
}
