package com.fleetpro.alert;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.fleetpro.gps.LiveService;
import com.fleetpro.gps.LiveSnapshot;
import com.fleetpro.organization.Organization;
import com.fleetpro.organization.OrganizationRepository;
import com.fleetpro.tenant.TenantContext;

/**
 * Evaluates alerts for every active organization in the background: GPS rules every interval (the live snapshot is
 * shared with the live map through the snapshot cache, so this adds at most one GPS server fetch per interval),
 * maintenance and expiry rules once an hour. Old alerts are deleted after the retention period.
 */
@Component
public class AlertEngine {

    private static final Logger log = LoggerFactory.getLogger(AlertEngine.class);
    static final Duration FLEET_INTERVAL = Duration.ofHours(1);

    private final OrganizationRepository organizations;
    private final LiveService live;
    private final AlertEvaluator evaluator;
    private final AlertMailer mailer;
    private final JdbcTemplate jdbc;
    private final boolean enabled;
    private final int retentionDays;
    private final Map<Long, Instant> lastFleetCheck = new ConcurrentHashMap<>();
    private final Map<Long, String> lastProblem = new ConcurrentHashMap<>();

    public AlertEngine(OrganizationRepository organizations, LiveService live, AlertEvaluator evaluator,
            AlertMailer mailer, JdbcTemplate jdbc, @Value("${fleetpro.alerts.enabled:true}") boolean enabled,
            @Value("${fleetpro.alerts.retention-days:365}") int retentionDays) {
        this.organizations = organizations;
        this.live = live;
        this.evaluator = evaluator;
        this.mailer = mailer;
        this.jdbc = jdbc;
        this.enabled = enabled;
        this.retentionDays = Math.max(30, retentionDays);
    }

    @Scheduled(initialDelayString = "${fleetpro.alerts.initial-delay:PT40S}",
            fixedDelayString = "${fleetpro.alerts.interval:PT30S}")
    public void scheduled() {
        if (!enabled) {
            return;
        }
        for (Organization o : organizations.findByStatusOrderByIdAsc(Organization.ACTIVE)) {
            long org = o.getId();
            try {
                TenantContext.runAs(org, () -> {
                    evaluateNow(false);
                });
                lastProblem.remove(org);
            } catch (RuntimeException e) {
                String problem = e.getClass().getSimpleName();
                if (!problem.equals(lastProblem.put(org, problem))) {
                    log.warn("Alert evaluation failed for organization {}: {}", org, problem);
                }
            }
        }
    }

    /** Evaluates the current organization now; {@code forceFleet} also runs the hourly maintenance/expiry checks. */
    public AlertEvaluator.Outcome evaluateNow(boolean forceFleet) {
        long org = TenantContext.require();
        Instant now = Instant.now();
        Instant last = lastFleetCheck.get(org);
        boolean fleet = forceFleet || last == null || last.plus(FLEET_INTERVAL).isBefore(now);
        LiveSnapshot snapshot = live.snapshot();
        AlertEvaluator.Outcome outcome = evaluator.evaluate(snapshot, fleet, OffsetDateTime.now(ZoneOffset.UTC));
        if (fleet) {
            lastFleetCheck.put(org, now);
        }
        if (!outcome.emailAlertIds().isEmpty()) {
            mailer.send(org, outcome.emailAlertIds());
        }
        return outcome;
    }

    /** Daily: alerts (and their read receipts) older than the retention period are deleted. */
    @Scheduled(cron = "${fleetpro.alerts.retention-cron:0 17 3 * * *}")
    public void purge() {
        if (!enabled) {
            return;
        }
        int n = jdbc.update("DELETE FROM alert WHERE occurred_at < ?",
                OffsetDateTime.now(ZoneOffset.UTC).minusDays(retentionDays));
        if (n > 0) {
            log.info("Deleted {} alerts older than {} days", n, retentionDays);
        }
    }
}
