package com.fleetpro.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import com.fleetpro.support.Sessions;

@SpringBootTest(properties = {
        "fleetpro.security.username=Root-Admin",
        "fleetpro.security.password=root-admin-password-1"
})
@AutoConfigureMockMvc
class AuthSecurityIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private AppUserRepository users;

    @Autowired
    private PasswordEncoder encoder;

    private MockHttpSession admin() throws Exception {
        return Sessions.login(mvc, "root-admin", "root-admin-password-1");
    }

    private void createUser(String username, Role role, String password) {
        if (!users.existsByUsernameIgnoreCase(username)) {
            users.save(new AppUser(username, username, encoder.encode(password), role));
        }
    }

    @Test
    void bootstrapAdminCanSignInAndSessionIdentifiesThem() throws Exception {
        mvc.perform(post("/api/auth/login").with(csrf())
                        .param("username", "ROOT-ADMIN").param("password", "root-admin-password-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("root-admin"))
                // The first account created from the environment operates the platform.
                .andExpect(jsonPath("$.role").value("SUPER_ADMIN"))
                .andExpect(jsonPath("$.admin").value(true))
                .andExpect(jsonPath("$.superAdmin").value(true))
                .andExpect(jsonPath("$.organizationId").value(1))
                .andExpect(content().string(not(containsString("password"))));

        MockHttpSession session = admin();
        mvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canEdit").value(true));
        assertThat(users.findByUsernameIgnoreCase("root-admin").orElseThrow().getPasswordHash()).startsWith("{bcrypt}");
    }

    @Test
    void wrongPasswordUnknownUserAndDisabledUserGetTheSameAnswer() throws Exception {
        createUser("disabled-user", Role.VIEWER, "disabled-password-1");
        AppUser disabled = users.findByUsernameIgnoreCase("disabled-user").orElseThrow();
        disabled.setEnabled(false);
        users.save(disabled);

        for (String[] attempt : new String[][] {{"root-admin", "wrong-password"}, {"nobody", "whatever-1234"},
                {"disabled-user", "disabled-password-1"}}) {
            mvc.perform(post("/api/auth/login").with(csrf()).param("username", attempt[0]).param("password", attempt[1]))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.message").value("Invalid username or password"));
        }
    }

    @Test
    void loginWithoutCsrfTokenIsRejected() throws Exception {
        mvc.perform(post("/api/auth/login").param("username", "root-admin").param("password", "root-admin-password-1"))
                .andExpect(status().isForbidden());
    }

    @Test
    void repeatedFailuresLockTheAccount() throws Exception {
        createUser("lock-me", Role.VIEWER, "lock-me-password-1");
        for (int i = 0; i < LoginAttemptService.MAX_FAILURES_PER_ACCOUNT; i++) {
            mvc.perform(post("/api/auth/login").with(csrf()).param("username", "lock-me").param("password", "bad" + i))
                    .andExpect(status().isUnauthorized());
        }
        // Even the right password is refused while locked.
        mvc.perform(post("/api/auth/login").with(csrf()).param("username", "lock-me").param("password", "lock-me-password-1"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.message").value(containsString("Too many failed sign-in attempts")));
    }

    @Test
    void logoutEndsTheSession() throws Exception {
        MockHttpSession session = admin();
        mvc.perform(post("/api/auth/logout").with(csrf()).session(session)).andExpect(status().isNoContent());
        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isUnauthorized());
    }

    @Test
    void rolesAreEnforced() throws Exception {
        createUser("viewer-1", Role.VIEWER, "viewer-password-1");
        createUser("manager-1", Role.MANAGER, "manager-password-1");
        MockHttpSession viewer = Sessions.login(mvc, "viewer-1", "viewer-password-1");
        MockHttpSession manager = Sessions.login(mvc, "manager-1", "manager-password-1");
        String vehicle = "{\"registrationNumber\":\"TN 99 RO 0001\",\"vehicleType\":\"TRUCK\",\"fuelType\":\"DIESEL\"}";

        mvc.perform(get("/api/vehicles").session(viewer)).andExpect(status().isOk());
        mvc.perform(post("/api/vehicles").with(csrf()).session(viewer).contentType(MediaType.APPLICATION_JSON).content(vehicle))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("You do not have permission for this action"));
        mvc.perform(post("/api/vehicles").with(csrf()).session(manager).contentType(MediaType.APPLICATION_JSON).content(vehicle))
                .andExpect(status().isCreated());

        mvc.perform(get("/api/settings/traccar").session(manager)).andExpect(status().isForbidden());
        mvc.perform(get("/api/users").session(manager)).andExpect(status().isForbidden());
        mvc.perform(get("/api/settings/traccar").session(admin())).andExpect(status().isOk());
    }

    @Test
    void mutatingRequestsNeedCsrfEvenWhenSignedIn() throws Exception {
        mvc.perform(post("/api/vehicles").session(admin()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"registrationNumber\":\"TN 99 CS 0001\",\"vehicleType\":\"TRUCK\",\"fuelType\":\"DIESEL\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void disablingOrChangingAUserEndsTheirSession() throws Exception {
        createUser("soon-disabled", Role.MANAGER, "soon-disabled-pass-1");
        MockHttpSession victim = Sessions.login(mvc, "soon-disabled", "soon-disabled-pass-1");
        mvc.perform(get("/api/auth/me").session(victim)).andExpect(status().isOk());

        long id = users.findByUsernameIgnoreCase("soon-disabled").orElseThrow().getId();
        mvc.perform(put("/api/users/" + id).with(csrf()).session(admin()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"VIEWER\"}"))
                .andExpect(status().isOk());

        mvc.perform(get("/api/auth/me").session(victim)).andExpect(status().isUnauthorized());
    }

    @Test
    void userAdministrationNeverExposesHashesAndProtectsAdmins() throws Exception {
        MockHttpSession admin = admin();
        mvc.perform(post("/api/users").with(csrf()).session(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"New.User\",\"role\":\"VIEWER\",\"password\":\"short\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("at least 10")));
        mvc.perform(post("/api/users").with(csrf()).session(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"New.User\",\"fullName\":\"New User\",\"role\":\"VIEWER\",\"password\":\"long-enough-pass\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value("new.user"));
        mvc.perform(get("/api/users").session(admin))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("password"))))
                .andExpect(content().string(not(containsString("bcrypt"))));

        long self = users.findByUsernameIgnoreCase("root-admin").orElseThrow().getId();
        mvc.perform(delete("/api/users/" + self).with(csrf()).session(admin)).andExpect(status().isConflict());
        mvc.perform(put("/api/users/" + self).with(csrf()).session(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false}"))
                .andExpect(status().isConflict());
    }

    @Test
    void changingOwnPasswordRequiresTheCurrentOne() throws Exception {
        createUser("pw-changer", Role.VIEWER, "original-password-1");
        MockHttpSession session = Sessions.login(mvc, "pw-changer", "original-password-1");

        mvc.perform(post("/api/account/password").with(csrf()).session(session).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"wrong-one\",\"newPassword\":\"brand-new-password-1\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Current password is incorrect"));
        mvc.perform(post("/api/account/password").with(csrf()).session(session).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"original-password-1\",\"newPassword\":\"brand-new-password-1\"}"))
                .andExpect(status().isNoContent());

        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isOk()); // this session stays valid
        Sessions.login(mvc, "pw-changer", "brand-new-password-1");
        mvc.perform(post("/api/auth/login").with(csrf()).param("username", "pw-changer").param("password", "original-password-1"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void appShellIsPublicWithStrictSecurityHeaders() throws Exception {
        mvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", containsString("script-src 'self'")))
                .andExpect(header().string("Content-Security-Policy", containsString("frame-ancestors 'none'")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                // OpenStreetMap tiles are refused without a Referer; only the origin is sent cross-site.
                .andExpect(header().string("Referrer-Policy", "strict-origin-when-cross-origin"));
        mvc.perform(get("/js/app.js")).andExpect(status().isOk());
        mvc.perform(get("/vendor/leaflet/leaflet.js")).andExpect(status().isOk());
    }

    @Test
    void unknownPathsAndBasicAuthAreRefused() throws Exception {
        mvc.perform(get("/actuator/env")).andExpect(status().isUnauthorized());
        mvc.perform(get("/application.yml")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/vehicles").with(org.springframework.security.test.web.servlet.request
                        .SecurityMockMvcRequestPostProcessors.httpBasic("root-admin", "root-admin-password-1")))
                .andExpect(status().isUnauthorized());
    }
}
