package com.fleetpro.report;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.fleetpro.auth.Permission;
import com.fleetpro.common.BadRequestException;
import com.fleetpro.common.Csv;
import com.fleetpro.document.DocumentService;
import com.fleetpro.tenant.TenantContext;

/**
 * Operational reports computed in the database for the session organization only: alerts, geofence events, GPS
 * device availability and document expiry. Paged as JSON; CSV exports are capped at {@value #CSV_LIMIT} rows.
 * Needs REPORTS_VIEW (SecurityConfig) and, for GPS reports, GPS_VIEW.
 */
@RestController
@RequestMapping("/api/reports/ops")
public class OperationsReportController {

    static final int CSV_LIMIT = 50_000;
    private static final int MAX_DAYS = 366;
    private static final Set<String> KINDS = Set.of("alerts", "geofence-events", "devices", "documents",
            "driver-activity", "maintenance", "vehicle-status");
    private static final Set<String> GPS_KINDS = Set.of("alerts", "geofence-events", "devices");

    public record Column(String key, String label, String type) {
    }

    public record TableReport(String kind, String title, LocalDate from, LocalDate to, List<Column> columns,
            List<List<Object>> rows, long total, int page, int size, List<Object> summary) {
    }

    private final JdbcTemplate jdbc;
    private final DocumentService documents;
    private final ZoneId zone;

    public OperationsReportController(JdbcTemplate jdbc, DocumentService documents,
            @Value("${fleetpro.timezone:Asia/Kolkata}") String zone) {
        this.jdbc = jdbc;
        this.documents = documents;
        this.zone = ZoneId.of(zone);
    }

    @GetMapping("/{kind}")
    public TableReport report(@PathVariable String kind, @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to, @RequestParam(required = false) Long vehicleId,
            @RequestParam(required = false) String status, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size, Authentication auth) {
        return build(kind, from, to, vehicleId, status, Math.max(0, page), Math.max(1, Math.min(size, 200)), auth);
    }

    @GetMapping("/{kind}.csv")
    public ResponseEntity<String> csv(@PathVariable String kind, @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to, @RequestParam(required = false) Long vehicleId,
            @RequestParam(required = false) String status, Authentication auth) {
        TableReport r = build(kind, from, to, vehicleId, status, 0, CSV_LIMIT, auth);
        DateTimeFormatter time = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss");
        DateTimeFormatter date = DateTimeFormatter.ofPattern("dd-MM-yyyy");
        Csv csv = new Csv().row(r.columns().stream().map(Column::label).toList());
        for (List<Object> row : r.rows()) {
            List<Object> cells = new ArrayList<>(row.size());
            for (Object v : row) {
                if (v instanceof OffsetDateTime t) {
                    cells.add(t.atZoneSameInstant(zone).format(time));
                } else if (v instanceof LocalDate d) {
                    cells.add(d.format(date));
                } else {
                    cells.add(v);
                }
            }
            csv.row(cells);
        }
        String filename = "fleetpro-" + r.kind() + (r.from() == null ? "" : "-" + r.from() + "-to-" + r.to()) + ".csv";
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build()
                        .toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(csv.build());
    }

    private TableReport build(String kind, LocalDate from, LocalDate to, Long vehicleId, String status, int page,
            int size, Authentication auth) {
        if (!KINDS.contains(kind)) {
            throw new BadRequestException("Unknown report");
        }
        if (GPS_KINDS.contains(kind) && !has(auth, Permission.GPS_VIEW)) {
            throw new org.springframework.security.access.AccessDeniedException("GPS reports need GPS access");
        }
        long org = TenantContext.require();
        return switch (kind) {
            case "alerts", "geofence-events" -> alerts(org, kind, from, to, vehicleId, status, page, size);
            case "devices" -> devices(org, status, page, size);
            case "driver-activity" -> driverActivity(org, from, to, status, page, size, has(auth, Permission.FINANCE_VIEW));
            case "maintenance" -> maintenance(org, from, to, vehicleId, status, page, size,
                    has(auth, Permission.FINANCE_VIEW));
            case "vehicle-status" -> vehicleStatus(org, status, page, size);
            default -> documents(from, to, status, page, size);
        };
    }

    private record Range(LocalDate from, LocalDate to) {
    }

    private static Range range(LocalDate from, LocalDate to) {
        LocalDate t = to == null ? LocalDate.now() : to;
        LocalDate f = from == null ? t.minusDays(29) : from;
        if (f.isAfter(t)) {
            throw new BadRequestException("The start date is after the end date");
        }
        if (f.plusDays(MAX_DAYS).isBefore(t)) {
            throw new BadRequestException("Choose a range of at most " + MAX_DAYS + " days");
        }
        return new Range(f, t);
    }

    private TableReport alerts(long org, String kind, LocalDate from, LocalDate to, Long vehicleId, String status,
            int page, int size) {
        Range r = range(from, to);
        boolean geofence = "geofence-events".equals(kind);
        StringBuilder where = new StringBuilder(" WHERE a.organization_id = ? AND a.occurred_at >= ? AND a.occurred_at < ?");
        List<Object> args = new ArrayList<>(List.of(org,
                Timestamp.from(r.from().atStartOfDay(zone).toInstant()),
                Timestamp.from(r.to().plusDays(1).atStartOfDay(zone).toInstant())));
        if (geofence) {
            where.append(" AND a.alert_type IN ('GEOFENCE_ENTER', 'GEOFENCE_EXIT')");
        } else if (status != null && !status.isBlank()) {
            String s = status.trim().toUpperCase(Locale.ROOT);
            if (Set.of("INFO", "WARNING", "CRITICAL").contains(s)) {
                where.append(" AND a.severity = ?");
                args.add(s);
            } else if ("OPEN".equals(s)) {
                where.append(" AND a.resolved_at IS NULL");
            }
        }
        if (vehicleId != null) {
            where.append(" AND a.vehicle_id = ?");
            args.add(vehicleId);
        }
        String from_ = " FROM alert a LEFT JOIN vehicle v ON v.id = a.vehicle_id AND v.organization_id = a.organization_id"
                + " LEFT JOIN geofence g ON g.id = a.geofence_id AND g.organization_id = a.organization_id";
        Long total = jdbc.queryForObject("SELECT COUNT(*)" + from_ + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(size);
        pageArgs.add((long) page * size);
        List<List<Object>> rows = jdbc.query("SELECT a.occurred_at, a.resolved_at, a.alert_type, a.severity, a.title, "
                + "a.message, v.registration_number, g.name AS geofence, a.latitude, a.longitude" + from_ + where
                + " ORDER BY a.occurred_at DESC, a.id DESC LIMIT ? OFFSET ?", (rs, i) -> {
                    List<Object> row = new ArrayList<>();
                    row.add(time(rs.getTimestamp("occurred_at")));
                    if (geofence) {
                        row.add(rs.getString("registration_number"));
                        row.add(rs.getString("geofence"));
                        row.add("GEOFENCE_ENTER".equals(rs.getString("alert_type")) ? "Entered" : "Left");
                    } else {
                        row.add(time(rs.getTimestamp("resolved_at")));
                        row.add(rs.getString("alert_type"));
                        row.add(rs.getString("severity"));
                        row.add(rs.getString("title"));
                        row.add(rs.getString("registration_number"));
                    }
                    row.add(coord(rs.getObject("latitude"), rs.getObject("longitude")));
                    return row;
                }, pageArgs.toArray());
        List<Column> cols = geofence
                ? List.of(new Column("at", "Time", "datetime"), new Column("vehicle", "Vehicle", "text"),
                        new Column("geofence", "Geofence", "text"), new Column("event", "Event", "text"),
                        new Column("location", "Location", "text"))
                : List.of(new Column("at", "Started", "datetime"), new Column("ended", "Ended", "datetime"),
                        new Column("type", "Type", "enum"), new Column("severity", "Severity", "enum"),
                        new Column("title", "Alert", "text"), new Column("vehicle", "Vehicle", "text"),
                        new Column("location", "Location", "text"));
        return new TableReport(kind, geofence ? "Geofence events" : "Alerts", r.from(), r.to(), cols, rows,
                total == null ? 0 : total, page, size, null);
    }

    private TableReport devices(long org, String status, int page, int size) {
        // Availability = when the device last communicated and last had a GPS fix (as stored by the device sync).
        String where = " WHERE d.organization_id = ? AND d.archived_at IS NULL AND d.registration_status <> 'DISCOVERED'";
        List<Object> args = new ArrayList<>(List.of(org));
        if (status != null && !status.isBlank()) {
            where += " AND d.connection_status = ?";
            args.add(status.trim().toUpperCase(Locale.ROOT));
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM gps_device d" + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(size);
        pageArgs.add((long) page * size);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        List<List<Object>> rows = jdbc.query("SELECT d.name, d.unique_id, d.device_type, d.connection_status, "
                + "d.registration_status, d.last_communication, d.last_fix_time, v.registration_number FROM gps_device d "
                + "LEFT JOIN vehicle v ON v.id = d.vehicle_id AND v.organization_id = d.organization_id" + where
                + " ORDER BY d.last_communication ASC NULLS FIRST, d.name LIMIT ? OFFSET ?", (rs, i) -> {
                    OffsetDateTime last = time(rs.getTimestamp("last_communication"));
                    List<Object> row = new ArrayList<>();
                    row.add(rs.getString("name"));
                    row.add(rs.getString("unique_id"));
                    row.add(rs.getString("device_type"));
                    row.add(rs.getString("registration_number"));
                    row.add(rs.getString("connection_status") == null ? rs.getString("registration_status")
                            : rs.getString("connection_status"));
                    row.add(last);
                    row.add(time(rs.getTimestamp("last_fix_time")));
                    row.add(last == null ? null : java.time.Duration.between(last, now).toHours());
                    return row;
                }, pageArgs.toArray());
        Long silent = jdbc.queryForObject("SELECT COUNT(*) FROM gps_device d" + where.replace(" AND d.connection_status = ?", "")
                + " AND (d.last_communication IS NULL OR d.last_communication < ?)", Long.class,
                org, Timestamp.from(now.minusHours(24).toInstant()));
        return new TableReport("devices", "GPS device availability", null, null, List.of(
                new Column("name", "Device", "text"), new Column("identifier", "Identifier", "mono"),
                new Column("type", "Type", "enum"), new Column("vehicle", "Vehicle", "text"),
                new Column("status", "Status", "enum"), new Column("lastCommunication", "Last communication", "datetime"),
                new Column("lastFix", "Last GPS fix", "datetime"), new Column("silentHours", "Hours since contact", "number")),
                rows, total == null ? 0 : total, page, size, List.of(silent == null ? 0 : silent));
    }

    private TableReport documents(LocalDate from, LocalDate to, String status, int page, int size) {
        // Expired documents and those expiring within the chosen window (default 60 days ahead).
        LocalDate today = LocalDate.now();
        LocalDate until = to == null ? today.plusDays(60) : to;
        int days = (int) Math.max(0, Math.min(366, java.time.temporal.ChronoUnit.DAYS.between(today, until)));
        List<DocumentService.ExpiringItem> all = documents.expiring(days);
        List<DocumentService.ExpiringItem> filtered = status == null || status.isBlank() ? all
                : all.stream().filter(d -> status.trim().equalsIgnoreCase(d.expiryState())).toList();
        int fromIndex = Math.min(filtered.size(), page * size);
        List<List<Object>> rows = filtered.subList(fromIndex, Math.min(filtered.size(), fromIndex + size)).stream()
                .map(d -> {
                    List<Object> row = new ArrayList<>();
                    row.add(d.typeLabel());
                    row.add(d.owner() == null ? null : d.owner().label());
                    row.add(d.number());
                    row.add(d.expiryDate());
                    row.add(d.daysToExpiry());
                    row.add(d.expiryState());
                    return row;
                }).toList();
        long expired = all.stream().filter(d -> d.daysToExpiry() < 0).count();
        return new TableReport("documents", "Document expiry", today, until, List.of(
                new Column("type", "Document", "text"), new Column("owner", "Vehicle or driver", "text"),
                new Column("number", "Number", "mono"), new Column("expiry", "Expires", "date"),
                new Column("days", "Days left", "number"), new Column("state", "State", "enum")),
                rows, filtered.size(), page, size, List.of(expired));
    }

    private Object[] withPage(List<Object> args, int page, int size) {
        List<Object> all = new ArrayList<>(args);
        all.add(size);
        all.add((long) page * size);
        return all.toArray();
    }

    private TableReport driverActivity(long org, LocalDate from, LocalDate to, String status, int page, int size,
            boolean money) {
        // Trips per driver in the period (by actual start, else planned start, else creation time).
        Range r = range(from, to);
        String when = "COALESCE(t.actual_start, t.planned_start, t.created_at)";
        List<Object> args = new ArrayList<>(List.of(Timestamp.from(r.from().atStartOfDay(zone).toInstant()),
                Timestamp.from(r.to().plusDays(1).atStartOfDay(zone).toInstant()), org));
        String where = " WHERE d.organization_id = ?";
        if (status != null && !status.isBlank()) {
            where += " AND d.status = ?";
            args.add(status.trim().toUpperCase(Locale.ROOT));
        }
        String base = " FROM driver d LEFT JOIN trip t ON t.driver_id = d.id AND t.organization_id = d.organization_id"
                + " AND " + when + " >= ? AND " + when + " < ?" + where;
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM driver d" + where, Long.class,
                args.subList(2, args.size()).toArray());
        List<List<Object>> rows = jdbc.query("SELECT d.name, d.status, COUNT(t.id) AS trips, "
                + "SUM(CASE WHEN t.status = 'COMPLETED' THEN 1 ELSE 0 END) AS completed, "
                + "SUM(CASE WHEN t.status = 'COMPLETED' THEN t.distance_km ELSE 0 END) AS km, "
                + "SUM(CASE WHEN t.status = 'COMPLETED' THEN t.revenue ELSE 0 END) AS revenue, "
                + "MAX(" + when + ") AS last_trip, "
                + "(SELECT v.registration_number FROM vehicle v WHERE v.driver_id = d.id AND v.organization_id = d.organization_id "
                + "FETCH FIRST 1 ROWS ONLY) AS vehicle" + base
                + " GROUP BY d.id, d.name, d.status, d.organization_id ORDER BY COUNT(t.id) DESC, d.name LIMIT ? OFFSET ?", (rs, i) -> {
                    List<Object> row = new ArrayList<>();
                    row.add(rs.getString("name"));
                    row.add(rs.getString("status"));
                    row.add(rs.getString("vehicle"));
                    row.add(rs.getLong("trips"));
                    row.add(rs.getLong("completed"));
                    row.add(rs.getBigDecimal("km"));
                    if (money) {
                        row.add(rs.getBigDecimal("revenue"));
                    }
                    row.add(time(rs.getTimestamp("last_trip")));
                    return row;
                }, withPage(args, page, size));
        List<Column> cols = new ArrayList<>(List.of(new Column("driver", "Driver", "text"),
                new Column("status", "Status", "enum"), new Column("vehicle", "Assigned vehicle", "text"),
                new Column("trips", "Trips", "number"), new Column("completed", "Completed", "number"),
                new Column("km", "Distance (km)", "number")));
        if (money) {
            cols.add(new Column("revenue", "Revenue", "money"));
        }
        cols.add(new Column("lastTrip", "Last trip", "datetime"));
        return new TableReport("driver-activity", "Driver activity", r.from(), r.to(), cols, rows,
                total == null ? 0 : total, page, size, null);
    }

    private TableReport maintenance(long org, LocalDate from, LocalDate to, Long vehicleId, String status, int page,
            int size, boolean money) {
        // Services completed or scheduled in the period.
        Range r = range(from, to);
        String when = "COALESCE(m.completed_date, m.scheduled_date)";
        String where = " WHERE m.organization_id = ? AND " + when + " >= ? AND " + when + " <= ?";
        List<Object> args = new ArrayList<>(List.of(org, java.sql.Date.valueOf(r.from()), java.sql.Date.valueOf(r.to())));
        if (vehicleId != null) {
            where += " AND m.vehicle_id = ?";
            args.add(vehicleId);
        }
        if (status != null && !status.isBlank()) {
            where += " AND m.status = ?";
            args.add(status.trim().toUpperCase(Locale.ROOT));
        }
        String base = " FROM maintenance_record m JOIN vehicle v ON v.id = m.vehicle_id AND v.organization_id = m.organization_id"
                + where;
        Long total = jdbc.queryForObject("SELECT COUNT(*)" + base, Long.class, args.toArray());
        List<List<Object>> rows = jdbc.query("SELECT " + when + " AS on_date, v.registration_number, m.service_type, "
                + "m.status, m.description, m.vendor, m.odometer_km, m.downtime_days, m.cost" + base
                + " ORDER BY on_date DESC, m.id DESC LIMIT ? OFFSET ?", (rs, i) -> {
                    List<Object> row = new ArrayList<>();
                    java.sql.Date d = rs.getDate("on_date");
                    row.add(d == null ? null : d.toLocalDate());
                    row.add(rs.getString("registration_number"));
                    row.add(rs.getString("service_type"));
                    row.add(rs.getString("status"));
                    row.add(rs.getString("description"));
                    row.add(rs.getString("vendor"));
                    row.add(rs.getBigDecimal("odometer_km"));
                    row.add(rs.getBigDecimal("downtime_days"));
                    if (money) {
                        row.add(rs.getBigDecimal("cost"));
                    }
                    return row;
                }, withPage(args, page, size));
        List<Column> cols = new ArrayList<>(List.of(new Column("date", "Date", "date"),
                new Column("vehicle", "Vehicle", "text"), new Column("type", "Service", "enum"),
                new Column("status", "Status", "enum"), new Column("description", "Description", "text"),
                new Column("vendor", "Workshop", "text"), new Column("odometer", "Odometer (km)", "number"),
                new Column("downtime", "Downtime (days)", "number")));
        List<Object> summary = null;
        if (money) {
            cols.add(new Column("cost", "Cost", "money"));
            java.math.BigDecimal cost = jdbc.queryForObject("SELECT COALESCE(SUM(CASE WHEN m.status = 'COMPLETED' "
                    + "THEN m.cost ELSE 0 END), 0)" + base, java.math.BigDecimal.class, args.toArray());
            summary = List.of(cost == null ? java.math.BigDecimal.ZERO : cost);
        }
        return new TableReport("maintenance", "Maintenance", r.from(), r.to(), cols, rows, total == null ? 0 : total,
                page, size, summary);
    }

    private TableReport vehicleStatus(long org, String status, int page, int size) {
        // Current record status, driver and GPS link of every vehicle that is not archived.
        String where = " WHERE v.organization_id = ? AND v.archived = FALSE";
        List<Object> args = new ArrayList<>(List.of(org));
        if (status != null && !status.isBlank()) {
            where += " AND v.status = ?";
            args.add(status.trim().toUpperCase(Locale.ROOT));
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM vehicle v" + where, Long.class, args.toArray());
        List<List<Object>> rows = jdbc.query("SELECT v.registration_number, v.vehicle_type, v.status, v.odometer_km, "
                + "dr.name AS driver, g.name AS device, g.connection_status, g.last_communication FROM vehicle v "
                + "LEFT JOIN driver dr ON dr.id = v.driver_id AND dr.organization_id = v.organization_id "
                + "LEFT JOIN gps_device g ON g.vehicle_id = v.id AND g.organization_id = v.organization_id "
                + "AND g.archived_at IS NULL" + where + " ORDER BY v.registration_number LIMIT ? OFFSET ?", (rs, i) -> {
                    List<Object> row = new ArrayList<>();
                    row.add(rs.getString("registration_number"));
                    row.add(rs.getString("vehicle_type"));
                    row.add(rs.getString("status"));
                    row.add(rs.getString("driver"));
                    row.add(rs.getString("device"));
                    row.add(rs.getString("device") == null ? "NO_GPS" : rs.getString("connection_status"));
                    row.add(time(rs.getTimestamp("last_communication")));
                    row.add(rs.getBigDecimal("odometer_km"));
                    return row;
                }, withPage(args, page, size));
        List<Object> summary = new ArrayList<>();
        for (String s : List.of("ACTIVE", "IN_MAINTENANCE", "INACTIVE")) {
            Long n = jdbc.queryForObject("SELECT COUNT(*) FROM vehicle v WHERE v.organization_id = ? AND v.archived = FALSE "
                    + "AND v.status = ?", Long.class, org, s);
            summary.add(n == null ? 0 : n);
        }
        return new TableReport("vehicle-status", "Vehicle status", null, null, List.of(
                new Column("vehicle", "Vehicle", "text"), new Column("type", "Type", "enum"),
                new Column("status", "Status", "enum"), new Column("driver", "Driver", "text"),
                new Column("device", "GPS device", "text"), new Column("connection", "GPS connection", "enum"),
                new Column("lastCommunication", "Last GPS contact", "datetime"),
                new Column("odometer", "Odometer (km)", "number")), rows, total == null ? 0 : total, page, size, summary);
    }

    private static OffsetDateTime time(Timestamp t) {
        return t == null ? null : t.toInstant().atOffset(ZoneOffset.UTC);
    }

    private static String coord(Object lat, Object lon) {
        if (!(lat instanceof Number a) || !(lon instanceof Number b)) {
            return null;
        }
        return String.format(Locale.ROOT, "%.5f, %.5f", a.doubleValue(), b.doubleValue());
    }

    private static boolean has(Authentication auth, Permission p) {
        return auth.getAuthorities().stream().anyMatch(a -> p.authority().equals(a.getAuthority()));
    }
}
