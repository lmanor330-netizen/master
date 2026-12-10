package com.fleetpro.auth;

import java.util.EnumSet;
import java.util.Set;

import static com.fleetpro.auth.Permission.*;

/**
 * Application roles. Stored names are kept stable ({@code ADMIN}, {@code MANAGER}, {@code VIEWER} existed before
 * multi-company support); the labels are what users see.
 */
public enum Role {
    /** Operates the platform: all organizations, subscriptions. */
    SUPER_ADMIN("Platform Super Admin", EnumSet.allOf(Permission.class)),
    /** Everything inside one organization, including users and settings. */
    ADMIN("Organization Admin", EnumSet.complementOf(EnumSet.of(PLATFORM_ADMIN))),
    /** Runs the fleet: fleet records, finance, GPS, reports. */
    MANAGER("Fleet Manager", EnumSet.of(FLEET_VIEW, FLEET_EDIT, FINANCE_VIEW, FINANCE_EDIT, GPS_VIEW, GPS_MANAGE,
            REPORTS_VIEW)),
    /** Money: fuel, expenses, payments, profitability. Reads fleet records. */
    ACCOUNTANT("Accountant", EnumSet.of(FLEET_VIEW, FINANCE_VIEW, FINANCE_EDIT, GPS_VIEW, REPORTS_VIEW)),
    /** Devices, live tracking, geofences and alerts. Reads fleet records. */
    GPS_OPERATOR("GPS Operator", EnumSet.of(FLEET_VIEW, GPS_VIEW, GPS_MANAGE, REPORTS_VIEW)),
    /** Read-only. */
    VIEWER("Viewer", EnumSet.of(FLEET_VIEW, FINANCE_VIEW, GPS_VIEW, REPORTS_VIEW));

    private final String label;
    private final Set<Permission> permissions;

    Role(String label, Set<Permission> permissions) {
        this.label = label;
        this.permissions = java.util.Collections.unmodifiableSet(permissions);
    }

    public String label() {
        return label;
    }

    public Set<Permission> permissions() {
        return permissions;
    }

    public boolean has(Permission p) {
        return permissions.contains(p);
    }

    /** Can change fleet records (kept for existing callers). */
    public boolean canEdit() {
        return has(FLEET_EDIT);
    }

    /** Organization administrator or platform super admin. */
    public boolean isAdmin() {
        return this == ADMIN || this == SUPER_ADMIN;
    }
}
