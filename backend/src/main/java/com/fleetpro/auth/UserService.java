package com.fleetpro.auth;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fleetpro.common.BadRequestException;
import com.fleetpro.common.ConflictException;
import com.fleetpro.common.NotFoundException;

/** User administration and self-service password changes. */
@Service
@Transactional
public class UserService {

    private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9._@-]{3,100}");

    private final AppUserRepository users;
    private final PasswordEncoder passwordEncoder;

    public UserService(AppUserRepository users, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
    }

    public record UserView(long id, String username, String fullName, Role role, boolean enabled) {
        static UserView of(AppUser u) {
            return new UserView(u.getId(), u.getUsername(), u.getFullName(), u.getRole(), u.isEnabled());
        }
    }

    @Transactional(readOnly = true)
    public List<UserView> list() {
        return users.findAll(Sort.by("username")).stream().map(UserView::of).toList();
    }

    @Transactional(readOnly = true)
    public AppUser require(String username) {
        return users.findByUsernameIgnoreCase(username).orElseThrow(() -> new BadRequestException("Unknown user"));
    }

    public UserView create(String username, String fullName, Role role, String password) {
        String name = username == null ? "" : username.trim();
        if (!USERNAME.matcher(name).matches()) {
            throw new BadRequestException("Username must be 3-100 characters: letters, digits, . _ @ -");
        }
        if (role == null) {
            throw new BadRequestException("Role is required");
        }
        if (users.existsByUsernameIgnoreCase(name)) {
            throw new ConflictException("A user with this username already exists");
        }
        PasswordPolicy.check(password);
        AppUser user = new AppUser(name.toLowerCase(Locale.ROOT), trim(fullName), passwordEncoder.encode(password), role);
        return UserView.of(users.save(user));
    }

    /** Updates name, role, status and optionally resets the password. */
    public UserView update(long id, String fullName, Role role, Boolean enabled, String newPassword, String actingUser) {
        AppUser user = users.findById(id).orElseThrow(() -> new NotFoundException("User", id));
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
        if (securityChange && !self) {
            user.invalidateSessions();
        }
        return UserView.of(user);
    }

    public void delete(long id, String actingUser) {
        AppUser user = users.findById(id).orElseThrow(() -> new NotFoundException("User", id));
        if (user.getUsername().equalsIgnoreCase(actingUser)) {
            throw new ConflictException("You cannot delete your own account");
        }
        ensureNotLastAdmin(user);
        users.delete(user);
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
        return user;
    }

    private void ensureNotLastAdmin(AppUser user) {
        if (user.getRole() == Role.ADMIN && user.isEnabled() && users.countByRoleAndEnabledTrue(Role.ADMIN) <= 1) {
            throw new ConflictException("At least one active administrator is required");
        }
    }

    private static String trim(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
