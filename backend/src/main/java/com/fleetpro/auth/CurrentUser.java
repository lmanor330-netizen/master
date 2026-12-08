package com.fleetpro.auth;

/** The signed-in user as returned to the browser. Contains no credentials. */
public record CurrentUser(String username, String fullName, Role role, boolean canEdit, boolean admin) {

    public static CurrentUser of(AppUser user) {
        return new CurrentUser(user.getUsername(), user.getFullName(), user.getRole(),
                user.getRole().canEdit(), user.getRole() == Role.ADMIN);
    }
}
