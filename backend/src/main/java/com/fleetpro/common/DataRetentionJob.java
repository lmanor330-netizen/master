package com.fleetpro.common;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Daily clean-up of data that is only useful for a limited time (all organizations). Fleet records, trips,
 * finance records and documents are never deleted here; alerts have their own retention in AlertEngine.
 *
 * <ul>
 *   <li>Invitation and password-reset tokens: 30 days after they expired.</li>
 *   <li>GPS device events (registration, sync and link history): after
 *       {@code FLEETPRO_DEVICE_EVENT_RETENTION_DAYS} (default 365, minimum 30).</li>
 *   <li>Audit log: kept for ever unless {@code FLEETPRO_AUDIT_RETENTION_DAYS} is set (minimum 90).</li>
 * </ul>
 */
@Component
public class DataRetentionJob {

    private static final Logger log = LoggerFactory.getLogger(DataRetentionJob.class);

    private final JdbcTemplate jdbc;
    private final int deviceEventDays;
    private final int auditDays;

    public DataRetentionJob(JdbcTemplate jdbc,
            @Value("${fleetpro.retention.device-event-days:${FLEETPRO_DEVICE_EVENT_RETENTION_DAYS:365}}") int deviceEventDays,
            @Value("${fleetpro.retention.audit-days:${FLEETPRO_AUDIT_RETENTION_DAYS:0}}") int auditDays) {
        this.jdbc = jdbc;
        this.deviceEventDays = Math.max(30, deviceEventDays);
        this.auditDays = auditDays <= 0 ? 0 : Math.max(90, auditDays);
    }

    @Scheduled(cron = "${fleetpro.retention.cron:0 37 3 * * *}")
    public void run() {
        try {
            Result r = purge(Instant.now());
            if (r.total() > 0) {
                log.info("Retention clean-up removed {} expired tokens, {} device events, {} audit entries",
                        r.tokens(), r.deviceEvents(), r.audit());
            }
        } catch (RuntimeException e) {
            log.warn("Retention clean-up failed: {}", e.getMessage());
        }
    }

    public record Result(int tokens, int deviceEvents, int audit) {
        int total() {
            return tokens + deviceEvents + audit;
        }
    }

    public Result purge(Instant now) {
        int tokens = jdbc.update("DELETE FROM account_token WHERE expires_at < ?",
                Timestamp.from(now.minus(30, ChronoUnit.DAYS)));
        int events = jdbc.update("DELETE FROM gps_device_event WHERE created_at < ?",
                Timestamp.from(now.minus(deviceEventDays, ChronoUnit.DAYS)));
        int audit = auditDays == 0 ? 0 : jdbc.update("DELETE FROM audit_log WHERE created_at < ?",
                Timestamp.from(now.minus(auditDays, ChronoUnit.DAYS)));
        return new Result(tokens, events, audit);
    }
}
