package com.fleetpro.gps;

/** Status shown on the dashboard and map. */
public enum LiveStatus {
    MOVING, PARKED,
    /** Stopped with the ignition on; only for devices that report ignition. */
    IDLING,
    OFFLINE,
    /** Online without a position, or GPS data currently unavailable. */
    UNKNOWN,
    /** Vehicle has no GPS device linked. */
    NO_GPS
}
