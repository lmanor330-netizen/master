package com.fleetpro.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

class DatabaseUrlEnvironmentPostProcessorTest {

    @Test
    void convertsRenderStyleUrl() {
        Map<String, Object> props = DatabaseUrlEnvironmentPostProcessor.convert(
                "postgresql://fleet_user:p%40ss+word@dpg-abc123-a.oregon-postgres.render.com:5432/fleetpro?sslmode=require");
        assertThat(props).containsEntry("spring.datasource.url",
                        "jdbc:postgresql://dpg-abc123-a.oregon-postgres.render.com:5432/fleetpro?sslmode=require")
                .containsEntry("spring.datasource.username", "fleet_user")
                .containsEntry("spring.datasource.password", "p@ss+word");
    }

    @Test
    void internalUrlWithoutPort() {
        Map<String, Object> props = DatabaseUrlEnvironmentPostProcessor.convert("postgres://u:pw@dpg-abc123-a/fleetpro");
        assertThat(props).containsEntry("spring.datasource.url", "jdbc:postgresql://dpg-abc123-a/fleetpro");
    }

    @Test
    void rejectsOtherSchemesWithoutEchoingTheUrl() {
        assertThatThrownBy(() -> DatabaseUrlEnvironmentPostProcessor.convert("mysql://u:secret@h/db"))
                .hasMessageNotContaining("secret");
    }

    @Test
    void explicitDatasourceUrlWins() {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("t", Map.of(
                "spring.datasource.url", "jdbc:postgresql://explicit/db", "DATABASE_URL", "postgresql://u:p@other/db")));
        new DatabaseUrlEnvironmentPostProcessor().postProcessEnvironment(env, null);
        assertThat(env.getProperty("spring.datasource.url")).isEqualTo("jdbc:postgresql://explicit/db");
    }

    @Test
    void appliesDatabaseUrlWhenNoExplicitUrl() {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("t", Map.of("DATABASE_URL", "postgresql://u:p@db:5432/fleet")));
        new DatabaseUrlEnvironmentPostProcessor().postProcessEnvironment(env, null);
        assertThat(env.getProperty("spring.datasource.url")).isEqualTo("jdbc:postgresql://db:5432/fleet");
        assertThat(env.getProperty("spring.datasource.password")).isEqualTo("p");
    }
}
