package com.fleetpro.config;

import java.util.List;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.security.web.servletapi.SecurityContextHolderAwareRequestFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import com.fleetpro.auth.AppUserRepository;
import com.fleetpro.auth.Permission;
import com.fleetpro.auth.UserService;
import com.fleetpro.organization.OrganizationRepository;
import com.fleetpro.tenant.TenantContext;
import com.fleetpro.auth.JsonResponses;
import com.fleetpro.auth.LoginAttemptService;
import com.fleetpro.auth.LoginRateLimitFilter;
import com.fleetpro.auth.SessionUserFilter;

/**
 * Session-based security for the FleetPro web app and API, served from the same origin.
 *
 * <ul>
 *   <li>Sign-in: {@code POST /api/auth/login} (form fields {@code username}, {@code password}); the
 *       session cookie is HttpOnly, SameSite=Lax and Secure behind HTTPS. Repeated failures are locked out.</li>
 *   <li>CSRF: every state-changing request must echo the {@code XSRF-TOKEN} cookie in {@code X-XSRF-TOKEN}.</li>
 *   <li>Permissions: each role grants {@code PERM_*} authorities (see {@code Role}); every API path requires the
 *       matching permission, and anything not listed is denied.</li>
 *   <li>Organizations: the session's organization is set at sign-in from the account and re-checked on every
 *       request; data access is filtered by it in Hibernate.</li>
 *   <li>Static app files, {@code GET /api/health} and the CSRF endpoint are public; everything else is denied.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ApiSecurityProperties.class)
public class SecurityConfig {

    /** Leaflet is served locally; map tiles come from OpenStreetMap. No inline scripts or styles. */
    static final String CONTENT_SECURITY_POLICY = "default-src 'self'; script-src 'self'; style-src 'self'; "
            + "img-src 'self' data: https://tile.openstreetmap.org; connect-src 'self'; font-src 'self'; "
            + "object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'";

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, AppUserRepository users, LoginAttemptService attempts,
            JsonResponses json, UserService accounts, OrganizationRepository organizations) throws Exception {
        http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/", "/index.html", "/favicon.svg",
                                "/css/**", "/js/**", "/vendor/**").permitAll()
                        .requestMatchers(HttpMethod.HEAD, "/api/health", "/api/health/ready").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/health", "/api/health/ready", "/api/auth/csrf",
                                "/api/auth/forgot")
                                .permitAll()
                        // Invitation and password-reset links (token in the body; CSRF still required).
                        .requestMatchers(HttpMethod.POST, "/api/auth/link/inspect", "/api/auth/link/complete",
                                "/api/auth/forgot").permitAll()
                        .requestMatchers(HttpMethod.OPTIONS, "/api/**").permitAll()
                        .requestMatchers("/error").permitAll()
                        // Account endpoints every signed-in user needs.
                        .requestMatchers(HttpMethod.GET, "/api/auth/me", "/api/auth/roles", "/api/config", "/api/search",
                                "/api/organization/subscription").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/account/password", "/api/account/organization")
                                .authenticated()
                        .requestMatchers("/api/notifications/**", "/api/account/preferences").authenticated()
                        // Administration.
                        .requestMatchers("/api/platform/**").hasAuthority(perm(Permission.PLATFORM_ADMIN))
                        .requestMatchers("/api/users/**").hasAuthority(perm(Permission.USERS_MANAGE))
                        .requestMatchers("/api/audit/**").hasAuthority(perm(Permission.AUDIT_VIEW))
                        .requestMatchers("/api/settings/**", "/api/organization/**")
                                .hasAuthority(perm(Permission.SETTINGS_MANAGE))
                        // Reading.
                        // Fleet counts and the activity feed (money items are removed for non-finance roles).
                        .requestMatchers(HttpMethod.GET, "/api/analytics/summary", "/api/analytics/activity",
                                "/api/analytics/alerts").hasAuthority(perm(Permission.FLEET_VIEW))
                        .requestMatchers(HttpMethod.GET, "/api/fuel/**", "/api/expenses/**", "/api/payments/**",
                                "/api/analytics/**", "/api/profitability/**")
                                .hasAuthority(perm(Permission.FINANCE_VIEW))
                        .requestMatchers(HttpMethod.GET, "/api/gps/**", "/api/live/**", "/api/gps-devices/**",
                                "/api/geofences/**", "/api/alerts/**", "/api/alert-rules/**", "/api/history/**")
                                .hasAuthority(perm(Permission.GPS_VIEW))
                        .requestMatchers(HttpMethod.GET, "/api/reports/**").hasAuthority(perm(Permission.REPORTS_VIEW))
                        .requestMatchers(HttpMethod.GET, "/api/**").hasAuthority(perm(Permission.FLEET_VIEW))
                        // Writing.
                        .requestMatchers("/api/gps-devices/**", "/api/geofences/**", "/api/alert-rules/**",
                                "/api/alerts/**").hasAuthority(perm(Permission.GPS_MANAGE))
                        .requestMatchers("/api/fuel/**", "/api/expenses/**", "/api/payments/**")
                                .hasAuthority(perm(Permission.FINANCE_EDIT))
                        .requestMatchers("/api/vehicles/**", "/api/drivers/**", "/api/trips/**", "/api/maintenance/**",
                                "/api/documents/**").hasAuthority(perm(Permission.FLEET_EDIT))
                        .anyRequest().denyAll())
                .formLogin(form -> form
                        .loginPage("/")
                        .loginProcessingUrl("/api/auth/login")
                        .successHandler((request, response, authentication) -> {
                            String address = request.getRemoteAddr();
                            attempts.recordSuccess(address, authentication.getName());
                            var user = users.findByUsernameIgnoreCase(authentication.getName()).orElseThrow();
                            var session = request.getSession();
                            session.setAttribute(SessionUserFilter.SESSION_VERSION_ATTRIBUTE,
                                    user.getSessionVersion());
                            // The organization comes from the account, never from the browser.
                            session.setAttribute(TenantContext.SESSION_ATTRIBUTE, user.getOrganizationId());
                            accounts.recordLogin(user.getId(), address);
                            json.write(response, HttpStatus.OK, accounts.currentUser(user, user.getOrganizationId()));
                        })
                        .failureHandler((request, response, exception) -> {
                            attempts.recordFailure(request.getRemoteAddr(), request.getParameter("username"));
                            accounts.recordFailedLogin(request.getParameter("username"));
                            // Same message for unknown user, wrong password and disabled account.
                            json.error(request, response, HttpStatus.UNAUTHORIZED, "Invalid username or password");
                        })
                        .permitAll())
                .logout(logout -> logout
                        .logoutUrl("/api/auth/logout")
                        .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT))
                        .deleteCookies("JSESSIONID")
                        .permitAll())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, e) ->
                                json.error(request, response, HttpStatus.UNAUTHORIZED, "Sign-in required"))
                        .accessDeniedHandler((request, response, e) ->
                                json.error(request, response, HttpStatus.FORBIDDEN,
                                        "You do not have permission for this action")))
                .csrf(csrf -> csrf.spa())
                .cors(Customizer.withDefaults())
                .httpBasic(basic -> basic.disable())
                .sessionManagement(sm -> sm.sessionFixation(fixation -> fixation.changeSessionId()))
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(CONTENT_SECURITY_POLICY))
                        // Cross-origin requests carry only the site origin (never paths); OpenStreetMap's tile
                        // servers require a Referer and block tile requests without one.
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                        .frameOptions(frame -> frame.deny())
                        // HSTS is Spring Security's default for HTTPS requests (max-age one year).
                        // Browser features the app never uses are switched off for every page.
                        .addHeaderWriter(new StaticHeadersWriter("Permissions-Policy", PERMISSIONS_POLICY))
                        .addHeaderWriter(new StaticHeadersWriter("Cross-Origin-Opener-Policy", "same-origin")))
                .addFilterBefore(new LoginRateLimitFilter(attempts, json), UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(new SessionUserFilter(users, organizations), SecurityContextHolderAwareRequestFilter.class);
        return http.build();
    }

    static final String PERMISSIONS_POLICY = "camera=(), microphone=(), geolocation=(), payment=(), usb=(), "
            + "serial=(), bluetooth=(), midi=(), magnetometer=(), gyroscope=(), accelerometer=(), "
            + "display-capture=()";

    private static String perm(Permission p) {
        return p.authority();
    }

    /** BCrypt for stored password hashes (checked only at sign-in, not on every request). */
    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    /**
     * Optional CORS for read-only calls from other origins. The app itself is same-origin and needs none;
     * credentials (cookies) are never allowed cross-origin.
     */
    @Bean
    CorsConfigurationSource corsConfigurationSource(ApiSecurityProperties properties) {
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        List<String> origins = properties.cors().allowedOrigins();
        if (!origins.isEmpty()) {
            CorsConfiguration cors = new CorsConfiguration();
            cors.setAllowedOrigins(origins);
            cors.setAllowedMethods(List.of("GET", "OPTIONS"));
            cors.setAllowedHeaders(List.of("Content-Type"));
            cors.setAllowCredentials(false);
            cors.setMaxAge(3600L);
            source.registerCorsConfiguration("/api/**", cors);
        }
        return source;
    }
}
