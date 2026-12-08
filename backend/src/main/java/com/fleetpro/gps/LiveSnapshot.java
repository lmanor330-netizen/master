package com.fleetpro.gps;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Fleet status for the dashboard and live map.
 *
 * @param source  LIVE (real Traccar data), DEMO (simulated, never real) or UNAVAILABLE
 * @param message explanation when not LIVE (e.g. why Traccar could not be reached)
 */
public record LiveSnapshot(Source source, String message, OffsetDateTime fetchedAt, int refreshSeconds,
        Counts counts, List<LiveVehicle> vehicles) {

    public enum Source { LIVE, DEMO, UNAVAILABLE }

    public record Counts(int total, int moving, int parked, int offline, int unknown, int noGps) {

        static Counts of(List<LiveVehicle> vehicles) {
            int moving = 0, parked = 0, offline = 0, unknown = 0, noGps = 0;
            for (LiveVehicle v : vehicles) {
                switch (v.status()) {
                    case MOVING -> moving++;
                    case PARKED -> parked++;
                    case OFFLINE -> offline++;
                    case UNKNOWN -> unknown++;
                    case NO_GPS -> noGps++;
                }
            }
            return new Counts(vehicles.size(), moving, parked, offline, unknown, noGps);
        }
    }

    /**
     * One vehicle on the map. {@code vehicleId} is null for Traccar devices not yet registered as vehicles;
     * {@code deviceId} is null for vehicles without GPS. Position fields are null when unknown.
     */
    public record LiveVehicle(Long vehicleId, Long deviceId, String registrationNumber, String name, String driverName,
            LiveStatus status, Double speedKmh, Double latitude, Double longitude, Double course, String address,
            OffsetDateTime lastUpdate, boolean demo) {
    }
}
