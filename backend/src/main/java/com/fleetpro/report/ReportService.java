package com.fleetpro.report;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fleetpro.common.BadRequestException;
import com.fleetpro.common.Specs;
import com.fleetpro.fleet.Refs.VehicleRef;
import com.fleetpro.fleet.expense.Expense;
import com.fleetpro.fleet.expense.ExpenseCategory;
import com.fleetpro.fleet.expense.ExpenseRepository;
import com.fleetpro.fleet.fuel.FuelEntry;
import com.fleetpro.fleet.fuel.FuelEntryRepository;
import com.fleetpro.fleet.maintenance.MaintenanceRecord;
import com.fleetpro.fleet.maintenance.MaintenanceRepository;
import com.fleetpro.fleet.maintenance.MaintenanceStatus;
import com.fleetpro.fleet.trip.Trip;
import com.fleetpro.fleet.trip.TripRepository;
import com.fleetpro.fleet.trip.TripService;
import com.fleetpro.fleet.trip.TripStatus;
import com.fleetpro.fleet.vehicle.Vehicle;
import com.fleetpro.fleet.vehicle.VehicleRepository;

/**
 * Utilisation, trip, and fuel and expense reports over an inclusive date range (max {@value #MAX_DAYS} days).
 * Data for an 80-vehicle fleet over a year is small, so aggregation happens in Java with portable queries.
 */
@Service
@Transactional(readOnly = true)
public class ReportService {

    static final int MAX_DAYS = 366;

    private final VehicleRepository vehicles;
    private final TripRepository trips;
    private final FuelEntryRepository fuel;
    private final ExpenseRepository expenses;
    private final MaintenanceRepository maintenance;

    public ReportService(VehicleRepository vehicles, TripRepository trips, FuelEntryRepository fuel,
            ExpenseRepository expenses, MaintenanceRepository maintenance) {
        this.vehicles = vehicles;
        this.trips = trips;
        this.fuel = fuel;
        this.expenses = expenses;
        this.maintenance = maintenance;
    }

    public record Range(LocalDate from, LocalDate to, long days) {
    }

    // ---- Utilisation -------------------------------------------------------------------------

    public record UtilizationRow(VehicleRef vehicle, int trips, int completedTrips, BigDecimal distanceKm,
            int activeDays, BigDecimal utilizationPercent, BigDecimal fuelLitres, BigDecimal fuelCost,
            BigDecimal expenseCost, BigDecimal maintenanceCost, BigDecimal totalCost, BigDecimal costPerKm,
            BigDecimal revenue) {
    }

    public record UtilizationReport(Range range, List<UtilizationRow> rows, UtilizationRow totals) {
    }

    public UtilizationReport utilization(LocalDate from, LocalDate to, Long vehicleId) {
        Range range = range(from, to);
        ZoneId zone = ZoneId.systemDefault();
        Map<Long, Acc> acc = new LinkedHashMap<>();
        for (Vehicle v : vehicleList(vehicleId)) {
            acc.put(v.getId(), new Acc(VehicleRef.of(v)));
        }
        for (Trip t : tripList(range, vehicleId)) {
            Acc a = acc.get(t.getVehicle().getId());
            if (a == null || t.getStatus() == TripStatus.CANCELLED) {
                continue;
            }
            a.trips++;
            if (t.getStatus() == TripStatus.COMPLETED) {
                a.completed++;
                a.distance = a.distance.add(nz(t.getDistanceKm()));
                a.revenue = a.revenue.add(nz(t.getRevenue()));
            }
            OffsetDateTime start = t.getActualStart() != null ? t.getActualStart() : t.getPlannedStart();
            if (start != null && t.getStatus() != TripStatus.PLANNED) {
                LocalDate first = max(start.atZoneSameInstant(zone).toLocalDate(), range.from());
                LocalDate last = min(t.getActualEnd() == null ? first
                        : t.getActualEnd().atZoneSameInstant(zone).toLocalDate(), range.to());
                for (LocalDate d = first; !d.isAfter(last); d = d.plusDays(1)) {
                    a.days.add(d);
                }
            }
        }
        for (FuelEntry f : fuelList(range, vehicleId)) {
            Acc a = acc.get(f.getVehicle().getId());
            if (a != null) {
                a.litres = a.litres.add(f.getLitres());
                a.fuelCost = a.fuelCost.add(f.getTotalCost());
            }
        }
        for (Expense e : expenseList(range, vehicleId, null)) {
            Acc a = acc.get(e.getVehicle().getId());
            if (a != null) {
                a.expense = a.expense.add(e.getAmount());
            }
        }
        for (MaintenanceRecord m : maintenanceList(range, vehicleId)) {
            Acc a = acc.get(m.getVehicle().getId());
            if (a != null) {
                a.maintenance = a.maintenance.add(nz(m.getCost()));
            }
        }
        List<UtilizationRow> rows = acc.values().stream().map(a -> a.row(range.days())).toList();
        Acc total = new Acc(null);
        for (Acc a : acc.values()) {
            total.trips += a.trips;
            total.completed += a.completed;
            total.distance = total.distance.add(a.distance);
            total.litres = total.litres.add(a.litres);
            total.fuelCost = total.fuelCost.add(a.fuelCost);
            total.expense = total.expense.add(a.expense);
            total.maintenance = total.maintenance.add(a.maintenance);
            total.revenue = total.revenue.add(a.revenue);
            total.activeDaysSum += a.days.size();
        }
        long vehicleDays = range.days() * Math.max(1, acc.size());
        UtilizationRow totals = new UtilizationRow(null, total.trips, total.completed, total.distance,
                total.activeDaysSum, percent(total.activeDaysSum, vehicleDays), total.litres, total.fuelCost,
                total.expense, total.maintenance, total.totalCost(), total.costPerKm(), total.revenue);
        return new UtilizationReport(range, rows, totals);
    }

    private static final class Acc {
        final VehicleRef vehicle;
        int trips, completed, activeDaysSum;
        BigDecimal distance = BigDecimal.ZERO, litres = BigDecimal.ZERO, fuelCost = BigDecimal.ZERO,
                expense = BigDecimal.ZERO, maintenance = BigDecimal.ZERO, revenue = BigDecimal.ZERO;
        final Set<LocalDate> days = new HashSet<>();

        Acc(VehicleRef vehicle) {
            this.vehicle = vehicle;
        }

        BigDecimal totalCost() {
            return fuelCost.add(expense).add(maintenance);
        }

        BigDecimal costPerKm() {
            return distance.signum() > 0 ? totalCost().divide(distance, 2, RoundingMode.HALF_UP) : null;
        }

        UtilizationRow row(long rangeDays) {
            return new UtilizationRow(vehicle, trips, completed, distance, days.size(), percent(days.size(), rangeDays),
                    litres, fuelCost, expense, maintenance, totalCost(), costPerKm(), revenue);
        }
    }

    // ---- Trips -------------------------------------------------------------------------------

    public record TripReport(Range range, List<TripService.TripResponse> trips, Map<TripStatus, Long> byStatus,
            BigDecimal totalDistanceKm, BigDecimal totalRevenue) {
    }

    public TripReport trips(LocalDate from, LocalDate to, Long vehicleId, TripStatus status) {
        Range range = range(from, to);
        List<TripService.TripResponse> list = new ArrayList<>();
        Map<TripStatus, Long> byStatus = new EnumMap<>(TripStatus.class);
        BigDecimal distance = BigDecimal.ZERO;
        BigDecimal revenue = BigDecimal.ZERO;
        for (Trip t : tripList(range, vehicleId)) {
            if (status != null && t.getStatus() != status) {
                continue;
            }
            byStatus.merge(t.getStatus(), 1L, Long::sum);
            if (t.getStatus() == TripStatus.COMPLETED) {
                distance = distance.add(nz(t.getDistanceKm()));
                revenue = revenue.add(nz(t.getRevenue()));
            }
            list.add(new TripService.TripResponse(t.getId(), VehicleRef.of(t.getVehicle()),
                    com.fleetpro.fleet.Refs.DriverRef.of(t.getDriver()), t.getSource(), t.getDestination(),
                    t.getPlannedStart(), t.getActualStart(), t.getActualEnd(), t.getStartOdometerKm(),
                    t.getEndOdometerKm(), t.getDistanceKm(), t.getCargo(), t.getRevenue(), t.getStatus(), t.getNotes()));
        }
        return new TripReport(range, list, byStatus, distance, revenue);
    }

    // ---- Fuel and expenses -------------------------------------------------------------------

    public record FuelExpenseRow(VehicleRef vehicle, int fuelEntries, BigDecimal fuelLitres, BigDecimal fuelCost,
            BigDecimal averagePricePerLitre, BigDecimal distanceKm, BigDecimal averageMileageKmPerLitre,
            BigDecimal expenseCost, BigDecimal maintenanceCost, BigDecimal totalCost) {
    }

    public record MonthTotal(String month, BigDecimal fuelCost, BigDecimal expenseCost, BigDecimal maintenanceCost) {
    }

    public record FuelExpenseReport(Range range, List<FuelExpenseRow> vehicles,
            Map<ExpenseCategory, BigDecimal> expensesByCategory, List<MonthTotal> months, FuelExpenseRow totals) {
    }

    public FuelExpenseReport fuelAndExpenses(LocalDate from, LocalDate to, Long vehicleId) {
        Range range = range(from, to);
        Map<Long, List<FuelEntry>> fuelByVehicle = new HashMap<>();
        TreeMap<YearMonth, BigDecimal[]> months = new TreeMap<>();
        for (FuelEntry f : fuelList(range, vehicleId)) {
            fuelByVehicle.computeIfAbsent(f.getVehicle().getId(), k -> new ArrayList<>()).add(f);
            month(months, f.getFuelDate())[0] = month(months, f.getFuelDate())[0].add(f.getTotalCost());
        }
        Map<Long, BigDecimal> expenseByVehicle = new HashMap<>();
        Map<ExpenseCategory, BigDecimal> byCategory = new EnumMap<>(ExpenseCategory.class);
        for (Expense e : expenseList(range, vehicleId, null)) {
            expenseByVehicle.merge(e.getVehicle().getId(), e.getAmount(), BigDecimal::add);
            byCategory.merge(e.getCategory(), e.getAmount(), BigDecimal::add);
            month(months, e.getExpenseDate())[1] = month(months, e.getExpenseDate())[1].add(e.getAmount());
        }
        Map<Long, BigDecimal> maintenanceByVehicle = new HashMap<>();
        for (MaintenanceRecord m : maintenanceList(range, vehicleId)) {
            maintenanceByVehicle.merge(m.getVehicle().getId(), nz(m.getCost()), BigDecimal::add);
            month(months, m.getCompletedDate())[2] = month(months, m.getCompletedDate())[2].add(nz(m.getCost()));
        }

        List<FuelExpenseRow> rows = new ArrayList<>();
        int entries = 0;
        BigDecimal litres = BigDecimal.ZERO, fuelCost = BigDecimal.ZERO, distance = BigDecimal.ZERO,
                mileageLitres = BigDecimal.ZERO, expense = BigDecimal.ZERO, maint = BigDecimal.ZERO;
        for (Vehicle v : vehicleList(vehicleId)) {
            List<FuelEntry> list = fuelByVehicle.getOrDefault(v.getId(), List.of());
            BigDecimal vLitres = sum(list.stream().map(FuelEntry::getLitres).toList());
            BigDecimal vCost = sum(list.stream().map(FuelEntry::getTotalCost).toList());
            BigDecimal vDistance = null;
            BigDecimal vMileage = null;
            if (list.size() >= 2) {
                List<FuelEntry> sorted = list.stream().sorted(Comparator.comparing(FuelEntry::getOdometerKm)).toList();
                vDistance = sorted.getLast().getOdometerKm().subtract(sorted.getFirst().getOdometerKm());
                // Fuel bought at the first fill-up was used before the period's first reading.
                BigDecimal used = sum(sorted.subList(1, sorted.size()).stream().map(FuelEntry::getLitres).toList());
                if (used.signum() > 0) {
                    vMileage = vDistance.divide(used, 2, RoundingMode.HALF_UP);
                    distance = distance.add(vDistance);
                    mileageLitres = mileageLitres.add(used);
                }
            }
            BigDecimal vExpense = expenseByVehicle.getOrDefault(v.getId(), BigDecimal.ZERO);
            BigDecimal vMaint = maintenanceByVehicle.getOrDefault(v.getId(), BigDecimal.ZERO);
            rows.add(new FuelExpenseRow(VehicleRef.of(v), list.size(), vLitres, vCost, divide(vCost, vLitres), vDistance,
                    vMileage, vExpense, vMaint, vCost.add(vExpense).add(vMaint)));
            entries += list.size();
            litres = litres.add(vLitres);
            fuelCost = fuelCost.add(vCost);
            expense = expense.add(vExpense);
            maint = maint.add(vMaint);
        }
        FuelExpenseRow totals = new FuelExpenseRow(null, entries, litres, fuelCost, divide(fuelCost, litres), distance,
                divide(distance, mileageLitres), expense, maint, fuelCost.add(expense).add(maint));
        List<MonthTotal> monthTotals = months.entrySet().stream()
                .map(e -> new MonthTotal(e.getKey().toString(), e.getValue()[0], e.getValue()[1], e.getValue()[2]))
                .toList();
        return new FuelExpenseReport(range, rows, byCategory, monthTotals, totals);
    }

    // ---- Helpers -----------------------------------------------------------------------------

    /** Defaults to the current month; validates order and maximum length. */
    public Range range(LocalDate from, LocalDate to) {
        LocalDate today = LocalDate.now();
        LocalDate f = from != null ? from : today.withDayOfMonth(1);
        LocalDate t = to != null ? to : today;
        if (t.isBefore(f)) {
            throw new BadRequestException("The end date must not be before the start date");
        }
        long days = ChronoUnit.DAYS.between(f, t) + 1;
        if (days > MAX_DAYS) {
            throw new BadRequestException("Reports cover at most " + MAX_DAYS + " days");
        }
        return new Range(f, t, days);
    }

    private List<Vehicle> vehicleList(Long vehicleId) {
        return vehicles.findAll(Specs.all(Specs.equal("id", vehicleId)), Sort.by("registrationNumber"));
    }

    private List<Trip> tripList(Range r, Long vehicleId) {
        return trips.findAll(Specs.all(Specs.equal("vehicle.id", vehicleId), TripService.startedBetween(r.from(), r.to())),
                Sort.by("id"));
    }

    private List<FuelEntry> fuelList(Range r, Long vehicleId) {
        return fuel.findAll(Specs.all(Specs.equal("vehicle.id", vehicleId), Specs.between("fuelDate", r.from(), r.to())),
                Sort.by("fuelDate"));
    }

    private List<Expense> expenseList(Range r, Long vehicleId, ExpenseCategory category) {
        return expenses.findAll(Specs.all(Specs.equal("vehicle.id", vehicleId), Specs.equal("category", category),
                Specs.between("expenseDate", r.from(), r.to())), Sort.by("expenseDate"));
    }

    /** Completed maintenance in the range (its cost was incurred on the completion date). */
    private List<MaintenanceRecord> maintenanceList(Range r, Long vehicleId) {
        return maintenance.findAll(Specs.all(Specs.equal("vehicle.id", vehicleId),
                Specs.equal("status", MaintenanceStatus.COMPLETED), Specs.between("completedDate", r.from(), r.to())),
                Sort.by("completedDate"));
    }

    private static BigDecimal[] month(TreeMap<YearMonth, BigDecimal[]> months, LocalDate date) {
        return months.computeIfAbsent(YearMonth.from(date),
                k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
    }

    private static BigDecimal percent(long part, long whole) {
        return whole <= 0 ? BigDecimal.ZERO
                : BigDecimal.valueOf(part * 100).divide(BigDecimal.valueOf(whole), 1, RoundingMode.HALF_UP);
    }

    private static BigDecimal divide(BigDecimal a, BigDecimal b) {
        return b == null || b.signum() == 0 ? null : a.divide(b, 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal sum(List<BigDecimal> values) {
        return values.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static LocalDate max(LocalDate a, LocalDate b) {
        return a.isAfter(b) ? a : b;
    }

    private static LocalDate min(LocalDate a, LocalDate b) {
        return a.isBefore(b) ? a : b;
    }
}
