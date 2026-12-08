package com.fleetpro.vehicle;

import java.time.OffsetDateTime;

/** Latest GPS position of a vehicle, with speed converted to km/h. */
public record VehiclePositionDto(
        long vehicleId,
        double latitude,
        double longitude,
        double speedKmh,
        Double course,
        Double altitude,
        String address,
        boolean valid,
        OffsetDateTime fixTime,
        OffsetDateTime serverTime) {
}
