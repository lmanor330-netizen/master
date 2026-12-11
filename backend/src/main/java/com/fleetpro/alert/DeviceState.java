package com.fleetpro.alert;

import java.time.OffsetDateTime;

import com.fleetpro.tenant.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** What the alert engine last saw for one GPS device, so changes are detected across restarts. */
@Entity
@Table(name = "device_state")
public class DeviceState extends TenantEntity implements com.fleetpro.audit.NotAudited {

    @Column(name = "device_id", nullable = false)
    private Long deviceId;

    @Column(name = "last_fix")
    private OffsetDateTime lastFix;

    private Boolean ignition;

    @Column(name = "stopped_since")
    private OffsetDateTime stoppedSince;

    @Column(name = "idle_since")
    private OffsetDateTime idleSince;

    /** Comma-separated ids of the geofences the device was inside; null until first evaluated. */
    @Column(name = "inside_geofences", length = 2000)
    private String insideGeofences;

    public Long getDeviceId() { return deviceId; }
    public void setDeviceId(Long deviceId) { this.deviceId = deviceId; }
    public OffsetDateTime getLastFix() { return lastFix; }
    public void setLastFix(OffsetDateTime lastFix) { this.lastFix = lastFix; }
    public Boolean getIgnition() { return ignition; }
    public void setIgnition(Boolean ignition) { this.ignition = ignition; }
    public OffsetDateTime getStoppedSince() { return stoppedSince; }
    public void setStoppedSince(OffsetDateTime stoppedSince) { this.stoppedSince = stoppedSince; }
    public OffsetDateTime getIdleSince() { return idleSince; }
    public void setIdleSince(OffsetDateTime idleSince) { this.idleSince = idleSince; }
    public String getInsideGeofences() { return insideGeofences; }
    public void setInsideGeofences(String insideGeofences) { this.insideGeofences = insideGeofences; }
}
