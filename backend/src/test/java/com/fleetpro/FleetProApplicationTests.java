package com.fleetpro;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Starts the full application with API credentials but WITHOUT Traccar settings, verifying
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
        mvc.perform(get("/api/vehicles").with(httpBasic("it-user", "it-password-1234")))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(get("/api/positions").with(httpBasic("it-user", "it-password-1234")))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void gpsEndpointsStillRequireAuthentication() throws Exception {
        mvc.perform(get("/api/positions")).andExpect(status().isUnauthorized());
    }
}
