package com.fleetpro.gps;

/** Fleet-level movement state, matching the dashboard's Moving / Parked / Offline cards. */
public enum GpsStatus {
    MOVING,
    PARKED,
    /** Stopped with the ignition on (only for devices that report ignition). */
    IDLING,
    OFFLINE,
    /** Online but no position has been reported yet. */
    UNKNOWN
}
