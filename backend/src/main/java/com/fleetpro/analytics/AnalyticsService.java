package com.fleetpro.analytics;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fleetpro.fleet.Refs.VehicleRef;
import com.fleetpro.fleet.driver.Driver;
import com.fleetpro.fleet.driver.DriverRepository;
import com.fleetpro.fleet.driver.DriverStatus;
import com.fleetpro.fleet.expense.ExpenseCategory;
import com.fleetpro.fleet.expense.ExpenseRepository;
import com.fleetpro.fleet.fuel.FuelEntryRepository;
import com.fleetpro.fleet.maintenance.MaintenanceRepository;
import com.fleetpro.fleet.maintenance.MaintenanceService;
import com.fleetpro.fleet.maintenance.MaintenanceStatus;
import com.fleetpro.fleet.trip.TripRepository;
import com.fleetpro.fleet.trip.TripStatus;
import com.fleetpro.fleet.vehicle.Vehicle;
import com.fleetpro.fleet.vehicle.VehicleRepository;
import com.fleetpro.fleet.vehicle.VehicleStatus;
import com.fleetpro.report.ReportService;

/**
 * Read-only figures for charts, page summaries, alerts and the activity feed. Everything is derived from
 * stored records (no estimates or sample data); months without records are reported as zero.
 */
@Service
@Transactional(readOnly = true)
public class AnalyticsService {

    static final int MAX_MONTHS = 12;
    static final int LICENCE_WARNING_DAYS = 30;

    private final ReportService reports;
    private final VehicleRepository vehicles;
    private final DriverRepository drivers;
    private final TripRepository trips;
    private final FuelEntryRepository fuel;
    private final ExpenseRepository expenses;
    private final MaintenanceRepository maintenance;
    private final MaintenanceService maintenanceService;

    public AnalyticsService(ReportService reports, VehicleRepository vehicles, DriverRepository drivers,
            TripRepository trips, FuelEntryRepository fuel, ExpenseRepository expenses,
            MaintenanceRepository maintenance, MaintenanceService maintenanceService) {
        this.reports = reports;
        this.vehicles = vehicles;
        this.drivers = drivers;
        this.trips = trips;
        this.fuel = fuel;
        this.expenses = expenses;
        this.maintenance = maintenance;
        this.maintenanceService = maintenanceService;
    }

    // ---- Monthly trends ------------------------------------------------------------------------

    /** One calendar month; the current month runs to today ({@code partial = true}). */
    public record MonthPoint(String month, boolean partial, int trips, int completedTrips, BigDecimal distanceKm,
            BigDecimal utilizationPercent, BigDecimal fuelLitres, BigDecimal fuelCost,
            BigDecimal averageMileageKmPerLitre, BigDecimal expenseCost, BigDecimal maintenanceCost,
            BigDecimal totalCost, Map<ExpenseCategory, BigDecimal> expensesByCategory) {
    }

    public record Trends(List<MonthPoint> months) {
    }

    public Trends trends(int months) {
        int count = Math.max(1, Math.min(months, MAX_MONTHS));
        LocalDate today = LocalDate.now();
        YearMonth current = YearMonth.from(today);
        List<MonthPoint> points = new ArrayList<>();
        for (int i = count - 1; i >= 0; i--) {
            YearMonth ym = current.minusMonths(i);
            LocalDate from = ym.atDay(1);
            LocalDate to = i == 0 ? today : ym.atEndOfMonth();
            var util = reports.utilization(from, to, null).totals();
            var money = reports.fuelAndExpenses(from, to, null);
            var totals = money.totals();
            Map<ExpenseCategory, BigDecimal> categories = new EnumMap<>(ExpenseCategory.class);
            categories.putAll(money.expensesByCategory());
            points.add(new MonthPoint(ym.toString(), i == 0, util.trips(), util.completedTrips(), util.distanceKm(),
                    util.utilizationPercent(), totals.fuelLitres(), totals.fuelCost(),
                    totals.averageMileageKmPerLitre(), totals.expenseCost(), totals.maintenanceCost(),
                    totals.totalCost(), categories));
        }
        return new Trends(points);
    }

    // ---- Page summaries ------------------------------------------------------------------------

    public record VehicleSummary(long total, long active, long inMaintenance, long inactive, long gpsLinked,
            long withDriver) {
    }

    public record DriverSummary(long total, long active, long onLeave, long inactive, long assigned,
            long licenceExpiringSoon, long licenceExpired) {
    }

    public record TripSummary(long planned, long inProgress, long completed, long cancelled) {
    }

    public record MaintenanceSummary(long scheduled, long dueSoon, long overdue) {
    }

    public record Summary(VehicleSummary vehicles, DriverSummary drivers, TripSummary trips,
            MaintenanceSummary maintenance) {
    }

    public Summary summary() {
        List<Vehicle> fleet = vehicles.findAll();
        var vehicleSummary = new VehicleSummary(fleet.size(),
                fleet.stream().filter(v -> v.getStatus() == VehicleStatus.ACTIVE).count(),
                fleet.stream().filter(v -> v.getStatus() == VehicleStatus.IN_MAINTENANCE).count(),
                fleet.stream().filter(v -> v.getStatus() == VehicleStatus.INACTIVE).count(),
                fleet.stream().filter(v -> v.getTraccarDeviceId() != null).count(),
                fleet.stream().filter(v -> v.getDriver() != null).count());

        LocalDate today = LocalDate.now();
        LocalDate warn = today.plusDays(LICENCE_WARNING_DAYS);
        List<Driver> people = drivers.findAll();
        var driverSummary = new DriverSummary(people.size(),
                people.stream().filter(d -> d.getStatus() == DriverStatus.ACTIVE).count(),
                people.stream().filter(d -> d.getStatus() == DriverStatus.ON_LEAVE).count(),
                people.stream().filter(d -> d.getStatus() == DriverStatus.INACTIVE).count(),
                fleet.stream().filter(v -> v.getDriver() != null).count(),
                people.stream().filter(d -> d.getStatus() != DriverStatus.INACTIVE && d.getLicenceExpiry() != null
                        && !d.getLicenceExpiry().isBefore(today) && !d.getLicenceExpiry().isAfter(warn)).count(),
                people.stream().filter(d -> d.getStatus() != DriverStatus.INACTIVE && d.getLicenceExpiry() != null
                        && d.getLicenceExpiry().isBefore(today)).count());

        var tripSummary = new TripSummary(trips.countByStatus(TripStatus.PLANNED),
                trips.countByStatus(TripStatus.IN_PROGRESS), trips.countByStatus(TripStatus.COMPLETED),
                trips.countByStatus(TripStatus.CANCELLED));

        var upcoming = maintenanceService.upcoming(30);
        long overdue = upcoming.stream().filter(MaintenanceService.UpcomingService::overdue).count();
        var maintenanceSummary = new MaintenanceSummary(maintenance.findByStatus(MaintenanceStatus.SCHEDULED).size(),
                upcoming.size() - overdue, overdue);
        return new Summary(vehicleSummary, driverSummary, tripSummary, maintenanceSummary);
    }

    // ---- Alerts --------------------------------------------------------------------------------

    public enum Severity { CRITICAL, WARNING }

    /** {@code link} is an app route such as {@code #/maintenance}. */
    public record Alert(Severity severity, String type, String title, String detail, String link) {
    }

    public List<Alert> alerts() {
        List<Alert> list = new ArrayList<>();
        for (var u : maintenanceService.upcoming(14)) {
            String due = u.dueDate() != null ? "due " + u.dueDate()
                    : u.dueOdometerKm() != null ? "due at " + u.dueOdometerKm().stripTrailingZeros().toPlainString() + " km"
                    : "due";
            list.add(new Alert(u.overdue() ? Severity.CRITICAL : Severity.WARNING, "MAINTENANCE",
                    (u.overdue() ? "Overdue service: " : "Service due: ") + u.vehicle().registrationNumber(),
                    label(u.serviceType().name()) + ", " + due, "#/maintenance"));
        }
        LocalDate today = LocalDate.now();
        for (Driver d : drivers.findByLicenceExpiryLessThanEqualAndStatusNotOrderByLicenceExpiry(
                today.plusDays(LICENCE_WARNING_DAYS), DriverStatus.INACTIVE)) {
            boolean expired = d.getLicenceExpiry().isBefore(today);
            list.add(new Alert(expired ? Severity.CRITICAL : Severity.WARNING, "LICENCE",
                    (expired ? "Licence expired: " : "Licence expiring: ") + d.getName(),
                    "Licence " + d.getLicenceNumber() + (expired ? " expired " : " expires ") + d.getLicenceExpiry(),
                    "#/drivers"));
        }
        list.sort(Comparator.comparing(Alert::severity));
        return list;
    }

    // ---- Activity feed -------------------------------------------------------------------------

    public record Activity(String type, String title, String detail, VehicleRef vehicle, OffsetDateTime at,
            String link) {
    }

    public List<Activity> activity(int limit) {
        int n = Math.max(1, Math.min(limit, 50));
        PageRequest latest = PageRequest.of(0, n, Sort.by(Sort.Direction.DESC, "updatedAt"));
        List<Activity> list = new ArrayList<>();
        trips.findAll(latest).forEach(t -> list.add(new Activity("TRIP",
                "Trip " + label(t.getStatus().name()).toLowerCase(java.util.Locale.ROOT) + ": " + t.getSource() + " → "
                        + t.getDestination(),
                t.getDriver() != null ? t.getDriver().getName() : null, VehicleRef.of(t.getVehicle()), t.getUpdatedAt(),
                "#/trips")));
        fuel.findAll(latest).forEach(f -> list.add(new Activity("FUEL",
                "Fuel " + f.getLitres().stripTrailingZeros().toPlainString() + " L", f.getStation(),
                VehicleRef.of(f.getVehicle()), f.getUpdatedAt(), "#/fuel")));
        expenses.findAll(latest).forEach(e -> list.add(new Activity("EXPENSE",
                label(e.getCategory().name()) + " expense", e.getDescription(), VehicleRef.of(e.getVehicle()),
                e.getUpdatedAt(), "#/expenses")));
        maintenance.findAll(latest).forEach(m -> list.add(new Activity("MAINTENANCE",
                label(m.getServiceType().name()) + " " + label(m.getStatus().name()).toLowerCase(java.util.Locale.ROOT),
                m.getVendor(), VehicleRef.of(m.getVehicle()), m.getUpdatedAt(), "#/maintenance")));
        list.sort(Comparator.comparing(Activity::at, Comparator.nullsLast(Comparator.reverseOrder())));
        return list.size() > n ? list.subList(0, n) : list;
    }

    private static String label(String constant) {
        String text = constant.replace('_', ' ').toLowerCase(java.util.Locale.ROOT);
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

}
