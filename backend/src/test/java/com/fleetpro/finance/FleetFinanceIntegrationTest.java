package com.fleetpro.finance;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.fleetpro.support.Sessions;

import tools.jackson.databind.ObjectMapper;

/** Trip money, profitability without double counting, documents with stored files, vehicle archive. */
@SpringBootTest(properties = {
        "fleetpro.security.username=finance-admin",
        "fleetpro.security.password=finance-admin-password"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class FleetFinanceIntegrationTest {

    private static final byte[] PDF = "%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PNG = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13};

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    private MockHttpSession session;
    private final String today = LocalDate.now().toString();

    @BeforeEach
    void signIn() throws Exception {
        session = Sessions.login(mvc, "finance-admin", "finance-admin-password");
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

    private long id(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString()).get("id").asLong();
    }

    private long vehicle(String reg) throws Exception {
        return id(send("POST", "/api/vehicles", "{\"registrationNumber\":\"" + reg + "\",\"vehicleType\":\"TRUCK\","
                + "\"fuelType\":\"DIESEL\",\"odometerKm\":1000}").andExpect(status().isCreated()));
    }

    @Test
    void tripLifecycleAndProfitUseExactDecimalArithmetic() throws Exception {
        long truck = vehicle("TN 40 FN 0001");
        long trip = id(send("POST", "/api/trips", "{\"vehicleId\":" + truck + ",\"source\":\"Chennai\","
                + "\"destination\":\"Madurai\",\"revenue\":45000.10,\"finance\":{\"customerName\":\"Sri Textiles\","
                + "\"tollCost\":1250.55,\"driverAllowance\":1500,\"loadingCost\":600.20,\"advancePaid\":5000,"
                + "\"amountReceived\":20000}}").andExpect(status().isCreated()));

        send("POST", "/api/trips/" + trip + "/complete", "{}").andExpect(status().isOk()); // planned → completed allowed
        send("POST", "/api/trips/" + trip + "/start", "{}").andExpect(status().isConflict());
        send("POST", "/api/trips/" + trip + "/cancel", null).andExpect(status().isConflict());

        // A fuel bill linked to the trip is a cost of the trip; the advance is not an extra cost.
        send("POST", "/api/fuel", "{\"vehicleId\":" + truck + ",\"fuelDate\":\"" + today + "\",\"litres\":100,"
                + "\"totalCost\":9150.75,\"odometerKm\":1460,\"tripId\":" + trip + "}").andExpect(status().isCreated())
                .andExpect(jsonPath("$.pricePerLitre").value(91.51));
        send("GET", "/api/trips/" + trip, null)
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.finance.customerName").value("Sri Textiles"))
                .andExpect(jsonPath("$.profit.tripCosts").value(3350.75))
                .andExpect(jsonPath("$.profit.linkedFuel").value(9150.75))
                .andExpect(jsonPath("$.profit.totalCost").value(12501.50))
                .andExpect(jsonPath("$.profit.netProfit").value(32498.60))
                .andExpect(jsonPath("$.profit.outstanding").value(25000.10));

        // A trip in progress is started once, then completed with odometer distance.
        long trip2 = id(send("POST", "/api/trips", "{\"vehicleId\":" + truck + ",\"source\":\"Madurai\","
                + "\"destination\":\"Trichy\"}").andExpect(status().isCreated()));
        send("POST", "/api/trips/" + trip2 + "/start", "{\"startOdometerKm\":1460}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"));
        send("POST", "/api/trips/" + trip2 + "/complete", "{\"endOdometerKm\":1600}").andExpect(status().isOk())
                .andExpect(jsonPath("$.distanceKm").value(140))
                .andExpect(jsonPath("$.finance.distanceSource").value("ODOMETER"));
        // Trip linked to another vehicle is refused.
        long other = vehicle("TN 40 FN 0002");
        send("POST", "/api/expenses", "{\"vehicleId\":" + other + ",\"expenseDate\":\"" + today
                + "\",\"category\":\"TOLL\",\"amount\":10,\"tripId\":" + trip + "}").andExpect(status().isBadRequest());
    }

    @Test
    void profitabilityCountsEachCostOnce() throws Exception {
        long truck = vehicle("TN 41 PR 0001");
        long trip = id(send("POST", "/api/trips", "{\"vehicleId\":" + truck + ",\"source\":\"A\",\"destination\":\"B\","
                + "\"status\":\"COMPLETED\",\"distanceKm\":200,\"revenue\":30000,\"finance\":{\"tollCost\":1000}}")
                .andExpect(status().isCreated()));
        send("POST", "/api/fuel", "{\"vehicleId\":" + truck + ",\"fuelDate\":\"" + today + "\",\"litres\":50,"
                + "\"totalCost\":4500,\"odometerKm\":1200,\"tripId\":" + trip + "}").andExpect(status().isCreated());
        send("POST", "/api/fuel", "{\"vehicleId\":" + truck + ",\"fuelDate\":\"" + today + "\",\"litres\":20,"
                + "\"totalCost\":1800,\"odometerKm\":1300}").andExpect(status().isCreated());
        send("POST", "/api/expenses", "{\"vehicleId\":" + truck + ",\"expenseDate\":\"" + today
                + "\",\"category\":\"PARKING\",\"amount\":200,\"tripId\":" + trip + "}").andExpect(status().isCreated());
        send("POST", "/api/maintenance", "{\"vehicleId\":" + truck + ",\"serviceType\":\"OIL_CHANGE\","
                + "\"status\":\"COMPLETED\",\"completedDate\":\"" + today + "\",\"workshop\":{\"partsCost\":1500,"
                + "\"labourCost\":500,\"intervalDays\":90}}").andExpect(status().isCreated())
                .andExpect(jsonPath("$.cost").value(2000))
                .andExpect(jsonPath("$.nextServiceDate").value(LocalDate.now().plusDays(90).toString()));

        send("GET", "/api/profitability?from=" + today + "&to=" + today, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.totals.revenue").value(30000))
                .andExpect(jsonPath("$.totals.tripCosts").value(1000))
                .andExpect(jsonPath("$.totals.fuel").value(6300))
                .andExpect(jsonPath("$.totals.expenses").value(200))
                .andExpect(jsonPath("$.totals.maintenance").value(2000))
                .andExpect(jsonPath("$.totals.totalCost").value(9500))
                .andExpect(jsonPath("$.totals.netProfit").value(20500))
                .andExpect(jsonPath("$.totals.costPerKm").value(47.5))
                .andExpect(jsonPath("$.trips[0].profit.netProfit").value(24300))
                .andExpect(jsonPath("$.vehicles[0].netProfit").value(20500));
    }

    @Test
    void documentsStoreValidatedFilesRenewAndExpire() throws Exception {
        long truck = vehicle("TN 42 DC 0001");
        String insurance = mvc.perform(multipart("/api/documents").file(new MockMultipartFile("file", "../../policy.pdf",
                        "application/pdf", PDF)).param("documentType", "INSURANCE").param("vehicleId", String.valueOf(truck))
                        .param("documentNumber", "POL-123").param("expiryDate", LocalDate.now().plusDays(10).toString())
                        .with(csrf()).session(session))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.expiryState").value("DUE_SOON"))
                .andExpect(jsonPath("$.fileName").value("policy.pdf"))
                .andExpect(jsonPath("$.contentType").value("application/pdf"))
                .andReturn().getResponse().getContentAsString();
        long doc = json.readTree(insurance).get("id").asLong();

        // Downloaded as an attachment with a locked-down content policy.
        mvc.perform(get("/api/documents/" + doc + "/file").session(session)).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("Content-Disposition", containsString("attachment")))
                .andExpect(header().string("Content-Security-Policy", containsString("sandbox")))
                .andExpect(content().bytes(PDF));

        // Type is decided by content, not by the name or the browser.
        mvc.perform(multipart("/api/documents").file(new MockMultipartFile("file", "photo.png", "image/png",
                        "<svg onload=alert(1)>".getBytes(StandardCharsets.UTF_8)))
                        .param("documentType", "PHOTO").param("vehicleId", String.valueOf(truck)).with(csrf()).session(session))
                .andExpect(status().isBadRequest());
        mvc.perform(multipart("/api/documents").file(new MockMultipartFile("file", "big.pdf", "application/pdf",
                        bigPdf())).param("documentType", "PUC").param("vehicleId", String.valueOf(truck))
                        .with(csrf()).session(session))
                .andExpect(status().is4xxClientError());
        // A licence belongs to a driver.
        mvc.perform(multipart("/api/documents").param("documentType", "LICENCE").param("vehicleId", String.valueOf(truck))
                        .with(csrf()).session(session)).andExpect(status().isBadRequest());
        // An image can be shown inline.
        String photo = mvc.perform(multipart("/api/documents").file(new MockMultipartFile("file", "truck.png", "image/png",
                        PNG)).param("documentType", "PHOTO").param("vehicleId", String.valueOf(truck))
                        .with(csrf()).session(session)).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString();
        mvc.perform(get("/api/documents/" + json.readTree(photo).get("id").asLong() + "/file?inline=true").session(session))
                .andExpect(header().string("Content-Disposition", containsString("inline")));

        send("GET", "/api/documents/expiring?days=30", null).andExpect(jsonPath("$[0].number").value("POL-123"))
                .andExpect(jsonPath("$[0].owner.label").value("TN 42 DC 0001"));

        // Renewal keeps history; the new document is the active one.
        String renewed = mvc.perform(multipart("/api/documents/" + doc + "/renew").param("documentNumber", "POL-456")
                        .param("expiryDate", LocalDate.now().plusYears(1).toString()).with(csrf()).session(session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.previousId").value(doc))
                .andReturn().getResponse().getContentAsString();
        long newDoc = json.readTree(renewed).get("id").asLong();
        send("GET", "/api/documents/" + newDoc + "/history", null).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[1].status").value("RENEWED"));
        send("GET", "/api/documents/expiring?days=30", null)
                .andExpect(content().string(not(containsString("POL-123"))));
        send("GET", "/api/documents?vehicleId=" + truck + "&type=INSURANCE", null)
                .andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.items[0].documentNumber").value("POL-456"));
    }

    private static byte[] bigPdf() {
        byte[] data = new byte[5 * 1024 * 1024 + 10];
        System.arraycopy(PDF, 0, data, 0, PDF.length);
        return data;
    }

    @Test
    void vehiclesWithHistoryAreArchivedNotDeletedAndKeepDriverHistory() throws Exception {
        long truck = vehicle("TN 43 AR 0001");
        long driver = id(send("POST", "/api/drivers", "{\"name\":\"Selvam\",\"licenceNumber\":\"TN43 2019 1\","
                + "\"vehicleId\":" + truck + ",\"emergencyContactName\":\"Meena\",\"emergencyContactPhone\":\"+91 90000 11111\"}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.emergencyContactName").value("Meena")));
        send("POST", "/api/trips", "{\"vehicleId\":" + truck + ",\"source\":\"A\",\"destination\":\"B\"}")
                .andExpect(status().isCreated());
        send("DELETE", "/api/vehicles/" + truck, null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(containsString("Archive it")));

        send("POST", "/api/vehicles/" + truck + "/archive", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.archived").value(true)).andExpect(jsonPath("$.driver").doesNotExist());
        send("GET", "/api/vehicles", null).andExpect(jsonPath("$.total").value(0));
        send("GET", "/api/vehicles?archived=true", null).andExpect(jsonPath("$.total").value(1));
        send("GET", "/api/vehicles/options", null).andExpect(jsonPath("$.length()").value(0));
        send("GET", "/api/drivers/" + driver + "/assignments", null)
                .andExpect(jsonPath("$[0].registrationNumber").value("TN 43 AR 0001"))
                .andExpect(jsonPath("$[0].unassignedAt").isNotEmpty());
        send("PUT", "/api/vehicles/" + truck, "{\"registrationNumber\":\"TN43AR0001\",\"vehicleType\":\"TRUCK\","
                + "\"fuelType\":\"DIESEL\"}").andExpect(status().isConflict());
        send("POST", "/api/vehicles/" + truck + "/restore", null).andExpect(jsonPath("$.archived").value(false));
    }
}
