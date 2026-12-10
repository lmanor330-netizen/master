package com.fleetpro.gps.device;

import com.fleetpro.traccar.TraccarException;

/** A GPS server failure during a device operation, with an actionable message for the user. */
public class GpsServerException extends RuntimeException {

    private final transient TraccarException cause;

    public GpsServerException(TraccarException cause, String message) {
        super(message);
        this.cause = cause;
    }

    public TraccarException reason() {
        return cause;
    }
}
