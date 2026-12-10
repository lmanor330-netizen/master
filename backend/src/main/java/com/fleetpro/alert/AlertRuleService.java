package com.fleetpro.alert;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fleetpro.alert.AlertType.Group;
import com.fleetpro.alert.AlertType.Severity;
import com.fleetpro.common.BadRequestException;
import com.fleetpro.common.NotFoundException;
import com.fleetpro.fleet.vehicle.Vehicle;
import com.fleetpro.fleet.vehicle.VehicleRepository;

/** Alert rules: built-in defaults, the organization's fleet-wide settings and per-vehicle overrides. */
@Service
public class AlertRuleService {

    static final int DEFAULT_START_HOUR = 6;
    static final int DEFAULT_END_HOUR = 22;

    public record EffectiveRule(AlertType type, Long vehicleId, boolean enabled, Severity severity,
            BigDecimal threshold, Integer durationMinutes, Integer startHour, Integer endHour, boolean notifyEmail,
            boolean customized) {
    }

    public record OverrideView(EffectiveRule rule, String registrationNumber) {
    }

    public record RuleView(AlertType type, String label, Group group, String description, String thresholdUnit,
            boolean durationUsed, boolean hoursUsed, EffectiveRule rule, List<OverrideView> overrides) {
    }

    public record RuleRequest(Boolean enabled, Severity severity, BigDecimal threshold, Integer durationMinutes,
            Integer startHour, Integer endHour, Boolean notifyEmail) {
    }

    /** All rules of one organization, resolved once per evaluation. */
    public static final class Rules {
        private final Map<AlertType, EffectiveRule> fleet;
        private final Map<String, EffectiveRule> vehicles;

        Rules(Map<AlertType, EffectiveRule> fleet, Map<String, EffectiveRule> vehicles) {
            this.fleet = fleet;
            this.vehicles = vehicles;
        }

        public EffectiveRule rule(AlertType type, Long vehicleId) {
            if (vehicleId != null) {
                EffectiveRule r = vehicles.get(type + ":" + vehicleId);
                if (r != null) {
                    return r;
                }
            }
            return fleet.get(type);
        }

        public boolean anyEnabled(Group group) {
            return fleet.values().stream().anyMatch(r -> r.enabled() && r.type().group() == group)
                    || vehicles.values().stream().anyMatch(r -> r.enabled() && r.type().group() == group);
        }
    }

    private final AlertRuleRepository repository;
    private final VehicleRepository vehicles;

    public AlertRuleService(AlertRuleRepository repository, VehicleRepository vehicles) {
        this.repository = repository;
        this.vehicles = vehicles;
    }

    @Transactional(readOnly = true)
    public Rules rules() {
        Map<AlertType, EffectiveRule> fleet = new EnumMap<>(AlertType.class);
        for (AlertType t : AlertType.values()) {
            fleet.put(t, defaults(t));
        }
        Map<String, EffectiveRule> overrides = new HashMap<>();
        for (AlertRule r : repository.findAllByOrderByTypeAscVehicleIdAsc()) {
            if (r.getVehicleId() == null) {
                fleet.put(r.getType(), view(r));
            } else {
                overrides.put(r.getType() + ":" + r.getVehicleId(), view(r));
            }
        }
        return new Rules(fleet, overrides);
    }

    @Transactional(readOnly = true)
    public List<RuleView> list() {
        Rules rules = rules();
        Map<Long, String> registrations = new HashMap<>();
        vehicles.findAll().forEach(v -> registrations.put(v.getId(), v.getRegistrationNumber()));
        List<RuleView> out = new ArrayList<>();
        for (AlertType t : AlertType.values()) {
            List<OverrideView> overrides = rules.vehicles.values().stream()
                    .filter(r -> r.type() == t)
                    .map(r -> new OverrideView(r, registrations.get(r.vehicleId())))
                    .sorted(java.util.Comparator.comparing(o -> String.valueOf(o.registrationNumber())))
                    .toList();
            out.add(new RuleView(t, t.label(), t.group(), t.description(), t.thresholdUnit(), t.durationUsed(),
                    t.hoursUsed(), rules.fleet.get(t), overrides));
        }
        return out;
    }

    @Transactional
    public EffectiveRule save(AlertType type, Long vehicleId, RuleRequest request) {
        if (vehicleId != null) {
            Vehicle v = vehicles.findById(vehicleId).orElseThrow(() -> new NotFoundException("Vehicle", vehicleId));
            if (v.isArchived()) {
                throw new BadRequestException("This vehicle is archived.");
            }
        }
        AlertRule rule = (vehicleId == null ? repository.findByTypeAndVehicleIdIsNull(type)
                : repository.findByTypeAndVehicleId(type, vehicleId)).orElse(null);
        EffectiveRule base = vehicleId == null ? defaults(type) : rules().rule(type, null);
        if (rule == null) {
            rule = new AlertRule();
            rule.setType(type);
            rule.setVehicleId(vehicleId);
            rule.setEnabled(base.enabled());
            rule.setSeverity(base.severity());
            rule.setThreshold(base.threshold());
            rule.setDurationMinutes(base.durationMinutes());
            rule.setStartHour(base.startHour());
            rule.setEndHour(base.endHour());
            rule.setNotifyEmail(base.notifyEmail());
        }
        if (request.enabled() != null) {
            rule.setEnabled(request.enabled());
        }
        if (request.severity() != null) {
            rule.setSeverity(request.severity());
        }
        if (request.notifyEmail() != null) {
            rule.setNotifyEmail(request.notifyEmail());
        }
        if (type.thresholdUnit() != null && request.threshold() != null) {
            if (request.threshold().signum() < 0 || request.threshold().compareTo(new BigDecimal("100000")) > 0) {
                throw new BadRequestException("The threshold must be between 0 and 100000.");
            }
            rule.setThreshold(request.threshold());
        }
        if (type.durationUsed() && request.durationMinutes() != null) {
            if (request.durationMinutes() < 1 || request.durationMinutes() > 10080) {
                throw new BadRequestException("The duration must be between 1 minute and 7 days.");
            }
            rule.setDurationMinutes(request.durationMinutes());
        }
        if (type.hoursUsed()) {
            Integer start = request.startHour() != null ? request.startHour() : rule.getStartHour();
            Integer end = request.endHour() != null ? request.endHour() : rule.getEndHour();
            if (start == null || end == null || start < 0 || start > 23 || end < 0 || end > 23 || start.equals(end)) {
                throw new BadRequestException("Choose different start and end hours between 0 and 23.");
            }
            rule.setStartHour(start);
            rule.setEndHour(end);
        }
        return view(repository.save(rule));
    }

    /** Removes a vehicle override (the fleet-wide rule applies again) or resets a fleet-wide rule to defaults. */
    @Transactional
    public void reset(AlertType type, Long vehicleId) {
        (vehicleId == null ? repository.findByTypeAndVehicleIdIsNull(type)
                : repository.findByTypeAndVehicleId(type, vehicleId)).ifPresent(repository::delete);
    }

    static EffectiveRule defaults(AlertType t) {
        return new EffectiveRule(t, null, t.enabledByDefault(), t.defaultSeverity(), t.defaultThreshold(),
                t.defaultDurationMinutes(), t.hoursUsed() ? DEFAULT_START_HOUR : null,
                t.hoursUsed() ? DEFAULT_END_HOUR : null, false, false);
    }

    private static EffectiveRule view(AlertRule r) {
        AlertType t = r.getType();
        return new EffectiveRule(t, r.getVehicleId(), r.isEnabled(), r.getSeverity(),
                r.getThreshold() != null ? r.getThreshold() : t.defaultThreshold(),
                r.getDurationMinutes() != null ? r.getDurationMinutes() : t.defaultDurationMinutes(),
                t.hoursUsed() ? (r.getStartHour() != null ? r.getStartHour() : DEFAULT_START_HOUR) : null,
                t.hoursUsed() ? (r.getEndHour() != null ? r.getEndHour() : DEFAULT_END_HOUR) : null,
                r.isNotifyEmail(), true);
    }
}
