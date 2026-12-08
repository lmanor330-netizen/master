package com.fleetpro.gps;

public class GpsDeviceNotFoundException extends RuntimeException {

    public GpsDeviceNotFoundException(long id) {
        super("GPS device " + id + " not found");
    }
}
