package com.fleetpro.alert;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fleetpro.alert.AlertType.Group;
import com.fleetpro.alert.AlertType.Severity;
import com.fleetpro.auth.AppUser;
import com.fleetpro.auth.AppUserRepository;
import com.fleetpro.auth.Permission;
import com.fleetpro.common.PageResponse;
import com.fleetpro.common.Specs;
import com.fleetpro.fleet.vehicle.VehicleRepository;
import com.fleetpro.tenant.TenantContext;

/** Alert history, the notification bell and per-user read state. */
@Service
public class AlertService {

    /** The bell shows unread alerts of this many recent days. */
    static final int BELL_DAYS = 30;

    public record AlertView(long id, AlertType type, String typeLabel, Severity severity, String title,
            String message, String link, Long vehicleId, String registrationNumber, Long geofenceId, Double latitude,
            Double longitude, BigDecimal value, OffsetDateTime occurredAt, OffsetDateTime resolvedAt, boolean open,
            boolean read) {
    }

    public record Notifications(long unread, long unreadCritical, List<AlertView> items) {
    }

    private final AlertRepository alerts;
    private final AppUserRepository users;
    private final VehicleRepository vehicles;
    private final JdbcTemplate jdbc;

    public AlertService(AlertRepository alerts, AppUserRepository users, VehicleRepository vehicles,
            JdbcTemplate jdbc) {
        this.alerts = alerts;
        this.users = users;
        this.vehicles = vehicles;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public PageResponse<AlertView> list(String username, Set<Permission> permissions, AlertType type,
            Severity severity, Long vehicleId, String status, Boolean unread, OffsetDateTime from, OffsetDateTime to,
            Integer page, Integer size) {
        long userId = userId(username);
        Specification<Alert> spec = Specs.all(Specs.equal("type", type), Specs.equal("severity", severity),
                Specs.equal("vehicleId", vehicleId), visibleTypes(permissions));
        if ("OPEN".equalsIgnoreCase(status)) {
            spec = spec.and((root, q, cb) -> cb.isNull(root.get("resolvedAt")));
        } else if ("RESOLVED".equalsIgnoreCase(status)) {
            spec = spec.and((root, q, cb) -> cb.isNotNull(root.get("resolvedAt")));
        }
        if (from != null) {
            spec = spec.and((root, q, cb) -> cb.greaterThanOrEqualTo(root.get("occurredAt"), from));
        }
        if (to != null) {
            spec = spec.and((root, q, cb) -> cb.lessThan(root.get("occurredAt"), to));
        }
        if (Boolean.TRUE.equals(unread)) {
            spec = spec.and(unreadBy(userId));
        }
        Page<Alert> result = alerts.findAll(spec, PageResponse.request(page, size,
                Sort.by(Sort.Direction.DESC, "occurredAt").and(Sort.by(Sort.Direction.DESC, "id"))));
        return PageResponse.of(result, views(result.getContent(), userId)::get);
    }

    @Transactional(readOnly = true)
    public Notifications notifications(String username, Set<Permission> permissions) {
        long userId = userId(username);
        OffsetDateTime since = OffsetDateTime.now(ZoneOffset.UTC).minusDays(BELL_DAYS);
        Specification<Alert> recent = Specs.all(visibleTypes(permissions),
                (root, q, cb) -> cb.greaterThanOrEqualTo(root.get("occurredAt"), since));
        long unread = alerts.count(recent.and(unreadBy(userId)));
        long critical = alerts.count(recent.and(unreadBy(userId)).and(Specs.equal("severity", Severity.CRITICAL)));
        List<Alert> latest = alerts.findAll(recent, PageRequest.of(0, 15,
                Sort.by(Sort.Direction.DESC, "occurredAt").and(Sort.by(Sort.Direction.DESC, "id")))).getContent();
        Map<Alert, AlertView> views = views(latest, userId);
        return new Notifications(unread, critical, latest.stream().map(views::get).toList());
    }

    /** Marks alerts of the current organization as read for this user; ids of other organizations are ignored. */
    @Transactional
    public int markRead(String username, List<Long> ids) {
        long userId = userId(username);
        int n = 0;
        for (Long id : ids == null ? List.<Long>of() : ids.stream().distinct().limit(500).toList()) {
            n += jdbc.update("INSERT INTO alert_receipt (alert_id, user_id, read_at) SELECT a.id, ?, ? FROM alert a "
                    + "WHERE a.id = ? AND a.organization_id = ? AND NOT EXISTS (SELECT 1 FROM alert_receipt r "
                    + "WHERE r.alert_id = a.id AND r.user_id = ?)", userId, OffsetDateTime.now(ZoneOffset.UTC), id,
                    TenantContext.current(), userId);
        }
        return n;
    }

    @Transactional
    public int markAllRead(String username) {
        long userId = userId(username);
        return jdbc.update("INSERT INTO alert_receipt (alert_id, user_id, read_at) SELECT a.id, ?, ? FROM alert a "
                + "WHERE a.organization_id = ? AND NOT EXISTS (SELECT 1 FROM alert_receipt r "
                + "WHERE r.alert_id = a.id AND r.user_id = ?)", userId, OffsetDateTime.now(ZoneOffset.UTC),
                TenantContext.current(), userId);
    }

    private long userId(String username) {
        return users.findByUsernameIgnoreCase(username).map(AppUser::getId)
                .orElseThrow(() -> new IllegalStateException("Signed-in user not found"));
    }

    private static Specification<Alert> unreadBy(long userId) {
        return (root, q, cb) -> {
            var sub = q.subquery(Integer.class);
            var r = sub.from(AlertReceipt.class);
            sub.select(cb.literal(1)).where(cb.equal(r.get("alertId"), root.get("id")),
                    cb.equal(r.get("userId"), userId));
            return cb.not(cb.exists(sub));
        };
    }

    /** GPS alerts need GPS_VIEW and fleet alerts FLEET_VIEW. */
    static Specification<Alert> visibleTypes(Set<Permission> permissions) {
        Set<AlertType> visible = new HashSet<>();
        for (AlertType t : AlertType.values()) {
            if (permissions.contains(t.group() == Group.GPS ? Permission.GPS_VIEW : Permission.FLEET_VIEW)) {
                visible.add(t);
            }
        }
        if (visible.size() == AlertType.values().length) {
            return null;
        }
        return (root, q, cb) -> visible.isEmpty() ? cb.disjunction() : root.get("type").in(visible);
    }

    private Map<Alert, AlertView> views(List<Alert> list, long userId) {
        Map<Alert, AlertView> out = new HashMap<>();
        if (list.isEmpty()) {
            return out;
        }
        Set<Long> ids = new HashSet<>();
        Set<Long> vehicleIds = new HashSet<>();
        list.forEach(a -> {
            ids.add(a.getId());
            if (a.getVehicleId() != null) {
                vehicleIds.add(a.getVehicleId());
            }
        });
        Set<Long> read = new HashSet<>(jdbc.queryForList("SELECT alert_id FROM alert_receipt WHERE user_id = ? "
                + "AND alert_id IN (" + String.join(",", ids.stream().map(String::valueOf).toList()) + ")",
                Long.class, userId));
        Map<Long, String> registrations = new HashMap<>();
        vehicles.findAllById(vehicleIds).forEach(v -> registrations.put(v.getId(), v.getRegistrationNumber()));
        for (Alert a : list) {
            out.put(a, new AlertView(a.getId(), a.getType(), a.getType().label(), a.getSeverity(), a.getTitle(),
                    a.getMessage(), a.getLink(), a.getVehicleId(), registrations.get(a.getVehicleId()),
                    a.getGeofenceId(), a.getLatitude(), a.getLongitude(), a.getValue(), a.getOccurredAt(),
                    a.getResolvedAt(), a.getResolvedAt() == null, read.contains(a.getId())));
        }
        return out;
    }
}
