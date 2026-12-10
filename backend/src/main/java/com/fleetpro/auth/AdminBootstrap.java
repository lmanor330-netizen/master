package com.fleetpro.auth;

import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.fleetpro.config.ApiSecurityProperties;

/**
 * Creates the first (platform) administrator from {@code FLEETPRO_API_USERNAME} / {@code FLEETPRO_API_PASSWORD}
 * when the user table is empty. With {@code FLEETPRO_RESET_ADMIN_PASSWORD=true} it instead resets that
 * account's password, re-enables it and makes it an administrator (account recovery); remove the flag
 * afterwards. Credentials are never logged.
 */
@Component
public class AdminBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

    private final AppUserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final ApiSecurityProperties properties;
    private final boolean resetPassword;

    public AdminBootstrap(AppUserRepository users, PasswordEncoder passwordEncoder, ApiSecurityProperties properties,
            @Value("${fleetpro.security.reset-admin-password:false}") boolean resetPassword) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.properties = properties;
        this.resetPassword = resetPassword;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        ApiSecurityProperties.Security admin = properties.security();
        if (!admin.isConfigured()) {
            if (users.count() == 0) {
                log.warn("No users exist. Set FLEETPRO_API_USERNAME and FLEETPRO_API_PASSWORD to create the "
                        + "first administrator; until then nobody can sign in.");
            }
            return;
        }
        String username = admin.username().trim().toLowerCase(Locale.ROOT);
        if (admin.password().length() < PasswordPolicy.MIN_LENGTH) {
            log.warn("FLEETPRO_API_PASSWORD is shorter than {} characters; use a long random secret.",
                    PasswordPolicy.MIN_LENGTH);
        }
        if (users.count() == 0) {
            users.save(new AppUser(username, "Administrator", passwordEncoder.encode(admin.password()),
                    Role.SUPER_ADMIN, 1L));
            log.info("Created initial platform administrator account from FLEETPRO_API_USERNAME.");
            return;
        }
        if (users.countByRoleAndEnabledTrue(Role.SUPER_ADMIN) == 0) {
            // Upgrade from a single-company installation: the configured administrator operates the platform.
            users.findByUsernameIgnoreCase(username).filter(u -> u.getRole() == Role.ADMIN).ifPresent(u -> {
                u.setRole(Role.SUPER_ADMIN);
                u.invalidateSessions();
                users.save(u);
                log.info("Promoted the FLEETPRO_API_USERNAME administrator to platform administrator.");
            });
        }
        if (resetPassword) {
            AppUser user = users.findByUsernameIgnoreCase(username)
                    .orElseGet(() -> new AppUser(username, "Administrator", "", Role.SUPER_ADMIN, 1L));
            user.setPasswordHash(passwordEncoder.encode(admin.password()));
            user.setRole(Role.SUPER_ADMIN);
            user.setEnabled(true);
            user.invalidateSessions();
            users.save(user);
            log.warn("Administrator password was reset from FLEETPRO_API_PASSWORD because "
                    + "FLEETPRO_RESET_ADMIN_PASSWORD=true. Remove that variable now.");
        }
    }
}
