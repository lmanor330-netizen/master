package com.fleetpro.fleet;

import com.fleetpro.fleet.driver.Driver;
import com.fleetpro.fleet.vehicle.Vehicle;

/** Compact references embedded in list responses. */
public final class Refs {

    private Refs() {
    }

    public record VehicleRef(long id, String registrationNumber, String name) {
        public static VehicleRef of(Vehicle v) {
            return v == null ? null : new VehicleRef(v.getId(), v.getRegistrationNumber(), v.getName());
        }
    }

    public record DriverRef(long id, String name, String phone) {
        public static DriverRef of(Driver d) {
            return d == null ? null : new DriverRef(d.getId(), d.getName(), d.getPhone());
        }
    }
}
