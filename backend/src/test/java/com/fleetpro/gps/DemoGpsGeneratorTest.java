package com.fleetpro.gps;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

class DemoGpsGeneratorTest {

    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-08T10:00:00Z");

    @Test
    void everyDemoVehicleIsFlaggedAndPlausible() {
        var vehicles = DemoGpsGenerator.generate(List.of(
                new DemoGpsGenerator.DemoInput(7L, "TN 10 XY 0001", "Truck 7", "Ravi")), NOW);
        assertThat(vehicles).hasSize(1).allSatisfy(v -> {
            assertThat(v.demo()).isTrue();
            assertThat(v.vehicleId()).isEqualTo(7L);
            assertThat(v.latitude()).isBetween(7.5, 14.0);
            assertThat(v.longitude()).isBetween(76.0, 81.0);
            assertThat(v.address()).contains("simulated");
        });
    }

    @Test
    void withoutVehiclesUsesTheFourSampleTrucks() {
        var vehicles = DemoGpsGenerator.generate(List.of(), NOW);
        assertThat(vehicles).hasSize(4).allMatch(LiveSnapshot.LiveVehicle::demo);
        assertThat(vehicles).extracting(LiveSnapshot.LiveVehicle::registrationNumber).contains("TN 01 AB 1234");
    }

    @Test
    void isDeterministicForTheSameMoment() {
        var input = List.of(new DemoGpsGenerator.DemoInput(1L, "TN 01 AB 1234", null, null));
        assertThat(DemoGpsGenerator.generate(input, NOW)).isEqualTo(DemoGpsGenerator.generate(input, NOW));
    }
}
