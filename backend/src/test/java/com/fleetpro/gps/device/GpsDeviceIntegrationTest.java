package com.fleetpro.gps.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.fleetpro.auth.AppUser;
import com.fleetpro.auth.AppUserRepository;
import com.fleetpro.auth.Role;
import com.fleetpro.gps.TraccarSnapshotCache;
import com.fleetpro.support.Sessions;
import com.fleetpro.support.SimulatedTraccar;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * GPS device management end to end through the REST API, against {@link SimulatedTraccar} (a simulation of
 * the Traccar API, not a real Traccar server).
 */
@SpringBootTest(properties = {
        "fleetpro.security.username=gps-admin",
        "fleetpro.security.password=gps-admin-password",
        "fleetpro.gps.device-host=gps.fleet.test",
        "fleetpro.gps.stale-after=30m"
})
@AutoConfigureMockMvc
class GpsDeviceIntegrationTest {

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

    // A valid IMEI (Luhn) and two more derived from it.
    static final String IMEI_1 = "356307042441013";
    static final String IMEI_2 = "490154203237518";
    static final String IMEI_3 = "352099001761481";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private GpsPermissionService permissions;
    @Autowired
    private TraccarSnapshotCache cache;
    @Autowired
    private AppUserRepository users;
    @Autowired
    private PasswordEncoder encoder;

    private MockHttpSession admin;

    @BeforeEach
    void reset() throws Exception {
        SIM.delayMs = 0;
        SIM.awaitIdle();
        jdbc.update("delete from gps_device_event");
        jdbc.update("delete from gps_device_assignment");
        jdbc.update("delete from gps_device");
        jdbc.update("delete from vehicle");
        jdbc.update("delete from org_setting where setting_key like 'gps.%'");
        SIM.devices.clear();
        SIM.positions.clear();
        SIM.permissionGrants.clear();
        SIM.administrator = false;
        SIM.readonly = false;
        SIM.deviceReadonly = false;
        SIM.serverReadonly = false;
        SIM.deviceLimit = -1;
        SIM.unavailable = false;
        SIM.failNextCreates.set(0);
        SIM.failCreateAfterSave = false;
        SIM.delayMs = 0;
        permissions.invalidate();
        cache.invalidate();
        admin = Sessions.login(mvc, "gps-admin", "gps-admin-password");
        // Settings saved by a test (and cached by the settings service) must not leak into the next one.
        send(admin, "DELETE", "/api/settings/traccar", null);
        permissions.invalidate();
        cache.invalidate();
    }

    // ------------------------------------------------------------------ helpers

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

    private JsonNode read(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private Map<String, Object> tracker(String key, String name, String imei) {
        Map<String, Object> m = new HashMap<>();
        m.put("requestKey", key == null ? null : "test-key-" + key);
        m.put("deviceType", "TRACKER");
        m.put("name", name);
        m.put("uniqueId", imei);
        m.put("manufacturer", "Teltonika");
        m.put("model", "FMB003");
        m.put("simNumber", "+91 98765 43210");
        return m;
    }

    private Map<String, Object> phone(String key, String type, String name, String identifier) {
        Map<String, Object> m = new HashMap<>();
        m.put("requestKey", key == null ? null : "test-key-" + key);
        m.put("deviceType", type);
        m.put("name", name);
        m.put("uniqueId", identifier);
        return m;
    }

    private long register(Map<String, Object> body) throws Exception {
        return read(send(admin, "POST", "/api/gps-devices", body).andExpect(status().isCreated())).get("id").asLong();
    }

    private long vehicle(String registration) throws Exception {
        return read(send(admin, "POST", "/api/vehicles", Map.of("registrationNumber", registration,
                "vehicleType", "TRUCK", "fuelType", "DIESEL", "status", "ACTIVE"))
                .andExpect(status().isCreated())).get("id").asLong();
    }

    private MockHttpSession userSession(String name, Role role) throws Exception {
        if (!users.existsByUsernameIgnoreCase(name)) {
            users.save(new AppUser(name, name, encoder.encode(name + "-password-1"), role));
        }
        return Sessions.login(mvc, name, name + "-password-1");
    }

    private JsonNode check(long id) throws Exception {
        cache.invalidate();
        return read(send(admin, "GET", "/api/gps-devices/" + id + "/connection", null).andExpect(status().isOk()));
    }

    /** Like {@link #check}, but keeps the cached GPS server snapshot, as a browser session would. */
    private JsonNode checkKeepingCache(long id) throws Exception {
        return read(send(admin, "GET", "/api/gps-devices/" + id + "/connection", null).andExpect(status().isOk()));
    }

    private static OffsetDateTime now() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }

    // ------------------------------------------------------------------ registration

    @Test
    void registersTrackerOnServerAndRetriesWithSameKeyDoNotDuplicate() throws Exception {
        JsonNode created = read(send(admin, "POST", "/api/gps-devices", tracker("key-1", "Truck 1 tracker", IMEI_1))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.registrationStatus").value("REGISTERED"))
                .andExpect(jsonPath("$.protocol").value("teltonika"))
                .andExpect(jsonPath("$.state").value("AWAITING_DATA")));
        long serverId = created.get("traccarDeviceId").asLong();
        assertThat(SIM.devices).hasSize(1);
        Map<String, Object> remote = SIM.devices.get(serverId);
        assertThat(remote.get("uniqueId")).isEqualTo(IMEI_1);
        assertThat(remote.get("name")).isEqualTo("Truck 1 tracker");
        assertThat(remote.get("category")).isEqualTo("truck");

        // Double submit / network retry: same request key answers 200 with the same device.
        send(admin, "POST", "/api/gps-devices", tracker("key-1", "Truck 1 tracker", IMEI_1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(created.get("id").asLong()));
        assertThat(SIM.devices).hasSize(1);
    }

    @Test
    void rejectsDuplicateAndInvalidIdentifiers() throws Exception {
        register(tracker("a", "Tracker A", IMEI_1));
        send(admin, "POST", "/api/gps-devices", tracker("b", "Tracker B", IMEI_1))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message", containsString("already")));
        send(admin, "POST", "/api/gps-devices", tracker("c", "Bad", "12ab"))
                .andExpect(status().isBadRequest());
        send(admin, "POST", "/api/gps-devices", tracker("d", "Bad IMEI", "356307042441014"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("IMEI")));
        send(admin, "POST", "/api/gps-devices", phone("e", "ANDROID", "Phone", "has space"))
                .andExpect(status().isBadRequest());
        assertThat(SIM.devices).hasSize(1);
    }

    @Test
    void phoneRegistrationUsesOsmandAndAdoptsDeviceAlreadyOnServer() throws Exception {
        long existing = SIM.addDevice("My iPhone", "48213977");
        JsonNode d = read(send(admin, "POST", "/api/gps-devices", phone("p1", "IPHONE", "Driver iPhone", "48213977"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.registrationStatus").value("REGISTERED"))
                .andExpect(jsonPath("$.protocol").value("osmand")));
        assertThat(d.get("traccarDeviceId").asLong()).isEqualTo(existing);
        assertThat(SIM.devices).hasSize(1);
        assertThat(SIM.devices.get(existing).get("name")).isEqualTo("Driver iPhone");
        assertThat(SIM.devices.get(existing).get("category")).isEqualTo("person");

        // Setup guide: phone app server URL derived from the configured device host, app store link, identifier.
        send(admin, "GET", "/api/gps-devices/" + d.get("id").asLong(), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.guide.kind").value("IPHONE"))
                .andExpect(jsonPath("$.guide.appLink", containsString("843156974")))
                .andExpect(content().string(containsString("http://gps.fleet.test:5055")))
                .andExpect(content().string(containsString("48213977")))
                .andExpect(content().string(not(containsString(SimulatedTraccar.PASSWORD))));
    }

    @Test
    void trackerGuideShowsHostAndVerifiedProtocolPortWithoutGuessingCommands() throws Exception {
        long id = register(tracker("g", "Tracker", IMEI_1));
        send(admin, "GET", "/api/gps-devices/" + id, null)
                .andExpect(jsonPath("$.guide.kind").value("TRACKER"))
                .andExpect(content().string(containsString("gps.fleet.test")))
                .andExpect(content().string(containsString("5027")))
                .andExpect(content().string(not(containsString("SMS command:"))));
    }

    @Test
    void readOnlyAccountKeepsDevicePendingWithAdminMessageAndRetrySucceedsLater() throws Exception {
        SIM.readonly = true;
        send(admin, "GET", "/api/gps-devices/catalog", null)
                .andExpect(jsonPath("$.capability.canManageDevices").value(false))
                .andExpect(jsonPath("$.capability.message", containsString("Device Limit")));
        JsonNode d = read(send(admin, "POST", "/api/gps-devices", tracker("r", "Tracker", IMEI_1))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.registrationStatus").value("PENDING"))
                .andExpect(jsonPath("$.state").value("PENDING"))
                .andExpect(jsonPath("$.registrationError", containsString("not allowed to create"))));
        assertThat(SIM.devices).isEmpty();
        assertThat(check(d.get("id").asLong()).get("issues").get(0).get("code").asString()).isEqualTo("TRACCAR_PERMISSION");

        SIM.readonly = false;
        send(admin, "POST", "/api/gps-devices/" + d.get("id").asLong() + "/register", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationStatus").value("REGISTERED"))
                .andExpect(jsonPath("$.registrationError").value(nullValue()));
        assertThat(SIM.devices).hasSize(1);
    }

    @Test
    void deviceLimitAndAdministratorAreReportedByPermissionCheck() throws Exception {
        SIM.deviceLimit = 0;
        send(admin, "POST", "/api/settings/gps/permissions", null)
                .andExpect(jsonPath("$.canManageDevices").value(false))
                .andExpect(jsonPath("$.message", containsString("device limit is 0")));
        SIM.administrator = true;
        send(admin, "POST", "/api/settings/gps/permissions", null)
                .andExpect(jsonPath("$.canManageDevices").value(true))
                .andExpect(jsonPath("$.administrator").value(true));
    }

    @Test
    void lostCreateResponseIsRecoveredWithoutDuplicate() throws Exception {
        SIM.failNextCreates.set(1);
        SIM.failCreateAfterSave = true; // the server saved the device but FleetPro got an error
        JsonNode d = read(send(admin, "POST", "/api/gps-devices", tracker("lost", "Tracker", IMEI_1))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.registrationStatus").value("PENDING")));
        assertThat(SIM.devices).hasSize(1);
        send(admin, "POST", "/api/gps-devices/" + d.get("id").asLong() + "/register", null)
                .andExpect(jsonPath("$.registrationStatus").value("REGISTERED"));
        assertThat(SIM.devices).hasSize(1);

        // Recovery also happens in the background sync, without a manual retry.
        SIM.failNextCreates.set(1);
        long other = read(send(admin, "POST", "/api/gps-devices", tracker("lost2", "Tracker 2", IMEI_2))
                .andExpect(jsonPath("$.registrationStatus").value("PENDING"))).get("id").asLong();
        send(admin, "POST", "/api/gps-devices/sync", null).andExpect(jsonPath("$.success").value(true));
        send(admin, "GET", "/api/gps-devices/" + other, null)
                .andExpect(jsonPath("$.device.registrationStatus").value("REGISTERED"));
        assertThat(SIM.devices).hasSize(2);
    }

    @Test
    void unavailableServerIsReportedNotIgnored() throws Exception {
        SIM.unavailable = true;
        send(admin, "POST", "/api/gps-devices", tracker("u", "Tracker", IMEI_1))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.registrationStatus").value("PENDING"))
                .andExpect(jsonPath("$.registrationError", containsString("cannot be reached")));
        cache.invalidate();
        send(admin, "GET", "/api/gps-devices", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.gpsServerProblem").isNotEmpty())
                .andExpect(jsonPath("$.summary.pending").value(1));
        send(admin, "POST", "/api/gps-devices/sync", null)
                .andExpect(jsonPath("$.success").value(false));
        send(admin, "GET", "/api/gps-devices/sync-history", null)
                .andExpect(jsonPath("$[0].success").value(false));
    }

    @Test
    void wrongCredentialsAreReportedAsAuthenticationProblem() throws Exception {
        send(admin, "PUT", "/api/settings/traccar", Map.of("url", SIM.url(), "email", SimulatedTraccar.EMAIL,
                "password", "wrong-password")).andExpect(status().isOk());
        send(admin, "POST", "/api/gps-devices", tracker("auth", "Tracker", IMEI_1))
                .andExpect(jsonPath("$.registrationStatus").value("PENDING"))
                .andExpect(jsonPath("$.registrationError", containsString("rejected FleetPro's sign-in")))
                .andExpect(content().string(not(containsString("wrong-password"))));
    }

    @Test
    void serverTimeoutLeavesDevicePending() throws Exception {
        SIM.delayMs = 3000; // read timeout is 2 s in this test
        send(admin, "POST", "/api/gps-devices", tracker("t", "Tracker", IMEI_1))
                .andExpect(jsonPath("$.registrationStatus").value("PENDING"))
                .andExpect(jsonPath("$.registrationError", containsString("did not answer in time")));
        SIM.delayMs = 0;
    }

    // ------------------------------------------------------------------ editing, linking, deleting

    @Test
    void editUpdatesServerDeviceAndKeepsServerSideAttributes() throws Exception {
        long id = register(tracker("e", "Tracker", IMEI_1));
        long serverId = SIM.idOf(IMEI_1);
        SIM.devices.get(serverId).put("attributes", new HashMap<>(Map.of("speedLimit", 40)));
        Map<String, Object> update = new HashMap<>(tracker(null, "Renamed tracker", IMEI_1));
        update.remove("requestKey");
        send(admin, "PUT", "/api/gps-devices/" + id, update)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Renamed tracker"));
        assertThat(SIM.devices.get(serverId).get("name")).isEqualTo("Renamed tracker");
        assertThat(SIM.devices.get(serverId).get("attributes").toString()).contains("speedLimit");

        // A server-side failure is reported and the FleetPro record is not changed.
        SIM.readonly = true;
        update.put("name", "Not saved");
        send(admin, "PUT", "/api/gps-devices/" + id, update)
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message", containsString("not allowed to create, change")));
        send(admin, "GET", "/api/gps-devices/" + id, null).andExpect(jsonPath("$.device.name").value("Renamed tracker"));
    }

    @Test
    void linkReplaceUnlinkKeepVehicleColumnAndHistoryInStep() throws Exception {
        long truck = vehicle("TN 01 AB 1234");
        Map<String, Object> first = tracker("l1", "Tracker 1", IMEI_1);
        first.put("vehicleId", truck);
        long d1 = register(first);
        long server1 = SIM.idOf(IMEI_1);
        send(admin, "GET", "/api/vehicles/" + truck, null)
                .andExpect(jsonPath("$.traccarDeviceId").value(server1))
                .andExpect(jsonPath("$.gpsDevice.id").value(d1));

        // A second device for the same vehicle needs an explicit replace.
        Map<String, Object> second = tracker("l2", "Tracker 2", IMEI_2);
        second.put("vehicleId", truck);
        send(admin, "POST", "/api/gps-devices", second).andExpect(status().isConflict());
        assertThat(SIM.devices).hasSize(1); // nothing created remotely for the refused request
        second.put("replaceExisting", true);
        long d2 = register(second);
        send(admin, "GET", "/api/vehicles/" + truck, null)
                .andExpect(jsonPath("$.gpsDevice.id").value(d2))
                .andExpect(jsonPath("$.traccarDeviceId").value(SIM.idOf(IMEI_2)));
        send(admin, "GET", "/api/gps-devices/" + d1, null)
                .andExpect(jsonPath("$.device.vehicle").value(nullValue()))
                .andExpect(jsonPath("$.assignments", hasSize(1)))
                .andExpect(jsonPath("$.assignments[0].unassignedAt").isNotEmpty());

        send(admin, "DELETE", "/api/gps-devices/" + d2 + "/vehicle", null).andExpect(status().isOk());
        send(admin, "GET", "/api/vehicles/" + truck, null)
                .andExpect(jsonPath("$.traccarDeviceId").value(nullValue()))
                .andExpect(jsonPath("$.gpsDevice").value(nullValue()));

        // Linking from the vehicle form (gpsDeviceId) also works and goes through the same rules.
        send(admin, "PUT", "/api/vehicles/" + truck, Map.of("registrationNumber", "TN 01 AB 1234", "vehicleType", "TRUCK",
                "fuelType", "DIESEL", "status", "ACTIVE", "gpsDeviceId", d1)).andExpect(status().isOk());
        send(admin, "GET", "/api/gps-devices/options?vehicleId=" + truck, null)
                .andExpect(jsonPath("$[?(@.id == " + d1 + ")]").exists());
    }

    @Test
    void wizardCanCreateVehicleTogetherWithDevice() throws Exception {
        Map<String, Object> body = phone("nv", "ANDROID", "Ravi phone", "70112233");
        body.put("newVehicle", Map.of("registrationNumber", "KA 05 MN 4321", "vehicleType", "VAN", "fuelType", "DIESEL"));
        send(admin, "POST", "/api/gps-devices", body)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.vehicle.registrationNumber").value("KA 05 MN 4321"));
        send(admin, "GET", "/api/vehicles/options", null)
                .andExpect(jsonPath("$[0].gpsDeviceName").value("Ravi phone"));
    }

    @Test
    void deleteIsRefusedWhileLinkedArchivesWithHistoryAndServerDeleteIsAdminOnly() throws Exception {
        long truck = vehicle("TN 09 GH 3456");
        Map<String, Object> body = tracker("del", "Tracker", IMEI_1);
        body.put("vehicleId", truck);
        long id = register(body);
        send(admin, "DELETE", "/api/gps-devices/" + id, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message", containsString("Unlink it first")));

        send(admin, "DELETE", "/api/gps-devices/" + id + "/vehicle", null).andExpect(status().isOk());
        MockHttpSession manager = userSession("gps-manager", Role.MANAGER);
        send(manager, "DELETE", "/api/gps-devices/" + id + "?removeFromServer=true", null).andExpect(status().isForbidden());
        assertThat(SIM.devices).hasSize(1);

        // Removing from FleetPro only keeps the server device and archives the record (it has history).
        send(manager, "DELETE", "/api/gps-devices/" + id, null).andExpect(status().isNoContent());
        assertThat(SIM.devices).hasSize(1);
        send(admin, "GET", "/api/gps-devices", null).andExpect(jsonPath("$.summary.total").value(0));
        assertThat(jdbc.queryForObject("select count(*) from gps_device_assignment where device_id = ?", Integer.class, id))
                .isEqualTo(1);
        // Sync does not offer the archived device as newly discovered.
        send(admin, "POST", "/api/gps-devices/sync", null).andExpect(jsonPath("$.discovered").value(0));

        // Registering the same identifier again restores the record instead of duplicating it.
        long again = register(tracker("del-2", "Tracker again", IMEI_1));
        assertThat(again).isEqualTo(id);
        send(admin, "DELETE", "/api/gps-devices/" + id + "?removeFromServer=true", null).andExpect(status().isNoContent());
        assertThat(SIM.devices).isEmpty();
    }

    // ------------------------------------------------------------------ verification

    @Test
    void verificationNeedsRealValidGpsBeforeReportingConnected() throws Exception {
        long id = register(phone("v", "ANDROID", "Phone", "55501234"));
        long serverId = SIM.idOf("55501234");
        // Viewing the device first caches the GPS server's state ("awaiting data"); the details shown after a
        // successful check below must not come from that older cached state.
        send(admin, "GET", "/api/gps-devices/" + id, null).andExpect(jsonPath("$.device.state").value("AWAITING_DATA"));

        JsonNode c = checkKeepingCache(id);
        assertThat(c.get("connected").asBoolean()).isFalse();
        assertThat(c.get("stages").get(0).get("state").asString()).isEqualTo("DONE");
        assertThat(c.get("stages").get(2).get("state").asString()).isEqualTo("ACTIVE");
        assertThat(c.get("issues").get(0).get("code").asString()).isEqualTo("NO_COMMUNICATION");

        // Communicating, but the position is flagged invalid: not connected, "no GPS fix" advice.
        SIM.report(serverId, 13.08, 80.27, false, now(), 0.0, null, Map.of());
        c = checkKeepingCache(id);
        assertThat(c.get("connected").asBoolean()).isFalse();
        assertThat(c.get("latestPosition").isNull()).isTrue();
        assertThat(c.get("issues").get(0).get("code").asString()).isEqualTo("NO_GPS_FIX");

        // "Valid" but 0,0 is not a real fix either.
        SIM.report(serverId, 0.0, 0.0, true, now(), 0.0, null, Map.of());
        assertThat(checkKeepingCache(id).get("connected").asBoolean()).isFalse();

        SIM.report(serverId, 13.0827, 80.2707, true, now(), 10.0, 8.0, Map.of());
        c = checkKeepingCache(id);
        assertThat(c.get("connected").asBoolean()).isTrue();
        assertThat(c.get("latestPosition").get("accuracy").asDouble()).isEqualTo(8.0);
        assertThat(c.get("firstPosition").get("latitude").asDouble()).isEqualTo(13.0827);
        assertThat(c.get("issues")).isEmpty();
        send(admin, "GET", "/api/gps-devices/" + id, null)
                .andExpect(jsonPath("$.device.state").value("CONNECTED"))
                .andExpect(jsonPath("$.history[?(@.type == 'FIRST_FIX')]").exists());
    }

    @Test
    void offlineAndStalePositionsAreDistinguishedFromConnectivity() throws Exception {
        long id = register(tracker("s", "Tracker", IMEI_1));
        long serverId = SIM.idOf(IMEI_1);
        // Online, but the last valid fix is two hours old: stale position, not "offline".
        SIM.report(serverId, 13.08, 80.27, true, now().minusHours(2), 0.0, null, Map.of());
        JsonNode c = check(id);
        assertThat(c.get("connection").asString()).isEqualTo("online");
        assertThat(c.get("positionStale").asBoolean()).isTrue();
        assertThat(c.get("issues").toString()).contains("STALE_POSITION");

        SIM.setStatus(serverId, "offline", now().minusHours(3));
        c = check(id);
        assertThat(c.get("connection").asString()).isEqualTo("offline");
        assertThat(c.get("issues").toString()).contains("\"OFFLINE\"");
        send(admin, "GET", "/api/gps-devices", null).andExpect(jsonPath("$.summary.offline").value(1));
    }

    // ------------------------------------------------------------------ sync, discovery, live

    @Test
    void syncDiscoversImportsAndMarksMissingDevices() throws Exception {
        long id = register(tracker("m", "Tracker", IMEI_1));
        SIM.addDevice("Created in Traccar", "11122233");
        send(admin, "POST", "/api/gps-devices/sync", null)
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.discovered").value(1));
        // A second sync does not discover it again.
        send(admin, "POST", "/api/gps-devices/sync", null).andExpect(jsonPath("$.discovered").value(0));
        send(admin, "GET", "/api/gps-devices", null)
                .andExpect(jsonPath("$.summary.discovered").value(1))
                .andExpect(jsonPath("$.summary.total").value(1));
        send(admin, "POST", "/api/gps-devices/import-discovered", null).andExpect(jsonPath("$.imported").value(1));
        send(admin, "GET", "/api/gps-devices", null).andExpect(jsonPath("$.summary.total").value(2));

        // Deleted on the server: marked missing, kept in FleetPro.
        SIM.devices.remove(SIM.idOf(IMEI_1));
        send(admin, "POST", "/api/gps-devices/sync", null).andExpect(jsonPath("$.missing").value(1));
        send(admin, "GET", "/api/gps-devices/" + id, null).andExpect(jsonPath("$.device.state").value("MISSING"));
    }

    @Test
    void liveTrackingShowsMultipleDevicesWithOnlyReportedSensorValues() throws Exception {
        long[] trucks = { vehicle("TN 01 A 1"), vehicle("TN 01 A 2"), vehicle("TN 01 A 3") };
        String[] imeis = { IMEI_1, IMEI_2, IMEI_3 };
        for (int i = 0; i < 3; i++) {
            Map<String, Object> body = tracker("live" + i, "Tracker " + i, imeis[i]);
            body.put("vehicleId", trucks[i]);
            register(body);
        }
        SIM.report(SIM.idOf(IMEI_1), 13.08, 80.27, true, now(), 20.0, 5.0, Map.of("ignition", true, "batteryLevel", 87));
        SIM.report(SIM.idOf(IMEI_2), 12.97, 77.59, true, now(), 0.0, null, Map.of("ignition", true));
        cache.invalidate();
        JsonNode live = read(send(admin, "GET", "/api/live", null).andExpect(status().isOk()));
        assertThat(live.get("source").asString()).isEqualTo("LIVE");
        Map<String, JsonNode> byReg = new HashMap<>();
        live.get("vehicles").forEach(v -> byReg.put(v.get("registrationNumber").asString(), v));
        JsonNode moving = byReg.get("TN 01 A 1");
        assertThat(moving.get("status").asString()).isEqualTo("MOVING");
        assertThat(moving.get("deviceName").asString()).isEqualTo("Tracker 0");
        assertThat(moving.get("accuracy").asDouble()).isEqualTo(5.0);
        assertThat(moving.get("batteryLevel").asDouble()).isEqualTo(87.0);
        JsonNode idling = byReg.get("TN 01 A 2");
        assertThat(idling.get("status").asString()).isEqualTo("IDLING");
        assertThat(idling.get("batteryLevel").isNull()).isTrue(); // not reported: not invented
        assertThat(byReg.get("TN 01 A 3").get("status").asString()).isEqualTo("NO_GPS");
        assertThat(live.get("counts").get("idling").asInt()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ bulk CSV

    @Test
    void bulkCsvValidatesThenImportsIdempotently() throws Exception {
        vehicle("TN 01 AB 1234");
        String csv = "name,identifier,type,manufacturer,model,protocol,sim_number,vehicle_registration,installation_date,description\n"
                + "Truck tracker," + IMEI_1 + ",tracker,Teltonika,FMB003,teltonika,,TN 01 AB 1234,2026-01-15,Dash\n"
                + "Driver phone,48213977,android,,,,,,,\n"
                + "Broken,12ab,tracker,,,,,,,\n";
        send(admin, "POST", "/api/gps-devices/bulk", Map.of("csv", csv, "validateOnly", true))
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.valid").value(2))
                .andExpect(jsonPath("$.failed").value(1))
                .andExpect(jsonPath("$.rows[2].status").value("ERROR"));
        assertThat(SIM.devices).isEmpty();

        send(admin, "POST", "/api/gps-devices/bulk", Map.of("csv", csv, "validateOnly", false))
                .andExpect(jsonPath("$.created").value(2))
                .andExpect(jsonPath("$.failed").value(1));
        assertThat(SIM.devices).hasSize(2);
        send(admin, "POST", "/api/gps-devices/bulk", Map.of("csv", csv, "validateOnly", false))
                .andExpect(jsonPath("$.created").value(0))
                .andExpect(jsonPath("$.rows[0].status").value("UNCHANGED"));
        assertThat(SIM.devices).hasSize(2);
        send(admin, "GET", "/api/vehicles/options", null).andExpect(jsonPath("$[0].gpsDeviceName").value("Truck tracker"));
        send(admin, "GET", "/api/gps-devices/bulk/template", null)
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("vehicle_registration")));
    }

    // ------------------------------------------------------------------ security

    @Test
    void viewersCanReadButNotChangeAndAnonymousIsRejected() throws Exception {
        long id = register(tracker("sec", "Tracker", IMEI_1));
        MockHttpSession viewer = userSession("gps-viewer", Role.VIEWER);
        send(viewer, "GET", "/api/gps-devices", null).andExpect(status().isOk());
        send(viewer, "GET", "/api/gps-devices/" + id, null).andExpect(status().isOk());
        send(viewer, "POST", "/api/gps-devices", tracker("v2", "X", IMEI_2)).andExpect(status().isForbidden());
        send(viewer, "POST", "/api/gps-devices/sync", null).andExpect(status().isForbidden());
        send(viewer, "DELETE", "/api/gps-devices/" + id, null).andExpect(status().isForbidden());
        send(viewer, "PUT", "/api/settings/gps", Map.of("deviceHost", "x.test")).andExpect(status().isForbidden());
        MockHttpSession manager = userSession("gps-manager2", Role.MANAGER);
        send(manager, "PUT", "/api/settings/gps", Map.of("deviceHost", "x.test")).andExpect(status().isForbidden());
        mvc.perform(get("/api/gps-devices")).andExpect(status().isUnauthorized());
        // Without the CSRF token, writes are refused even for an administrator.
        mvc.perform(post("/api/gps-devices/sync").session(admin)).andExpect(status().isForbidden());
    }

    @Test
    void traccarCredentialsNeverReachTheBrowser() throws Exception {
        long id = register(tracker("cred", "Tracker", IMEI_1));
        for (String path : new String[] { "/api/gps-devices", "/api/gps-devices/catalog", "/api/gps-devices/" + id,
                "/api/gps-devices/" + id + "/connection", "/api/settings/gps", "/api/settings/traccar", "/api/live",
                "/api/config" }) {
            send(admin, "GET", path, null)
                    .andExpect(status().isOk())
                    .andExpect(content().string(not(containsString(SimulatedTraccar.PASSWORD))));
        }
        // The REST API address is not offered to devices; the device host is.
        send(admin, "GET", "/api/gps-devices/catalog", null)
                .andExpect(jsonPath("$.server.deviceHost").value("gps.fleet.test"))
                .andExpect(content().string(not(containsString(SIM.url()))));
    }

    @Test
    void deviceConnectionSettingsAreValidatedAndOverrideEnvironment() throws Exception {
        send(admin, "PUT", "/api/settings/gps", Map.of("deviceHost", "http://bad/x")).andExpect(status().isBadRequest());
        send(admin, "PUT", "/api/settings/gps", Map.of("protocolPorts", "notaprotocol=1234")).andExpect(status().isBadRequest());
        send(admin, "PUT", "/api/settings/gps", Map.of("deviceHost", "Track.Example.com",
                "clientUrl", "https://track.example.com:5055", "protocolPorts", "teltonika=6027"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deviceHost").value("track.example.com"))
                .andExpect(jsonPath("$.deviceHostSource").value("SETTINGS"));
        long id = register(tracker("port", "Tracker", IMEI_1));
        send(admin, "GET", "/api/gps-devices/" + id, null).andExpect(content().string(containsString("6027")));
    }
}
