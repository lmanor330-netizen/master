package com.fleetpro.web;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.OffsetDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.fleetpro.config.SecurityConfig;
import com.fleetpro.health.HealthController;
import com.fleetpro.traccar.TraccarClient;
import com.fleetpro.traccar.TraccarException;
import com.fleetpro.vehicle.VehicleController;
import com.fleetpro.vehicle.VehicleDto;
import com.fleetpro.vehicle.VehicleNotFoundException;
import com.fleetpro.vehicle.VehiclePositionDto;
import com.fleetpro.vehicle.VehicleService;
import com.fleetpro.vehicle.VehicleStatus;

@WebMvcTest(controllers = {VehicleController.class, HealthController.class})
@Import({SecurityConfig.class, GlobalExceptionHandler.class})
@TestPropertySource(properties = {
        "fleetpro.security.username=test-user",
        "fleetpro.security.password=test-password-123",
        "fleetpro.cors.allowed-origins=http://localhost:5500"
})
class VehicleControllerTest {

    private static final OffsetDateTime T = OffsetDateTime.parse("2026-12-08T09:15:30Z");

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private VehicleService vehicleService;

    @MockitoBean
    private TraccarClient traccarClient;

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
        mvc.perform(get("/api/vehicles")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/positions")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/vehicles/1")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/vehicles/1/position")).andExpect(status().isUnauthorized());
    }

    @Test
    void wrongPasswordIsRejected() throws Exception {
        mvc.perform(get("/api/vehicles").with(httpBasic("test-user", "wrong")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void vehiclesReturnedWhenAuthenticated() throws Exception {
        when(vehicleService.getVehicles()).thenReturn(List.of(vehicle()));

        mvc.perform(get("/api/vehicles").with(auth()))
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

        mvc.perform(get("/api/positions").with(auth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].vehicleId").value(1))
                .andExpect(jsonPath("$[0].longitude").value(80.2707));
    }

    @Test
    void singleVehicleAndPosition() throws Exception {
        when(vehicleService.getVehicle(1)).thenReturn(vehicle());
        when(vehicleService.getLatestPosition(1)).thenReturn(position());
        when(vehicleService.getLatestPosition(2)).thenReturn(null);

        mvc.perform(get("/api/vehicles/1").with(auth()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.uniqueId").value("860000000000001"));
        mvc.perform(get("/api/vehicles/1/position").with(auth()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.speedKmh").value(65.0));
        mvc.perform(get("/api/vehicles/2/position").with(auth()))
                .andExpect(status().isNoContent());
    }

    @Test
    void unknownVehicleIs404() throws Exception {
        when(vehicleService.getVehicle(99)).thenThrow(new VehicleNotFoundException(99));

        mvc.perform(get("/api/vehicles/99").with(auth()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.path").value("/api/vehicles/99"));
    }

    @Test
    void invalidIdIs400() throws Exception {
        mvc.perform(get("/api/vehicles/abc").with(auth())).andExpect(status().isBadRequest());
        mvc.perform(get("/api/vehicles/0").with(auth())).andExpect(status().isBadRequest());
    }

    @Test
    void traccarErrorsMapToGatewayStatuses() throws Exception {
        when(vehicleService.getVehicles()).thenThrow(new TraccarException.NotConfigured());
        mvc.perform(get("/api/vehicles").with(auth()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("GPS tracking service is not configured"));

        when(vehicleService.getLatestPositions()).thenThrow(new TraccarException.Timeout());
        mvc.perform(get("/api/positions").with(auth())).andExpect(status().isGatewayTimeout());

        when(vehicleService.getVehicle(1)).thenThrow(new TraccarException.AuthenticationFailed());
        mvc.perform(get("/api/vehicles/1").with(auth())).andExpect(status().isBadGateway());

        when(vehicleService.getVehicle(2)).thenThrow(new TraccarException.Unavailable());
        mvc.perform(get("/api/vehicles/2").with(auth())).andExpect(status().isBadGateway());
    }

    @Test
    void unexpectedErrorsDoNotLeakDetails() throws Exception {
        when(vehicleService.getVehicles()).thenThrow(new IllegalStateException("db password=xyz"));

        mvc.perform(get("/api/vehicles").with(auth()))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value("Unexpected server error"));
    }

    @Test
    void corsAllowsConfiguredOriginOnly() throws Exception {
        when(vehicleService.getVehicles()).thenReturn(List.of());

        mvc.perform(get("/api/vehicles").with(auth()).header("Origin", "http://localhost:5500"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5500"));
        mvc.perform(get("/api/vehicles").with(auth()).header("Origin", "https://evil.example"))
                .andExpect(status().isForbidden());
    }

    @Test
    void nonApiPathsAreDenied() throws Exception {
        mvc.perform(get("/actuator/env").with(auth())).andExpect(status().isForbidden());
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor auth() {
        return httpBasic("test-user", "test-password-123");
    }

    private static VehiclePositionDto position() {
        return new VehiclePositionDto(1, 13.0827, 80.2707, 65.0, 182.0, 6.0, "Chennai", true, T, T);
    }

    private static VehicleDto vehicle() {
        return new VehicleDto(1, "TN 01 AB 1234", "860000000000001", "truck", null, false, "online",
                VehicleStatus.MOVING, T, position());
    }
}
