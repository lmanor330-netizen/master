package com.fleetpro.gps.device;

import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One period during which a device was fitted to a vehicle. */
@Entity
@Table(name = "gps_device_assignment")
public class GpsDeviceAssignment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @org.hibernate.annotations.TenantId
    @Column(name = "organization_id", nullable = false, updatable = false)
    private Long organizationId;
    @Column(name = "device_id", nullable = false)
    private Long deviceId;
    @Column(name = "vehicle_id", nullable = false)
    private Long vehicleId;
    @Column(name = "assigned_at", nullable = false)
    private OffsetDateTime assignedAt;
    @Column(name = "unassigned_at")
    private OffsetDateTime unassignedAt;
    @Column(name = "assigned_by")
    private String assignedBy;
    @Column(name = "unassigned_by")
    private String unassignedBy;

    protected GpsDeviceAssignment() {
    }

    public GpsDeviceAssignment(Long deviceId, Long vehicleId, OffsetDateTime assignedAt, String assignedBy) {
        this.deviceId = deviceId;
        this.vehicleId = vehicleId;
        this.assignedAt = assignedAt;
        this.assignedBy = assignedBy;
    }

    public void close(OffsetDateTime at, String by) {
        this.unassignedAt = at;
        this.unassignedBy = by;
    }

    public Long getId() { return id; }
    public Long getDeviceId() { return deviceId; }
    public Long getVehicleId() { return vehicleId; }
    public OffsetDateTime getAssignedAt() { return assignedAt; }
    public OffsetDateTime getUnassignedAt() { return unassignedAt; }
    public String getAssignedBy() { return assignedBy; }
    public String getUnassignedBy() { return unassignedBy; }
}
