package com.fleetpro.gps.device;

/** How a device reports its position. */
public enum DeviceType {
    /** A hardware tracker installed in the vehicle (usually identified by IMEI). */
    TRACKER,
    /** An Android phone running Traccar Client. */
    ANDROID,
    /** An iPhone running Traccar Client. */
    IPHONE;

    public boolean isPhone() {
        return this != TRACKER;
    }
}
