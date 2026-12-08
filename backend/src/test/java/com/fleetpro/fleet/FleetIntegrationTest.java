package com.fleetpro.fleet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.fleetpro.support.Sessions;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** End-to-end API behaviour of the fleet records, reports and dashboard, signed in as an administrator. */
@SpringBootTest(properties = {
        "fleetpro.security.username=fleet-admin",
        "fleetpro.security.password=fleet-admin-password"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class FleetIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    private MockHttpSession session;

    @BeforeEach
    void signIn() throws Exception {
        session = Sessions.login(mvc, "fleet-admin", "fleet-admin-password");
    }

    private ResultActions send(String method, String path, String body) throws Exception {
        var request = switch (method) {
            case "POST" -> post(path);
            case "PUT" -> put(path);
            case "DELETE" -> delete(path);
            default -> get(path);
        };
        if (!method.equals("GET")) {
            request = request.with(csrf());
        }
        if (body != null) {
            request = request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(request.session(session));
    }

    private long create(String path, String body) throws Exception {
        String response = send("POST", path, body).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString();
        return json.readTree(response).get("id").asLong();
    }

    private JsonNode getJson(String path) throws Exception {
        return json.readTree(send("GET", path, null).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private long vehicle(String registration, Long deviceId) throws Exception {
        return create("/api/vehicles", "{\"registrationNumber\":\"" + registration + "\",\"vehicleType\":\"TRUCK\","
                + "\"fuelType\":\"DIESEL\",\"odometerKm\":1000" + (deviceId == null ? "" : ",\"traccarDeviceId\":" + deviceId) + "}");
    }

    private long driver(String name, String licence) throws Exception {
        return create("/api/drivers", "{\"name\":\"" + name + "\",\"licenceNumber\":\"" + licence + "\",\"phone\":\"+91 98765 43210\"}");
    }

    @Test
    void vehicleLifecycleSearchAndValidation() throws Exception {
        long id = vehicle("tn 01  ab 1234", null);
        vehicle("TN 72 CD 5678", 2L);

        send("GET", "/api/vehicles/" + id, null)
                .andExpect(jsonPath("$.registrationNumber").value("TN 01 AB 1234")) // normalised
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        send("GET", "/api/vehicles?q=5678", null).andExpect(jsonPath("$.items", hasSize(1))).andExpect(jsonPath("$.total").value(1));
        send("GET", "/api/vehicles?hasGps=true", null).andExpect(jsonPath("$.items[0].traccarDeviceId").value(2));
        send("GET", "/api/vehicles?status=INACTIVE", null).andExpect(jsonPath("$.total").value(0));

        send("POST", "/api/vehicles", "{\"registrationNumber\":\"TN 01 AB 1234\",\"vehicleType\":\"TRUCK\",\"fuelType\":\"DIESEL\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(containsString("already exists")));
        send("POST", "/api/vehicles", "{\"registrationNumber\":\"TN 03 XX 0001\",\"vehicleType\":\"TRUCK\",\"fuelType\":\"DIESEL\",\"traccarDeviceId\":2}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(containsString("already linked")));
        send("POST", "/api/vehicles", "{\"registrationNumber\":\"\",\"vehicleType\":\"SPACESHIP\"}")
                .andExpect(status().isBadRequest());
        send("POST", "/api/vehicles", "{\"registrationNumber\":\"\",\"vehicleType\":\"TRUCK\",\"fuelType\":\"DIESEL\",\"manufactureYear\":1800}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("manufactureYear")))
                .andExpect(jsonPath("$.message").value(containsString("registrationNumber")));

        send("PUT", "/api/vehicles/" + id, "{\"registrationNumber\":\"TN 01 AB 1234\",\"vehicleType\":\"TANKER\",\"fuelType\":\"CNG\",\"status\":\"INACTIVE\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.vehicleType").value("TANKER"));
        send("DELETE", "/api/vehicles/" + id, null).andExpect(status().isNoContent());
        send("GET", "/api/vehicles/" + id, null).andExpect(status().isNotFound());
    }

    @Test
    void driversAreAssignedToOneVehicleAtATime() throws Exception {
        long truck1 = vehicle("TN 10 AA 0001", null);
        long truck2 = vehicle("TN 10 AA 0002", null);
        long ravi = driver("Ravi Kumar", "tn-01 2020 0001");
        long arun = driver("Arun", "TN-01 2020 0002");

        send("POST", "/api/drivers", "{\"name\":\"Copy\",\"licenceNumber\":\"TN-01 2020 0001\"}").andExpect(status().isConflict());

        send("PUT", "/api/drivers/" + ravi, "{\"name\":\"Ravi Kumar\",\"licenceNumber\":\"TN-01 2020 0001\",\"vehicleId\":" + truck1 + "}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.vehicle.id").value(truck1));
        send("GET", "/api/vehicles/" + truck1, null).andExpect(jsonPath("$.driver.name").value("Ravi Kumar"));

        // Another driver cannot take an occupied vehicle, from either side.
        send("PUT", "/api/drivers/" + arun, "{\"name\":\"Arun\",\"licenceNumber\":\"TN-01 2020 0002\",\"vehicleId\":" + truck1 + "}")
                .andExpect(status().isConflict());
        send("PUT", "/api/vehicles/" + truck2, "{\"registrationNumber\":\"TN 10 AA 0002\",\"vehicleType\":\"TRUCK\",\"fuelType\":\"DIESEL\",\"driverId\":" + ravi + "}")
                .andExpect(status().isConflict());

        // Moving Ravi to truck 2 frees truck 1.
        send("PUT", "/api/drivers/" + ravi, "{\"name\":\"Ravi Kumar\",\"licenceNumber\":\"TN-01 2020 0001\",\"vehicleId\":" + truck2 + "}")
                .andExpect(status().isOk());
        send("GET", "/api/vehicles/" + truck1, null).andExpect(jsonPath("$.driver").doesNotExist());

        // Deleting a driver unassigns them.
        send("DELETE", "/api/drivers/" + ravi, null).andExpect(status().isNoContent());
        send("GET", "/api/vehicles/" + truck2, null).andExpect(jsonPath("$.driver").doesNotExist());
    }

    @Test
    void tripsComputeDistanceAndAdvanceOdometer() throws Exception {
        long truck = vehicle("TN 20 BB 0001", null);
        long trip = create("/api/trips", "{\"vehicleId\":" + truck + ",\"source\":\"Chennai\",\"destination\":\"Madurai\","
                + "\"status\":\"COMPLETED\",\"startOdometerKm\":1000,\"endOdometerKm\":1462.5,\"revenue\":25000}");
        send("GET", "/api/trips/" + trip, null)
                .andExpect(jsonPath("$.distanceKm").value(462.5))
                .andExpect(jsonPath("$.actualStart").exists())
                .andExpect(jsonPath("$.actualEnd").exists());
        send("GET", "/api/vehicles/" + truck, null).andExpect(jsonPath("$.odometerKm").value(1462.5));

        send("POST", "/api/trips", "{\"vehicleId\":" + truck + ",\"source\":\"A\",\"destination\":\"B\",\"startOdometerKm\":500,\"endOdometerKm\":400}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(containsString("End odometer")));
        send("POST", "/api/trips", "{\"vehicleId\":999999,\"source\":\"A\",\"destination\":\"B\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Selected vehicle does not exist"));
        send("GET", "/api/trips?q=madurai&status=COMPLETED", null).andExpect(jsonPath("$.total").value(1));

        // A vehicle with history cannot be deleted.
        send("DELETE", "/api/vehicles/" + truck, null)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(containsString("1 trip(s)")));
    }

    @Test
    void fuelMileageUsesThePreviousFillUp() throws Exception {
        long truck = vehicle("TN 30 CC 0001", null);
        String today = LocalDate.now().toString();
        create("/api/fuel", "{\"vehicleId\":" + truck + ",\"fuelDate\":\"" + today + "\",\"litres\":100,\"totalCost\":9000,\"odometerKm\":10000}");
        long second = create("/api/fuel", "{\"vehicleId\":" + truck + ",\"fuelDate\":\"" + today + "\",\"litres\":80,\"totalCost\":7280,\"odometerKm\":10400}");

        send("GET", "/api/fuel/" + second, null)
                .andExpect(jsonPath("$.distanceKm").value(400.0))
                .andExpect(jsonPath("$.mileageKmPerLitre").value(5.0))
                .andExpect(jsonPath("$.pricePerLitre").value(91.0));
        send("GET", "/api/vehicles/" + truck, null).andExpect(jsonPath("$.odometerKm").value(10400.0));
        send("POST", "/api/fuel", "{\"vehicleId\":" + truck + ",\"fuelDate\":\"" + today + "\",\"litres\":0,\"totalCost\":1,\"odometerKm\":1}")
                .andExpect(status().isBadRequest());
    }

    @Test
    void expensesAreCategorisedAndFiltered() throws Exception {
        long truck = vehicle("TN 40 DD 0001", null);
        String today = LocalDate.now().toString();
        create("/api/expenses", "{\"vehicleId\":" + truck + ",\"expenseDate\":\"" + today + "\",\"category\":\"TOLL\",\"amount\":450,\"description\":\"NH44\"}");
        create("/api/expenses", "{\"vehicleId\":" + truck + ",\"expenseDate\":\"" + today + "\",\"category\":\"INSURANCE\",\"amount\":32000}");

        send("GET", "/api/expenses?category=TOLL", null).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].description").value("NH44"));
        send("GET", "/api/expenses?from=2000-01-01&to=2000-12-31", null).andExpect(jsonPath("$.total").value(0));
        send("POST", "/api/expenses", "{\"vehicleId\":" + truck + ",\"expenseDate\":\"" + today + "\",\"category\":\"BRIBE\",\"amount\":1}")
                .andExpect(status().isBadRequest());
    }

    @Test
    void maintenanceUpcomingIncludesOverdueAndDueByDistance() throws Exception {
        long truck1 = vehicle("TN 50 EE 0001", null);
        long truck2 = vehicle("TN 50 EE 0002", null);
        LocalDate today = LocalDate.now();
        create("/api/maintenance", "{\"vehicleId\":" + truck1 + ",\"serviceType\":\"OIL_CHANGE\",\"status\":\"SCHEDULED\",\"scheduledDate\":\""
                + today.minusDays(3) + "\"}");
        // Completed service whose next service is due within 1,000 km of the current odometer (1000 km).
        create("/api/maintenance", "{\"vehicleId\":" + truck2 + ",\"serviceType\":\"GENERAL_SERVICE\",\"status\":\"COMPLETED\","
                + "\"completedDate\":\"" + today.minusDays(60) + "\",\"odometerKm\":900,\"cost\":5600,\"nextServiceOdometer\":1800}");

        JsonNode upcoming = getJson("/api/maintenance/upcoming?days=30");
        assertThat(upcoming).hasSize(2);
        assertThat(upcoming.get(0).get("overdue").asBoolean()).isTrue();
        assertThat(upcoming.get(0).get("source").asString()).isEqualTo("SCHEDULED");
        assertThat(upcoming.get(1).get("source").asString()).isEqualTo("NEXT_SERVICE");

        send("POST", "/api/maintenance", "{\"vehicleId\":" + truck1 + ",\"serviceType\":\"TYRES\",\"status\":\"SCHEDULED\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(containsString("Scheduled date")));
        send("GET", "/api/maintenance?status=COMPLETED", null).andExpect(jsonPath("$.items[0].cost").value(5600.0));
    }

    @Test
    void reportsAggregateAndExportSafeCsv() throws Exception {
        long truck = vehicle("TN 60 FF 0001", null);
        LocalDate today = LocalDate.now();
        OffsetDateTime start = today.atTime(8, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime();
        create("/api/trips", "{\"vehicleId\":" + truck + ",\"source\":\"=cmd|' /C calc'!A0\",\"destination\":\"Trichy\","
                + "\"status\":\"COMPLETED\",\"actualStart\":\"" + start + "\",\"actualEnd\":\"" + start.plusHours(5) + "\","
                + "\"distanceKm\":320,\"revenue\":18000}");
        create("/api/fuel", "{\"vehicleId\":" + truck + ",\"fuelDate\":\"" + today + "\",\"litres\":60,\"totalCost\":5400,\"odometerKm\":2000}");
        create("/api/expenses", "{\"vehicleId\":" + truck + ",\"expenseDate\":\"" + today + "\",\"category\":\"TOLL\",\"amount\":600}");

        String range = "from=" + today + "&to=" + today;
        send("GET", "/api/reports/utilization?" + range, null)
                .andExpect(jsonPath("$.rows[0].trips").value(1))
                .andExpect(jsonPath("$.rows[0].distanceKm").value(320.0))
                .andExpect(jsonPath("$.rows[0].activeDays").value(1))
                .andExpect(jsonPath("$.rows[0].utilizationPercent").value(100.0))
                .andExpect(jsonPath("$.rows[0].totalCost").value(6000.0))
                .andExpect(jsonPath("$.rows[0].costPerKm").value(18.75));
        send("GET", "/api/reports/trips?" + range, null)
                .andExpect(jsonPath("$.trips", hasSize(1))).andExpect(jsonPath("$.totalRevenue").value(18000.0));
        send("GET", "/api/reports/fuel-expenses?" + range, null)
                .andExpect(jsonPath("$.totals.fuelCost").value(5400.0))
                .andExpect(jsonPath("$.expensesByCategory.TOLL").value(600.0));

        send("GET", "/api/reports/trips.csv?" + range, null)
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("text/csv")))
                .andExpect(header().string("Content-Disposition", containsString("attachment; filename=\"fleetpro-trips-")))
                .andExpect(content().string(containsString("'=cmd|' /C calc'!A0")))
                .andExpect(content().string(containsString("TN 60 FF 0001")));
        send("GET", "/api/reports/utilization.csv?" + range, null).andExpect(content().string(containsString("TOTAL")));
        send("GET", "/api/reports/fuel-expenses.csv?" + range, null).andExpect(content().string(containsString("Expense category")));

        send("GET", "/api/reports/utilization?from=2026-02-01&to=2026-01-01", null).andExpect(status().isBadRequest());
        send("GET", "/api/reports/utilization?from=2020-01-01&to=2026-01-01", null).andExpect(status().isBadRequest());
    }

    @Test
    void dashboardSummaryAndConfig() throws Exception {
        long truck = vehicle("TN 70 GG 0001", null);
        driver("Active Driver", "TN-70-0001");
        create("/api/trips", "{\"vehicleId\":" + truck + ",\"source\":\"A\",\"destination\":\"B\",\"status\":\"IN_PROGRESS\"}");

        send("GET", "/api/dashboard/summary", null)
                .andExpect(jsonPath("$.registeredVehicles").value(1))
                .andExpect(jsonPath("$.activeDrivers").value(1))
                .andExpect(jsonPath("$.tripsInProgress").value(1));
        send("GET", "/api/config", null)
                .andExpect(jsonPath("$.currency").value("INR"))
                .andExpect(jsonPath("$.demoMode").value(false))
                .andExpect(jsonPath("$.traccarConfigured").value(false));
    }

    @Test
    void listsArePagedAndBounded() throws Exception {
        for (int i = 0; i < 3; i++) {
            vehicle("TN 80 PG 000" + i, null);
        }
        send("GET", "/api/vehicles?size=2&page=1", null)
                .andExpect(jsonPath("$.items", hasSize(1))).andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.page").value(1)).andExpect(jsonPath("$.size").value(2));
        send("GET", "/api/vehicles?size=100000", null).andExpect(jsonPath("$.size").value(200));
    }
}
