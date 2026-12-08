package com.fleetpro.config;

import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import com.fleetpro.settings.TraccarSettingsService;
import com.fleetpro.traccar.TraccarClient;

/**
 * Builds the HTTP client used to talk to Traccar, with connect/read timeouts and
 * HTTP Basic authentication taken from {@link TraccarProperties}.
 */
@Configuration(proxyBeanMethods = false)
public class TraccarClientConfig {

    private static final Logger log = LoggerFactory.getLogger(TraccarClientConfig.class);

    /** Uses the connection chosen by {@link TraccarSettingsService} (Settings page first, then environment). */
    @Bean
    TraccarClient traccarClient(TraccarProperties properties, TraccarSettingsService settings) {
        if (!properties.isConfigured()) {
            log.info("TRACCAR_* environment variables are not set; Traccar can be configured on the Settings page. "
                    + "GPS endpoints return 503 until it is configured.");
        }
        return new TraccarClient(settings::connection);
    }

    /** Applies base URL, timeouts and credentials to a builder. Public so tests can reuse it. */
    public static RestClient.Builder configure(RestClient.Builder builder, TraccarProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .proxy(ProxySelector.getDefault())
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.readTimeout());

        builder = builder
                .requestFactory(requestFactory)
                .defaultHeaders(headers -> headers.setAccept(List.of(MediaType.APPLICATION_JSON)));

        if (properties.isConfigured()) {
            builder = builder
                    .baseUrl(properties.url())
                    .defaultHeaders(headers -> headers.setBasicAuth(
                            properties.email(), properties.password(), StandardCharsets.UTF_8));
        }
        return builder;
    }
}
