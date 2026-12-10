package com.fleetpro.fleet.driver;

import java.time.OffsetDateTime;

import com.fleetpro.fleet.vehicle.Vehicle;
import com.fleetpro.tenant.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** One period in which a driver was assigned to a vehicle. Open while {@code unassignedAt} is null. */
@Entity
@Table(name = "driver_assignment")
public class DriverAssignment extends TenantEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "vehicle_id")
    private Vehicle vehicle;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "driver_id")
    private Driver driver;

    @Column(name = "assigned_at", nullable = false)
    private OffsetDateTime assignedAt;

    @Column(name = "unassigned_at")
    private OffsetDateTime unassignedAt;

    @Column(name = "assigned_by", length = 100)
    private String assignedBy;

    protected DriverAssignment() {
    }

    public DriverAssignment(Vehicle vehicle, Driver driver, OffsetDateTime at, String by) {
        this.vehicle = vehicle;
        this.driver = driver;
        this.assignedAt = at;
        this.assignedBy = by;
    }

    public Vehicle getVehicle() { return vehicle; }
    public Driver getDriver() { return driver; }
    public OffsetDateTime getAssignedAt() { return assignedAt; }
    public OffsetDateTime getUnassignedAt() { return unassignedAt; }
    public void setUnassignedAt(OffsetDateTime unassignedAt) { this.unassignedAt = unassignedAt; }
    public String getAssignedBy() { return assignedBy; }
}
