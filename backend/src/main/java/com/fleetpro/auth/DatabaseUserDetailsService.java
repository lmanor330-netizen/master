package com.fleetpro.auth;

import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Loads login accounts from the {@code app_user} table. */
@Service
public class DatabaseUserDetailsService implements UserDetailsService {

    private final AppUserRepository users;

    public DatabaseUserDetailsService(AppUserRepository users) {
        this.users = users;
    }

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String username) {
        AppUser user = users.findByUsernameIgnoreCase(username == null ? "" : username.trim())
                .orElseThrow(() -> new UsernameNotFoundException("Unknown user"));
        return User.withUsername(user.getUsername())
                .password(user.getPasswordHash())
                .authorities(authorities(user.getRole()))
                .disabled(!user.isEnabled())
                .build();
    }

    /** {@code ROLE_<role>} plus one {@code PERM_<permission>} per permission of the role. */
    public static java.util.List<org.springframework.security.core.GrantedAuthority> authorities(Role role) {
        java.util.List<org.springframework.security.core.GrantedAuthority> list = new java.util.ArrayList<>();
        list.add(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + role.name()));
        role.permissions().forEach(p -> list.add(
                new org.springframework.security.core.authority.SimpleGrantedAuthority(p.authority())));
        return list;
    }
}
