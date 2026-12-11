package com.fleetpro.auth;

import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;

/**
 * Session endpoints. Sign-in ({@code POST /api/auth/login}) and sign-out ({@code POST /api/auth/logout})
 * are handled by Spring Security; see {@code SecurityConfig}.
 */
@RestController
public class AuthController {

    private final UserService userService;

    public AuthController(UserService userService) {
        this.userService = userService;
    }

    /** Issues the CSRF cookie ({@code XSRF-TOKEN}); the browser echoes it in {@code X-XSRF-TOKEN}. */
    @GetMapping("/api/auth/csrf")
    public Map<String, String> csrf(CsrfToken token) {
        token.getToken(); // forces the cookie to be written
        return Map.of("headerName", token.getHeaderName());
    }

    public record RoleInfo(Role role, String label, java.util.Set<Permission> permissions) {
    }

    /** The fixed roles and what each may do (for the Roles page). */
    @GetMapping("/api/auth/roles")
    public java.util.List<RoleInfo> roles() {
        return java.util.Arrays.stream(Role.values()).map(r -> new RoleInfo(r, r.label(), r.permissions())).toList();
    }

    @GetMapping("/api/auth/me")
    public CurrentUser me(Authentication authentication) {
        return userService.currentUser(authentication.getName());
    }

    public record OrganizationSwitch(@jakarta.validation.constraints.NotNull Long organizationId) {
    }

    /** Platform administrators only: work inside another organization. Membership is checked server-side. */
    @PostMapping("/api/account/organization")
    public CurrentUser switchOrganization(@Valid @RequestBody OrganizationSwitch body, Authentication authentication,
            HttpServletRequest request) {
        var org = userService.switchableOrganization(authentication.getName(), body.organizationId());
        request.getSession().setAttribute(com.fleetpro.tenant.TenantContext.SESSION_ATTRIBUTE, org.getId());
        return userService.currentUser(userService.require(authentication.getName()), org.getId());
    }

    public record PasswordChange(@NotBlank String currentPassword, @NotBlank String newPassword) {
    }

    /** Changes the caller's password. Other sessions of this user end; this one stays signed in. */
    @PostMapping("/api/account/password")
    public ResponseEntity<Void> changePassword(@Valid @RequestBody PasswordChange body, Authentication authentication,
            HttpServletRequest request) {
        AppUser user = userService.changeOwnPassword(authentication.getName(), body.currentPassword(), body.newPassword());
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.setAttribute(SessionUserFilter.SESSION_VERSION_ATTRIBUTE, user.getSessionVersion());
        }
        request.changeSessionId();
        return ResponseEntity.noContent().build();
    }

    public record PreferencesChange(Boolean alertEmails) {
    }

    @GetMapping("/api/account/preferences")
    public UserService.Preferences preferences(Authentication authentication) {
        return userService.preferences(authentication.getName());
    }

    @org.springframework.web.bind.annotation.PutMapping("/api/account/preferences")
    public UserService.Preferences updatePreferences(@RequestBody PreferencesChange body,
            Authentication authentication) {
        return userService.updatePreferences(authentication.getName(), body.alertEmails());
    }
}
