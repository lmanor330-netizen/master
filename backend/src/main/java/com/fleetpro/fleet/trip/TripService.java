package com.fleetpro.fleet.trip;

import java.util.List;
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
    private final jakarta.persistence.EntityManager em;

    public TripService(TripRepository trips, VehicleService vehicles, DriverRepository drivers,
            jakarta.persistence.EntityManager em) {
        this.em = em;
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
            @Size(max = 1000) String notes,
            @jakarta.validation.Valid TripFinance finance) {

        public TripRequest(Long vehicleId, Long driverId, String source, String destination,
                OffsetDateTime plannedStart, OffsetDateTime actualStart, OffsetDateTime actualEnd,
                BigDecimal startOdometerKm, BigDecimal endOdometerKm, BigDecimal distanceKm, String cargo,
                BigDecimal revenue, TripStatus status, String notes) {
            this(vehicleId, driverId, source, destination, plannedStart, actualStart, actualEnd, startOdometerKm,
                    endOdometerKm, distanceKm, cargo, revenue, status, notes, null);
        }
    }

    /** Customer, load and itemised trip costs. Omitted in a request = unchanged. */
    public record TripFinance(
            @Size(max = 150) String customerName,
            @DecimalMin("0") BigDecimal plannedDistanceKm,
            @DecimalMin("0") BigDecimal loadWeightTonnes,
            @DecimalMin("0") BigDecimal fuelCost,
            @DecimalMin("0") BigDecimal tollCost,
            @DecimalMin("0") BigDecimal driverAllowance,
            @DecimalMin("0") BigDecimal loadingCost,
            @DecimalMin("0") BigDecimal unloadingCost,
            @DecimalMin("0") BigDecimal otherCost,
            @DecimalMin("0") BigDecimal advancePaid,
            @DecimalMin("0") BigDecimal amountReceived,
            DistanceSource distanceSource) {

        static TripFinance of(Trip t) {
            return new TripFinance(t.getCustomerName(), t.getPlannedDistanceKm(), t.getLoadWeightTonnes(),
                    t.getFuelCost(), t.getTollCost(), t.getDriverAllowance(), t.getLoadingCost(), t.getUnloadingCost(),
                    t.getOtherCost(), t.getAdvancePaid(), t.getAmountReceived(), t.getDistanceSource());
        }
    }

    /**
     * Money for one trip. Trip costs are the amounts typed on the trip; linked fuel and expenses are separate
     * records that point at the trip (each cost should be entered once, in one place). Advances are cash handed to
     * the driver for those costs, not an extra cost.
     */
    public record TripProfit(BigDecimal revenue, BigDecimal tripCosts, BigDecimal linkedFuel,
            BigDecimal linkedExpenses, BigDecimal totalCost, BigDecimal netProfit, BigDecimal outstanding,
            BigDecimal costPerKm) {
    }

    public record TripResponse(long id, VehicleRef vehicle, DriverRef driver, String source, String destination,
            OffsetDateTime plannedStart, OffsetDateTime actualStart, OffsetDateTime actualEnd,
            BigDecimal startOdometerKm, BigDecimal endOdometerKm, BigDecimal distanceKm, String cargo,
            BigDecimal revenue, TripStatus status, String notes, TripFinance finance, TripProfit profit) {
    }

    @Transactional(readOnly = true)
    public PageResponse<TripResponse> list(String q, TripStatus status, Long vehicleId, Long driverId,
            LocalDate from, LocalDate to, Integer page, Integer size, String sort) {
        var spec = Specs.<Trip>all(Specs.search(q, "source", "destination", "cargo", "vehicle.registrationNumber"),
                Specs.equal("status", status), Specs.equal("vehicle.id", vehicleId), Specs.equal("driver.id", driverId),
                startedBetween(from, to));
        var result = trips.findAll(spec, PageResponse.request(page, size, Sorting.parse(sort, SORTS,
                Sort.by(Sort.Direction.DESC, "id"))));
        var ids = result.getContent().stream().map(Trip::getId).toList();
        Map<Long, BigDecimal> fuel = linkedSums("FuelEntry", "totalCost", ids);
        Map<Long, BigDecimal> expenses = linkedSums("Expense", "amount", ids);
        return PageResponse.of(result, t -> toResponse(t, fuel.get(t.getId()), expenses.get(t.getId())));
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
        return full(require(id));
    }

    public TripResponse create(TripRequest request) {
        Trip trip = new Trip();
        apply(trip, request);
        return full(trips.save(trip));
    }

    public TripResponse update(long id, TripRequest request) {
        Trip trip = require(id);
        apply(trip, request);
        return full(trip);
    }

    public record StartRequest(OffsetDateTime at, @DecimalMin("0") BigDecimal startOdometerKm) {
    }

    public record CompleteRequest(OffsetDateTime at, @DecimalMin("0") BigDecimal endOdometerKm,
            @DecimalMin("0") BigDecimal distanceKm, DistanceSource distanceSource,
            @DecimalMin("0") BigDecimal revenue, @DecimalMin("0") BigDecimal amountReceived) {
    }

    /** Planned → in progress. */
    public TripResponse start(long id, StartRequest r) {
        Trip t = require(id);
        if (t.getStatus() != TripStatus.PLANNED) {
            throw new com.fleetpro.common.ConflictException("Only a planned trip can be started (this one is "
                    + t.getStatus().name().toLowerCase().replace('_', ' ') + ")");
        }
        OffsetDateTime at = r == null || r.at() == null ? OffsetDateTime.now(ZoneOffset.UTC) : r.at();
        t.setActualStart(at);
        if (r != null && r.startOdometerKm() != null) {
            t.setStartOdometerKm(r.startOdometerKm());
        } else if (t.getStartOdometerKm() == null) {
            t.setStartOdometerKm(t.getVehicle().getOdometerKm());
        }
        t.setStatus(TripStatus.IN_PROGRESS);
        return full(t);
    }

    /** In progress (or planned) → completed. Distance from the request, else from the odometer readings. */
    public TripResponse complete(long id, CompleteRequest r) {
        Trip t = require(id);
        if (t.getStatus() != TripStatus.IN_PROGRESS && t.getStatus() != TripStatus.PLANNED) {
            throw new com.fleetpro.common.ConflictException("Only a planned or running trip can be completed");
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime end = r == null || r.at() == null ? now : r.at();
        if (t.getActualStart() == null) {
            t.setActualStart(end);
        }
        if (end.isBefore(t.getActualStart())) {
            throw new BadRequestException("Trip end must be after trip start");
        }
        t.setActualEnd(end);
        if (r != null) {
            if (r.endOdometerKm() != null) {
                if (t.getStartOdometerKm() != null && r.endOdometerKm().compareTo(t.getStartOdometerKm()) < 0) {
                    throw new BadRequestException("End odometer must not be lower than start odometer");
                }
                t.setEndOdometerKm(r.endOdometerKm());
            }
            if (r.distanceKm() != null) {
                t.setDistanceKm(r.distanceKm());
                t.setDistanceSource(r.distanceSource() == null ? DistanceSource.MANUAL : r.distanceSource());
            }
            if (r.revenue() != null) {
                t.setRevenue(r.revenue());
            }
            if (r.amountReceived() != null) {
                t.setAmountReceived(r.amountReceived());
            }
        }
        if (t.getDistanceKm() == null && t.getStartOdometerKm() != null && t.getEndOdometerKm() != null) {
            t.setDistanceKm(t.getEndOdometerKm().subtract(t.getStartOdometerKm()));
            t.setDistanceSource(DistanceSource.ODOMETER);
        }
        t.getVehicle().advanceOdometer(t.getEndOdometerKm());
        t.setStatus(TripStatus.COMPLETED);
        return full(t);
    }

    public TripResponse cancel(long id) {
        Trip t = require(id);
        if (t.getStatus() == TripStatus.COMPLETED) {
            throw new com.fleetpro.common.ConflictException("A completed trip cannot be cancelled");
        }
        t.setStatus(TripStatus.CANCELLED);
        return full(t);
    }

    private TripResponse full(Trip t) {
        if (t.getId() == null) {
            return toResponse(t, null, null);
        }
        var ids = List.of(t.getId());
        return toResponse(t, linkedSums("FuelEntry", "totalCost", ids).get(t.getId()),
                linkedSums("Expense", "amount", ids).get(t.getId()));
    }

    /** Sum of linked fuel or expense amounts per trip, one query for a page of trips. */
    private Map<Long, BigDecimal> linkedSums(String entity, String field, List<Long> tripIds) {
        if (tripIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, BigDecimal> sums = new java.util.HashMap<>();
        em.createQuery("select e.trip.id, sum(e." + field + ") from " + entity + " e where e.trip.id in :ids "
                + "group by e.trip.id", Object[].class).setParameter("ids", tripIds).getResultList()
                .forEach(row -> sums.put((Long) row[0], (BigDecimal) row[1]));
        return sums;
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
        DistanceSource distanceSource = r.finance() != null && r.finance().distanceSource() != null
                ? r.finance().distanceSource() : t.getDistanceSource();
        if (distance == null && r.startOdometerKm() != null && r.endOdometerKm() != null) {
            distance = r.endOdometerKm().subtract(r.startOdometerKm());
            distanceSource = DistanceSource.ODOMETER;
        } else if (distance != null && distanceSource == null) {
            distanceSource = DistanceSource.MANUAL;
        } else if (distance == null) {
            distanceSource = null;
        }
        t.setDistanceSource(distanceSource);
        TripFinance f = r.finance();
        if (f != null) {
            t.setCustomerName(Text.clean(f.customerName()));
            t.setPlannedDistanceKm(f.plannedDistanceKm());
            t.setLoadWeightTonnes(f.loadWeightTonnes());
            t.setFuelCost(f.fuelCost());
            t.setTollCost(f.tollCost());
            t.setDriverAllowance(f.driverAllowance());
            t.setLoadingCost(f.loadingCost());
            t.setUnloadingCost(f.unloadingCost());
            t.setOtherCost(f.otherCost());
            t.setAdvancePaid(f.advancePaid());
            t.setAmountReceived(f.amountReceived());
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
        return toResponse(t, null, null);
    }

    /** For reports: trip with its own costs (linked fuel and expenses are aggregated by the report). */
    public static TripResponse response(Trip t) {
        return toResponse(t, null, null);
    }

    static TripResponse toResponse(Trip t, BigDecimal linkedFuel, BigDecimal linkedExpenses) {
        return new TripResponse(t.getId(), VehicleRef.of(t.getVehicle()), DriverRef.of(t.getDriver()), t.getSource(),
                t.getDestination(), t.getPlannedStart(), t.getActualStart(), t.getActualEnd(), t.getStartOdometerKm(),
                t.getEndOdometerKm(), t.getDistanceKm(), t.getCargo(), t.getRevenue(), t.getStatus(), t.getNotes(),
                TripFinance.of(t), profit(t, linkedFuel, linkedExpenses));
    }

    /** BigDecimal arithmetic, rounded to paise; missing amounts count as zero. */
    public static TripProfit profit(Trip t, BigDecimal linkedFuel, BigDecimal linkedExpenses) {
        BigDecimal tripCosts = sum(t.getFuelCost(), t.getTollCost(), t.getDriverAllowance(), t.getLoadingCost(),
                t.getUnloadingCost(), t.getOtherCost());
        BigDecimal fuel = nz(linkedFuel);
        BigDecimal expenses = nz(linkedExpenses);
        BigDecimal total = tripCosts.add(fuel).add(expenses);
        BigDecimal revenue = nz(t.getRevenue());
        BigDecimal outstanding = t.getRevenue() == null ? null
                : revenue.subtract(nz(t.getAmountReceived())).max(BigDecimal.ZERO);
        BigDecimal perKm = t.getDistanceKm() == null || t.getDistanceKm().signum() <= 0 ? null
                : total.divide(t.getDistanceKm(), 2, java.math.RoundingMode.HALF_UP);
        return new TripProfit(revenue.setScale(2, java.math.RoundingMode.HALF_UP), scale(tripCosts), scale(fuel),
                scale(expenses), scale(total), scale(revenue.subtract(total)),
                outstanding == null ? null : scale(outstanding), perKm);
    }

    private static BigDecimal sum(BigDecimal... values) {
        BigDecimal total = BigDecimal.ZERO;
        for (BigDecimal v : values) {
            total = total.add(nz(v));
        }
        return total;
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static BigDecimal scale(BigDecimal v) {
        return v.setScale(2, java.math.RoundingMode.HALF_UP);
    }
}
