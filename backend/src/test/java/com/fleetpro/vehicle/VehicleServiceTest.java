package com.fleetpro.vehicle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fleetpro.traccar.TraccarClient;
import com.fleetpro.traccar.TraccarException;
import com.fleetpro.traccar.dto.TraccarDevice;
import com.fleetpro.traccar.dto.TraccarPosition;

class VehicleServiceTest {

    private TraccarClient traccar;
    private VehicleService service;

    @BeforeEach
    void setUp() {
        traccar = mock(TraccarClient.class);
        service = new VehicleService(traccar);
    }

    @Test
    void getVehiclesJoinsDevicesWithLatestPositionsAndDerivesStatus() {
        when(traccar.getDevices()).thenReturn(List.of(
                device(3, "TN 09 GH 3456", "offline", 103L),
                device(1, "TN 01 AB 1234", "online", 101L),
                device(2, "TN 72 CD 5678", "online", 102L),
                device(4, "TN 10 XY 0001", "online", null)));
        when(traccar.getLatestPositions()).thenReturn(List.of(
                position(101, 1, 35.1, Map.of("motion", true)),
                position(102, 2, 0.0, Map.of("motion", false)),
                position(103, 3, 0.0, Map.of())));

        List<VehicleDto> vehicles = service.getVehicles();

        assertThat(vehicles).extracting(VehicleDto::name)
                .containsExactly("TN 01 AB 1234", "TN 09 GH 3456", "TN 10 XY 0001", "TN 72 CD 5678");
        assertThat(vehicles).extracting(VehicleDto::status).containsExactly(
                VehicleStatus.MOVING, VehicleStatus.OFFLINE, VehicleStatus.UNKNOWN, VehicleStatus.PARKED);
        VehicleDto moving = vehicles.getFirst();
        assertThat(moving.position()).isNotNull();
        assertThat(moving.position().speedKmh()).isEqualTo(65.0);
        assertThat(vehicles.get(2).position()).isNull();
    }

    @Test
    void getVehiclesPropagatesTraccarFailures() {
        when(traccar.getDevices()).thenThrow(new TraccarException.Timeout());

        assertThatThrownBy(service::getVehicles).isInstanceOf(TraccarException.Timeout.class);
    }

    @Test
    void getVehicleFetchesItsPositionById() {
        when(traccar.getDevice(1)).thenReturn(Optional.of(device(1, "TN 01 AB 1234", "online", 101L)));
        when(traccar.getPosition(101)).thenReturn(Optional.of(position(101, 1, 0.5, Map.of())));

        VehicleDto vehicle = service.getVehicle(1);

        assertThat(vehicle.status()).isEqualTo(VehicleStatus.PARKED);
        assertThat(vehicle.position().latitude()).isEqualTo(13.0);
    }

    @Test
    void getVehicleThrowsNotFound() {
        when(traccar.getDevice(42)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getVehicle(42)).isInstanceOf(VehicleNotFoundException.class);
    }

    @Test
    void getLatestPositionIsNullWhenDeviceHasNoPosition() {
        when(traccar.getDevice(4)).thenReturn(Optional.of(device(4, "New truck", "online", 0L)));

        assertThat(service.getLatestPosition(4)).isNull();
        verify(traccar, never()).getPosition(anyLong());
    }

    @Test
    void getLatestPositionsConvertsSpeed() {
        when(traccar.getLatestPositions()).thenReturn(List.of(position(1, 7, 10.0, Map.of())));

        assertThat(service.getLatestPositions()).singleElement()
                .satisfies(p -> {
                    assertThat(p.vehicleId()).isEqualTo(7);
                    assertThat(p.speedKmh()).isEqualTo(18.5);
                });
    }

    @Test
    void statusFallsBackToSpeedWhenMotionAttributeMissing() {
        TraccarDevice online = device(1, "x", "online", 1L);

        assertThat(VehicleService.deriveStatus(online, position(1, 1, 2.0, Map.of())))
                .isEqualTo(VehicleStatus.PARKED); // 3.7 km/h is below threshold
        assertThat(VehicleService.deriveStatus(online, position(1, 1, 3.0, Map.of())))
                .isEqualTo(VehicleStatus.MOVING); // 5.6 km/h
    }

    @Test
    void disabledDeviceIsOffline() {
        TraccarDevice disabled = new TraccarDevice(1, "x", "u", "online", true, null, 1L, null, null, null, null, null);

        assertThat(VehicleService.deriveStatus(disabled, position(1, 1, 30.0, Map.of("motion", true))))
                .isEqualTo(VehicleStatus.OFFLINE);
    }

    @Test
    void knotsToKmhHandlesNullAndNegative() {
        assertThat(VehicleService.knotsToKmh(null)).isZero();
        assertThat(VehicleService.knotsToKmh(-1.0)).isZero();
        assertThat(VehicleService.knotsToKmh(1.0)).isEqualTo(1.9);
    }

    static TraccarDevice device(long id, String name, String status, Long positionId) {
        return new TraccarDevice(id, name, "86000000000000" + id, status, false,
                OffsetDateTime.parse("2026-12-08T09:00:00Z"), positionId, 0L, null, null, null, "truck");
    }

    static TraccarPosition position(long id, long deviceId, double speedKnots, Map<String, Object> attributes) {
        OffsetDateTime t = OffsetDateTime.parse("2026-12-08T09:00:00Z");
        return new TraccarPosition(id, deviceId, t, t, t, true, 13.0, 80.0, 5.0, speedKnots, 90.0,
                null, 0.0, attributes);
    }
}
