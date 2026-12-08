package com.fleetpro.gps;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import com.fleetpro.gps.LiveSnapshot.LiveVehicle;

/**
 * Simulated GPS positions for demonstrations. Every vehicle it returns is flagged {@code demo = true},
 * and the snapshot source is DEMO, so the UI can never mistake it for real tracking data.
 * Movement is deterministic per vehicle and changes slowly over time.
 */
final class DemoGpsGenerator {

    /** Anchor points across Tamil Nadu (the original demo dashboard's region). */
    private static final double[][] ANCHORS = {
            {13.0827, 80.2707}, {8.7139, 77.7567}, {8.1833, 77.4119}, {9.9252, 78.1198}, {11.0168, 76.9558},
            {10.7905, 78.7047}, {11.6643, 78.1460}, {12.9165, 79.1325}, {10.3673, 77.9803}, {11.3410, 77.7172}};

    /** Used when no vehicles are registered yet: the four sample trucks of the original dashboard. */
    static final List<String[]> SAMPLE_VEHICLES = List.of(
            new String[] {"TN 01 AB 1234", "Demo Driver 01"}, new String[] {"TN 72 CD 5678", "Demo Driver 02"},
            new String[] {"TN 74 EF 9012", "Demo Driver 03"}, new String[] {"TN 09 GH 3456", "Demo Driver 04"});

    private DemoGpsGenerator() {
    }

    record DemoInput(Long vehicleId, String registrationNumber, String name, String driverName) {
    }

    static List<LiveVehicle> generate(List<DemoInput> vehicles, OffsetDateTime now) {
        List<DemoInput> input = vehicles;
        if (input.isEmpty()) {
            input = new ArrayList<>();
            for (String[] sample : SAMPLE_VEHICLES) {
                input.add(new DemoInput(null, sample[0], null, sample[1]));
            }
        }
        long epochSeconds = now.toEpochSecond();
        List<LiveVehicle> result = new ArrayList<>();
        for (int i = 0; i < input.size(); i++) {
            DemoInput v = input.get(i);
            int seed = Math.abs(v.registrationNumber().hashCode());
            double[] anchor = ANCHORS[(seed + i) % ANCHORS.length];
            double phase = (seed % 360) * Math.PI / 180.0;
            double t = epochSeconds / 900.0 + phase; // one slow loop roughly every 90 minutes
            double lat = anchor[0] + 0.06 * Math.sin(t);
            double lon = anchor[1] + 0.06 * Math.cos(t * 0.8);
            int slot = (int) ((seed + epochSeconds / 300) % 10); // status changes every 5 minutes
            LiveStatus status = slot < 6 ? LiveStatus.MOVING : slot < 9 ? LiveStatus.PARKED : LiveStatus.OFFLINE;
            double speed = status == LiveStatus.MOVING ? 30 + (seed + epochSeconds / 60) % 46 : 0;
            double course = (Math.toDegrees(Math.atan2(Math.cos(t), -Math.sin(t * 0.8))) + 360) % 360;
            OffsetDateTime last = status == LiveStatus.OFFLINE ? now.minusHours(2) : now.minusSeconds(seed % 20);
            result.add(new LiveVehicle(v.vehicleId(), null, v.registrationNumber(), v.name(), v.driverName(), status,
                    speed, round(lat), round(lon), Math.round(course * 10) / 10.0, "Demo location (simulated)",
                    last.withOffsetSameInstant(ZoneOffset.UTC), true));
        }
        return result;
    }

    private static double round(double value) {
        return Math.round(value * 1_000_000) / 1_000_000.0;
    }
}
