package com.fleetpro.audit;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Locale;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.fleetpro.tenant.TenantContext;

/**
 * Append-only audit trail. Rows are inserted with plain JDBC (so they join the caller's transaction when there is
 * one) and never updated or deleted by the application. Values of sensitive fields are never written.
 */
@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    /** Field names whose values are never recorded (only that they changed). */
    private static final Set<String> SENSITIVE = Set.of("password", "secret", "token", "hash", "key", "credential",
            "apikey", "encrypted");

    private final JdbcTemplate jdbc;

    public AuditService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public static boolean sensitive(String field) {
        String f = field.toLowerCase(Locale.ROOT);
        return SENSITIVE.stream().anyMatch(f::contains);
    }

    /** Records an event for the current organization and user. Failures are logged, never thrown. */
    public void record(String action, String entityType, Object entityId, String summary, String changes) {
        long org = TenantContext.current();
        record(org > 0 ? org : null, currentUser(), action, entityType, entityId, summary, changes);
    }

    public void record(Long organizationId, String username, String action, String entityType, Object entityId,
            String summary, String changes) {
        try {
            jdbc.update("INSERT INTO audit_log (organization_id, username, action, entity_type, entity_id, summary, "
                    + "changes, ip_address, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    organizationId, cut(username, 100), cut(action, 40), cut(entityType, 60),
                    entityId == null ? null : cut(String.valueOf(entityId), 64), cut(summary, 500),
                    cut(changes, 8000), cut(clientAddress(), 64), Timestamp.from(Instant.now()));
        } catch (RuntimeException e) {
            log.warn("Could not write audit record {} {}: {}", action, entityType, e.getClass().getSimpleName());
        }
    }

    /** The signed-in user's name, or "system". */
    public static String actor() {
        return currentUser();
    }

    static String currentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth instanceof AnonymousAuthenticationToken || !auth.isAuthenticated()) {
            return "system";
        }
        return auth.getName();
    }

    static String clientAddress() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a) {
            return a.getRequest().getRemoteAddr();
        }
        return null;
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }
}
