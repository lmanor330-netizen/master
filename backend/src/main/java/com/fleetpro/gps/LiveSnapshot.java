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

    public record Counts(int total, int moving, int parked, int idling, int offline, int unknown, int noGps) {

        static Counts of(List<LiveVehicle> vehicles) {
            int moving = 0, parked = 0, idling = 0, offline = 0, unknown = 0, noGps = 0;
            for (LiveVehicle v : vehicles) {
                switch (v.status()) {
                    case MOVING -> moving++;
                    case PARKED -> parked++;
                    case IDLING -> idling++;
                    case OFFLINE -> offline++;
                    case UNKNOWN -> unknown++;
                    case NO_GPS -> noGps++;
                }
            }
            return new Counts(vehicles.size(), moving, parked, idling, offline, unknown, noGps);
        }
    }

    /**
     * One vehicle on the map. {@code vehicleId} is null for Traccar devices not yet registered as vehicles;
     * {@code deviceId} (the Traccar device id) is null for vehicles without GPS. Position fields are null when
     * unknown.
     *
     * <p>Connectivity and position freshness are separate: {@code connection} is the GPS server's view of the
     * device (online, offline, unknown) and {@code lastUpdate} when it last communicated; {@code lastFix} is the
     * time of the position shown and {@code positionStale} says it is older than the configured limit. An
     * offline vehicle keeps its last known position. Sensor fields ({@code ignition}, {@code batteryLevel},
     * {@code batteryVoltage}, {@code accuracy}, {@code fuelLevel} from a fuel sensor) are null unless the device actually reported them.
     */
    public record LiveVehicle(Long vehicleId, Long deviceId, String registrationNumber, String name, String driverName,
            LiveStatus status, Double speedKmh, Double latitude, Double longitude, Double course, String address,
            OffsetDateTime lastUpdate, boolean demo, Long gpsDeviceId, String deviceName, String connection,
            OffsetDateTime lastFix, boolean positionStale, Double accuracy, Boolean ignition, Double batteryLevel,
            Double batteryVoltage, Double fuelLevel) {

        /** Without a fuel sensor reading. */
        public LiveVehicle(Long vehicleId, Long deviceId, String registrationNumber, String name, String driverName,
                LiveStatus status, Double speedKmh, Double latitude, Double longitude, Double course, String address,
                OffsetDateTime lastUpdate, boolean demo, Long gpsDeviceId, String deviceName, String connection,
                OffsetDateTime lastFix, boolean positionStale, Double accuracy, Boolean ignition, Double batteryLevel,
                Double batteryVoltage) {
            this(vehicleId, deviceId, registrationNumber, name, driverName, status, speedKmh, latitude, longitude,
                    course, address, lastUpdate, demo, gpsDeviceId, deviceName, connection, lastFix, positionStale,
                    accuracy, ignition, batteryLevel, batteryVoltage, null);
        }

        /** A vehicle without device details (demo data, GPS unavailable, no device). */
        public LiveVehicle(Long vehicleId, Long deviceId, String registrationNumber, String name, String driverName,
                LiveStatus status, Double speedKmh, Double latitude, Double longitude, Double course, String address,
                OffsetDateTime lastUpdate, boolean demo) {
            this(vehicleId, deviceId, registrationNumber, name, driverName, status, speedKmh, latitude, longitude,
                    course, address, lastUpdate, demo, null, null, null, demo ? lastUpdate : null, false, null, null,
                    null, null);
        }
    }
}
