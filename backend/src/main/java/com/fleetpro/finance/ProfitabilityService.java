package com.fleetpro.finance;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fleetpro.common.BadRequestException;
import com.fleetpro.common.Specs;
import com.fleetpro.fleet.Refs.VehicleRef;
import com.fleetpro.fleet.trip.Trip;
import com.fleetpro.fleet.trip.TripRepository;
import com.fleetpro.fleet.trip.TripService;
import com.fleetpro.fleet.trip.TripStatus;
import com.fleetpro.fleet.vehicle.Vehicle;
import com.fleetpro.fleet.vehicle.VehicleRepository;

import jakarta.persistence.EntityManager;

/**
 * Profit per trip and per vehicle for a date range, computed on the server with BigDecimal (two decimals, half up).
 *
 * <p>Each cost is counted once: trip costs typed on a trip (toll, allowance, loading…), fuel records, expense
 * records and completed maintenance. Fuel and expenses linked to a trip are part of the fuel and expense totals,
 * never added a second time. Revenue counts completed trips only.
 */
@Service
@Transactional(readOnly = true)
public class ProfitabilityService {

    private static final int MAX_RANGE_DAYS = 731;

    private final TripRepository trips;
    private final VehicleRepository vehicles;
    private final EntityManager em;

    public ProfitabilityService(TripRepository trips, VehicleRepository vehicles, EntityManager em) {
        this.trips = trips;
        this.vehicles = vehicles;
        this.em = em;
    }

    public record TripRow(long id, VehicleRef vehicle, String driverName, String customerName, String source,
            String destination, java.time.OffsetDateTime start, java.time.OffsetDateTime end, BigDecimal distanceKm,
            String distanceSource, TripService.TripProfit profit) {
    }

    public record VehicleRow(VehicleRef vehicle, int trips, BigDecimal distanceKm, BigDecimal revenue,
            BigDecimal tripCosts, BigDecimal fuel, BigDecimal expenses, BigDecimal maintenance, BigDecimal totalCost,
            BigDecimal netProfit, BigDecimal costPerKm, BigDecimal profitPerKm, BigDecimal marginPercent) {
    }

    public record Totals(int trips, BigDecimal distanceKm, BigDecimal revenue, BigDecimal tripCosts, BigDecimal fuel,
            BigDecimal expenses, BigDecimal maintenance, BigDecimal totalCost, BigDecimal netProfit,
            BigDecimal outstanding, BigDecimal costPerKm, BigDecimal marginPercent) {
    }

    public record Report(LocalDate from, LocalDate to, Totals totals, List<VehicleRow> vehicles, List<TripRow> trips) {
    }

    public Report report(LocalDate from, LocalDate to, Long vehicleId) {
        LocalDate end = to == null ? LocalDate.now() : to;
        LocalDate start = from == null ? end.withDayOfMonth(1) : from;
        if (start.isAfter(end)) {
            throw new BadRequestException("'From' must not be after 'To'");
        }
        if (java.time.temporal.ChronoUnit.DAYS.between(start, end) > MAX_RANGE_DAYS) {
            throw new BadRequestException("Choose a range of at most two years");
        }

        // Completed trips in range, with their linked fuel and expenses for the per-trip view.
        List<Trip> completed = trips.findAll(Specs.<Trip>all(TripService.startedBetween(start, end),
                Specs.equal("status", TripStatus.COMPLETED), Specs.equal("vehicle.id", vehicleId)));
        List<Long> ids = completed.stream().map(Trip::getId).toList();
        Map<Long, BigDecimal> linkedFuel = byTrip("FuelEntry", "totalCost", ids);
        Map<Long, BigDecimal> linkedExpenses = byTrip("Expense", "amount", ids);

        List<TripRow> tripRows = new ArrayList<>();
        Map<Long, Acc> acc = new HashMap<>();
        BigDecimal outstanding = BigDecimal.ZERO;
        for (Trip t : completed) {
            TripService.TripProfit p = TripService.profit(t, linkedFuel.get(t.getId()), linkedExpenses.get(t.getId()));
            tripRows.add(new TripRow(t.getId(), VehicleRef.of(t.getVehicle()),
                    t.getDriver() == null ? null : t.getDriver().getName(), t.getCustomerName(), t.getSource(),
                    t.getDestination(), t.getActualStart(), t.getActualEnd(), t.getDistanceKm(),
                    t.getDistanceSource() == null ? null : t.getDistanceSource().name(), p));
            Acc a = acc.computeIfAbsent(t.getVehicle().getId(), k -> new Acc());
            a.trips++;
            a.distance = a.distance.add(nz(t.getDistanceKm()));
            a.revenue = a.revenue.add(p.revenue());
            a.tripCosts = a.tripCosts.add(p.tripCosts());
            if (p.outstanding() != null) {
                outstanding = outstanding.add(p.outstanding());
            }
        }
        // All fuel, expenses and completed maintenance in range, per vehicle (linked or not, counted once).
        sumByVehicle("select e.vehicle.id, sum(e.totalCost) from FuelEntry e where e.fuelDate between :f and :t",
                start, end, vehicleId).forEach((v, s) -> acc.computeIfAbsent(v, k -> new Acc()).fuel = s);
        sumByVehicle("select e.vehicle.id, sum(e.amount) from Expense e where e.expenseDate between :f and :t",
                start, end, vehicleId).forEach((v, s) -> acc.computeIfAbsent(v, k -> new Acc()).expenses = s);
        sumByVehicle("select e.vehicle.id, sum(e.cost) from MaintenanceRecord e where e.status = "
                + "com.fleetpro.fleet.maintenance.MaintenanceStatus.COMPLETED and e.completedDate between :f and :t",
                start, end, vehicleId).forEach((v, s) -> acc.computeIfAbsent(v, k -> new Acc()).maintenance = s);

        Map<Long, Vehicle> vehicleById = new HashMap<>();
        if (!acc.isEmpty()) {
            vehicles.findAllById(acc.keySet()).forEach(v -> vehicleById.put(v.getId(), v));
        }
        List<VehicleRow> rows = new ArrayList<>();
        Acc total = new Acc();
        acc.forEach((id, a) -> {
            rows.add(a.row(VehicleRef.of(vehicleById.get(id))));
            total.add(a);
        });
        rows.sort(Comparator.comparing(VehicleRow::netProfit).reversed());
        tripRows.sort(Comparator.comparing((TripRow r) -> r.profit().netProfit()).reversed());
        BigDecimal totalCost = total.totalCost();
        return new Report(start, end, new Totals(total.trips, scale(total.distance), scale(total.revenue),
                scale(total.tripCosts), scale(total.fuel), scale(total.expenses), scale(total.maintenance),
                scale(totalCost), scale(total.revenue.subtract(totalCost)), scale(outstanding),
                perKm(totalCost, total.distance), margin(total.revenue, totalCost)), rows, tripRows);
    }

    private Map<Long, BigDecimal> byTrip(String entity, String field, List<Long> ids) {
        Map<Long, BigDecimal> map = new HashMap<>();
        if (ids.isEmpty()) {
            return map;
        }
        for (int i = 0; i < ids.size(); i += 1000) {
            em.createQuery("select e.trip.id, sum(e." + field + ") from " + entity + " e where e.trip.id in :ids "
                    + "group by e.trip.id", Object[].class)
                    .setParameter("ids", ids.subList(i, Math.min(ids.size(), i + 1000))).getResultList()
                    .forEach(r -> map.put((Long) r[0], (BigDecimal) r[1]));
        }
        return map;
    }

    private Map<Long, BigDecimal> sumByVehicle(String jpql, LocalDate from, LocalDate to, Long vehicleId) {
        String q = jpql + (vehicleId == null ? "" : " and e.vehicle.id = :v") + " group by e.vehicle.id";
        var query = em.createQuery(q, Object[].class).setParameter("f", from).setParameter("t", to);
        if (vehicleId != null) {
            query.setParameter("v", vehicleId);
        }
        Map<Long, BigDecimal> map = new HashMap<>();
        query.getResultList().forEach(r -> map.put((Long) r[0], r[1] == null ? BigDecimal.ZERO : (BigDecimal) r[1]));
        return map;
    }

    private static final class Acc {
        int trips;
        BigDecimal distance = BigDecimal.ZERO;
        BigDecimal revenue = BigDecimal.ZERO;
        BigDecimal tripCosts = BigDecimal.ZERO;
        BigDecimal fuel = BigDecimal.ZERO;
        BigDecimal expenses = BigDecimal.ZERO;
        BigDecimal maintenance = BigDecimal.ZERO;

        BigDecimal totalCost() {
            return tripCosts.add(fuel).add(expenses).add(maintenance);
        }

        void add(Acc o) {
            trips += o.trips;
            distance = distance.add(o.distance);
            revenue = revenue.add(o.revenue);
            tripCosts = tripCosts.add(o.tripCosts);
            fuel = fuel.add(o.fuel);
            expenses = expenses.add(o.expenses);
            maintenance = maintenance.add(o.maintenance);
        }

        VehicleRow row(VehicleRef vehicle) {
            BigDecimal cost = totalCost();
            BigDecimal net = revenue.subtract(cost);
            return new VehicleRow(vehicle, trips, scale(distance), scale(revenue), scale(tripCosts), scale(fuel),
                    scale(expenses), scale(maintenance), scale(cost), scale(net), perKm(cost, distance),
                    perKm(net, distance), margin(revenue, cost));
        }
    }

    private static BigDecimal perKm(BigDecimal amount, BigDecimal km) {
        return km == null || km.signum() <= 0 ? null : amount.divide(km, 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal margin(BigDecimal revenue, BigDecimal cost) {
        return revenue.signum() <= 0 ? null
                : revenue.subtract(cost).multiply(BigDecimal.valueOf(100)).divide(revenue, 1, RoundingMode.HALF_UP);
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static BigDecimal scale(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }
}
