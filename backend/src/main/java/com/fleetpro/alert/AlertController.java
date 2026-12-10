package com.fleetpro.alert;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.fleetpro.alert.AlertRuleService.EffectiveRule;
import com.fleetpro.alert.AlertRuleService.RuleRequest;
import com.fleetpro.alert.AlertRuleService.RuleView;
import com.fleetpro.alert.AlertService.AlertView;
import com.fleetpro.alert.AlertService.Notifications;
import com.fleetpro.alert.AlertType.Severity;
import com.fleetpro.auth.Permission;
import com.fleetpro.common.PageResponse;

/**
 * Alerts (read: GPS_VIEW; evaluate now: GPS_MANAGE), alert rules (read: GPS_VIEW; change: GPS_MANAGE) and the
 * notification bell (any signed-in user, filtered by what the user may see).
 */
@RestController
public class AlertController {

    private final AlertService alerts;
    private final AlertRuleService rules;
    private final AlertEngine engine;
    private final AlertMailer mailer;

    public AlertController(AlertService alerts, AlertRuleService rules, AlertEngine engine, AlertMailer mailer) {
        this.alerts = alerts;
        this.rules = rules;
        this.engine = engine;
        this.mailer = mailer;
    }

    @GetMapping("/api/alerts")
    public PageResponse<AlertView> list(Authentication auth, @RequestParam(required = false) AlertType type,
            @RequestParam(required = false) Severity severity, @RequestParam(required = false) Long vehicleId,
            @RequestParam(required = false) String status, @RequestParam(required = false) Boolean unread,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return alerts.list(auth.getName(), permissions(auth), type, severity, vehicleId, status, unread, from, to,
                page, size);
    }

    /** Runs the alert checks for this organization now (normally every 30 seconds and hourly). */
    @PostMapping("/api/alerts/evaluate")
    public AlertEvaluator.Outcome evaluate() {
        return engine.evaluateNow(true);
    }

    @GetMapping("/api/alert-rules")
    public Map<String, Object> rules() {
        List<Map<String, Object>> types = java.util.Arrays.stream(AlertType.values())
                .map(t -> Map.<String, Object>of("type", t.name(), "label", t.label())).toList();
        return Map.of("rules", rules.list(), "emailConfigured", mailer.configured(), "types", types);
    }

    @PutMapping("/api/alert-rules/{type}")
    public EffectiveRule save(@PathVariable AlertType type, @RequestBody RuleRequest request) {
        return rules.save(type, null, request);
    }

    @DeleteMapping("/api/alert-rules/{type}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reset(@PathVariable AlertType type) {
        rules.reset(type, null);
    }

    @PutMapping("/api/alert-rules/{type}/vehicles/{vehicleId}")
    public EffectiveRule saveOverride(@PathVariable AlertType type, @PathVariable long vehicleId,
            @RequestBody RuleRequest request) {
        return rules.save(type, vehicleId, request);
    }

    @DeleteMapping("/api/alert-rules/{type}/vehicles/{vehicleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetOverride(@PathVariable AlertType type, @PathVariable long vehicleId) {
        rules.reset(type, vehicleId);
    }

    // ---- Notification bell (any signed-in user) -----------------------------------------------------------------

    public record ReadRequest(List<Long> ids) {
    }

    @GetMapping("/api/notifications")
    public Notifications notifications(Authentication auth) {
        return alerts.notifications(auth.getName(), permissions(auth));
    }

    @PostMapping("/api/notifications/read")
    public Map<String, Integer> read(Authentication auth, @RequestBody ReadRequest request) {
        return Map.of("marked", alerts.markRead(auth.getName(), request.ids()));
    }

    @PostMapping("/api/notifications/read-all")
    public Map<String, Integer> readAll(Authentication auth) {
        return Map.of("marked", alerts.markAllRead(auth.getName()));
    }

    static Set<Permission> permissions(Authentication auth) {
        Set<String> granted = auth.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
        return java.util.Arrays.stream(Permission.values()).filter(p -> granted.contains(p.authority()))
                .collect(Collectors.toSet());
    }
}
