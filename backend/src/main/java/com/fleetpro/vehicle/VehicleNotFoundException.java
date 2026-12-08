package com.fleetpro.vehicle;

public class VehicleNotFoundException extends RuntimeException {

    public VehicleNotFoundException(long id) {
        super("Vehicle " + id + " not found");
    }
}
