package com.fleetpro.vehicle;

/** Fleet-level movement state, matching the dashboard's Moving / Parked / Offline cards. */
public enum VehicleStatus {
    MOVING,
    PARKED,
    OFFLINE,
    /** Online but no position has been reported yet. */
    UNKNOWN
}
