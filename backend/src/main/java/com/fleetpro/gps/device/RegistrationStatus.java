package com.fleetpro.gps.device;

/** Where a FleetPro device stands with the GPS server. */
public enum RegistrationStatus {
    /** Saved in FleetPro; not (yet) created on the GPS server, for example after a failed attempt. */
    PENDING,
    /** Exists on the GPS server and is mapped by {@code traccarDeviceId}. */
    REGISTERED,
    /** Found on the GPS server by synchronization but not yet imported into FleetPro. */
    DISCOVERED,
    /** Was registered but is no longer on the GPS server (deleted there, or access removed). */
    MISSING
}
