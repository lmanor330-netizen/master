package com.fleetpro.auth;

import java.io.IOException;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

/**
 * Re-checks the signed-in user on every request: if the account was deleted or disabled, or its
 * password, role or status changed since sign-in (session version), the session is ended and the
 * request continues unauthenticated (so protected endpoints answer 401).
 */
public class SessionUserFilter extends OncePerRequestFilter {

    public static final String SESSION_VERSION_ATTRIBUTE = "fleetpro.sessionVersion";

    private final AppUserRepository users;

    public SessionUserFilter(AppUserRepository users) {
        this.users = users;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        HttpSession session = request.getSession(false);
        if (auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken) && session != null) {
            Object version = session.getAttribute(SESSION_VERSION_ATTRIBUTE);
            boolean valid = users.findByUsernameIgnoreCase(auth.getName())
                    .filter(AppUser::isEnabled)
                    .filter(u -> version instanceof Integer v && v == u.getSessionVersion())
                    .isPresent();
            if (!valid) {
                SecurityContextHolder.clearContext();
                session.invalidate();
            }
        }
        chain.doFilter(request, response);
    }
}
