package com.fleetpro.auth;

/** Fine-grained capabilities. Enforced by the backend (Spring Security authorities {@code PERM_*}); the browser
 * only uses them to hide what the user cannot do. */
public enum Permission {
    FLEET_VIEW, FLEET_EDIT,
    FINANCE_VIEW, FINANCE_EDIT,
    GPS_VIEW, GPS_MANAGE,
    REPORTS_VIEW,
    USERS_MANAGE,
    SETTINGS_MANAGE,
    AUDIT_VIEW,
    PLATFORM_ADMIN;

    public String authority() {
        return "PERM_" + name();
    }
}
