package com.fleetpro.audit;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.fleetpro.common.PageResponse;
import com.fleetpro.tenant.TenantContext;

/** Read-only view of the session organization's audit trail (AUDIT_VIEW). There is no write or delete API. */
@RestController
@RequestMapping("/api/audit")
public class AuditController {

    public record AuditEntry(long id, String username, String action, String entityType, String entityId,
            String summary, String changes, String ipAddress, OffsetDateTime createdAt) {
    }

    private final JdbcTemplate jdbc;

    public AuditController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    public PageResponse<AuditEntry> list(@RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size, @RequestParam(required = false) String entityType,
            @RequestParam(required = false) String action, @RequestParam(required = false) String username) {
        long org = TenantContext.require();
        int pageSize = Math.max(1, Math.min(size, PageResponse.MAX_SIZE));
        int pageNo = Math.max(0, page);
        StringBuilder where = new StringBuilder(" WHERE organization_id = ?");
        List<Object> args = new ArrayList<>(List.of(org));
        if (entityType != null && !entityType.isBlank()) {
            where.append(" AND entity_type = ?");
            args.add(entityType.trim());
        }
        if (action != null && !action.isBlank()) {
            where.append(" AND action = ?");
            args.add(action.trim());
        }
        if (username != null && !username.isBlank()) {
            where.append(" AND LOWER(username) = LOWER(?)");
            args.add(username.trim());
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM audit_log" + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(pageSize);
        pageArgs.add((long) pageNo * pageSize);
        List<AuditEntry> items = jdbc.query("SELECT id, username, action, entity_type, entity_id, summary, changes, "
                + "ip_address, created_at FROM audit_log" + where + " ORDER BY created_at DESC, id DESC "
                + "LIMIT ? OFFSET ?", (rs, i) -> new AuditEntry(rs.getLong("id"), rs.getString("username"),
                        rs.getString("action"), rs.getString("entity_type"), rs.getString("entity_id"),
                        rs.getString("summary"), rs.getString("changes"), rs.getString("ip_address"),
                        rs.getTimestamp("created_at").toInstant().atOffset(ZoneOffset.UTC)),
                pageArgs.toArray());
        return new PageResponse<>(items, total == null ? 0 : total, pageNo, pageSize);
    }
}
