package com.fleetpro.auth;

import java.io.IOException;

import com.fleetpro.organization.Organization;
import com.fleetpro.organization.OrganizationRepository;
import com.fleetpro.tenant.TenantContext;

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
 * request continues unauthenticated (so protected endpoints answer 401). The same happens when the session's
 * organization is not one the user may use, or the organization was suspended.
 */
public class SessionUserFilter extends OncePerRequestFilter {

    public static final String SESSION_VERSION_ATTRIBUTE = "fleetpro.sessionVersion";

    private final AppUserRepository users;
    private final OrganizationRepository organizations;

    public SessionUserFilter(AppUserRepository users, OrganizationRepository organizations) {
        this.users = users;
        this.organizations = organizations;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        HttpSession session = request.getSession(false);
        if (auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken) && session != null) {
            Object version = session.getAttribute(SESSION_VERSION_ATTRIBUTE);
            AppUser user = users.findByUsernameIgnoreCase(auth.getName())
                    .filter(AppUser::isEnabled)
                    .filter(u -> version instanceof Integer v && v == u.getSessionVersion())
                    .orElse(null);
            boolean valid = user != null && organizationValid(user, session);
            if (!valid) {
                SecurityContextHolder.clearContext();
                session.invalidate();
            }
        }
        chain.doFilter(request, response);
    }

    /**
     * The session's organization must be the user's own (and active), or, for a platform super admin, any existing
     * organization chosen through the switch endpoint. A missing value is set to the user's organization.
     */
    private boolean organizationValid(AppUser user, HttpSession session) {
        Object value = session.getAttribute(TenantContext.SESSION_ATTRIBUTE);
        Long org = value instanceof Long l ? l : null;
        if (org == null) {
            org = user.getOrganizationId();
            session.setAttribute(TenantContext.SESSION_ATTRIBUTE, org);
        }
        if (user.getRole() == Role.SUPER_ADMIN) {
            return organizations.existsById(org);
        }
        if (!org.equals(user.getOrganizationId())) {
            return false;
        }
        return organizations.findById(org).map(Organization::isActive).orElse(false);
    }
}
