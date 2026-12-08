package com.fleetpro;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

import com.fleetpro.support.Sessions;

/**
 * Starts the full application (database migrations included) WITHOUT Traccar settings, verifying
 * it boots safely and reports the missing integration instead of failing.
 */
@SpringBootTest(properties = {
        "fleetpro.security.username=it-user",
        "fleetpro.security.password=it-password-1234"
})
@AutoConfigureMockMvc
class FleetProApplicationTests {

    @Autowired
    private MockMvc mvc;

    @Test
    void healthReportsTraccarNotConfigured() throws Exception {
        mvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.traccarConfigured").value(false));
    }

    @Test
    void gpsEndpointsReturn503WhenTraccarNotConfigured() throws Exception {
        MockHttpSession session = Sessions.login(mvc, "it-user", "it-password-1234");
        mvc.perform(get("/api/gps/devices").session(session)).andExpect(status().isServiceUnavailable());
        mvc.perform(get("/api/gps/positions").session(session)).andExpect(status().isServiceUnavailable());
    }

    @Test
    void liveViewExplainsMissingTraccar() throws Exception {
        MockHttpSession session = Sessions.login(mvc, "it-user", "it-password-1234");
        mvc.perform(get("/api/live").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.refreshSeconds").value(15));
    }

    @Test
    void gpsEndpointsStillRequireAuthentication() throws Exception {
        mvc.perform(get("/api/gps/positions")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/live")).andExpect(status().isUnauthorized());
    }
}
