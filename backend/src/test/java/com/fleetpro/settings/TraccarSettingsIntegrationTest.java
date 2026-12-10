package com.fleetpro.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import com.fleetpro.support.FakeTraccar;
import com.fleetpro.support.Sessions;

@SpringBootTest(properties = {
        "fleetpro.security.username=settings-admin",
        "fleetpro.security.password=settings-admin-password"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class TraccarSettingsIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private AppSettingRepository settings;

    private FakeTraccar traccar;
    private MockHttpSession admin;

    @BeforeEach
    void setUp() throws Exception {
        traccar = new FakeTraccar();
        admin = Sessions.login(mvc, "settings-admin", "settings-admin-password");
    }

    @AfterEach
    void tearDown() {
        traccar.close();
    }

    private String body(String url, String email, String password) {
        return "{\"url\":\"" + url + "\",\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
    }

    private void saveWorkingSettings() throws Exception {
        mvc.perform(put("/api/settings/traccar").with(csrf()).session(admin).contentType(MediaType.APPLICATION_JSON)
                        .content(body(traccar.url(), FakeTraccar.EMAIL, FakeTraccar.PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("DATABASE"))
                .andExpect(jsonPath("$.passwordSet").value(true))
                .andExpect(content().string(not(containsString(FakeTraccar.PASSWORD))));
    }

    @Test
    void connectionTestReportsSuccessAndFailureWithoutLeakingSecrets() throws Exception {
        mvc.perform(post("/api/settings/traccar/test").with(csrf()).session(admin).contentType(MediaType.APPLICATION_JSON)
                        .content(body(traccar.url(), FakeTraccar.EMAIL, FakeTraccar.PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.deviceCount").value(3));

        mvc.perform(post("/api/settings/traccar/test").with(csrf()).session(admin).contentType(MediaType.APPLICATION_JSON)
                        .content(body(traccar.url(), FakeTraccar.EMAIL, "wrong-password")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("GPS tracking service rejected the configured credentials"))
                .andExpect(content().string(not(containsString("wrong-password"))));

        mvc.perform(post("/api/settings/traccar/test").with(csrf()).session(admin).contentType(MediaType.APPLICATION_JSON)
                        .content(body("ftp://bad.example", FakeTraccar.EMAIL, "x")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void savedPasswordIsEncryptedNeverReturnedAndNotReusableForAnotherUrl() throws Exception {
        saveWorkingSettings();

        String stored = com.fleetpro.tenant.TenantContext.runAs(1L,
                () -> settings.findByKey(TraccarSettingsService.PASSWORD).orElseThrow().getValue());
        assertThat(stored).startsWith("v1:").doesNotContain(FakeTraccar.PASSWORD);

        mvc.perform(get("/api/settings/traccar").session(admin))
                .andExpect(jsonPath("$.url").value(traccar.url()))
                .andExpect(jsonPath("$.passwordSet").value(true))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(content().string(not(containsString(FakeTraccar.PASSWORD))))
                .andExpect(content().string(not(containsString(stored))));

        // Blank password keeps the saved one for the same URL ...
        mvc.perform(post("/api/settings/traccar/test").with(csrf()).session(admin).contentType(MediaType.APPLICATION_JSON)
                        .content(body(traccar.url(), FakeTraccar.EMAIL, "")))
                .andExpect(jsonPath("$.success").value(true));
        // ... but is never sent to a different server.
        mvc.perform(post("/api/settings/traccar/test").with(csrf()).session(admin).contentType(MediaType.APPLICATION_JSON)
                        .content(body("https://attacker.example", FakeTraccar.EMAIL, "")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("required when the URL changes")));
        mvc.perform(put("/api/settings/traccar").with(csrf()).session(admin).contentType(MediaType.APPLICATION_JSON)
                        .content(body("https://attacker.example", FakeTraccar.EMAIL, "")))
                .andExpect(status().isBadRequest());

        mvc.perform(delete("/api/settings/traccar").with(csrf()).session(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("NONE"));
    }

    @Test
    void liveViewMergesRegisteredVehiclesWithTraccarDevices() throws Exception {
        saveWorkingSettings();
        mvc.perform(post("/api/vehicles").with(csrf()).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"registrationNumber\":\"TN 01 AB 1234\",\"name\":\"Truck 1\",\"vehicleType\":\"TRUCK\",\"fuelType\":\"DIESEL\",\"traccarDeviceId\":1}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/vehicles").with(csrf()).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"registrationNumber\":\"TN 99 NO 0000\",\"vehicleType\":\"VAN\",\"fuelType\":\"PETROL\"}"))
                .andExpect(status().isCreated());

        mvc.perform(get("/api/live").session(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("LIVE"))
                .andExpect(jsonPath("$.counts.total").value(4)) // 2 registered + 2 unregistered Traccar devices
                .andExpect(jsonPath("$.counts.moving").value(1))
                .andExpect(jsonPath("$.counts.parked").value(1))
                .andExpect(jsonPath("$.counts.offline").value(1))
                .andExpect(jsonPath("$.counts.noGps").value(1))
                .andExpect(jsonPath("$.vehicles[?(@.registrationNumber == 'TN 01 AB 1234')].status").value("MOVING"))
                .andExpect(jsonPath("$.vehicles[?(@.registrationNumber == 'TN 01 AB 1234')].name").value("Truck 1"))
                .andExpect(jsonPath("$.vehicles[?(@.registrationNumber == 'TN 01 AB 1234')].speedKmh").value(65.0))
                .andExpect(jsonPath("$.vehicles[?(@.registrationNumber == 'TN 99 NO 0000')].status").value("NO_GPS"))
                .andExpect(jsonPath("$.vehicles[*].demo").value(org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is(false))));

        // Devices are offered for linking.
        mvc.perform(get("/api/gps/devices").session(admin)).andExpect(jsonPath("$.length()").value(3));
    }

    @Test
    void demoModeIsClearlyMarkedAndNeverUsedWhenTraccarIsConfigured() throws Exception {
        mvc.perform(put("/api/settings/general").with(csrf()).session(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"demoMode\":true,\"currency\":\"inr\"}"))
                .andExpect(jsonPath("$.demoMode").value(true))
                .andExpect(jsonPath("$.currency").value("INR"));

        mvc.perform(get("/api/live").session(admin))
                .andExpect(jsonPath("$.source").value("DEMO"))
                .andExpect(jsonPath("$.message").value(containsString("not real GPS data")))
                .andExpect(jsonPath("$.counts.total").value(4))
                .andExpect(jsonPath("$.vehicles[*].demo").value(org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is(true))));

        saveWorkingSettings();
        mvc.perform(get("/api/live").session(admin)).andExpect(jsonPath("$.source").value("LIVE"));
    }

    @Test
    void unreachableTraccarDegradesGracefully() throws Exception {
        saveWorkingSettings();
        traccar.close(); // server goes away
        mvc.perform(get("/api/live").session(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value(containsString("unavailable")));
    }

    @Test
    void generalSettingsAreValidated() throws Exception {
        mvc.perform(put("/api/settings/general").with(csrf()).session(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currency\":\"R$\"}"))
                .andExpect(status().isBadRequest());
    }
}
