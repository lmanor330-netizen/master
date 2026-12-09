package com.fleetpro.fleet.trip;

import java.util.Map;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fleetpro.common.BadRequestException;
import com.fleetpro.common.NotFoundException;
import com.fleetpro.common.PageResponse;
import com.fleetpro.common.Sorting;
import com.fleetpro.common.Specs;
import com.fleetpro.common.Text;
import com.fleetpro.fleet.Refs.DriverRef;
import com.fleetpro.fleet.Refs.VehicleRef;
import com.fleetpro.fleet.driver.Driver;
import com.fleetpro.fleet.driver.DriverRepository;
import com.fleetpro.fleet.vehicle.Vehicle;
import com.fleetpro.fleet.vehicle.VehicleService;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Service
@Transactional
public class TripService {

    /** Client sort keys for the list endpoint, mapped to entity properties. */
    static final Map<String, String> SORTS = Map.of("id", "id", "vehicle", "vehicle.registrationNumber",
            "source", "source", "destination", "destination", "plannedStart", "plannedStart", "actualStart", "actualStart",
            "distance", "distanceKm", "status", "status", "revenue", "revenue");

    private final TripRepository trips;
    private final VehicleService vehicles;
    private final DriverRepository drivers;

    public TripService(TripRepository trips, VehicleService vehicles, DriverRepository drivers) {
        this.trips = trips;
        this.vehicles = vehicles;
        this.drivers = drivers;
    }

    public record TripRequest(
            @NotNull Long vehicleId,
            Long driverId,
            @NotBlank @Size(max = 200) String source,
            @NotBlank @Size(max = 200) String destination,
            OffsetDateTime plannedStart,
            OffsetDateTime actualStart,
            OffsetDateTime actualEnd,
            @DecimalMin("0") BigDecimal startOdometerKm,
            @DecimalMin("0") BigDecimal endOdometerKm,
            @DecimalMin("0") BigDecimal distanceKm,
            @Size(max = 200) String cargo,
            @DecimalMin("0") BigDecimal revenue,
            TripStatus status,
            @Size(max = 1000) String notes) {
    }

    public record TripResponse(long id, VehicleRef vehicle, DriverRef driver, String source, String destination,
            OffsetDateTime plannedStart, OffsetDateTime actualStart, OffsetDateTime actualEnd,
            BigDecimal startOdometerKm, BigDecimal endOdometerKm, BigDecimal distanceKm, String cargo,
            BigDecimal revenue, TripStatus status, String notes) {
    }

    @Transactional(readOnly = true)
    public PageResponse<TripResponse> list(String q, TripStatus status, Long vehicleId, Long driverId,
            LocalDate from, LocalDate to, Integer page, Integer size, String sort) {
        var spec = Specs.<Trip>all(Specs.search(q, "source", "destination", "cargo", "vehicle.registrationNumber"),
                Specs.equal("status", status), Specs.equal("vehicle.id", vehicleId), Specs.equal("driver.id", driverId),
                startedBetween(from, to));
        return PageResponse.of(trips.findAll(spec, PageResponse.request(page, size, Sorting.parse(sort, SORTS, Sort.by(Sort.Direction.DESC, "id")))),
                TripService::toResponse);
    }

    /** Trip date = actual start, else planned start, else creation time; range is inclusive (server time zone). */
    public static Specification<Trip> startedBetween(LocalDate from, LocalDate to) {
        if (from == null && to == null) {
            return null;
        }
        ZoneId zone = ZoneId.systemDefault();
        return (root, cq, cb) -> {
            var when = cb.coalesce(root.<OffsetDateTime>get("actualStart"),
                    cb.coalesce(root.<OffsetDateTime>get("plannedStart"), root.<OffsetDateTime>get("createdAt")));
            var predicates = new java.util.ArrayList<jakarta.persistence.criteria.Predicate>();
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(when, from.atStartOfDay(zone).toOffsetDateTime()));
            }
            if (to != null) {
                predicates.add(cb.lessThan(when, to.plusDays(1).atStartOfDay(zone).toOffsetDateTime()));
            }
            return cb.and(predicates.toArray(jakarta.persistence.criteria.Predicate[]::new));
        };
    }

    @Transactional(readOnly = true)
    public TripResponse get(long id) {
        return toResponse(require(id));
    }

    public TripResponse create(TripRequest request) {
        Trip trip = new Trip();
        apply(trip, request);
        return toResponse(trips.save(trip));
    }

    public TripResponse update(long id, TripRequest request) {
        Trip trip = require(id);
        apply(trip, request);
        return toResponse(trip);
    }

    public void delete(long id) {
        trips.delete(require(id));
    }

    private Trip require(long id) {
        return trips.findById(id).orElseThrow(() -> new NotFoundException("Trip", id));
    }

    private void apply(Trip t, TripRequest r) {
        Vehicle vehicle = vehicles.requireReference(r.vehicleId());
        Driver driver = r.driverId() == null ? null : drivers.findById(r.driverId())
                .orElseThrow(() -> new BadRequestException("Selected driver does not exist"));
        TripStatus status = r.status() == null ? TripStatus.PLANNED : r.status();

        if (r.startOdometerKm() != null && r.endOdometerKm() != null
                && r.endOdometerKm().compareTo(r.startOdometerKm()) < 0) {
            throw new BadRequestException("End odometer must not be lower than start odometer");
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime actualStart = r.actualStart();
        OffsetDateTime actualEnd = r.actualEnd();
        if ((status == TripStatus.IN_PROGRESS || status == TripStatus.COMPLETED) && actualStart == null) {
            actualStart = r.plannedStart() != null && r.plannedStart().isBefore(now) ? r.plannedStart() : now;
        }
        if (status == TripStatus.COMPLETED && actualEnd == null) {
            actualEnd = now;
        }
        if (actualStart != null && actualEnd != null && actualEnd.isBefore(actualStart)) {
            throw new BadRequestException("Trip end must be after trip start");
        }
        BigDecimal distance = r.distanceKm();
        if (distance == null && r.startOdometerKm() != null && r.endOdometerKm() != null) {
            distance = r.endOdometerKm().subtract(r.startOdometerKm());
        }

        t.setVehicle(vehicle);
        t.setDriver(driver);
        t.setSource(Text.clean(r.source()));
        t.setDestination(Text.clean(r.destination()));
        t.setPlannedStart(r.plannedStart());
        t.setActualStart(actualStart);
        t.setActualEnd(actualEnd);
        t.setStartOdometerKm(r.startOdometerKm());
        t.setEndOdometerKm(r.endOdometerKm());
        t.setDistanceKm(distance);
        t.setCargo(Text.clean(r.cargo()));
        t.setRevenue(r.revenue());
        t.setStatus(status);
        t.setNotes(Text.clean(r.notes()));
        vehicle.advanceOdometer(r.endOdometerKm());
    }

    static TripResponse toResponse(Trip t) {
        return new TripResponse(t.getId(), VehicleRef.of(t.getVehicle()), DriverRef.of(t.getDriver()), t.getSource(),
                t.getDestination(), t.getPlannedStart(), t.getActualStart(), t.getActualEnd(), t.getStartOdometerKm(),
                t.getEndOdometerKm(), t.getDistanceKm(), t.getCargo(), t.getRevenue(), t.getStatus(), t.getNotes());
    }
}
