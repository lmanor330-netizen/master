package com.fleetpro.audit;

import java.math.BigDecimal;
import java.time.temporal.TemporalAccessor;

import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.event.service.spi.EventListenerRegistry;
import org.hibernate.event.spi.EventType;
import org.hibernate.event.spi.PostDeleteEvent;
import org.hibernate.event.spi.PostDeleteEventListener;
import org.hibernate.event.spi.PostInsertEvent;
import org.hibernate.event.spi.PostInsertEventListener;
import org.hibernate.event.spi.PostUpdateEvent;
import org.hibernate.event.spi.PostUpdateEventListener;
import org.hibernate.persister.entity.EntityPersister;
import org.springframework.stereotype.Component;

import com.fleetpro.common.BaseEntity;
import com.fleetpro.tenant.TenantEntity;

import jakarta.annotation.PostConstruct;
import jakarta.persistence.EntityManagerFactory;

/**
 * Writes one audit row for every insert, update and delete of an organization's records, inside the same
 * transaction. Updates list changed fields as {@code field: old → new}; sensitive fields show only that they changed.
 */
@Component
public class AuditEntityListener implements PostInsertEventListener, PostUpdateEventListener,
        PostDeleteEventListener {

    private final EntityManagerFactory emf;
    private final AuditService audit;

    public AuditEntityListener(EntityManagerFactory emf, AuditService audit) {
        this.emf = emf;
        this.audit = audit;
    }

    @PostConstruct
    void register() {
        EventListenerRegistry registry = emf.unwrap(SessionFactoryImplementor.class).getServiceRegistry()
                .getService(EventListenerRegistry.class);
        registry.appendListeners(EventType.POST_INSERT, this);
        registry.appendListeners(EventType.POST_UPDATE, this);
        registry.appendListeners(EventType.POST_DELETE, this);
    }

    @Override
    public void onPostInsert(PostInsertEvent event) {
        if (event.getEntity() instanceof TenantEntity e && !(e instanceof NotAudited)) {
            audit.record(e.getOrganizationId(), AuditService.currentUser(), "CREATE", type(e), event.getId(),
                    describe(e), null);
        }
    }

    @Override
    public void onPostUpdate(PostUpdateEvent event) {
        if (!(event.getEntity() instanceof TenantEntity e) || e instanceof NotAudited) {
            return;
        }
        int[] dirty = event.getDirtyProperties();
        String[] names = event.getPersister().getPropertyNames();
        Object[] before = event.getOldState();
        Object[] after = event.getState();
        StringBuilder changes = new StringBuilder();
        if (dirty != null) {
            for (int i : dirty) {
                String name = names[i];
                if (name.equals("updatedAt")) {
                    continue;
                }
                if (changes.length() > 0) {
                    changes.append("; ");
                }
                changes.append(name);
                if (AuditService.sensitive(name)) {
                    changes.append(" changed");
                } else {
                    changes.append(": ").append(value(before == null ? null : before[i])).append(" → ")
                            .append(value(after[i]));
                }
            }
        }
        if (changes.length() == 0) {
            return; // only the timestamp moved
        }
        audit.record(e.getOrganizationId(), AuditService.currentUser(), "UPDATE", type(e), event.getId(),
                describe(e), changes.toString());
    }

    @Override
    public void onPostDelete(PostDeleteEvent event) {
        if (event.getEntity() instanceof TenantEntity e && !(e instanceof NotAudited)) {
            audit.record(e.getOrganizationId(), AuditService.currentUser(), "DELETE", type(e), event.getId(),
                    describe(e), null);
        }
    }

    @Override
    public boolean requiresPostCommitHandling(EntityPersister persister) {
        return false;
    }

    private static String type(Object e) {
        return e.getClass().getSimpleName().replaceAll("\\$.*", "");
    }

    private static String describe(BaseEntity e) {
        return type(e) + " #" + e.getId();
    }

    /** Short, safe rendering of a property value; related entities are shown by id only. */
    static String value(Object v) {
        if (v == null) {
            return "—";
        }
        if (v instanceof BaseEntity b) {
            return "#" + b.getId();
        }
        if (v instanceof String || v instanceof Number || v instanceof Boolean || v instanceof Enum<?>
                || v instanceof TemporalAccessor || v instanceof BigDecimal) {
            String s = String.valueOf(v);
            return s.length() > 120 ? s.substring(0, 117) + "…" : s;
        }
        if (v instanceof byte[]) {
            return "(file)";
        }
        return "(changed)";
    }
}
