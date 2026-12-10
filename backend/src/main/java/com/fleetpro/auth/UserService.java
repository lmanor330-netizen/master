package com.fleetpro.auth;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fleetpro.common.BadRequestException;
import com.fleetpro.common.ConflictException;
import com.fleetpro.common.NotFoundException;
import com.fleetpro.organization.Organization;
import com.fleetpro.organization.OrganizationRepository;
import com.fleetpro.tenant.TenantContext;

/** User administration and self-service password changes. */
@Service
@Transactional
public class UserService {

    private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9._@-]{3,100}");

    private static final java.util.Set<Role> ADMIN_ROLES = java.util.EnumSet.of(Role.ADMIN, Role.SUPER_ADMIN);
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]{1,64}@[^@\\s]{1,150}\\.[^@\\s]{2,}");

    private final AppUserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final OrganizationRepository organizations;
    private final com.fleetpro.audit.AuditService audit;

    public UserService(AppUserRepository users, PasswordEncoder passwordEncoder, OrganizationRepository organizations,
            com.fleetpro.audit.AuditService audit) {
        this.audit = audit;
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.organizations = organizations;
    }

    public record UserView(long id, String username, String fullName, String email, Role role, String roleLabel,
            boolean enabled, java.time.OffsetDateTime lastLoginAt) {
        static UserView of(AppUser u) {
            return new UserView(u.getId(), u.getUsername(), u.getFullName(), u.getEmail(), u.getRole(),
                    u.getRole().label(), u.isEnabled(), u.getLastLoginAt());
        }
    }

    /** Users of the session's organization only. */
    @Transactional(readOnly = true)
    public List<UserView> list() {
        return users.findByOrganizationIdOrderByUsernameAsc(TenantContext.require()).stream().map(UserView::of)
                .toList();
    }

    /** The browser's view of the user, for the session's organization. */
    @Transactional(readOnly = true)
    public CurrentUser currentUser(AppUser user, Long sessionOrganization) {
        Long orgId = sessionOrganization == null || sessionOrganization <= 0 ? user.getOrganizationId()
                : sessionOrganization;
        Organization org = organizations.findById(orgId).orElse(null);
        List<CurrentUser.OrganizationOption> options = user.getRole() == Role.SUPER_ADMIN
                ? organizations.findAllByOrderByNameAsc().stream()
                        .map(o -> new CurrentUser.OrganizationOption(o.getId(), o.getName(), o.getStatus())).toList()
                : List.of();
        Role role = user.getRole();
        return new CurrentUser(user.getUsername(), user.getFullName(), role, role.label(), role.canEdit(),
                role.isAdmin(), role == Role.SUPER_ADMIN, role.permissions(), orgId,
                org == null ? null : org.getName(), user.getOrganizationId(),
                org != null && org.isOnboardingCompleted(), options);
    }

    @Transactional(readOnly = true)
    public CurrentUser currentUser(String username) {
        return currentUser(require(username), TenantContext.current());
    }

    /** Records a successful sign-in time. */
    public void recordLogin(Long userId, String address) {
        users.findById(userId).ifPresent(u -> {
            u.setLastLoginAt(java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC));
            audit.record(u.getOrganizationId(), u.getUsername(), "LOGIN", "User", u.getId(), "Signed in", null);
        });
    }

    /** Failed sign-in: recorded without organization (the account may not exist); the password is never logged. */
    public void recordFailedLogin(String username) {
        String name = username == null ? "" : username.trim();
        audit.record(null, name.length() > 100 ? name.substring(0, 100) : name, "LOGIN_FAILED", "User", null,
                "Sign-in failed", null);
    }

    /** Checks that a platform administrator may work in the given organization; returns it. */
    public Organization switchableOrganization(String username, long organizationId) {
        AppUser user = require(username);
        if (user.getRole() != Role.SUPER_ADMIN) {
            throw new org.springframework.security.access.AccessDeniedException("Only platform administrators can "
                    + "switch organization");
        }
        Organization org = organizations.findById(organizationId)
                .orElseThrow(() -> new NotFoundException("Organization", organizationId));
        audit.record(org.getId(), user.getUsername(), "ORGANIZATION_SWITCH", "Organization", org.getId(),
                "Platform administrator opened " + org.getName(), null);
        return org;
    }

    @Transactional(readOnly = true)
    public AppUser require(String username) {
        return users.findByUsernameIgnoreCase(username).orElseThrow(() -> new BadRequestException("Unknown user"));
    }

    /** The caller's own notification preferences. */
    public record Preferences(boolean alertEmails, String email) {
    }

    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public Preferences preferences(String username) {
        AppUser u = require(username);
        return new Preferences(u.isAlertEmails(), u.getEmail());
    }

    @org.springframework.transaction.annotation.Transactional
    public Preferences updatePreferences(String username, Boolean alertEmails) {
        AppUser u = require(username);
        if (alertEmails != null) {
            u.setAlertEmails(alertEmails);
        }
        return new Preferences(u.isAlertEmails(), u.getEmail());
    }

    public UserView create(String username, String fullName, Role role, String password) {
        return create(username, fullName, null, role, password, null);
    }

    /** Creates a user in the session's organization. Only a platform administrator can create another one. */
    public UserView create(String username, String fullName, String email, Role role, String password,
            String actingUser) {
        String name = username == null ? "" : username.trim();
        if (!USERNAME.matcher(name).matches()) {
            throw new BadRequestException("Username must be 3-100 characters: letters, digits, . _ @ -");
        }
        if (role == null) {
            throw new BadRequestException("Role is required");
        }
        if (role == Role.SUPER_ADMIN && !actorIsSuperAdmin(actingUser)) {
            throw new org.springframework.security.access.AccessDeniedException("Only platform administrators can "
                    + "grant the platform administrator role");
        }
        if (users.existsByUsernameIgnoreCase(name)) {
            throw new ConflictException("A user with this username already exists");
        }
        PasswordPolicy.check(password);
        AppUser user = new AppUser(name.toLowerCase(Locale.ROOT), trim(fullName), passwordEncoder.encode(password), role,
                TenantContext.require());
        user.setEmail(email(email));
        AppUser saved = users.save(user);
        audit.record("USER_CREATE", "User", saved.getId(), "User " + saved.getUsername() + " created as "
                + role.label(), null);
        return UserView.of(saved);
    }

    /** Updates name, role, status and optionally resets the password. */
    public UserView update(long id, String fullName, Role role, Boolean enabled, String newPassword, String actingUser) {
        return update(id, fullName, null, role, enabled, newPassword, actingUser);
    }

    public UserView update(long id, String fullName, String email, Role role, Boolean enabled, String newPassword,
            String actingUser) {
        AppUser user = inOrganization(id);
        if ((user.getRole() == Role.SUPER_ADMIN || role == Role.SUPER_ADMIN) && !actorIsSuperAdmin(actingUser)) {
            throw new org.springframework.security.access.AccessDeniedException("Only platform administrators can "
                    + "change a platform administrator");
        }
        boolean self = user.getUsername().equalsIgnoreCase(actingUser);
        boolean securityChange = false;

        if (role != null && role != user.getRole()) {
            if (self) {
                throw new ConflictException("You cannot change your own role");
            }
            ensureNotLastAdmin(user);
            user.setRole(role);
            securityChange = true;
        }
        if (enabled != null && enabled != user.isEnabled()) {
            if (self) {
                throw new ConflictException("You cannot disable your own account");
            }
            if (!enabled) {
                ensureNotLastAdmin(user);
            }
            user.setEnabled(enabled);
            securityChange = true;
        }
        if (newPassword != null && !newPassword.isEmpty()) {
            PasswordPolicy.check(newPassword);
            user.setPasswordHash(passwordEncoder.encode(newPassword));
            securityChange = true;
        }
        user.setFullName(trim(fullName));
        if (email != null) {
            user.setEmail(email(email));
        }
        if (securityChange && !self) {
            user.invalidateSessions();
        }
        StringBuilder changes = new StringBuilder();
        if (role != null) {
            changes.append("role ").append(user.getRole().label());
        }
        if (enabled != null) {
            changes.append(changes.length() > 0 ? "; " : "").append(enabled ? "active" : "deactivated");
        }
        if (newPassword != null && !newPassword.isEmpty()) {
            changes.append(changes.length() > 0 ? "; " : "").append("password reset");
        }
        audit.record("USER_UPDATE", "User", user.getId(), "User " + user.getUsername() + " updated",
                changes.length() == 0 ? null : changes.toString());
        return UserView.of(user);
    }

    public void delete(long id, String actingUser) {
        AppUser user = inOrganization(id);
        if (user.getRole() == Role.SUPER_ADMIN && !actorIsSuperAdmin(actingUser)) {
            throw new org.springframework.security.access.AccessDeniedException("Only platform administrators can "
                    + "delete a platform administrator");
        }
        if (user.getUsername().equalsIgnoreCase(actingUser)) {
            throw new ConflictException("You cannot delete your own account");
        }
        ensureNotLastAdmin(user);
        users.delete(user);
        audit.record("USER_DELETE", "User", id, "User " + user.getUsername() + " deleted", null);
    }

    /** Changes the caller's password after verifying the current one. Other sessions are ended. */
    public AppUser changeOwnPassword(String username, String currentPassword, String newPassword) {
        AppUser user = require(username);
        if (currentPassword == null || !passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw new BadRequestException("Current password is incorrect");
        }
        PasswordPolicy.check(newPassword);
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.invalidateSessions();
        audit.record(user.getOrganizationId(), user.getUsername(), "PASSWORD_CHANGE", "User", user.getId(),
                "Own password changed", null);
        return user;
    }

    /** A user of the session's organization; other organizations' users are reported as not found. */
    private AppUser inOrganization(long id) {
        long org = TenantContext.require();
        return users.findById(id).filter(u -> u.getOrganizationId() != null && u.getOrganizationId() == org)
                .orElseThrow(() -> new NotFoundException("User", id));
    }

    private boolean actorIsSuperAdmin(String actingUser) {
        return actingUser != null && users.findByUsernameIgnoreCase(actingUser)
                .map(u -> u.getRole() == Role.SUPER_ADMIN).orElse(false);
    }

    private void ensureNotLastAdmin(AppUser user) {
        if (ADMIN_ROLES.contains(user.getRole()) && user.isEnabled()
                && users.countByOrganizationIdAndRoleInAndEnabledTrue(user.getOrganizationId(), ADMIN_ROLES) <= 1) {
            throw new ConflictException("At least one active administrator is required");
        }
    }

    private static String email(String value) {
        String e = trim(value);
        if (e == null) {
            return null;
        }
        if (e.length() > 150 || !EMAIL.matcher(e).matches()) {
            throw new BadRequestException("Enter a valid email address");
        }
        return e.toLowerCase(Locale.ROOT);
    }

    private static String trim(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
