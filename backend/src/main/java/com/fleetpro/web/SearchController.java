package com.fleetpro.web;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.fleetpro.auth.Permission;
import com.fleetpro.tenant.TenantContext;

/**
 * Global search across the session organization's records. Each group is included only when the caller has the
 * permission to open it; every query is restricted to the organization in SQL. At most 5 results per group.
 */
@RestController
public class SearchController {

    private static final int LIMIT = 5;

    public record Result(String group, String title, String subtitle, String link, String icon) {
    }

    private final JdbcTemplate jdbc;

    public SearchController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/search")
    public List<Result> search(@RequestParam(defaultValue = "") String q, Authentication auth) {
        String term = q.trim();
        if (term.length() < 2 || term.length() > 80) {
            return List.of();
        }
        long org = TenantContext.require();
        String like = "%" + term.toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%")
                .replace("_", "\\_") + "%";
        List<Result> out = new ArrayList<>();
        if (has(auth, Permission.FLEET_VIEW)) {
            out.addAll(jdbc.query("SELECT id, registration_number, name, make, model, archived FROM vehicle "
                    + "WHERE organization_id = ? AND (LOWER(registration_number) LIKE ? ESCAPE '\\' "
                    + "OR LOWER(COALESCE(name, '')) LIKE ? ESCAPE '\\' OR LOWER(COALESCE(make, '')) LIKE ? ESCAPE '\\' "
                    + "OR LOWER(COALESCE(model, '')) LIKE ? ESCAPE '\\') ORDER BY archived, registration_number LIMIT ?",
                    (rs, i) -> new Result("Vehicles", rs.getString("registration_number"),
                            join(rs.getString("name"), rs.getString("make"), rs.getString("model"),
                                    rs.getBoolean("archived") ? "Archived" : null),
                            "#/vehicle?id=" + rs.getLong("id"), "truck"),
                    org, like, like, like, like, LIMIT));
            out.addAll(jdbc.query("SELECT id, name, phone, licence_number FROM driver WHERE organization_id = ? AND "
                    + "(LOWER(name) LIKE ? ESCAPE '\\' OR LOWER(COALESCE(phone, '')) LIKE ? ESCAPE '\\' "
                    + "OR LOWER(COALESCE(licence_number, '')) LIKE ? ESCAPE '\\') ORDER BY name LIMIT ?",
                    (rs, i) -> new Result("Drivers", rs.getString("name"),
                            join(rs.getString("phone"), rs.getString("licence_number")),
                            "#/driver?id=" + rs.getLong("id"), "users"),
                    org, like, like, like, LIMIT));
            out.addAll(jdbc.query("SELECT t.id, t.source, t.destination, t.customer_name, v.registration_number "
                    + "FROM trip t LEFT JOIN vehicle v ON v.id = t.vehicle_id WHERE t.organization_id = ? AND "
                    + "(LOWER(COALESCE(t.source, '')) LIKE ? ESCAPE '\\' OR LOWER(COALESCE(t.destination, '')) LIKE ? "
                    + "ESCAPE '\\' OR LOWER(COALESCE(t.customer_name, '')) LIKE ? ESCAPE '\\') "
                    + "ORDER BY t.planned_start DESC LIMIT ?",
                    (rs, i) -> new Result("Trips", rs.getString("source") + " → " + rs.getString("destination"),
                            join(rs.getString("customer_name"), rs.getString("registration_number")),
                            "#/trips?id=" + rs.getLong("id"), "route"),
                    org, like, like, like, LIMIT));
        }
        if (has(auth, Permission.GPS_VIEW)) {
            out.addAll(jdbc.query("SELECT id, name, unique_id FROM gps_device WHERE organization_id = ? AND "
                    + "archived_at IS NULL AND (LOWER(name) LIKE ? ESCAPE '\\' OR LOWER(unique_id) LIKE ? ESCAPE '\\') "
                    + "ORDER BY name LIMIT ?",
                    (rs, i) -> new Result("GPS devices", rs.getString("name"), rs.getString("unique_id"),
                            "#/gps-device?id=" + rs.getLong("id"), "satellite"),
                    org, like, like, LIMIT));
            out.addAll(jdbc.query("SELECT id, name, category FROM geofence WHERE organization_id = ? AND "
                    + "LOWER(name) LIKE ? ESCAPE '\\' ORDER BY name LIMIT ?",
                    (rs, i) -> new Result("Geofences", rs.getString("name"), rs.getString("category"),
                            "#/geofences?id=" + rs.getLong("id"), "hexagon"),
                    org, like, LIMIT));
        }
        return out;
    }

    private static boolean has(Authentication auth, Permission p) {
        for (GrantedAuthority a : auth.getAuthorities()) {
            if (p.authority().equals(a.getAuthority())) {
                return true;
            }
        }
        return false;
    }

    private static String join(String... parts) {
        StringBuilder b = new StringBuilder();
        for (String p : parts) {
            if (p != null && !p.isBlank()) {
                b.append(b.length() > 0 ? " · " : "").append(p.trim());
            }
        }
        return b.toString();
    }
}
