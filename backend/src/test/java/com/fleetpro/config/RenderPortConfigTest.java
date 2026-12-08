package com.fleetpro.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.FileSystemResource;

/**
 * Render injects the listening port as {@code PORT}. Reads the production
 * {@code src/main/resources/application.yml} directly, because the test classpath
 * replaces it with the test configuration.
 */
class RenderPortConfigTest {

    private static StandardEnvironment environmentWith(Map<String, Object> variables) throws IOException {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("variables", variables));
        new YamlPropertySourceLoader()
                .load("application.yml", new FileSystemResource("src/main/resources/application.yml"))
                .forEach(env.getPropertySources()::addLast);
        return env;
    }

    @Test
    void serverPortComesFromPortVariable() throws IOException {
        assertThat(environmentWith(Map.of("PORT", "10000")).getProperty("server.port")).isEqualTo("10000");
    }

    @Test
    void serverPortDefaultsTo8080() throws IOException {
        assertThat(environmentWith(Map.of()).getProperty("server.port")).isEqualTo("8080");
    }

    @Test
    void proxyHeadersAreHonouredForRenderTls() throws IOException {
        assertThat(environmentWith(Map.of()).getProperty("server.forward-headers-strategy")).isEqualTo("native");
    }
}
