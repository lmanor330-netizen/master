package com.fleetpro.tenant;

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

import java.time.LocalDate;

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
import org.springframework.test.web.servlet.ResultActions;

import com.fleetpro.auth.AppUser;
import com.fleetpro.auth.AppUserRepository;
import com.fleetpro.auth.Role;
import com.fleetpro.organization.Organization;
import com.fleetpro.organization.OrganizationRepository;
import com.fleetpro.support.Sessions;

import tools.jackson.databind.ObjectMapper;

/**
 * Two companies on one installation: each sees only its own records, users and audit trail, whatever IDs the
 * browser sends; roles grant only their permissions; only a platform administrator can switch organization.
 */
@SpringBootTest(properties = {
        "fleetpro.security.username=platform-root",
        "fleetpro.security.password=platform-root-password"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class MultiCompanyIsolationTest {

    private static final String PASSWORD = "company-password-123";

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private AppUserRepository users;
    @Autowired private OrganizationRepository organizations;
    @Autowired private PasswordEncoder encoder;

    private long acme;
    private long globex;

    @BeforeEach
    void companies() {
        acme = 1L; // the initial organization that existing data was migrated into
        globex = organizations.save(new Organization("Globex Logistics")).getId();
        user("acme-admin", Role.ADMIN, acme);
        user("globex-admin", Role.ADMIN, globex);
    }

    private void user(String name, Role role, long org) {
        users.save(new AppUser(name, name, encoder.encode(PASSWORD), role, org));
    }

    private MockHttpSession login(String name) throws Exception {
        return Sessions.login(mvc, name, PASSWORD);
    }

    private ResultActions send(MockHttpSession s, String method, String path, String body) throws Exception {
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
        return mvc.perform(request.session(s));
    }

    private long vehicle(MockHttpSession s, String registration) throws Exception {
        String r = send(s, "POST", "/api/vehicles", "{\"registrationNumber\":\"" + registration
                + "\",\"vehicleType\":\"TRUCK\",\"fuelType\":\"DIESEL\"}").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(r).get("id").asLong();
    }

    @Test
    void recordsOfOneCompanyAreInvisibleAndUntouchableForAnother() throws Exception {
        MockHttpSession a = login("acme-admin");
        MockHttpSession g = login("globex-admin");
        long acmeTruck = vehicle(a, "TN 01 AC 0001");

        send(g, "GET", "/api/vehicles", null).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0))
                .andExpect(content().string(not(containsString("TN 01 AC 0001"))));
        send(g, "GET", "/api/vehicles/" + acmeTruck, null).andExpect(status().isNotFound());
        send(g, "PUT", "/api/vehicles/" + acmeTruck, "{\"registrationNumber\":\"HIJACK\",\"vehicleType\":\"TRUCK\","
                + "\"fuelType\":\"DIESEL\"}").andExpect(status().isNotFound());
        send(g, "DELETE", "/api/vehicles/" + acmeTruck, null).andExpect(status().isNotFound());
        // Linking another company's vehicle to one's own expense is refused as unknown.
        send(g, "POST", "/api/expenses", "{\"vehicleId\":" + acmeTruck + ",\"expenseDate\":\"" + LocalDate.now()
                + "\",\"category\":\"TOLL\",\"amount\":100}").andExpect(status().is4xxClientError());
        send(g, "GET", "/api/expenses", null).andExpect(jsonPath("$.total").value(0));

        send(a, "GET", "/api/vehicles/" + acmeTruck, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.registrationNumber").value("TN 01 AC 0001"));
        // Dashboards and reports aggregate only the caller's company.
        send(g, "GET", "/api/dashboard/summary", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.registeredVehicles").value(0));
    }

    @Test
    void registrationNumbersAreUniquePerCompanyNotGlobally() throws Exception {
        MockHttpSession a = login("acme-admin");
        MockHttpSession g = login("globex-admin");
        vehicle(a, "KA 05 MN 1234");
        vehicle(g, "KA 05 MN 1234");
        send(a, "POST", "/api/vehicles", "{\"registrationNumber\":\"KA 05 MN 1234\",\"vehicleType\":\"TRUCK\","
                + "\"fuelType\":\"DIESEL\"}").andExpect(status().isConflict());
    }

    @Test
    void usersAndAuditTrailAreScopedToTheCompany() throws Exception {
        MockHttpSession a = login("acme-admin");
        MockHttpSession g = login("globex-admin");
        long acmeTruck = vehicle(a, "TN 09 AU 0009");

        send(g, "GET", "/api/users", null).andExpect(status().isOk())
                .andExpect(content().string(containsString("globex-admin")))
                .andExpect(content().string(not(containsString("acme-admin"))));
        long acmeAdminId = users.findByUsernameIgnoreCase("acme-admin").orElseThrow().getId();
        send(g, "PUT", "/api/users/" + acmeAdminId, "{\"enabled\":false}").andExpect(status().isNotFound());
        send(g, "DELETE", "/api/users/" + acmeAdminId, null).andExpect(status().isNotFound());

        // New users join the creator's company.
        send(g, "POST", "/api/users", "{\"username\":\"globex-clerk\",\"role\":\"ACCOUNTANT\",\"password\":\""
                + PASSWORD + "\"}").andExpect(status().isCreated());
        assertThat(users.findByUsernameIgnoreCase("globex-clerk").orElseThrow().getOrganizationId())
                .isEqualTo(globex);
        // An organization admin cannot mint platform administrators.
        send(g, "POST", "/api/users", "{\"username\":\"globex-root\",\"role\":\"SUPER_ADMIN\",\"password\":\""
                + PASSWORD + "\"}").andExpect(status().isForbidden());

        send(a, "GET", "/api/audit?entityType=Vehicle", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].action").value("CREATE"))
                .andExpect(jsonPath("$.items[0].entityId").value(String.valueOf(acmeTruck)))
                .andExpect(jsonPath("$.items[0].username").value("acme-admin"));
        send(g, "GET", "/api/audit?entityType=Vehicle", null).andExpect(jsonPath("$.total").value(0));
        // Audit rows never contain passwords.
        send(g, "GET", "/api/audit", null).andExpect(content().string(not(containsString(PASSWORD))));
    }

    @Test
    void onlyPlatformAdministratorsSwitchOrganizationAndBrowserCannotChooseIt() throws Exception {
        MockHttpSession g = login("globex-admin");
        send(g, "POST", "/api/account/organization", "{\"organizationId\":" + acme + "}")
                .andExpect(status().isForbidden());
        send(g, "GET", "/api/auth/me", null).andExpect(jsonPath("$.organizationId").value(globex))
                .andExpect(jsonPath("$.organizations.length()").value(0));

        MockHttpSession a = login("acme-admin");
        vehicle(a, "TN 22 SW 2222");

        MockHttpSession root = Sessions.login(mvc, "platform-root", "platform-root-password");
        send(root, "GET", "/api/auth/me", null).andExpect(jsonPath("$.superAdmin").value(true))
                .andExpect(jsonPath("$.organizations.length()").value(2));
        send(root, "POST", "/api/account/organization", "{\"organizationId\":" + globex + "}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.organizationName").value("Globex Logistics"));
        send(root, "GET", "/api/vehicles", null).andExpect(jsonPath("$.total").value(0));
        send(root, "POST", "/api/account/organization", "{\"organizationId\":" + acme + "}")
                .andExpect(status().isOk());
        send(root, "GET", "/api/vehicles", null).andExpect(jsonPath("$.total").value(1));
        send(root, "POST", "/api/account/organization", "{\"organizationId\":999999}")
                .andExpect(status().isNotFound());
    }

    @Test
    void suspendedCompanyIsSignedOut() throws Exception {
        MockHttpSession g = login("globex-admin");
        Organization org = organizations.findById(globex).orElseThrow();
        org.setStatus(Organization.SUSPENDED);
        organizations.save(org);
        send(g, "GET", "/api/vehicles", null).andExpect(status().isUnauthorized());
    }

    @Test
    void rolesGrantOnlyTheirPermissions() throws Exception {
        user("acme-accountant", Role.ACCOUNTANT, acme);
        user("acme-gps", Role.GPS_OPERATOR, acme);
        user("acme-viewer", Role.VIEWER, acme);
        user("acme-manager", Role.MANAGER, acme);
        MockHttpSession admin = login("acme-admin");
        long truck = vehicle(admin, "TN 33 RL 3333");
        String expense = "{\"vehicleId\":" + truck + ",\"expenseDate\":\"" + LocalDate.now()
                + "\",\"category\":\"TOLL\",\"amount\":250}";
        String newVehicle = "{\"registrationNumber\":\"TN 33 RL 9999\",\"vehicleType\":\"TRUCK\","
                + "\"fuelType\":\"DIESEL\"}";

        MockHttpSession accountant = login("acme-accountant");
        send(accountant, "POST", "/api/expenses", expense).andExpect(status().isCreated());
        send(accountant, "POST", "/api/vehicles", newVehicle).andExpect(status().isForbidden());
        send(accountant, "GET", "/api/vehicles", null).andExpect(status().isOk());
        send(accountant, "GET", "/api/users", null).andExpect(status().isForbidden());
        send(accountant, "GET", "/api/auth/me", null).andExpect(jsonPath("$.roleLabel").value("Accountant"));

        MockHttpSession gps = login("acme-gps");
        send(gps, "GET", "/api/expenses", null).andExpect(status().isForbidden());
        send(gps, "GET", "/api/fuel", null).andExpect(status().isForbidden());
        send(gps, "GET", "/api/gps-devices", null).andExpect(status().isOk());
        send(gps, "POST", "/api/expenses", expense).andExpect(status().isForbidden());

        MockHttpSession viewer = login("acme-viewer");
        send(viewer, "GET", "/api/expenses", null).andExpect(status().isOk());
        send(viewer, "POST", "/api/expenses", expense).andExpect(status().isForbidden());
        send(viewer, "POST", "/api/vehicles", newVehicle).andExpect(status().isForbidden());
        send(viewer, "GET", "/api/audit", null).andExpect(status().isForbidden());

        MockHttpSession manager = login("acme-manager");
        send(manager, "POST", "/api/vehicles", newVehicle).andExpect(status().isCreated());
        send(manager, "GET", "/api/settings/traccar", null).andExpect(status().isForbidden());
        send(manager, "GET", "/api/users", null).andExpect(status().isForbidden());
    }
}
