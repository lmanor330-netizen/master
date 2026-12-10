package com.fleetpro.fleet.trip;

/** Where a trip's distance came from, so GPS-derived values are never confused with typed ones. */
public enum DistanceSource { MANUAL, ODOMETER, GPS }
