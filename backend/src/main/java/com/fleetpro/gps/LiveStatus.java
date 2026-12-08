package com.fleetpro.gps;

/** Status shown on the dashboard and map. */
public enum LiveStatus {
    MOVING, PARKED, OFFLINE,
    /** Online without a position, or GPS data currently unavailable. */
    UNKNOWN,
    /** Vehicle has no GPS device linked. */
    NO_GPS
}
