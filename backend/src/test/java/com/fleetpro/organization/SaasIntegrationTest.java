package com.fleetpro.organization;

import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.fleetpro.support.Sessions;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Plans and limits, platform organization management, invitations, reset links, onboarding and search. */
@SpringBootTest(properties = {
        "fleetpro.security.username=saas-root",
        "fleetpro.security.password=saas-root-password",
        "fleetpro.public-url=https://fleet.example.test/"
})
@AutoConfigureMockMvc
class SaasIntegrationTest {

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;

    private ResultActions send(MockHttpSession session, String method, String path, Object body) throws Exception {
        var request = switch (method) {
            case "POST" -> post(path);
            case "PUT" -> put(path);
            case "DELETE" -> delete(path);
            default -> get(path);
        };
        if (session != null) {
            request.session(session);
        }
        request.with(csrf());
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        }
        return mvc.perform(request);
    }

    private JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private void loginFails(String username, String password) throws Exception {
        mvc.perform(post("/api/auth/login").with(csrf()).param("username", username).param("password", password))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void platformCreatesOrganizationWithPlanAndInvitedAdmin() throws Exception {
        MockHttpSession root = Sessions.login(mvc, "saas-root", "saas-root-password");

        // A plan with limits. Prices are whatever the administrator types; none are built in.
        JsonNode plan = body(send(root, "POST", "/api/platform/plans", Map.of("name", "Starter 1",
                "maxVehicles", 1, "maxUsers", 2, "priceAmount", 499, "priceCurrency", "inr",
                "billingPeriod", "monthly")).andExpect(status().isCreated()));
        assertThat(plan.get("priceCurrency").asString()).isEqualTo("INR");
        assertThat(plan.get("billingPeriod").asString()).isEqualTo("MONTHLY");
        send(root, "POST", "/api/platform/plans", Map.of("name", "starter 1")).andExpect(status().isConflict());
        send(root, "POST", "/api/platform/plans", Map.of("name", "Bad", "maxVehicles", 0))
                .andExpect(status().isBadRequest());

        // New organization with an invited administrator.
        JsonNode created = body(send(root, "POST", "/api/platform/organizations", Map.of("name", "Kovai Movers",
                "planId", plan.get("id").asLong(), "trialEndsOn", LocalDate.now().plusDays(3).toString(),
                "adminUsername", "kovai.admin", "adminEmail", "owner@kovai.example"))
                .andExpect(status().isCreated()));
        long orgId = created.get("organization").get("id").asLong();
        assertThat(created.get("organization").get("subscriptionStatus").asString()).isEqualTo("TRIAL");
        assertThat(created.get("organization").get("warning").asString()).contains("trial ends");
        String link = created.get("invitation").get("link").asString();
        String token = created.get("invitation").get("token").asString();
        assertThat(link).isEqualTo("https://fleet.example.test/#/invite?token=" + token);
        assertThat(created.get("invitation").get("emailed").asBoolean()).isFalse(); // no SMTP in tests
        // Only the hash is stored.
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM account_token WHERE token_hash = ?", Long.class, token))
                .isZero();
        send(root, "POST", "/api/platform/organizations", Map.of("name", "kovai movers", "adminUsername", "x.y.z"))
                .andExpect(status().isConflict());

        // The invited administrator cannot sign in before accepting.
        loginFails("kovai.admin", "");
        JsonNode info = body(send(null, "POST", "/api/auth/link/inspect", Map.of("token", token))
                .andExpect(status().isOk()));
        assertThat(info.get("purpose").asString()).isEqualTo("INVITE");
        assertThat(info.get("username").asString()).isEqualTo("kovai.admin");
        assertThat(info.get("organizationName").asString()).isEqualTo("Kovai Movers");
        send(null, "POST", "/api/auth/link/complete", Map.of("token", token, "password", "short"))
                .andExpect(status().isBadRequest());
        send(null, "POST", "/api/auth/link/complete", Map.of("token", token, "password", "kovai-admin-pass-1",
                "fullName", "Kovai Owner")).andExpect(status().isOk());
        // Links work once.
        send(null, "POST", "/api/auth/link/inspect", Map.of("token", token)).andExpect(status().isNotFound());
        send(null, "POST", "/api/auth/link/inspect", Map.of("token", "x".repeat(43))).andExpect(status().isNotFound());

        MockHttpSession kovai = Sessions.login(mvc, "kovai.admin", "kovai-admin-pass-1");
        JsonNode me = body(send(kovai, "GET", "/api/auth/me", null).andExpect(status().isOk()));
        assertThat(me.get("organizationId").asLong()).isEqualTo(orgId);
        assertThat(me.get("fullName").asString()).isEqualTo("Kovai Owner");

        // Organization admins are not platform administrators.
        send(kovai, "GET", "/api/platform/organizations", null).andExpect(status().isForbidden());
        send(kovai, "POST", "/api/account/organization", Map.of("organizationId", 1)).andExpect(status().isForbidden());

        // Vehicle limit: 1.
        send(kovai, "POST", "/api/vehicles", Map.of("registrationNumber", "TN 38 AB 1001", "vehicleType", "TRUCK", "fuelType", "DIESEL"))
                .andExpect(status().isCreated());
        String limit = body(send(kovai, "POST", "/api/vehicles", Map.of("registrationNumber", "TN 38 AB 1002", "vehicleType", "TRUCK", "fuelType", "DIESEL"))
                .andExpect(status().isConflict())).get("message").asString();
        assertThat(limit).contains("allows 1 vehicles");

        // User limit: 2 (the admin plus one invitation).
        JsonNode invited = body(send(kovai, "POST", "/api/users", Map.of("username", "kovai.ops", "role",
                "GPS_OPERATOR")).andExpect(status().isCreated()));
        assertThat(invited.get("invitationPending").asBoolean()).isTrue();
        assertThat(invited.get("invitation").get("purpose").asString()).isEqualTo("INVITE");
        send(kovai, "POST", "/api/users", Map.of("username", "kovai.acc", "role", "ACCOUNTANT",
                "password", "kovai-accounts-1")).andExpect(status().isConflict());

        // A new invitation replaces the old one.
        String first = invited.get("invitation").get("token").asString();
        String second = body(send(kovai, "POST", "/api/users/" + invited.get("id").asLong() + "/link", null)
                .andExpect(status().isOk())).get("token").asString();
        send(null, "POST", "/api/auth/link/inspect", Map.of("token", first)).andExpect(status().isNotFound());
        send(null, "POST", "/api/auth/link/inspect", Map.of("token", second)).andExpect(status().isOk());

        // Users of another organization are not reachable.
        long rootId = jdbc.queryForObject("SELECT id FROM app_user WHERE username = 'saas-root'", Long.class);
        send(kovai, "POST", "/api/users/" + rootId + "/link", null).andExpect(status().isNotFound());

        // Subscription summary and usage, readable by the organization.
        JsonNode sub = body(send(kovai, "GET", "/api/organization/subscription", null).andExpect(status().isOk()));
        assertThat(sub.get("plan").get("name").asString()).isEqualTo("Starter 1");
        assertThat(sub.get("usage").get("vehicles").asLong()).isEqualTo(1);
        assertThat(sub.get("usage").get("users").asLong()).isEqualTo(2);

        // Removing the plan lifts the limit.
        send(root, "PUT", "/api/platform/organizations/" + orgId, Map.of("planId", 0, "subscriptionStatus", "ACTIVE",
                "paidUntil", LocalDate.now().plusMonths(1).toString())).andExpect(status().isOk());
        send(kovai, "POST", "/api/vehicles", Map.of("registrationNumber", "TN 38 AB 1002", "vehicleType", "TRUCK", "fuelType", "DIESEL"))
                .andExpect(status().isCreated());
        // A plan in use cannot be deleted while assigned; unassigned it can.
        send(root, "DELETE", "/api/platform/plans/" + plan.get("id").asLong(), null).andExpect(status().isNoContent());

        // The platform administrator cannot suspend their own organization.
        send(root, "PUT", "/api/platform/organizations/1", Map.of("status", "SUSPENDED"))
                .andExpect(status().isConflict());
        // Suspending a customer ends access for its users.
        send(root, "PUT", "/api/platform/organizations/" + orgId, Map.of("status", "SUSPENDED"))
                .andExpect(status().isOk());
        send(kovai, "GET", "/api/vehicles", null).andExpect(r -> assertThat(r.getResponse().getStatus())
                .isIn(401, 403));
        send(root, "PUT", "/api/platform/organizations/" + orgId, Map.of("status", "ACTIVE"))
                .andExpect(status().isOk());

        // Audit trail.
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE organization_id = ? AND action IN "
                + "('USER_INVITE', 'INVITE_ACCEPTED', 'ORGANIZATION_CREATE')", Long.class, orgId)).isGreaterThanOrEqualTo(3);
    }

    @Test
    void resetLinkOnboardingSearchAndProfile() throws Exception {
        MockHttpSession root = Sessions.login(mvc, "saas-root", "saas-root-password");
        JsonNode user = body(send(root, "POST", "/api/users", Map.of("username", "reset.me", "role", "VIEWER",
                "password", "first-password-1")).andExpect(status().isCreated()));
        assertThat(user.get("invitation").isNull()).isTrue();
        MockHttpSession viewer = Sessions.login(mvc, "reset.me", "first-password-1");

        // Reset link from the administrator; using it ends the user's sessions and the old password.
        String token = body(send(root, "POST", "/api/users/" + user.get("id").asLong() + "/link", null)
                .andExpect(status().isOk())).get("token").asString();
        JsonNode info = body(send(null, "POST", "/api/auth/link/inspect", Map.of("token", token)));
        assertThat(info.get("purpose").asString()).isEqualTo("RESET");
        send(null, "POST", "/api/auth/link/complete", Map.of("token", token, "password", "second-password-2"))
                .andExpect(status().isOk());
        loginFails("reset.me", "first-password-1");
        send(viewer, "GET", "/api/vehicles", null).andExpect(status().isUnauthorized());
        viewer = Sessions.login(mvc, "reset.me", "second-password-2");

        // Non-administrators cannot create links.
        send(viewer, "POST", "/api/users/" + user.get("id").asLong() + "/link", null)
                .andExpect(status().isForbidden());

        // Self-service reset is unavailable without SMTP, and the answer never reveals accounts.
        assertThat(body(send(null, "GET", "/api/auth/forgot", null)).get("available").asBoolean()).isFalse();
        send(null, "POST", "/api/auth/forgot", Map.of("username", "reset.me")).andExpect(status().isAccepted());
        send(null, "POST", "/api/auth/forgot", Map.of("username", "nobody")).andExpect(status().isAccepted());

        // Onboarding checklist from real data.
        JsonNode list = body(send(root, "GET", "/api/organization/onboarding", null).andExpect(status().isOk()));
        assertThat(list.get("total").asInt()).isEqualTo(7);
        send(root, "POST", "/api/vehicles", Map.of("registrationNumber", "KA 01 SR 4242", "make", "Tata", "vehicleType", "TRUCK", "fuelType", "DIESEL"))
                .andExpect(status().isCreated());
        JsonNode after = body(send(root, "GET", "/api/organization/onboarding", null));
        assertThat(after.get("done").asInt()).isGreaterThan(list.get("done").asInt());
        send(viewer, "GET", "/api/organization/onboarding", null).andExpect(status().isForbidden());
        assertThat(body(send(root, "POST", "/api/organization/onboarding/dismiss", null)
                .andExpect(status().isOk())).get("dismissed").asBoolean()).isTrue();

        // Company profile validation.
        send(root, "PUT", "/api/organization", Map.of("name", "Default Fleet", "gstin", "12345"))
                .andExpect(status().isBadRequest());
        send(root, "PUT", "/api/organization", Map.of("name", "Default Fleet", "gstin", "33aaaaa0000a1z5",
                "contactEmail", "Ops@Example.com")).andExpect(status().isOk());
        JsonNode profile = body(send(root, "GET", "/api/organization", null));
        assertThat(profile.get("gstin").asString()).isEqualTo("33AAAAA0000A1Z5");
        assertThat(profile.get("contactEmail").asString()).isEqualTo("ops@example.com");
        send(viewer, "PUT", "/api/organization", Map.of("name", "Hacked")).andExpect(status().isForbidden());

        // Search: organization records only, LIKE wildcards are literal.
        JsonNode hits = body(send(viewer, "GET", "/api/search?q=sr 42", null).andExpect(status().isOk()));
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).get("link").asString()).startsWith("#/vehicle?id=");
        assertThat(body(send(viewer, "GET", "/api/search?q=%25%25", null))).isEmpty();
        assertThat(body(send(viewer, "GET", "/api/search?q=k", null))).isEmpty();
        send(null, "GET", "/api/search?q=tata", null).andExpect(status().isUnauthorized());
    }

    @Test
    void operationalReports() throws Exception {
        MockHttpSession root = Sessions.login(mvc, "saas-root", "saas-root-password");
        long org = 1;
        jdbc.update("INSERT INTO alert (organization_id, alert_type, severity, dedupe_key, title, occurred_at, created_at, "
                + "updated_at) VALUES (?, 'GEOFENCE_ENTER', 'INFO', 'r1', 'Entered Depot', CURRENT_TIMESTAMP, "
                + "CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", org);
        for (String kind : new String[] { "alerts", "geofence-events", "devices", "documents", "vehicle-status",
                "driver-activity", "maintenance" }) {
            JsonNode r = body(send(root, "GET", "/api/reports/ops/" + kind, null).andExpect(status().isOk()));
            assertThat(r.get("columns").size()).as(kind).isGreaterThan(3);
            assertThat(r.get("rows").size()).isEqualTo((int) Math.min(r.get("total").asLong(), 25));
        }
        JsonNode events = body(send(root, "GET", "/api/reports/ops/geofence-events", null));
        assertThat(events.get("total").asLong()).isEqualTo(1);
        assertThat(events.get("rows").get(0).get(3).asString()).isEqualTo("Entered");
        String csv = send(root, "GET", "/api/reports/ops/alerts.csv", null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(csv.lines().count()).isEqualTo(2);
        send(root, "GET", "/api/reports/ops/users", null).andExpect(status().isBadRequest());
        send(root, "GET", "/api/reports/ops/alerts?from=2020-01-01&to=2026-12-01", null)
                .andExpect(status().isBadRequest());

        // Another organization sees none of it.
        JsonNode created = body(send(root, "POST", "/api/platform/organizations", Map.of("name", "Report Isolation",
                "adminUsername", "iso.admin")).andExpect(status().isCreated()));
        String token = created.get("invitation").get("token").asString();
        send(null, "POST", "/api/auth/link/complete", Map.of("token", token, "password", "iso-admin-password"))
                .andExpect(status().isOk());
        MockHttpSession other = Sessions.login(mvc, "iso.admin", "iso-admin-password");
        assertThat(body(send(other, "GET", "/api/reports/ops/geofence-events", null)).get("total").asLong()).isZero();
        assertThat(send(other, "GET", "/api/reports/ops/alerts.csv", null).andReturn().getResponse()
                .getContentAsString().lines().count()).isEqualTo(1);
        // ... and its data export holds only its own users and none of the first company's alerts.
        var started = mvc.perform(MockMvcRequestBuilders
                .get("/api/organization/export").session(other)).andReturn();
        byte[] zipped = mvc.perform(MockMvcRequestBuilders
                .asyncDispatch(started)).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        StringBuilder all = new StringBuilder();
        String exportedUsers = "";
        try (var zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(zipped))) {
            for (var e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                String text = new String(zip.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                all.append(text);
                if (e.getName().equals("app_user.csv")) {
                    exportedUsers = text;
                }
            }
        }
        // The platform administrator's own actions inside this company are part of its audit log; its account is not.
        assertThat(exportedUsers).contains("iso.admin").doesNotContain("saas-root");
        assertThat(all.toString()).doesNotContain("Entered Depot");
    }

    @Test
    void exportHealthAndHeaders() throws Exception {
        MockHttpSession root = Sessions.login(mvc, "saas-root", "saas-root-password");
        var started = mvc.perform(MockMvcRequestBuilders
                .get("/api/organization/export").session(root)).andReturn();
        var response = mvc.perform(MockMvcRequestBuilders
                .asyncDispatch(started)).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(response.getHeader("Content-Disposition")).contains("fleetpro-export-");
        var names = new java.util.ArrayList<String>();
        String users = null;
        try (var zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(
                response.getContentAsByteArray()))) {
            for (var e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                names.add(e.getName());
                String text = new String(zip.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                if (e.getName().equals("app_user.csv")) {
                    users = text;
                }
            }
        }
        assertThat(names).contains("vehicle.csv", "app_user.csv", "audit_log.csv", "README.txt");
        assertThat(users).contains("saas-root").doesNotContain("password_hash").doesNotContain("{bcrypt}");

        // Viewers cannot export.
        send(root, "POST", "/api/users", Map.of("username", "export.viewer", "password", "viewer-password-1",
                "role", "VIEWER")).andExpect(status().isCreated());
        MockHttpSession viewer = Sessions.login(mvc, "export.viewer", "viewer-password-1");
        send(viewer, "GET", "/api/organization/export", null).andExpect(status().isForbidden());

        // Readiness is public and checks the database; security headers are present.
        var ready = send(null, "GET", "/api/health/ready", null).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(ready.getContentAsString()).contains("\"database\":true");
        assertThat(ready.getHeader("Permissions-Policy")).contains("camera=()");
        assertThat(ready.getHeader("Content-Security-Policy")).contains("default-src");
        assertThat(ready.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
    }

    @org.springframework.beans.factory.annotation.Autowired
    com.fleetpro.common.DataRetentionJob retention;

    @Test
    void retentionRemovesOnlyOldTemporaryData() {
        jdbc.update("INSERT INTO gps_device_event (organization_id, event_type, success, created_at) "
                + "VALUES (1, 'SYNC', TRUE, ?)", java.sql.Timestamp.from(java.time.Instant.now().minus(400,
                        java.time.temporal.ChronoUnit.DAYS)));
        jdbc.update("INSERT INTO gps_device_event (organization_id, event_type, success, created_at) "
                + "VALUES (1, 'SYNC', TRUE, CURRENT_TIMESTAMP)");
        long auditBefore = jdbc.queryForObject("SELECT COUNT(*) FROM audit_log", Long.class);
        var r = retention.purge(java.time.Instant.now());
        assertThat(r.deviceEvents()).isEqualTo(1);
        assertThat(r.audit()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log", Long.class)).isEqualTo(auditBefore);
    }

    @Test
    void gpsOperatorCannotAddVehiclesThroughTheDeviceWizard() throws Exception {
        MockHttpSession root = Sessions.login(mvc, "saas-root", "saas-root-password");
        send(root, "POST", "/api/users", Map.of("username", "gps.op", "password", "gps-op-password-1",
                "role", "GPS_OPERATOR")).andExpect(status().isCreated());
        MockHttpSession op = Sessions.login(mvc, "gps.op", "gps-op-password-1");
        long vehiclesBefore = jdbc.queryForObject("SELECT COUNT(*) FROM vehicle", Long.class);
        send(op, "POST", "/api/gps-devices", Map.of("deviceType", "ANDROID", "name", "Op phone", "uniqueId", "778899",
                "newVehicle", Map.of("registrationNumber", "KA 01 OP 1", "vehicleType", "TRUCK", "fuelType", "DIESEL")))
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM vehicle", Long.class)).isEqualTo(vehiclesBefore);
        send(op, "POST", "/api/vehicles", Map.of("registrationNumber", "KA 01 OP 2", "vehicleType", "TRUCK",
                "fuelType", "DIESEL")).andExpect(status().isForbidden());
    }
}
