package com.fleetpro.fleet.driver;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fleetpro.common.BadRequestException;
import com.fleetpro.common.ConflictException;
import com.fleetpro.common.NotFoundException;
import com.fleetpro.common.PageResponse;
import com.fleetpro.common.Sorting;
import com.fleetpro.common.Specs;
import com.fleetpro.common.Text;
import com.fleetpro.fleet.Refs.VehicleRef;
import com.fleetpro.fleet.vehicle.Vehicle;
import com.fleetpro.fleet.vehicle.VehicleRepository;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Service
@Transactional
public class DriverService {

    /** Client sort keys for the list endpoint, mapped to entity properties. */
    static final Map<String, String> SORTS = Map.of("name", "name", "licenceExpiry", "licenceExpiry", "status", "status",
            "licenceNumber", "licenceNumber");

    private final DriverRepository drivers;
    private final VehicleRepository vehicles;
    private final DriverAssignmentRepository assignments;

    public DriverService(DriverRepository drivers, VehicleRepository vehicles, DriverAssignmentRepository assignments) {
        this.drivers = drivers;
        this.vehicles = vehicles;
        this.assignments = assignments;
    }

    public record DriverRequest(
            @NotBlank @Size(max = 150) String name,
            @Size(max = 30) @Pattern(regexp = "^[0-9+()\\- ]*$", message = "may contain digits, spaces and + ( ) - only") String phone,
            @Email @Size(max = 150) String email,
            @Size(max = 300) String address,
            @NotBlank @Size(max = 50) String licenceNumber,
            @Size(max = 50) String licenceClass,
            LocalDate licenceExpiry,
            DriverStatus status,
            @Size(max = 1000) String notes,
            /** Vehicle to assign this driver to; null leaves the driver unassigned. */
            Long vehicleId,
            @Size(max = 150) String emergencyContactName,
            @Size(max = 30) @Pattern(regexp = "^[0-9+()\\- ]*$", message = "may contain digits, spaces and + ( ) - only") String emergencyContactPhone,
            LocalDate dateOfBirth,
            LocalDate joinedOn,
            @jakarta.validation.constraints.DecimalMin("0") java.math.BigDecimal monthlySalary) {

        public DriverRequest(String name, String phone, String email, String address, String licenceNumber,
                String licenceClass, LocalDate licenceExpiry, DriverStatus status, String notes, Long vehicleId) {
            this(name, phone, email, address, licenceNumber, licenceClass, licenceExpiry, status, notes, vehicleId,
                    null, null, null, null, null);
        }
    }

    public record DriverResponse(long id, String name, String phone, String email, String address,
            String licenceNumber, String licenceClass, LocalDate licenceExpiry, boolean licenceExpired,
            boolean licenceExpiringSoon, DriverStatus status, String notes, VehicleRef vehicle,
            String emergencyContactName, String emergencyContactPhone, LocalDate dateOfBirth, LocalDate joinedOn,
            java.math.BigDecimal monthlySalary, Long licenceDaysRemaining) {
    }

    public record DriverOption(long id, String name, DriverStatus status) {
    }

    @Transactional(readOnly = true)
    public PageResponse<DriverResponse> list(String q, DriverStatus status, Integer page, Integer size, String sort) {
        var spec = Specs.<Driver>all(Specs.search(q, "name", "phone", "email", "licenceNumber"),
                Specs.equal("status", status));
        return PageResponse.of(drivers.findAll(spec, PageResponse.request(page, size, Sorting.parse(sort, SORTS, Sort.by("name")))), this::toResponse);
    }

    @Transactional(readOnly = true)
    public List<DriverOption> options() {
        return drivers.findAll(Sort.by("name")).stream()
                .map(d -> new DriverOption(d.getId(), d.getName(), d.getStatus())).toList();
    }

    @Transactional(readOnly = true)
    public DriverResponse get(long id) {
        return toResponse(require(id));
    }

    public DriverResponse create(DriverRequest request) {
        Driver driver = new Driver();
        apply(driver, request);
        drivers.save(driver);
        assign(driver, request.vehicleId());
        return toResponse(driver);
    }

    public DriverResponse update(long id, DriverRequest request) {
        Driver driver = require(id);
        apply(driver, request);
        assign(driver, request.vehicleId());
        return toResponse(driver);
    }

    public void delete(long id) {
        Driver driver = require(id);
        vehicles.findByDriverId(id).ifPresent(v -> {
            v.setDriver(null);
            closeAssignments(v);
        });
        // The history goes with the driver record (trips keep their own copy of who drove).
        assignments.deleteAll(assignments.findByDriverId(id));
        drivers.delete(driver); // trips and fuel entries keep their history with driver set to NULL
    }

    public Driver require(long id) {
        return drivers.findById(id).orElseThrow(() -> new NotFoundException("Driver", id));
    }

    private void apply(Driver driver, DriverRequest r) {
        String licence = Text.identifier(r.licenceNumber());
        drivers.findByLicenceNumberIgnoreCase(licence)
                .filter(other -> !other.getId().equals(driver.getId()))
                .ifPresent(other -> {
                    throw new ConflictException("Another driver already has licence number " + licence);
                });
        driver.setName(Text.clean(r.name()));
        driver.setPhone(Text.clean(r.phone()));
        driver.setEmail(Text.clean(r.email()));
        driver.setAddress(Text.clean(r.address()));
        driver.setLicenceNumber(licence);
        driver.setLicenceClass(Text.clean(r.licenceClass()));
        driver.setLicenceExpiry(r.licenceExpiry());
        driver.setStatus(r.status() == null ? DriverStatus.ACTIVE : r.status());
        driver.setNotes(Text.clean(r.notes()));
        driver.setEmergencyContactName(Text.clean(r.emergencyContactName()));
        driver.setEmergencyContactPhone(Text.clean(r.emergencyContactPhone()));
        driver.setDateOfBirth(r.dateOfBirth());
        driver.setJoinedOn(r.joinedOn());
        driver.setMonthlySalary(r.monthlySalary());
    }

    /** Assigns the driver to a vehicle (one driver per vehicle), or unassigns when vehicleId is null. */
    private void assign(Driver driver, Long vehicleId) {
        Vehicle current = vehicles.findByDriverId(driver.getId()).orElse(null);
        if (vehicleId == null) {
            if (current != null) {
                current.setDriver(null);
                closeAssignments(current);
            }
            return;
        }
        if (current != null && current.getId().equals(vehicleId)) {
            return;
        }
        Vehicle target = vehicles.findById(vehicleId)
                .orElseThrow(() -> new BadRequestException("Selected vehicle does not exist"));
        if (target.getDriver() != null) {
            throw new ConflictException("Vehicle " + target.getRegistrationNumber() + " already has driver "
                    + target.getDriver().getName() + ". Unassign that driver first.");
        }
        if (current != null) {
            current.setDriver(null);
            closeAssignments(current);
            vehicles.flush(); // release the unique driver_id before reassigning
        }
        target.setDriver(driver);
        assignments.save(new DriverAssignment(target, driver, java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC),
                com.fleetpro.audit.AuditServiceUser.name()));
    }

    private void closeAssignments(Vehicle vehicle) {
        java.time.OffsetDateTime now = java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC);
        assignments.findByVehicleIdAndUnassignedAtIsNull(vehicle.getId()).forEach(a -> a.setUnassignedAt(now));
    }

    @Transactional(readOnly = true)
    public List<com.fleetpro.fleet.vehicle.VehicleService.AssignmentView> assignments(long driverId) {
        require(driverId);
        return assignments.findByDriverIdOrderByAssignedAtDesc(driverId).stream()
                .map(com.fleetpro.fleet.vehicle.VehicleService.AssignmentView::of).toList();
    }

    DriverResponse toResponse(Driver d) {
        LocalDate today = LocalDate.now();
        LocalDate expiry = d.getLicenceExpiry();
        Vehicle vehicle = vehicles.findByDriverId(d.getId()).orElse(null);
        return new DriverResponse(d.getId(), d.getName(), d.getPhone(), d.getEmail(), d.getAddress(),
                d.getLicenceNumber(), d.getLicenceClass(), expiry,
                expiry != null && expiry.isBefore(today),
                expiry != null && !expiry.isBefore(today) && !expiry.isAfter(today.plusDays(30)),
                d.getStatus(), d.getNotes(), VehicleRef.of(vehicle), d.getEmergencyContactName(),
                d.getEmergencyContactPhone(), d.getDateOfBirth(), d.getJoinedOn(), d.getMonthlySalary(),
                expiry == null ? null : java.time.temporal.ChronoUnit.DAYS.between(today, expiry));
    }
}
