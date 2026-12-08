package com.fleetpro.config;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/**
 * Credentials API clients must present, and browser origins allowed by CORS.
 * Bound from {@code FLEETPRO_API_USERNAME}, {@code FLEETPRO_API_PASSWORD} and
 * {@code FLEETPRO_CORS_ALLOWED_ORIGINS}.
 */
@ConfigurationProperties(prefix = "fleetpro")
public record ApiSecurityProperties(Security security, Cors cors) {

    public ApiSecurityProperties {
        security = (security == null) ? new Security(null, null) : security;
        cors = (cors == null) ? new Cors(List.of()) : cors;
    }

    public record Security(String username, String password) {

        public boolean isConfigured() {
            return StringUtils.hasText(username) && StringUtils.hasText(password);
        }

        @Override
        public String toString() {
            return "Security[username=" + (StringUtils.hasText(username) ? "<set>" : "<unset>")
                    + ", password=" + (StringUtils.hasText(password) ? "<set>" : "<unset>") + "]";
        }
    }

    public record Cors(List<String> allowedOrigins) {

        public Cors {
            allowedOrigins = (allowedOrigins == null)
                    ? List.of()
                    : allowedOrigins.stream().filter(StringUtils::hasText).map(String::trim).toList();
        }
    }
}
