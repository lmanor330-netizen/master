package com.fleetpro.audit;

/** The signed-in username for records that note who made a change ("system" outside a request). */
public final class AuditServiceUser {

    private AuditServiceUser() {
    }

    public static String name() {
        return AuditService.currentUser();
    }
}
