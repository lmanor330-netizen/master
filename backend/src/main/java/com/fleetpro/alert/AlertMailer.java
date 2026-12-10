package com.fleetpro.alert;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

import com.fleetpro.alert.AlertType.Group;
import com.fleetpro.auth.AppUser;
import com.fleetpro.auth.AppUserRepository;
import com.fleetpro.auth.Permission;

/**
 * Optional alert emails through an SMTP server configured by the operator ({@code SPRING_MAIL_HOST} etc. and
 * {@code FLEETPRO_ALERT_MAIL_FROM}). Without that nothing is sent and alerts stay in-app. Only users of the alert's
 * organization who have an email address, allow alert emails and may see that alert type receive it. At most
 * {@code fleetpro.alerts.mail-per-hour} emails per organization per hour.
 */
@Component
public class AlertMailer {

    private static final Logger log = LoggerFactory.getLogger(AlertMailer.class);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm");

    private final ObjectProvider<JavaMailSender> sender;
    private final AppUserRepository users;
    private final JdbcTemplate jdbc;
    private final String from;
    private final String publicUrl;
    private final int perHour;
    private final ZoneId zone;
    private final Map<Long, long[]> sentThisHour = new ConcurrentHashMap<>();

    public AlertMailer(ObjectProvider<JavaMailSender> sender, AppUserRepository users, JdbcTemplate jdbc,
            @Value("${fleetpro.alerts.mail-from:}") String from, @Value("${fleetpro.public-url:}") String publicUrl,
            @Value("${fleetpro.alerts.mail-per-hour:60}") int perHour,
            @Value("${fleetpro.timezone:Asia/Kolkata}") String zone) {
        this.sender = sender;
        this.users = users;
        this.jdbc = jdbc;
        this.from = from == null ? "" : from.trim();
        this.publicUrl = publicUrl == null ? "" : publicUrl.replaceAll("/+$", "");
        this.perHour = perHour;
        this.zone = ZoneId.of(zone);
    }

    public boolean configured() {
        return !from.isEmpty() && sender.getIfAvailable() != null;
    }

    public void send(long organizationId, List<Long> alertIds) {
        JavaMailSender mail = sender.getIfAvailable();
        if (mail == null || from.isEmpty() || alertIds.isEmpty()) {
            return;
        }
        List<AppUser> recipients = users.findByOrganizationIdOrderByUsernameAsc(organizationId).stream()
                .filter(u -> u.isEnabled() && u.isAlertEmails() && u.getEmail() != null && !u.getEmail().isBlank())
                .toList();
        for (Long id : alertIds) {
            List<Map<String, Object>> rows = jdbc.queryForList("SELECT alert_type, title, message, link, occurred_at "
                    + "FROM alert WHERE id = ? AND organization_id = ? AND emailed_at IS NULL", id, organizationId);
            if (rows.isEmpty()) {
                continue;
            }
            Map<String, Object> row = rows.getFirst();
            AlertType type = AlertType.valueOf((String) row.get("alert_type"));
            Permission needed = type.group() == Group.GPS ? Permission.GPS_VIEW : Permission.FLEET_VIEW;
            String[] to = recipients.stream().filter(u -> u.getRole().permissions().contains(needed))
                    .map(AppUser::getEmail).distinct().toArray(String[]::new);
            if (to.length == 0 || !allow(organizationId)) {
                continue;
            }
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(from);
            message.setBcc(to);
            message.setSubject("[FleetPro] " + row.get("title"));
            Object occurred = row.get("occurred_at");
            String when = occurred instanceof java.sql.Timestamp ts
                    ? TIME.format(ts.toInstant().atZone(zone)) + " (" + zone + ")"
                    : occurred instanceof OffsetDateTime o ? TIME.format(o.atZoneSameInstant(zone)) + " (" + zone + ")"
                    : String.valueOf(occurred);
            StringBuilder body = new StringBuilder().append(row.get("title")).append("\n\n");
            if (row.get("message") != null) {
                body.append(row.get("message")).append("\n\n");
            }
            body.append("Time: ").append(when).append('\n');
            if (!publicUrl.isEmpty() && row.get("link") != null) {
                body.append("Open in FleetPro: ").append(publicUrl).append('/').append(row.get("link")).append('\n');
            }
            body.append("\nYou receive this because alert emails are turned on for this alert type. You can turn them "
                    + "off in FleetPro under your account menu.\n");
            message.setText(body.toString());
            try {
                mail.send(message);
                jdbc.update("UPDATE alert SET emailed_at = ? WHERE id = ? AND organization_id = ?",
                        OffsetDateTime.now(ZoneOffset.UTC), id, organizationId);
            } catch (RuntimeException e) {
                // Never log addresses or server credentials; the type of failure is enough to investigate.
                log.warn("Alert email for organization {} could not be sent: {}", organizationId,
                        e.getClass().getSimpleName());
                return;
            }
        }
    }

    private boolean allow(long organizationId) {
        long hour = Instant.now().getEpochSecond() / 3600;
        long[] slot = sentThisHour.computeIfAbsent(organizationId, k -> new long[] {hour, 0});
        synchronized (slot) {
            if (slot[0] != hour) {
                slot[0] = hour;
                slot[1] = 0;
            }
            if (slot[1] >= perHour) {
                return false;
            }
            slot[1]++;
            return true;
        }
    }
}
