package com.fleetpro.fleet.trip;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import com.fleetpro.tenant.TenantEntity;
import com.fleetpro.fleet.driver.Driver;
import com.fleetpro.fleet.vehicle.Vehicle;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "trip")
public class Trip extends TenantEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "vehicle_id", nullable = false)
    private Vehicle vehicle;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "driver_id")
    private Driver driver;
    @Column(nullable = false)
    private String source;
    @Column(nullable = false)
    private String destination;
    @Column(name = "planned_start")
    private OffsetDateTime plannedStart;
    @Column(name = "actual_start")
    private OffsetDateTime actualStart;
    @Column(name = "actual_end")
    private OffsetDateTime actualEnd;
    @Column(name = "start_odometer_km")
    private BigDecimal startOdometerKm;
    @Column(name = "end_odometer_km")
    private BigDecimal endOdometerKm;
    @Column(name = "distance_km")
    private BigDecimal distanceKm;
    private String cargo;
    private BigDecimal revenue;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TripStatus status = TripStatus.PLANNED;
    private String notes;

    public Vehicle getVehicle() { return vehicle; }
    public void setVehicle(Vehicle vehicle) { this.vehicle = vehicle; }
    public Driver getDriver() { return driver; }
    public void setDriver(Driver driver) { this.driver = driver; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public String getDestination() { return destination; }
    public void setDestination(String destination) { this.destination = destination; }
    public OffsetDateTime getPlannedStart() { return plannedStart; }
    public void setPlannedStart(OffsetDateTime plannedStart) { this.plannedStart = plannedStart; }
    public OffsetDateTime getActualStart() { return actualStart; }
    public void setActualStart(OffsetDateTime actualStart) { this.actualStart = actualStart; }
    public OffsetDateTime getActualEnd() { return actualEnd; }
    public void setActualEnd(OffsetDateTime actualEnd) { this.actualEnd = actualEnd; }
    public BigDecimal getStartOdometerKm() { return startOdometerKm; }
    public void setStartOdometerKm(BigDecimal startOdometerKm) { this.startOdometerKm = startOdometerKm; }
    public BigDecimal getEndOdometerKm() { return endOdometerKm; }
    public void setEndOdometerKm(BigDecimal endOdometerKm) { this.endOdometerKm = endOdometerKm; }
    public BigDecimal getDistanceKm() { return distanceKm; }
    public void setDistanceKm(BigDecimal distanceKm) { this.distanceKm = distanceKm; }
    public String getCargo() { return cargo; }
    public void setCargo(String cargo) { this.cargo = cargo; }
    public BigDecimal getRevenue() { return revenue; }
    public void setRevenue(BigDecimal revenue) { this.revenue = revenue; }
    public TripStatus getStatus() { return status; }
    public void setStatus(TripStatus status) { this.status = status; }
    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }
}
