package com.fleetpro.vehicle;

import java.time.OffsetDateTime;

/**
 * A fleet vehicle as exposed by the FleetPro API.
 *
 * @param id           Traccar device id
 * @param name         display name / registration number configured in Traccar
 * @param uniqueId     tracker identifier (usually IMEI)
 * @param connection   raw Traccar connection status: online, offline or unknown
 * @param status       derived fleet status used by the dashboard
 * @param lastUpdate   last time Traccar heard from the device
 * @param position     latest known position, or {@code null} if none
 */
public record VehicleDto(
        long id,
        String name,
        String uniqueId,
        String category,
        String model,
        boolean disabled,
        String connection,
        VehicleStatus status,
        OffsetDateTime lastUpdate,
        VehiclePositionDto position) {
}
