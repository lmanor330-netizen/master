package com.fleetpro.fleet.trip;

import org.springframework.stereotype.Component;

import com.fleetpro.common.BadRequestException;
import com.fleetpro.fleet.vehicle.Vehicle;

/** Resolves the trip a fuel or expense record is linked to; the trip must belong to the same vehicle. */
@Component
public class TripLinks {

    private final TripRepository trips;

    public TripLinks(TripRepository trips) {
        this.trips = trips;
    }

    public Trip tripOfVehicle(Long tripId, Vehicle vehicle) {
        if (tripId == null) {
            return null;
        }
        Trip trip = trips.findById(tripId).orElseThrow(() -> new BadRequestException("Selected trip does not exist"));
        if (!trip.getVehicle().getId().equals(vehicle.getId())) {
            throw new BadRequestException("Trip #" + tripId + " was made with another vehicle");
        }
        return trip;
    }
}
