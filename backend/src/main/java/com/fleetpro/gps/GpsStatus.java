package com.fleetpro.gps;

/** Fleet-level movement state, matching the dashboard's Moving / Parked / Offline cards. */
public enum GpsStatus {
    MOVING,
    PARKED,
    OFFLINE,
    /** Online but no position has been reported yet. */
    UNKNOWN
}
