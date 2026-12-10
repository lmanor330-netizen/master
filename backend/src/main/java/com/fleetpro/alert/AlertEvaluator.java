package com.fleetpro.alert;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fleetpro.alert.AlertRuleService.EffectiveRule;
import com.fleetpro.alert.AlertRuleService.Rules;
import com.fleetpro.alert.AlertType.Group;
import com.fleetpro.alert.AlertType.Severity;
import com.fleetpro.document.DocumentService;
import com.fleetpro.document.DocumentService.ExpiringItem;
import com.fleetpro.document.DocumentType;
import com.fleetpro.fleet.maintenance.MaintenanceService;
import com.fleetpro.fleet.maintenance.MaintenanceService.UpcomingService;
import com.fleetpro.fleet.vehicle.VehicleRepository;
import com.fleetpro.geofence.Geofence;
import com.fleetpro.geofence.GeofenceGeometry;
import com.fleetpro.geofence.GeofenceRepository;
import com.fleetpro.gps.LiveSnapshot;
import com.fleetpro.gps.LiveSnapshot.LiveVehicle;

/**
 * Turns the current organization's live GPS snapshot and fleet records into alerts. GPS alerts are evaluated only
 * from real positions (source LIVE, never demo data) and only when a device reports a new fix; sensor alerts only
 * for devices that report the sensor. Condition alerts stay open while the condition lasts, so each episode alerts
 * once.
 */
@Service
public class AlertEvaluator {

    static final double STOPPED_KMH = 3;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd-MM-yyyy");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm");

    public record Outcome(int raised, int resolved, List<Long> emailAlertIds) {
    }

    private final class Run {
        final Rules rules;
        final Map<String, Alert> open = new HashMap<>();
        final OffsetDateTime now;
        final List<Long> email = new ArrayList<>();
        int raised;
        int resolved;

        Run(Rules rules, OffsetDateTime now) {
            this.rules = rules;
            this.now = now;
            alerts.findByResolvedAtIsNull().forEach(a -> open.put(a.getDedupeKey(), a));
        }
    }

    /** What one alert says; {@code event} alerts (geofence, ignition) are closed as soon as they are raised. */
    private record Draft(AlertType type, EffectiveRule rule, String key, Severity severity, Long vehicleId,
            Long driverId, Long deviceId, Long geofenceId, String title, String message, String link, Double latitude,
            Double longitude, BigDecimal value, OffsetDateTime at, boolean event) {
    }

    private final AlertRepository alerts;
    private final AlertRuleService rules;
    private final DeviceStateRepository states;
    private final GeofenceRepository geofences;
    private final VehicleRepository vehicles;
    private final MaintenanceService maintenance;
    private final DocumentService documents;
    private final ZoneId zone;

    public AlertEvaluator(AlertRepository alerts, AlertRuleService rules, DeviceStateRepository states,
            GeofenceRepository geofences, VehicleRepository vehicles, MaintenanceService maintenance,
            DocumentService documents, @Value("${fleetpro.timezone:Asia/Kolkata}") String zone) {
        this.alerts = alerts;
        this.rules = rules;
        this.states = states;
        this.geofences = geofences;
        this.vehicles = vehicles;
        this.maintenance = maintenance;
        this.documents = documents;
        this.zone = ZoneId.of(zone);
    }

    @Transactional
    public Outcome evaluate(LiveSnapshot snapshot, boolean fleetChecks, OffsetDateTime now) {
        Run run = new Run(rules.rules(), now);
        if (snapshot != null && snapshot.source() == LiveSnapshot.Source.LIVE) {
            gps(run, snapshot);
        }
        if (fleetChecks) {
            fleet(run);
        }
        return new Outcome(run.raised, run.resolved, List.copyOf(run.email));
    }

    // ---- GPS ----------------------------------------------------------------------------------------------------

    private void gps(Run run, LiveSnapshot snapshot) {
        Map<Long, DeviceState> byDevice = new HashMap<>();
        states.findAll().forEach(s -> byDevice.put(s.getDeviceId(), s));
        List<Geofence> fences = geofences.findByActiveTrueOrderByNameAsc();
        Map<Long, Long> driverOf = new HashMap<>();
        vehicles.findAll().forEach(v -> {
            if (v.getDriver() != null) {
                driverOf.put(v.getId(), v.getDriver().getId());
            }
        });
        for (LiveVehicle v : snapshot.vehicles()) {
            if (v.deviceId() == null || v.demo()) {
                continue;
            }
            offline(run, v, driverOf.get(v.vehicleId()));
            if (v.latitude() == null || v.longitude() == null || v.lastFix() == null) {
                continue;
            }
            DeviceState st = byDevice.get(v.deviceId());
            if (st == null) {
                st = new DeviceState();
                st.setDeviceId(v.deviceId());
                byDevice.put(v.deviceId(), st);
            }
            if (st.getLastFix() != null && !v.lastFix().isAfter(st.getLastFix())) {
                continue; // nothing new since the last evaluation
            }
            position(run, v, st, driverOf.get(v.vehicleId()), fences);
            st.setLastFix(v.lastFix());
            states.save(st);
        }
    }

    private void offline(Run run, LiveVehicle v, Long driverId) {
        EffectiveRule rule = run.rules.rule(AlertType.OFFLINE, v.vehicleId());
        String key = "OFFLINE:" + v.deviceId();
        OffsetDateTime last = v.lastUpdate();
        boolean offline = last != null && rule.durationMinutes() != null
                && last.plusMinutes(rule.durationMinutes()).isBefore(run.now);
        if (rule.enabled() && offline) {
            long minutes = Duration.between(last, run.now).toMinutes();
            raise(run, new Draft(AlertType.OFFLINE, rule, key, rule.severity(), v.vehicleId(), driverId, v.deviceId(),
                    null, "Device offline: " + label(v),
                    "No communication from the GPS device for " + duration(minutes) + " (last seen "
                            + TIME.format(last.atZoneSameInstant(zone)) + ").",
                    link(v), v.latitude(), v.longitude(), BigDecimal.valueOf(minutes), run.now, false));
        } else if (!offline || !rule.enabled()) {
            resolve(run, key);
        }
    }

    private void position(Run run, LiveVehicle v, DeviceState st, Long driverId, List<Geofence> fences) {
        OffsetDateTime fix = v.lastFix();
        Long vid = v.vehicleId();
        Double speed = v.speedKmh();
        boolean stopped = speed != null && speed < STOPPED_KMH;
        boolean moving = speed != null && speed >= STOPPED_KMH;
        // Alerts about current behaviour need a current position; an old fix only updates the state.
        boolean current = !v.positionStale();

        EffectiveRule over = run.rules.rule(AlertType.OVERSPEED, vid);
        String overKey = "OVERSPEED:" + v.deviceId();
        if (over.enabled() && current && speed != null && over.threshold() != null
                && speed > over.threshold().doubleValue()) {
            raise(run, draft(AlertType.OVERSPEED, over, overKey, v, driverId, "Overspeed: " + label(v),
                    String.format(java.util.Locale.ROOT, "%.0f km/h, limit %s km/h.", speed,
                            over.threshold().stripTrailingZeros().toPlainString()), bd(speed), fix, false));
        } else if (!over.enabled() || speed == null || over.threshold() == null
                || speed <= over.threshold().doubleValue()) {
            resolve(run, overKey);
        }

        if (v.ignition() != null) {
            if (st.getIgnition() != null && !st.getIgnition().equals(v.ignition())) {
                AlertType type = v.ignition() ? AlertType.IGNITION_ON : AlertType.IGNITION_OFF;
                EffectiveRule r = run.rules.rule(type, vid);
                if (r.enabled()) {
                    raise(run, draft(type, r, type + ":" + v.deviceId() + ":" + fix.toEpochSecond(), v, driverId,
                            (v.ignition() ? "Ignition on: " : "Ignition off: ") + label(v), null, null, fix, true));
                }
            }
            st.setIgnition(v.ignition());
        }

        if (stopped) {
            if (st.getStoppedSince() == null) {
                st.setStoppedSince(fix);
            }
        } else if (moving) {
            st.setStoppedSince(null);
            resolve(run, "LONG_STOP:" + v.deviceId());
        }
        boolean idling = stopped && Boolean.TRUE.equals(v.ignition());
        String idleKey = "IDLING:" + v.deviceId();
        if (idling) {
            if (st.getIdleSince() == null) {
                st.setIdleSince(fix);
            }
            EffectiveRule r = run.rules.rule(AlertType.IDLING, vid);
            long minutes = Duration.between(st.getIdleSince(), fix).toMinutes();
            if (r.enabled() && r.durationMinutes() != null && minutes >= r.durationMinutes()) {
                raise(run, draft(AlertType.IDLING, r, idleKey, v, driverId, "Idling: " + label(v),
                        "Ignition on and not moving for " + duration(minutes) + ".", BigDecimal.valueOf(minutes), fix,
                        false));
            }
        } else {
            st.setIdleSince(null);
            resolve(run, idleKey);
        }
        if (stopped && !Boolean.TRUE.equals(v.ignition()) && st.getStoppedSince() != null) {
            EffectiveRule r = run.rules.rule(AlertType.LONG_STOP, vid);
            long minutes = Duration.between(st.getStoppedSince(), fix).toMinutes();
            if (r.enabled() && r.durationMinutes() != null && minutes >= r.durationMinutes()) {
                raise(run, draft(AlertType.LONG_STOP, r, "LONG_STOP:" + v.deviceId(), v, driverId,
                        "Long stop: " + label(v), "Stopped for " + duration(minutes) + ".",
                        BigDecimal.valueOf(minutes), fix, false));
            }
        }

        EffectiveRule move = run.rules.rule(AlertType.UNEXPECTED_MOVEMENT, vid);
        String moveKey = "MOVEMENT:" + v.deviceId();
        double moveLimit = move.threshold() == null ? STOPPED_KMH : Math.max(STOPPED_KMH, move.threshold().doubleValue());
        if (move.enabled() && current && speed != null && speed >= moveLimit
                && outsideHours(fix, move.startHour(), move.endHour())) {
            raise(run, draft(AlertType.UNEXPECTED_MOVEMENT, move, moveKey, v, driverId,
                    "Moving outside working hours: " + label(v),
                    String.format(java.util.Locale.ROOT, "%.0f km/h at %s; allowed hours %02d:00–%02d:00.", speed,
                            TIME.format(fix.atZoneSameInstant(zone)), move.startHour(), move.endHour()),
                    bd(speed), fix, false));
        } else if (!moving || !move.enabled()) {
            resolve(run, moveKey);
        }

        sensor(run, AlertType.LOW_BATTERY, v.batteryLevel(), v, driverId, fix, "Low device battery: ", "%");
        sensor(run, AlertType.LOW_FUEL, v.fuelLevel(), v, driverId, fix, "Low fuel level: ", "");

        Set<Long> inside = new TreeSet<>();
        Map<Long, Geofence> byId = new HashMap<>();
        for (Geofence g : fences) {
            boolean applies = g.isAllVehicles()
                    || vid != null && g.getVehicles().stream().anyMatch(x -> Objects.equals(x.getId(), vid));
            if (applies && GeofenceGeometry.contains(g, v.latitude(), v.longitude())) {
                inside.add(g.getId());
            }
            byId.put(g.getId(), g);
        }
        if (st.getInsideGeofences() != null) {
            Set<Long> before = parseIds(st.getInsideGeofences());
            for (Long id : inside) {
                if (!before.contains(id)) {
                    geofenceEvent(run, AlertType.GEOFENCE_ENTER, byId.get(id), v, driverId, fix);
                }
            }
            for (Long id : before) {
                Geofence g = byId.get(id);
                if (!inside.contains(id) && g != null) {
                    geofenceEvent(run, AlertType.GEOFENCE_EXIT, g, v, driverId, fix);
                }
            }
        }
        st.setInsideGeofences(inside.stream().map(String::valueOf).collect(Collectors.joining(",")));
    }

    private void sensor(Run run, AlertType type, Double value, LiveVehicle v, Long driverId, OffsetDateTime fix,
            String title, String unit) {
        String key = type + ":" + v.deviceId();
        EffectiveRule r = run.rules.rule(type, v.vehicleId());
        if (value == null || !r.enabled() || r.threshold() == null) {
            if (!r.enabled()) {
                resolve(run, key);
            }
            return; // the device does not report this sensor: never guess
        }
        double limit = r.threshold().doubleValue();
        if (value < limit) {
            raise(run, draft(type, r, key, v, driverId, title + label(v),
                    String.format(java.util.Locale.ROOT, "Reported %s%s, threshold %s%s.", trim(value), unit,
                            r.threshold().stripTrailingZeros().toPlainString(), unit), bd(value), fix, false));
        } else if (value >= limit * 1.1 + 1) {
            resolve(run, key); // a margin stops a value hovering at the threshold from alerting repeatedly
        }
    }

    private void geofenceEvent(Run run, AlertType type, Geofence g, LiveVehicle v, Long driverId, OffsetDateTime fix) {
        boolean wanted = type == AlertType.GEOFENCE_ENTER ? g.isAlertOnEnter() : g.isAlertOnExit();
        EffectiveRule r = run.rules.rule(type, v.vehicleId());
        if (!wanted || !r.enabled()) {
            return;
        }
        Severity severity = g.getCategory() == Geofence.Category.RESTRICTED && type == AlertType.GEOFENCE_ENTER
                ? Severity.CRITICAL : r.severity();
        raise(run, new Draft(type, r, type + ":" + g.getId() + ":" + v.deviceId() + ":" + fix.toEpochSecond(),
                severity, v.vehicleId(), driverId, v.deviceId(), g.getId(),
                (type == AlertType.GEOFENCE_ENTER ? "Entered " : "Left ") + g.getName() + ": " + label(v),
                "At " + TIME.format(fix.atZoneSameInstant(zone)) + ".", "#/geofences?id=" + g.getId(),
                v.latitude(), v.longitude(), null, fix, true));
    }

    // ---- Fleet records ------------------------------------------------------------------------------------------

    private void fleet(Run run) {
        LocalDate today = LocalDate.now(zone);
        EffectiveRule maint = run.rules.rule(AlertType.MAINTENANCE_DUE, null);
        Set<String> current = new HashSet<>();
        if (maint.enabled()) {
            int days = days(maint, 7);
            for (UpcomingService u : maintenance.upcoming(days)) {
                Long vid = u.vehicle() == null ? null : u.vehicle().id();
                EffectiveRule r = run.rules.rule(AlertType.MAINTENANCE_DUE, vid);
                if (!r.enabled()) {
                    continue;
                }
                String key = "MAINTENANCE:" + (u.recordId() != null ? "r" + u.recordId() : "v" + vid + ":" + u.source())
                        + ":" + (u.dueDate() != null ? u.dueDate() : u.dueOdometerKm());
                current.add(key);
                String due = u.dueDate() != null ? "due " + DATE.format(u.dueDate())
                        : u.dueOdometerKm() != null ? "due at " + u.dueOdometerKm().stripTrailingZeros().toPlainString() + " km"
                        : "due";
                raise(run, new Draft(AlertType.MAINTENANCE_DUE, r, key, u.overdue() ? Severity.CRITICAL : r.severity(),
                        vid, null, null, null,
                        (u.overdue() ? "Overdue service: " : "Service due: ")
                                + (u.vehicle() == null ? "" : u.vehicle().registrationNumber()),
                        label(u.serviceType().name()) + ", " + due + ".", "#/maintenance", null, null, null, run.now,
                        false));
            }
        }
        closeMissing(run, AlertType.MAINTENANCE_DUE, current);

        EffectiveRule docRule = run.rules.rule(AlertType.DOCUMENT_EXPIRY, null);
        EffectiveRule licRule = run.rules.rule(AlertType.LICENCE_EXPIRY, null);
        Set<String> docKeys = new HashSet<>();
        Set<String> licKeys = new HashSet<>();
        int horizon = Math.max(docRule.enabled() ? days(docRule, 30) : 0, licRule.enabled() ? days(licRule, 30) : 0);
        if (docRule.enabled() || licRule.enabled()) {
            for (ExpiringItem item : documents.expiring(horizon)) {
                boolean licence = DocumentType.LICENCE.label().equals(item.typeLabel());
                AlertType type = licence ? AlertType.LICENCE_EXPIRY : AlertType.DOCUMENT_EXPIRY;
                Long vid = item.owner() != null && "VEHICLE".equals(item.owner().kind()) ? item.owner().id() : null;
                Long did = item.owner() != null && "DRIVER".equals(item.owner().kind()) ? item.owner().id() : null;
                EffectiveRule r = run.rules.rule(type, vid);
                if (!r.enabled() || item.daysToExpiry() > days(r, 30)) {
                    continue;
                }
                String key = type + ":" + (item.documentId() != null ? "doc" + item.documentId()
                        : item.owner().kind() + item.owner().id() + ":" + item.typeLabel()) + ":" + item.expiryDate();
                (licence ? licKeys : docKeys).add(key);
                boolean expired = item.daysToExpiry() < 0;
                String who = item.owner() == null ? "" : item.owner().label();
                raise(run, new Draft(type, r, key, expired ? Severity.CRITICAL : r.severity(), vid, did, null, null,
                        item.typeLabel() + (expired ? " expired: " : " expiring: ") + who,
                        (item.number() == null ? "" : item.number() + " ") + (expired ? "expired " : "expires ")
                                + DATE.format(item.expiryDate()) + ".",
                        licence ? (did == null ? "#/drivers" : "#/driver?id=" + did) : "#/documents", null, null,
                        BigDecimal.valueOf(item.daysToExpiry()), run.now, false));
            }
        }
        closeMissing(run, AlertType.DOCUMENT_EXPIRY, docKeys);
        closeMissing(run, AlertType.LICENCE_EXPIRY, licKeys);
    }

    /** Closes open alerts of a type whose condition no longer holds (renewed, completed, rule off). */
    private void closeMissing(Run run, AlertType type, Set<String> current) {
        for (String key : List.copyOf(run.open.keySet())) {
            Alert a = run.open.get(key);
            if (a.getType() == type && !current.contains(key)) {
                resolve(run, key);
            }
        }
    }

    // ---- Helpers ------------------------------------------------------------------------------------------------

    private Draft draft(AlertType type, EffectiveRule rule, String key, LiveVehicle v, Long driverId, String title,
            String message, BigDecimal value, OffsetDateTime at, boolean event) {
        return new Draft(type, rule, key, rule.severity(), v.vehicleId(), driverId, v.deviceId(), null, title, message,
                link(v), v.latitude(), v.longitude(), value, at, event);
    }

    private void raise(Run run, Draft d) {
        if (!d.event() && run.open.containsKey(d.key())) {
            return; // already open: one alert per episode
        }
        Alert a = new Alert();
        a.setType(d.type());
        a.setSeverity(d.severity());
        a.setDedupeKey(d.key());
        a.setVehicleId(d.vehicleId());
        a.setDriverId(d.driverId());
        a.setDeviceId(d.deviceId());
        a.setGeofenceId(d.geofenceId());
        a.setTitle(cut(d.title(), 200));
        a.setMessage(cut(d.message(), 1000));
        a.setLink(d.link());
        a.setLatitude(d.latitude());
        a.setLongitude(d.longitude());
        a.setValue(d.value());
        a.setOccurredAt(d.at());
        if (d.event()) {
            a.setResolvedAt(d.at());
        }
        alerts.save(a);
        if (!d.event()) {
            run.open.put(d.key(), a);
        }
        run.raised++;
        if (d.rule().notifyEmail()) {
            run.email.add(a.getId());
        }
    }

    private void resolve(Run run, String key) {
        Alert a = run.open.remove(key);
        if (a != null) {
            a.setResolvedAt(run.now);
            run.resolved++;
        }
    }

    /** Allowed window [start, end) in local time; an overnight window (start > end) wraps midnight. */
    static boolean outsideHours(OffsetDateTime at, ZoneId zone, Integer start, Integer end) {
        if (start == null || end == null) {
            return false;
        }
        int h = at.atZoneSameInstant(zone).getHour();
        boolean allowed = start < end ? h >= start && h < end : h >= start || h < end;
        return !allowed;
    }

    private boolean outsideHours(OffsetDateTime at, Integer start, Integer end) {
        return outsideHours(at, zone, start, end);
    }

    private static Set<Long> parseIds(String text) {
        Set<Long> ids = new HashSet<>();
        if (text != null && !text.isBlank()) {
            Arrays.stream(text.split(",")).map(String::trim).filter(s -> !s.isEmpty()).map(Long::valueOf)
                    .forEach(ids::add);
        }
        return ids;
    }

    private static int days(EffectiveRule r, int fallback) {
        return r.threshold() == null ? fallback : Math.max(0, Math.min(365, r.threshold().intValue()));
    }

    private static String label(LiveVehicle v) {
        return v.registrationNumber() != null ? v.registrationNumber() : v.name() != null ? v.name()
                : "Device " + v.deviceId();
    }

    private static String link(LiveVehicle v) {
        return v.vehicleId() != null ? "#/live?vehicle=" + v.vehicleId() : "#/live";
    }

    private static String label(String enumName) {
        String s = enumName.replace('_', ' ').toLowerCase(java.util.Locale.ROOT);
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String duration(long minutes) {
        if (minutes < 60) {
            return minutes + " min";
        }
        long h = minutes / 60;
        long m = minutes % 60;
        return h + " h" + (m == 0 ? "" : " " + m + " min");
    }

    private static BigDecimal bd(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP);
    }

    private static String trim(double v) {
        return BigDecimal.valueOf(v).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
