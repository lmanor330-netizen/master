package com.fleetpro.auth;

import java.util.List;
import java.util.Set;

/**
 * The signed-in user as returned to the browser. Contains no credentials. {@code permissions} only drives what the
 * browser shows; the backend enforces them on every request.
 */
public record CurrentUser(String username, String fullName, Role role, String roleLabel, boolean canEdit,
        boolean admin, boolean superAdmin, Set<Permission> permissions, Long organizationId, String organizationName,
        Long homeOrganizationId, boolean onboardingCompleted, List<OrganizationOption> organizations) {

    /** Organizations a platform super admin may switch to. Empty for everyone else. */
    public record OrganizationOption(Long id, String name, String status) {
    }
}
