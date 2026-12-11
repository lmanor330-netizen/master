package com.fleetpro.organization;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import com.fleetpro.audit.AuditService;
import com.fleetpro.common.Csv;
import com.fleetpro.tenant.TenantContext;

/**
 * Export of the signed-in organization's own records as a ZIP of CSV files, one per table (administrators only:
 * {@code /api/organization/**} needs SETTINGS_MANAGE). Every query filters by the organization from the session,
 * never from the request.
 *
 * <p>Left out on purpose: password hashes, sign-in and invitation tokens, encrypted settings (the GPS server
 * password) and the bytes of uploaded documents (their names, types, sizes and checksums are included).
 */
@RestController
@RequestMapping("/api/organization")
public class OrganizationExportController {

    /** Tables exported, in a stable order. Each has an {@code organization_id} column. */
    static final List<String> TABLES = List.of("vehicle", "driver", "driver_assignment", "trip", "fuel_entry",
            "expense", "maintenance_record", "document", "stored_file", "gps_device", "gps_device_assignment",
            "gps_device_event", "geofence", "alert_rule", "alert", "app_user", "audit_log");

    /** Columns never exported, whatever table they are in. */
    static final Set<String> EXCLUDED_COLUMNS = Set.of("password_hash", "token_hash", "data", "session_version");

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    public OrganizationExportController(JdbcTemplate jdbc, AuditService audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @GetMapping("/export")
    public ResponseEntity<StreamingResponseBody> export() {
        long org = TenantContext.require();
        List<String> tables = TABLES.stream().filter(this::hasOrganizationColumn).toList();
        audit.record("EXPORT", "Organization", org, "Downloaded the organization data export", null);
        String name = "fleetpro-export-" + LocalDate.now() + ".zip";
        StreamingResponseBody body = out -> write(out, org, tables);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build()
                        .toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(body);
    }

    private void write(OutputStream out, long org, List<String> tables) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            StringBuilder readme = new StringBuilder("FleetPro organization export\r\n\r\n")
                    .append("One CSV file per table, for this organization only. Passwords, sign-in tokens, ")
                    .append("encrypted settings and uploaded file contents are not included.\r\n\r\n");
            for (String table : tables) {
                // Table names come from the fixed list above, never from the request.
                Csv csv = new Csv();
                int[] count = {0};
                jdbc.query("SELECT * FROM " + table + " WHERE organization_id = ? ORDER BY id", rs -> {
                    if (count[0] == 0) {
                        csv.row(header(rs.getMetaData()));
                    }
                    csv.row(values(rs));
                    count[0]++;
                }, org);
                if (count[0] == 0) {
                    csv.row(List.of("(no rows)"));
                }
                zip.putNextEntry(new ZipEntry(table + ".csv"));
                zip.write(csv.build().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
                readme.append(table).append(".csv: ").append(count[0]).append(" rows\r\n");
            }
            zip.putNextEntry(new ZipEntry("README.txt"));
            zip.write(readme.toString().getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }

    private static List<String> header(ResultSetMetaData meta) throws java.sql.SQLException {
        List<String> names = new ArrayList<>();
        for (int i = 1; i <= meta.getColumnCount(); i++) {
            String name = meta.getColumnLabel(i).toLowerCase(Locale.ROOT);
            if (!EXCLUDED_COLUMNS.contains(name)) {
                names.add(name);
            }
        }
        return names;
    }

    private static List<Object> values(ResultSet rs) throws java.sql.SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        List<Object> values = new ArrayList<>();
        for (int i = 1; i <= meta.getColumnCount(); i++) {
            if (!EXCLUDED_COLUMNS.contains(meta.getColumnLabel(i).toLowerCase(Locale.ROOT))) {
                Object v = rs.getObject(i);
                // Text from the database is user input: Csv neutralises formula-like cells.
                values.add(v instanceof java.sql.Timestamp t ? t.toInstant().toString() : v == null ? null
                        : v instanceof Number || v instanceof Boolean ? v : v.toString());
            }
        }
        return values;
    }

    private boolean hasOrganizationColumn(String table) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns "
                + "WHERE LOWER(table_name) = ? AND LOWER(column_name) = 'organization_id'", Integer.class, table);
        return n != null && n > 0;
    }
}
