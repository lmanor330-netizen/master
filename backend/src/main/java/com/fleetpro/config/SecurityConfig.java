package com.fleetpro.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

/**
 * Stateless HTTP Basic security.
 *
 * <ul>
 *   <li>{@code GET /api/health} is public.</li>
 *   <li>Every other {@code /api/**} endpoint requires the credentials configured in
 *       {@code FLEETPRO_API_USERNAME} / {@code FLEETPRO_API_PASSWORD}.</li>
 *   <li>Anything else is denied.</li>
 * </ul>
 * If no API credentials are configured, no user exists and protected endpoints always return 401.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ApiSecurityProperties.class)
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);
    private static final int MIN_RECOMMENDED_PASSWORD_LENGTH = 12;

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/api/health").permitAll()
                        .requestMatchers(HttpMethod.OPTIONS, "/api/**").permitAll()
                        .requestMatchers("/error").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().denyAll())
                .httpBasic(Customizer.withDefaults())
                .cors(Customizer.withDefaults())
                // Stateless API authenticated per request with a header, no cookies: CSRF does not apply.
                .csrf(csrf -> csrf.disable())
                .formLogin(form -> form.disable())
                .logout(logout -> logout.disable())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        return http.build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    UserDetailsService userDetailsService(ApiSecurityProperties properties, PasswordEncoder encoder) {
        ApiSecurityProperties.Security security = properties.security();
        if (!security.isConfigured()) {
            log.warn("FLEETPRO_API_USERNAME / FLEETPRO_API_PASSWORD are not set; "
                    + "all protected API endpoints will reject requests.");
            return new InMemoryUserDetailsManager();
        }
        if (security.password().length() < MIN_RECOMMENDED_PASSWORD_LENGTH) {
            log.warn("FLEETPRO_API_PASSWORD is shorter than {} characters; use a longer secret.",
                    MIN_RECOMMENDED_PASSWORD_LENGTH);
        }
        return new InMemoryUserDetailsManager(User.withUsername(security.username())
                .password(encoder.encode(security.password()))
                .roles("API")
                .build());
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(ApiSecurityProperties properties) {
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        List<String> origins = properties.cors().allowedOrigins();
        if (!origins.isEmpty()) {
            CorsConfiguration cors = new CorsConfiguration();
            cors.setAllowedOrigins(origins);
            cors.setAllowedMethods(List.of("GET", "OPTIONS"));
            cors.setAllowedHeaders(List.of("Authorization", "Content-Type"));
            cors.setMaxAge(3600L);
            source.registerCorsConfiguration("/api/**", cors);
        }
        return source;
    }
}
