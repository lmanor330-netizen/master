package com.fleetpro.tenant;

import java.util.function.Supplier;

import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * The organization (company) whose data the current code may read and write.
 *
 * <p>For web requests it is the organization stored in the signed-in user's session by the server at sign-in
 * (never a value sent by the browser). Background jobs set it explicitly with {@link #runAs}. Every entity that
 * extends {@link TenantEntity} is filtered by it in all queries and stamped with it on insert, so code cannot
 * forget the organization condition.
 */
public final class TenantContext {

    /** Session attribute holding the active organization id. Written only by the server. */
    public static final String SESSION_ATTRIBUTE = "fleetpro.organizationId";

    /** No organization: tenant entities are invisible and cannot be written. */
    public static final long NONE = 0L;

    /** Platform scope for cross-organization platform jobs; tenant filtering is disabled. Use sparingly. */
    public static final long PLATFORM = -1L;

    private static final ThreadLocal<Long> OVERRIDE = new ThreadLocal<>();

    private TenantContext() {
    }

    /** Active organization id, {@link #NONE} when there is none. */
    public static long current() {
        Long override = OVERRIDE.get();
        if (override != null) {
            return override;
        }
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        if (request != null) {
            Object value = request.getAttribute(SESSION_ATTRIBUTE, RequestAttributes.SCOPE_SESSION);
            if (value instanceof Long id && id > 0) {
                return id;
            }
        }
        return NONE;
    }

    /** True when a real organization is active. */
    public static boolean hasOrganization() {
        return current() > 0;
    }

    /** The active organization, or an exception when none is active. */
    public static long require() {
        long id = current();
        if (id <= 0) {
            throw new IllegalStateException("No organization is active for this operation");
        }
        return id;
    }

    /** Runs code for one organization (background jobs, platform administration). Restores the previous value. */
    public static <T> T runAs(long organizationId, Supplier<T> work) {
        Long previous = OVERRIDE.get();
        OVERRIDE.set(organizationId);
        try {
            return work.get();
        } finally {
            if (previous == null) {
                OVERRIDE.remove();
            } else {
                OVERRIDE.set(previous);
            }
        }
    }

    public static void runAs(long organizationId, Runnable work) {
        runAs(organizationId, () -> {
            work.run();
            return null;
        });
    }
}
