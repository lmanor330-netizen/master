package com.fleetpro.auth;

/**
 * Application roles.
 * <ul>
 *   <li>{@code ADMIN}: everything, including users and Traccar settings.</li>
 *   <li>{@code MANAGER}: create, edit and delete fleet records.</li>
 *   <li>{@code VIEWER}: read-only access.</li>
 * </ul>
 */
public enum Role {
    ADMIN, MANAGER, VIEWER;

    public boolean canEdit() {
        return this == ADMIN || this == MANAGER;
    }
}
