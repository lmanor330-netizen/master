package com.fleetpro.report;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.fleetpro.common.Csv;
import com.fleetpro.fleet.expense.ExpenseCategory;
import com.fleetpro.fleet.trip.TripStatus;

@RestController
@RequestMapping("/api/reports")
public class ReportController {

    private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final ReportService reports;

    public ReportController(ReportService reports) {
        this.reports = reports;
    }

    @GetMapping("/utilization")
    public ReportService.UtilizationReport utilization(@RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to, @RequestParam(required = false) Long vehicleId) {
        return reports.utilization(from, to, vehicleId);
    }

    @GetMapping("/trips")
    public ReportService.TripReport trips(@RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to, @RequestParam(required = false) Long vehicleId,
            @RequestParam(required = false) TripStatus status) {
        return reports.trips(from, to, vehicleId, status);
    }

    @GetMapping("/fuel-expenses")
    public ReportService.FuelExpenseReport fuelExpenses(@RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to, @RequestParam(required = false) Long vehicleId) {
        return reports.fuelAndExpenses(from, to, vehicleId);
    }

    @GetMapping("/utilization.csv")
    public ResponseEntity<String> utilizationCsv(@RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to, @RequestParam(required = false) Long vehicleId) {
        var r = reports.utilization(from, to, vehicleId);
        Csv csv = new Csv().row("Vehicle", "Name", "Trips", "Completed trips", "Distance (km)", "Active days",
                "Utilization (%)", "Fuel (L)", "Fuel cost", "Other expenses", "Maintenance cost", "Total cost",
                "Cost per km", "Revenue");
        for (var row : r.rows()) {
            csv.row(row.vehicle().registrationNumber(), row.vehicle().name(), row.trips(), row.completedTrips(),
                    row.distanceKm(), row.activeDays(), row.utilizationPercent(), row.fuelLitres(), row.fuelCost(),
                    row.expenseCost(), row.maintenanceCost(), row.totalCost(), row.costPerKm(), row.revenue());
        }
        var t = r.totals();
        csv.row("TOTAL", null, t.trips(), t.completedTrips(), t.distanceKm(), t.activeDays(), t.utilizationPercent(),
                t.fuelLitres(), t.fuelCost(), t.expenseCost(), t.maintenanceCost(), t.totalCost(), t.costPerKm(),
                t.revenue());
        return download("utilization", r.range(), csv);
    }

    @GetMapping("/trips.csv")
    public ResponseEntity<String> tripsCsv(@RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to, @RequestParam(required = false) Long vehicleId,
            @RequestParam(required = false) TripStatus status) {
        var r = reports.trips(from, to, vehicleId, status);
        Csv csv = new Csv().row("Trip ID", "Vehicle", "Driver", "Source", "Destination", "Status", "Planned start",
                "Actual start", "Actual end", "Start odometer (km)", "End odometer (km)", "Distance (km)", "Cargo",
                "Revenue", "Notes");
        for (var t : r.trips()) {
            csv.row(t.id(), t.vehicle().registrationNumber(), t.driver() == null ? null : t.driver().name(), t.source(),
                    t.destination(), t.status(), t.plannedStart(), t.actualStart(), t.actualEnd(), t.startOdometerKm(),
                    t.endOdometerKm(), t.distanceKm(), t.cargo(), t.revenue(), t.notes());
        }
        return download("trips", r.range(), csv);
    }

    @GetMapping("/fuel-expenses.csv")
    public ResponseEntity<String> fuelExpensesCsv(@RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to, @RequestParam(required = false) Long vehicleId) {
        var r = reports.fuelAndExpenses(from, to, vehicleId);
        Csv csv = new Csv().row("Vehicle", "Name", "Fuel entries", "Fuel (L)", "Fuel cost", "Avg price per L",
                "Distance (km)", "Avg mileage (km/L)", "Other expenses", "Maintenance cost", "Total cost");
        for (var row : r.vehicles()) {
            csv.row(row.vehicle().registrationNumber(), row.vehicle().name(), row.fuelEntries(), row.fuelLitres(),
                    row.fuelCost(), row.averagePricePerLitre(), row.distanceKm(), row.averageMileageKmPerLitre(),
                    row.expenseCost(), row.maintenanceCost(), row.totalCost());
        }
        var t = r.totals();
        csv.row("TOTAL", null, t.fuelEntries(), t.fuelLitres(), t.fuelCost(), t.averagePricePerLitre(), t.distanceKm(),
                t.averageMileageKmPerLitre(), t.expenseCost(), t.maintenanceCost(), t.totalCost());
        csv.row();
        csv.row("Expense category", "Amount");
        for (Map.Entry<ExpenseCategory, java.math.BigDecimal> e : r.expensesByCategory().entrySet()) {
            csv.row(e.getKey(), e.getValue());
        }
        csv.row();
        csv.row("Month", "Fuel cost", "Other expenses", "Maintenance cost");
        for (var m : r.months()) {
            csv.row(m.month(), m.fuelCost(), m.expenseCost(), m.maintenanceCost());
        }
        return download("fuel-expenses", r.range(), csv);
    }

    private static ResponseEntity<String> download(String name, ReportService.Range range, Csv csv) {
        String filename = "fleetpro-" + name + "-" + range.from() + "-to-" + range.to() + ".csv";
        return ResponseEntity.ok()
                .contentType(CSV)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
                .body(csv.build());
    }
}
