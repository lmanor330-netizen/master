package com.fleetpro.gps;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.OffsetDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.fleetpro.auth.AppUser;
import com.fleetpro.auth.AppUserRepository;
import com.fleetpro.auth.Role;
import com.fleetpro.support.Sessions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.fleetpro.traccar.TraccarClient;
import com.fleetpro.traccar.TraccarException;
import com.fleetpro.gps.GpsController;
import com.fleetpro.gps.GpsDeviceDto;
import com.fleetpro.gps.GpsDeviceNotFoundException;
import com.fleetpro.gps.GpsPositionDto;
import com.fleetpro.gps.GpsService;
import com.fleetpro.gps.GpsStatus;

@SpringBootTest(properties = "fleetpro.cors.allowed-origins=http://localhost:5500")
@AutoConfigureMockMvc
class GpsControllerTest {

    private static final OffsetDateTime T = OffsetDateTime.parse("2026-12-08T09:15:30Z");

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private GpsService vehicleService;

    @MockitoBean
    private TraccarClient traccarClient;

    @Autowired
    private AppUserRepository users;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private MockHttpSession session;

    @Test
    void healthIsPublic() throws Exception {
        when(traccarClient.isConfigured()).thenReturn(true);

        mvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.traccarConfigured").value(true));
    }

    @Test
    void vehiclesRequireAuthentication() throws Exception {
        mvc.perform(get("/api/gps/devices")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/gps/positions")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/gps/devices/1")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/gps/devices/1/position")).andExpect(status().isUnauthorized());
    }

    @Test
    void httpBasicIsNotAccepted() throws Exception {
        // The API uses session sign-in only; Basic credentials are ignored.
        mvc.perform(get("/api/gps/devices").with(httpBasic("test-user", "test-password-123")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void vehiclesReturnedWhenAuthenticated() throws Exception {
        when(vehicleService.getVehicles()).thenReturn(List.of(vehicle()));

        mvc.perform(get("/api/gps/devices").session(session))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$[0].id").value(1))
                .andExpect(jsonPath("$[0].name").value("TN 01 AB 1234"))
                .andExpect(jsonPath("$[0].status").value("MOVING"))
                .andExpect(jsonPath("$[0].position.speedKmh").value(65.0))
                .andExpect(jsonPath("$[0].position.latitude").value(13.0827));
    }

    @Test
    void positionsReturnedWhenAuthenticated() throws Exception {
        when(vehicleService.getLatestPositions()).thenReturn(List.of(position()));

        mvc.perform(get("/api/gps/positions").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].vehicleId").value(1))
                .andExpect(jsonPath("$[0].longitude").value(80.2707));
    }

    @Test
    void singleVehicleAndPosition() throws Exception {
        when(vehicleService.getVehicle(1)).thenReturn(vehicle());
        when(vehicleService.getLatestPosition(1)).thenReturn(position());
        when(vehicleService.getLatestPosition(2)).thenReturn(null);

        mvc.perform(get("/api/gps/devices/1").session(session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.uniqueId").value("860000000000001"));
        mvc.perform(get("/api/gps/devices/1/position").session(session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.speedKmh").value(65.0));
        mvc.perform(get("/api/gps/devices/2/position").session(session))
                .andExpect(status().isNoContent());
    }

    @Test
    void unknownVehicleIs404() throws Exception {
        when(vehicleService.getVehicle(99)).thenThrow(new GpsDeviceNotFoundException(99));

        mvc.perform(get("/api/gps/devices/99").session(session))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.path").value("/api/gps/devices/99"));
    }

    @Test
    void invalidIdIs400() throws Exception {
        mvc.perform(get("/api/gps/devices/abc").session(session)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/gps/devices/0").session(session)).andExpect(status().isBadRequest());
    }

    @Test
    void traccarErrorsMapToGatewayStatuses() throws Exception {
        when(vehicleService.getVehicles()).thenThrow(new TraccarException.NotConfigured());
        mvc.perform(get("/api/gps/devices").session(session))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("GPS tracking service is not configured"));

        when(vehicleService.getLatestPositions()).thenThrow(new TraccarException.Timeout());
        mvc.perform(get("/api/gps/positions").session(session)).andExpect(status().isGatewayTimeout());

        when(vehicleService.getVehicle(1)).thenThrow(new TraccarException.AuthenticationFailed());
        mvc.perform(get("/api/gps/devices/1").session(session)).andExpect(status().isBadGateway());

        when(vehicleService.getVehicle(2)).thenThrow(new TraccarException.Unavailable());
        mvc.perform(get("/api/gps/devices/2").session(session)).andExpect(status().isBadGateway());
    }

    @Test
    void unexpectedErrorsDoNotLeakDetails() throws Exception {
        when(vehicleService.getVehicles()).thenThrow(new IllegalStateException("db password=xyz"));

        mvc.perform(get("/api/gps/devices").session(session))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value("Unexpected server error"));
    }

    @Test
    void corsAllowsConfiguredOriginOnly() throws Exception {
        when(vehicleService.getVehicles()).thenReturn(List.of());

        mvc.perform(get("/api/gps/devices").session(session).header("Origin", "http://localhost:5500"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5500"));
        mvc.perform(get("/api/gps/devices").session(session).header("Origin", "https://evil.example"))
                .andExpect(status().isForbidden());
    }

    @Test
    void nonApiPathsAreDenied() throws Exception {
        mvc.perform(get("/actuator/env").session(session)).andExpect(status().isForbidden());
    }

    @BeforeEach
    void signIn() throws Exception {
        if (!users.existsByUsernameIgnoreCase("viewer")) {
            users.save(new AppUser("viewer", "Viewer", passwordEncoder.encode("viewer-password-1"), Role.VIEWER));
        }
        session = Sessions.login(mvc, "viewer", "viewer-password-1");
    }

    private static GpsPositionDto position() {
        return new GpsPositionDto(1, 13.0827, 80.2707, 65.0, 182.0, 6.0, "Chennai", true, T, T);
    }

    private static GpsDeviceDto vehicle() {
        return new GpsDeviceDto(1, "TN 01 AB 1234", "860000000000001", "truck", null, false, "online",
                GpsStatus.MOVING, T, position());
    }
}
