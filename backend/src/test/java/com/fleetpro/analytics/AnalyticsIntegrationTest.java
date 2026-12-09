package com.fleetpro.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import com.fleetpro.auth.AppUser;
import com.fleetpro.auth.AppUserRepository;
import com.fleetpro.auth.Role;
import com.fleetpro.support.Sessions;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Analytics endpoints, list sorting and appearance settings against real stored records. */
@SpringBootTest(properties = {
        "fleetpro.security.username=analytics-admin",
        "fleetpro.security.password=analytics-admin-password"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class AnalyticsIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private AppUserRepository users;

    @Autowired
    private PasswordEncoder encoder;

    private MockHttpSession admin;

    @BeforeEach
    void signIn() throws Exception {
        admin = Sessions.login(mvc, "analytics-admin", "analytics-admin-password");
    }

    private long create(String path, String body) throws Exception {
        String response = mvc.perform(post(path).with(csrf()).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content(body)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).get("id").asLong();
    }

    private JsonNode getJson(String path) throws Exception {
        return json.readTree(mvc.perform(get(path).session(admin)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString());
    }

    @Test
    void emptyFleetReportsZeroesNotSampleData() throws Exception {
        JsonNode trends = getJson("/api/analytics/trends?months=6");
        assertThat(trends.get("months")).hasSize(6);
        JsonNode last = trends.get("months").get(5);
        assertThat(last.get("month").asString()).isEqualTo(YearMonth.now().toString());
        assertThat(last.get("partial").asBoolean()).isTrue();
        assertThat(last.get("trips").asInt()).isZero();
        assertThat(last.get("totalCost").decimalValue()).isZero();

        JsonNode summary = getJson("/api/analytics/summary");
        assertThat(summary.at("/vehicles/total").asLong()).isZero();
        assertThat(getJson("/api/analytics/alerts")).isEmpty();
        assertThat(getJson("/api/analytics/activity")).isEmpty();
        // Bounds are clamped.
        assertThat(getJson("/api/analytics/trends?months=99").get("months")).hasSize(AnalyticsService.MAX_MONTHS);
    }

    @Test
    void trendsSummaryAlertsAndActivityReflectStoredRecords() throws Exception {
        LocalDate today = LocalDate.now();
        long driver = create("/api/drivers", "{\"name\":\"Ravi\",\"licenceNumber\":\"AN-1\",\"status\":\"ACTIVE\","
                + "\"licenceExpiry\":\"" + today.minusDays(1) + "\"}");
        create("/api/drivers", "{\"name\":\"Mani\",\"licenceNumber\":\"AN-2\",\"status\":\"ON_LEAVE\","
                + "\"licenceExpiry\":\"" + today.plusDays(10) + "\"}");
        long truck = create("/api/vehicles", "{\"registrationNumber\":\"TN 01 AN 0001\",\"vehicleType\":\"TRUCK\","
                + "\"fuelType\":\"DIESEL\",\"traccarDeviceId\":7,\"driverId\":" + driver + ",\"odometerKm\":1000}");
        create("/api/vehicles", "{\"registrationNumber\":\"TN 01 AN 0002\",\"vehicleType\":\"VAN\","
                + "\"fuelType\":\"PETROL\",\"status\":\"IN_MAINTENANCE\"}");

        OffsetDateTime start = today.atStartOfDay(ZoneId.systemDefault()).toOffsetDateTime();
        create("/api/trips", "{\"vehicleId\":" + truck + ",\"source\":\"Chennai\",\"destination\":\"Madurai\","
                + "\"status\":\"COMPLETED\",\"actualStart\":\"" + start + "\",\"actualEnd\":\"" + OffsetDateTime.now()
                + "\",\"distanceKm\":460}");
        create("/api/trips", "{\"vehicleId\":" + truck + ",\"source\":\"Madurai\",\"destination\":\"Salem\","
                + "\"status\":\"PLANNED\"}");
        create("/api/fuel", "{\"vehicleId\":" + truck + ",\"fuelDate\":\"" + today
                + "\",\"odometerKm\":1460,\"litres\":100,\"totalCost\":9000}");
        create("/api/expenses", "{\"vehicleId\":" + truck + ",\"category\":\"TOLL\",\"expenseDate\":\"" + today
                + "\",\"amount\":450}");
        create("/api/maintenance", "{\"vehicleId\":" + truck + ",\"serviceType\":\"OIL_CHANGE\",\"status\":\"SCHEDULED\","
                + "\"scheduledDate\":\"" + today.minusDays(2) + "\"}");

        JsonNode month = getJson("/api/analytics/trends?months=3").get("months").get(2);
        assertThat(month.get("trips").asInt()).isEqualTo(2);
        assertThat(month.get("completedTrips").asInt()).isEqualTo(1);
        assertThat(month.get("distanceKm").decimalValue()).isEqualByComparingTo("460");
        assertThat(month.get("fuelLitres").decimalValue()).isEqualByComparingTo("100");
        assertThat(month.get("fuelCost").decimalValue()).isEqualByComparingTo("9000");
        assertThat(month.at("/expensesByCategory/TOLL").decimalValue()).isEqualByComparingTo("450");
        assertThat(month.get("totalCost").decimalValue()).isEqualByComparingTo("9450");

        JsonNode summary = getJson("/api/analytics/summary");
        assertThat(summary.at("/vehicles/total").asLong()).isEqualTo(2);
        assertThat(summary.at("/vehicles/inMaintenance").asLong()).isEqualTo(1);
        assertThat(summary.at("/vehicles/gpsLinked").asLong()).isEqualTo(1);
        assertThat(summary.at("/drivers/assigned").asLong()).isEqualTo(1);
        assertThat(summary.at("/drivers/onLeave").asLong()).isEqualTo(1);
        assertThat(summary.at("/drivers/licenceExpired").asLong()).isEqualTo(1);
        assertThat(summary.at("/drivers/licenceExpiringSoon").asLong()).isEqualTo(1);
        assertThat(summary.at("/trips/planned").asLong()).isEqualTo(1);
        assertThat(summary.at("/trips/completed").asLong()).isEqualTo(1);
        assertThat(summary.at("/maintenance/overdue").asLong()).isEqualTo(1);

        JsonNode alerts = getJson("/api/analytics/alerts");
        assertThat(alerts).hasSize(3);
        assertThat(alerts.get(0).get("severity").asString()).isEqualTo("CRITICAL");
        assertThat(alerts.toString()).contains("Overdue service: TN 01 AN 0001", "Licence expired: Ravi",
                "Licence expiring: Mani", "#/maintenance", "#/drivers");

        JsonNode activity = getJson("/api/analytics/activity?limit=4");
        assertThat(activity).hasSize(4);
        assertThat(activity.get(0).get("type").asString()).isEqualTo("MAINTENANCE"); // most recent first
    }

    @Test
    void listsCanBeSortedByWhitelistedFields() throws Exception {
        for (String reg : new String[] {"TN 02 B", "TN 01 A", "TN 03 C"}) {
            create("/api/vehicles", "{\"registrationNumber\":\"" + reg + "\",\"vehicleType\":\"TRUCK\",\"fuelType\":\"DIESEL\"}");
        }
        JsonNode desc = getJson("/api/vehicles?sort=registrationNumber,desc");
        assertThat(desc.at("/items/0/registrationNumber").asString()).isEqualTo("TN 03 C");
        JsonNode asc = getJson("/api/vehicles?sort=registrationNumber");
        assertThat(asc.at("/items/0/registrationNumber").asString()).isEqualTo("TN 01 A");
        getJson("/api/trips?sort=vehicle,asc");
        getJson("/api/fuel?sort=cost,desc");
        getJson("/api/expenses?sort=amount,asc");
        getJson("/api/maintenance?sort=scheduledDate,desc");
        getJson("/api/drivers?sort=licenceExpiry,asc");

        mvc.perform(get("/api/vehicles?sort=passwordHash").session(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("Cannot sort by")));
        mvc.perform(get("/api/vehicles?sort=name,sideways").session(admin)).andExpect(status().isBadRequest());
    }

    @Test
    void appearanceSettingsAreValidatedAndVisibleToEveryUser() throws Exception {
        mvc.perform(put("/api/settings/general").with(csrf()).session(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"companyName\":\"  Acme Logistics \",\"accentColor\":\"#0f766e\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.companyName").value("Acme Logistics"))
                .andExpect(jsonPath("$.accentColor").value("#0F766E"))
                .andExpect(jsonPath("$.currency").value("INR"));
        mvc.perform(put("/api/settings/general").with(csrf()).session(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accentColor\":\"red; background:url(x)\"}"))
                .andExpect(status().isBadRequest());

        users.save(new AppUser("brand-viewer", "Viewer", encoder.encode("brand-viewer-pass"), Role.VIEWER));
        MockHttpSession viewer = Sessions.login(mvc, "brand-viewer", "brand-viewer-pass");
        mvc.perform(get("/api/config").session(viewer))
                .andExpect(jsonPath("$.companyName").value("Acme Logistics"))
                .andExpect(jsonPath("$.accentColor").value("#0F766E"));
        mvc.perform(get("/api/analytics/summary").session(viewer)).andExpect(status().isOk());
        mvc.perform(put("/api/settings/general").with(csrf()).session(viewer).contentType(MediaType.APPLICATION_JSON)
                .content("{\"accentColor\":\"#000000\"}")).andExpect(status().isForbidden());
    }
}
