package com.fleetpro.dashboard;

import java.math.BigDecimal;
import java.time.LocalDate;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fleetpro.fleet.driver.DriverRepository;
import com.fleetpro.fleet.driver.DriverStatus;
import com.fleetpro.fleet.maintenance.MaintenanceService;
import com.fleetpro.fleet.trip.TripRepository;
import com.fleetpro.fleet.trip.TripStatus;
import com.fleetpro.fleet.vehicle.VehicleRepository;
import com.fleetpro.report.ReportService;
import com.fleetpro.settings.SettingsService;
import com.fleetpro.traccar.TraccarClient;

/**
 * Business figures for the dashboard (live vehicle counts come from {@code /api/live}) and app
 * configuration every signed-in user needs (currency, demo mode). Contains no secrets.
 */
@RestController
public class DashboardController {

    private final VehicleRepository vehicles;
    private final DriverRepository drivers;
    private final TripRepository trips;
    private final MaintenanceService maintenance;
    private final ReportService reports;
    private final SettingsService settings;
    private final TraccarClient traccar;

    public DashboardController(VehicleRepository vehicles, DriverRepository drivers, TripRepository trips,
            MaintenanceService maintenance, ReportService reports, SettingsService settings, TraccarClient traccar) {
        this.vehicles = vehicles;
        this.drivers = drivers;
        this.trips = trips;
        this.maintenance = maintenance;
        this.reports = reports;
        this.settings = settings;
        this.traccar = traccar;
    }

    public record Summary(long registeredVehicles, long activeDrivers, long tripsInProgress, long tripsPlanned,
            int servicesDue, int servicesOverdue, int licencesExpiringSoon, BigDecimal monthFuelCost,
            BigDecimal monthExpenseCost, BigDecimal monthMaintenanceCost, BigDecimal monthDistanceKm) {
    }

    /** Appearance values let every signed-in user see the company branding an admin chose. */
    public record AppConfig(String currency, boolean demoMode, boolean traccarConfigured, String companyName,
            String accentColor) {
    }

    @GetMapping("/api/dashboard/summary")
    public Summary summary() {
        var upcoming = maintenance.upcoming(30);
        var month = reports.utilization(null, null, null).totals();
        int expiring = drivers.findByLicenceExpiryLessThanEqualAndStatusNotOrderByLicenceExpiry(
                LocalDate.now().plusDays(30), DriverStatus.INACTIVE).size();
        return new Summary(vehicles.count(), drivers.countByStatus(DriverStatus.ACTIVE),
                trips.countByStatus(TripStatus.IN_PROGRESS), trips.countByStatus(TripStatus.PLANNED),
                upcoming.size(), (int) upcoming.stream().filter(MaintenanceService.UpcomingService::overdue).count(),
                expiring, month.fuelCost(), month.expenseCost(), month.maintenanceCost(), month.distanceKm());
    }

    @GetMapping("/api/config")
    public AppConfig config() {
        var general = settings.general();
        return new AppConfig(general.currency(), general.demoMode(), traccar.isConfigured(), general.companyName(),
                general.accentColor());
    }
}
