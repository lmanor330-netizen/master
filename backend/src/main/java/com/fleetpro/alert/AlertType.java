package com.fleetpro.alert;

import java.math.BigDecimal;

/**
 * Alert types with their defaults. GPS types are evaluated only from real positions reported by the GPS server
 * (never demo data); sensor types fire only for devices that actually report that sensor.
 *
 * @param thresholdUnit what {@code threshold} means, or null when the type has no threshold
 * @param durationUsed  whether {@code durationMinutes} applies
 * @param hoursUsed     whether the allowed operating hours apply
 */
public enum AlertType {
    OVERSPEED("Overspeed", Group.GPS, Severity.WARNING, true, "80", "km/h", null, false, false,
            "Speed above the limit."),
    GEOFENCE_ENTER("Geofence entry", Group.GPS, Severity.INFO, true, null, null, null, false, false,
            "A vehicle entered a geofence that has entry alerts turned on."),
    GEOFENCE_EXIT("Geofence exit", Group.GPS, Severity.INFO, true, null, null, null, false, false,
            "A vehicle left a geofence that has exit alerts turned on."),
    OFFLINE("Device offline", Group.GPS, Severity.WARNING, true, null, null, 30, true, false,
            "The GPS device has not communicated for longer than the limit."),
    UNEXPECTED_MOVEMENT("Movement outside working hours", Group.GPS, Severity.CRITICAL, false, "5", "km/h", null,
            false, true, "Moving faster than the threshold outside the allowed hours."),
    IDLING("Idling", Group.GPS, Severity.INFO, true, null, null, 10, true, false,
            "Ignition on and not moving for longer than the limit (needs an ignition-reporting device)."),
    LONG_STOP("Long stop", Group.GPS, Severity.INFO, false, null, null, 120, true, false,
            "Stopped for longer than the limit."),
    IGNITION_ON("Ignition on", Group.GPS, Severity.INFO, false, null, null, null, false, false,
            "Ignition switched on (needs an ignition-reporting device)."),
    IGNITION_OFF("Ignition off", Group.GPS, Severity.INFO, false, null, null, null, false, false,
            "Ignition switched off (needs an ignition-reporting device)."),
    LOW_BATTERY("Low device battery", Group.GPS, Severity.WARNING, true, "20", "%", null, false, false,
            "Battery level reported by the GPS device is below the threshold."),
    LOW_FUEL("Low fuel level (sensor)", Group.GPS, Severity.WARNING, false, "15", "device units", null, false, false,
            "Fuel level reported by a fuel sensor is below the threshold. Needs a device with a fuel sensor."),
    MAINTENANCE_DUE("Maintenance due", Group.FLEET, Severity.WARNING, true, "7", "days", null, false, false,
            "Scheduled maintenance due within the threshold, or overdue."),
    DOCUMENT_EXPIRY("Document expiring", Group.FLEET, Severity.WARNING, true, "30", "days", null, false, false,
            "A vehicle document (RC, insurance, fitness, PUC, permit, road tax) expires within the threshold."),
    LICENCE_EXPIRY("Driving licence expiring", Group.FLEET, Severity.WARNING, true, "30", "days", null, false, false,
            "A driver's licence expires within the threshold.");

    public enum Group { GPS, FLEET }

    public enum Severity { INFO, WARNING, CRITICAL }

    private final String label;
    private final Group group;
    private final Severity severity;
    private final boolean enabledByDefault;
    private final BigDecimal threshold;
    private final String thresholdUnit;
    private final Integer durationMinutes;
    private final boolean durationUsed;
    private final boolean hoursUsed;
    private final String description;

    AlertType(String label, Group group, Severity severity, boolean enabledByDefault, String threshold,
            String thresholdUnit, Integer durationMinutes, boolean durationUsed, boolean hoursUsed,
            String description) {
        this.label = label;
        this.group = group;
        this.severity = severity;
        this.enabledByDefault = enabledByDefault;
        this.threshold = threshold == null ? null : new BigDecimal(threshold);
        this.thresholdUnit = thresholdUnit;
        this.durationMinutes = durationMinutes;
        this.durationUsed = durationUsed;
        this.hoursUsed = hoursUsed;
        this.description = description;
    }

    public String label() { return label; }
    public Group group() { return group; }
    public Severity defaultSeverity() { return severity; }
    public boolean enabledByDefault() { return enabledByDefault; }
    public BigDecimal defaultThreshold() { return threshold; }
    public String thresholdUnit() { return thresholdUnit; }
    public Integer defaultDurationMinutes() { return durationMinutes; }
    public boolean durationUsed() { return durationUsed; }
    public boolean hoursUsed() { return hoursUsed; }
    public String description() { return description; }
}
