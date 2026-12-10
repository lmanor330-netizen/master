package com.fleetpro.alert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.fleetpro.gps.LiveSnapshot;
import com.fleetpro.gps.LiveStatus;
import com.fleetpro.gps.TraccarSnapshotCache;
import com.fleetpro.support.Sessions;
import com.fleetpro.support.SimulatedTraccar;
import com.fleetpro.tenant.TenantContext;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Route history, geofences, alert rules, alert evaluation and the notification bell, against
 * {@link SimulatedTraccar} (a simulation of the Traccar API, not a real GPS server or device).
 */
@SpringBootTest(properties = {
        "fleetpro.security.username=alerts-admin",
        "fleetpro.security.password=alerts-admin-password",
        "fleetpro.gps.stale-after=30m"
})
@AutoConfigureMockMvc
class GpsAlertsIntegrationTest {

    static final SimulatedTraccar SIM;

    static {
        try {
            SIM = new SimulatedTraccar();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void traccar(DynamicPropertyRegistry registry) {
        registry.add("traccar.url", SIM::url);
        registry.add("traccar.email", () -> SimulatedTraccar.EMAIL);
        registry.add("traccar.password", () -> SimulatedTraccar.PASSWORD);
        registry.add("traccar.read-timeout", () -> "2s");
    }

    @AfterAll
    static void stop() {
        SIM.close();
    }

    // Two points about 1.1 km apart near Coimbatore, and one far away.
    static final double A_LAT = 11.0168, A_LON = 76.9558;
    static final double B_LAT = 11.0268, B_LON = 76.9558;

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TraccarSnapshotCache cache;
    @Autowired private AlertEvaluator evaluator;

    private MockHttpSession admin;

    @BeforeEach
    void reset() throws Exception {
        jdbc.update("delete from alert_receipt");
        jdbc.update("delete from alert");
        jdbc.update("delete from device_state");
        jdbc.update("delete from alert_rule");
        jdbc.update("delete from geofence_vehicle");
        jdbc.update("delete from geofence");
        jdbc.update("delete from driver_assignment");
        jdbc.update("delete from gps_device_event");
        jdbc.update("delete from gps_device_assignment");
        jdbc.update("delete from gps_device");
        jdbc.update("delete from vehicle");
        jdbc.update("delete from driver");
        SIM.devices.clear();
        SIM.positions.clear();
        SIM.history.clear();
        cache.invalidate();
        admin = Sessions.login(mvc, "alerts-admin", "alerts-admin-password");
    }

    private ResultActions send(MockHttpSession session, String method, String path, Object body) throws Exception {
        var request = switch (method) {
            case "POST" -> post(path);
            case "PUT" -> put(path);
            case "DELETE" -> delete(path);
            default -> get(path);
        };
        request.session(session).with(csrf());
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON)
                    .content(body instanceof String s ? s : json.writeValueAsString(body));
        }
        return mvc.perform(request);
    }

    private JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private long truck(String reg, long traccarDeviceId) throws Exception {
        return body(send(admin, "POST", "/api/vehicles", Map.of("registrationNumber", reg, "vehicleType", "TRUCK",
                "fuelType", "DIESEL", "traccarDeviceId", traccarDeviceId)).andExpect(status().isCreated()))
                .get("id").asLong();
    }

    private JsonNode evaluate() throws Exception {
        cache.invalidate();
        return body(send(admin, "POST", "/api/alerts/evaluate", null).andExpect(status().isOk()));
    }

    private List<JsonNode> alerts(String type) throws Exception {
        JsonNode items = body(send(admin, "GET", "/api/alerts?size=100" + (type == null ? "" : "&type=" + type), null)
                .andExpect(status().isOk())).get("items");
        return items.valueStream().toList();
    }

    private static String iso(OffsetDateTime t) {
        return t.truncatedTo(ChronoUnit.SECONDS).toString();
    }

    // ---- Route history ------------------------------------------------------------------------------------------

    @Test
    void routeHistoryUsesOnlyStoredValidPointsWithStopsIgnitionAndExport() throws Exception {
        long device = SIM.addDevice("Truck 1", "356307042441013");
        long vehicle = truck("TN 37 RH 0001", device);
        OffsetDateTime t0 = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MINUTES).minusHours(2);
        int minute = 0;
        // Moving north for five minutes (20 knots = 37 km/h), ignition on.
        for (int i = 0; i < 5; i++) {
            SIM.report(device, A_LAT + i * 0.005, A_LON, true, t0.plusMinutes(minute++), 20.0, 5.0,
                    Map.of("ignition", true, "totalDistance", 1000.0 + i * 550));
        }
        // An invalid fix and an impossible jump are reported by the device but must not be used.
        SIM.report(device, A_LAT + 0.02, A_LON, false, t0.plusMinutes(minute).plusSeconds(10), 0.0, 5.0, Map.of());
        SIM.report(device, 20.0, 80.0, true, t0.plusMinutes(minute).plusSeconds(20), 0.0, 5.0, Map.of());
        // Stopped for eight minutes, ignition switched off after two.
        for (int i = 0; i < 8; i++) {
            SIM.report(device, A_LAT + 0.02, A_LON, true, t0.plusMinutes(minute++), 0.0, 5.0,
                    Map.of("ignition", i < 2, "totalDistance", 3200.0));
        }
        // Moving again.
        for (int i = 1; i <= 3; i++) {
            SIM.report(device, A_LAT + 0.02 + i * 0.005, A_LON, true, t0.plusMinutes(minute++), 20.0, 5.0,
                    Map.of("ignition", true, "totalDistance", 3200.0 + i * 550));
        }
        String range = "vehicleId=" + vehicle + "&from=" + iso(t0.minusMinutes(1)) + "&to="
                + iso(t0.plusMinutes(minute + 1));

        JsonNode h = body(send(admin, "GET", "/api/history?" + range, null).andExpect(status().isOk()));
        assertThat(h.get("source").asString()).isEqualTo("LIVE");
        assertThat(h.get("receivedPoints").asInt()).isEqualTo(18);
        assertThat(h.get("totalPoints").asInt()).isEqualTo(16);
        assertThat(h.get("discardedPoints").asInt()).isEqualTo(2);
        assertThat(h.get("points")).hasSize(16);
        assertThat(h.get("stops")).hasSize(1);
        assertThat(h.get("stops").get(0).get("durationSeconds").asLong()).isEqualTo(8 * 60);
        assertThat(h.get("ignitionEvents")).hasSize(2); // off during the stop, on when moving again
        assertThat(h.get("ignitionEvents").get(0).get("on").asBoolean()).isFalse();
        JsonNode summary = h.get("summary");
        // 0.035 degrees of latitude ≈ 3.89 km of straight lines; the device odometer goes from 1000 m to 4850 m.
        assertThat(summary.get("distanceKm").asDouble()).isBetween(3.8, 4.0);
        assertThat(summary.get("serverDistanceKm").asDouble()).isEqualTo(3.85);
        assertThat(summary.get("maxSpeedKmh").asDouble()).isEqualTo(37.0);
        assertThat(h.get("start").get("latitude").asDouble()).isEqualTo(A_LAT);

        JsonNode page = body(send(admin, "GET", "/api/history/points?" + range + "&page=1&size=5", null)
                .andExpect(status().isOk()));
        assertThat(page.get("total").asInt()).isEqualTo(16);
        assertThat(page.get("items")).hasSize(5);

        String csv = send(admin, "GET", "/api/history/export.csv?" + range, null).andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("attachment")))
                .andReturn().getResponse().getContentAsString();
        assertThat(csv.lines().count()).isEqualTo(17);
        assertThat(csv).contains("Time (Asia/Kolkata)");

        // Bounded ranges.
        send(admin, "GET", "/api/history?vehicleId=" + vehicle + "&from=" + iso(t0.minusDays(8)) + "&to=" + iso(t0),
                null).andExpect(status().isBadRequest());
        send(admin, "GET", "/api/history?vehicleId=" + vehicle + "&from=" + iso(t0) + "&to=" + iso(t0.minusHours(1)),
                null).andExpect(status().isBadRequest());

        // A vehicle without a GPS device has no history; nothing is invented.
        long plain = body(send(admin, "POST", "/api/vehicles", Map.of("registrationNumber", "TN 37 RH 0002",
                "vehicleType", "TRUCK", "fuelType", "DIESEL")).andExpect(status().isCreated())).get("id").asLong();
        JsonNode none = body(send(admin, "GET", "/api/history?vehicleId=" + plain + "&from=" + iso(t0) + "&to="
                + iso(t0.plusHours(1)), null).andExpect(status().isOk()));
        assertThat(none.get("source").asString()).isEqualTo("UNAVAILABLE");
        assertThat(none.get("points")).isEmpty();
        send(admin, "GET", "/api/history?vehicleId=999999&from=" + iso(t0) + "&to=" + iso(t0.plusHours(1)), null)
                .andExpect(status().isNotFound());
    }

    // ---- Geofences ----------------------------------------------------------------------------------------------

    @Test
    void geofencesAreValidated() throws Exception {
        send(admin, "POST", "/api/geofences", Map.of("name", "Tiny", "category", "WAREHOUSE", "shape", "CIRCLE",
                "centerLatitude", A_LAT, "centerLongitude", A_LON, "radiusMeters", 5))
                .andExpect(status().isBadRequest());
        send(admin, "POST", "/api/geofences", Map.of("name", "Line", "category", "CUSTOMER", "shape", "POLYGON",
                "polygon", List.of(List.of(A_LAT, A_LON), List.of(B_LAT, B_LON))))
                .andExpect(status().isBadRequest());
        send(admin, "POST", "/api/geofences", Map.of("name", "Nowhere", "category", "OTHER", "shape", "CIRCLE",
                "centerLatitude", 95, "centerLongitude", A_LON, "radiusMeters", 500))
                .andExpect(status().isBadRequest());
        JsonNode poly = body(send(admin, "POST", "/api/geofences", Map.of("name", "Yard", "category", "PARKING",
                "shape", "POLYGON", "polygon", List.of(List.of(11.0, 76.9), List.of(11.0, 77.0), List.of(11.1, 77.0))))
                .andExpect(status().isCreated()));
        assertThat(poly.get("polygon")).hasSize(3);
        assertThat(poly.get("allVehicles").asBoolean()).isTrue();
        send(admin, "POST", "/api/geofences", Map.of("name", "yard", "category", "PARKING", "shape", "CIRCLE",
                "centerLatitude", A_LAT, "centerLongitude", A_LON, "radiusMeters", 500))
                .andExpect(status().isConflict());
        send(admin, "POST", "/api/geofences", Map.of("name", "Ghost vehicles", "category", "CUSTOMER",
                "shape", "CIRCLE", "centerLatitude", A_LAT, "centerLongitude", A_LON, "radiusMeters", 500,
                "allVehicles", false, "vehicleIds", List.of(987654))).andExpect(status().isBadRequest());
        assertThat(body(send(admin, "GET", "/api/geofences", null).andExpect(status().isOk()))).hasSize(1);
    }

    // ---- Alerts -------------------------------------------------------------------------------------------------

    @Test
    void alertsComeFromRealPositionsOncePerEpisode() throws Exception {
        long device = SIM.addDevice("Truck 2", "490154203237518");
        long vehicle = truck("TN 37 AL 0002", device);
        long fence = body(send(admin, "POST", "/api/geofences", Map.of("name", "Warehouse A", "category",
                "WAREHOUSE", "shape", "CIRCLE", "centerLatitude", A_LAT, "centerLongitude", A_LON,
                "radiusMeters", 300)).andExpect(status().isCreated())).get("id").asLong();
        send(admin, "PUT", "/api/alert-rules/IGNITION_ON", Map.of("enabled", true)).andExpect(status().isOk());
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        // First position outside the geofence, ignition off: state only, no geofence alert.
        SIM.report(device, B_LAT, B_LON, true, now.minusMinutes(5), 0.0, 5.0, Map.of("ignition", false));
        evaluate();
        assertThat(alerts("GEOFENCE_ENTER")).isEmpty();
        assertThat(alerts("OVERSPEED")).isEmpty();

        // Drives into the geofence at 50 knots (92.6 km/h, over the default 80 km/h), ignition on.
        SIM.report(device, A_LAT, A_LON, true, now.minusMinutes(4), 50.0, 5.0, Map.of("ignition", true));
        evaluate();
        assertThat(alerts("GEOFENCE_ENTER")).hasSize(1);
        assertThat(alerts("GEOFENCE_ENTER").getFirst().get("title").asString()).contains("Warehouse A");
        assertThat(alerts("GEOFENCE_ENTER").getFirst().get("geofenceId").asLong()).isEqualTo(fence);
        assertThat(alerts("OVERSPEED")).hasSize(1);
        assertThat(alerts("OVERSPEED").getFirst().get("open").asBoolean()).isTrue();
        assertThat(alerts("IGNITION_ON")).hasSize(1);

        // The same position evaluated again, and a new fix still over the limit: still one overspeed alert.
        evaluate();
        SIM.report(device, A_LAT, A_LON + 0.0005, true, now.minusMinutes(3), 55.0, 5.0, Map.of("ignition", true));
        evaluate();
        assertThat(alerts("OVERSPEED")).hasSize(1);
        assertThat(alerts("GEOFENCE_ENTER")).hasSize(1);

        // Slows down: the overspeed alert closes. Then leaves the geofence: one exit alert.
        SIM.report(device, A_LAT, A_LON + 0.001, true, now.minusMinutes(2), 20.0, 5.0, Map.of("ignition", true));
        evaluate();
        assertThat(alerts("OVERSPEED").getFirst().get("open").asBoolean()).isFalse();
        SIM.report(device, B_LAT, B_LON, true, now.minusMinutes(1), 20.0, 5.0, Map.of("ignition", true));
        evaluate();
        assertThat(alerts("GEOFENCE_EXIT")).hasSize(1);

        // The device never reported a battery level: no battery alert. Then it reports 12 %: one alert.
        assertThat(alerts("LOW_BATTERY")).isEmpty();
        SIM.report(device, B_LAT, B_LON, true, now, 0.0, 5.0, Map.of("ignition", true, "batteryLevel", 12));
        evaluate();
        assertThat(alerts("LOW_BATTERY")).hasSize(1);
        assertThat(alerts("LOW_FUEL")).isEmpty(); // no fuel sensor, nothing guessed

        // Per-vehicle override: overspeed limit 120 for this vehicle only.
        send(admin, "PUT", "/api/alert-rules/OVERSPEED/vehicles/" + vehicle, Map.of("threshold", 120))
                .andExpect(status().isOk());
        JsonNode rules = body(send(admin, "GET", "/api/alert-rules", null).andExpect(status().isOk()));
        JsonNode overspeed = rules.get("rules").valueStream().filter(r -> r.get("type").asString().equals("OVERSPEED"))
                .findFirst().orElseThrow();
        assertThat(overspeed.get("overrides")).hasSize(1);
        assertThat(overspeed.get("rule").get("threshold").asDouble()).isEqualTo(80.0);
        assertThat(rules.get("emailConfigured").asBoolean()).isFalse();
        send(admin, "PUT", "/api/alert-rules/OVERSPEED", Map.of("threshold", -5)).andExpect(status().isBadRequest());

        // Notification bell: unread count, mark one read, mark all read.
        JsonNode bell = body(send(admin, "GET", "/api/notifications", null).andExpect(status().isOk()));
        long unread = bell.get("unread").asLong();
        assertThat(unread).isGreaterThanOrEqualTo(5);
        long first = bell.get("items").get(0).get("id").asLong();
        send(admin, "POST", "/api/notifications/read", Map.of("ids", List.of(first, 999999)))
                .andExpect(status().isOk());
        assertThat(body(send(admin, "GET", "/api/notifications", null)).get("unread").asLong()).isEqualTo(unread - 1);
        send(admin, "POST", "/api/notifications/read-all", null).andExpect(status().isOk());
        assertThat(body(send(admin, "GET", "/api/notifications", null)).get("unread").asLong()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from audit_log where entity_type = 'Alert'", Integer.class))
                .isZero();
    }

    @Test
    void offlineAndExpiryAlertsAndDemoDataNeverAlerts() throws Exception {
        long device = SIM.addDevice("Truck 3", "352099001761481");
        truck("TN 37 AL 0003", device);
        OffsetDateTime twoHoursAgo = OffsetDateTime.now(ZoneOffset.UTC).minusHours(2);
        SIM.report(device, A_LAT, A_LON, true, twoHoursAgo, 0.0, 5.0, Map.of());
        SIM.setStatus(device, "offline", twoHoursAgo);
        send(admin, "POST", "/api/drivers", Map.of("name", "Murugan", "licenceNumber", "TN3720200001234",
                "licenceExpiry", LocalDate.now().plusDays(5).toString())).andExpect(status().isCreated());

        JsonNode outcome = evaluate();
        assertThat(outcome.get("raised").asInt()).isGreaterThanOrEqualTo(2);
        assertThat(alerts("OFFLINE")).hasSize(1);
        assertThat(alerts("OFFLINE").getFirst().get("message").asString()).contains("2 h");
        assertThat(alerts("LICENCE_EXPIRY")).hasSize(1);
        evaluate();
        assertThat(alerts("OFFLINE")).hasSize(1);
        assertThat(alerts("LICENCE_EXPIRY")).hasSize(1);

        // Simulated (demo) positions are never turned into alerts, however fast they look.
        LiveSnapshot demo = new LiveSnapshot(LiveSnapshot.Source.DEMO, "demo", OffsetDateTime.now(ZoneOffset.UTC), 15,
                new LiveSnapshot.Counts(1, 1, 0, 0, 0, 0, 0), List.of(new LiveSnapshot.LiveVehicle(null, 4242L,
                        "DEMO 1", null, null, LiveStatus.MOVING, 250.0, A_LAT, A_LON, 0.0, null,
                        OffsetDateTime.now(ZoneOffset.UTC), true)));
        AlertEvaluator.Outcome o = TenantContext.runAs(1L,
                () -> evaluator.evaluate(demo, false, OffsetDateTime.now(ZoneOffset.UTC)));
        assertThat(o.raised()).isZero();

        // A viewer sees the bell but cannot change rules or geofences.
        send(admin, "POST", "/api/users", Map.of("username", "alert-viewer", "role", "VIEWER",
                "password", "alert-viewer-password-1")).andExpect(status().isCreated());
        MockHttpSession viewer = Sessions.login(mvc, "alert-viewer", "alert-viewer-password-1");
        send(viewer, "GET", "/api/notifications", null).andExpect(status().isOk());
        send(viewer, "GET", "/api/alerts", null).andExpect(status().isOk());
        send(viewer, "PUT", "/api/alert-rules/OVERSPEED", Map.of("threshold", 50)).andExpect(status().isForbidden());
        send(viewer, "POST", "/api/geofences", Map.of("name", "X", "category", "OTHER", "shape", "CIRCLE",
                "centerLatitude", A_LAT, "centerLongitude", A_LON, "radiusMeters", 500))
                .andExpect(status().isForbidden());
        send(viewer, "POST", "/api/alerts/evaluate", null).andExpect(status().isForbidden());
        send(viewer, "POST", "/api/notifications/read-all", null).andExpect(status().isOk());
        jdbc.update("delete from app_user where username = 'alert-viewer'");
    }

    @Test
    void workingHoursWrapMidnight() {
        java.time.ZoneId ist = java.time.ZoneId.of("Asia/Kolkata");
        OffsetDateTime night = OffsetDateTime.parse("2026-12-10T23:30:00+05:30");
        OffsetDateTime day = OffsetDateTime.parse("2026-12-10T10:00:00+05:30");
        assertThat(AlertEvaluator.outsideHours(night, ist, 6, 22)).isTrue();
        assertThat(AlertEvaluator.outsideHours(day, ist, 6, 22)).isFalse();
        // Night shift allowed 20:00–06:00.
        assertThat(AlertEvaluator.outsideHours(night, ist, 20, 6)).isFalse();
        assertThat(AlertEvaluator.outsideHours(day, ist, 20, 6)).isTrue();
    }
}
