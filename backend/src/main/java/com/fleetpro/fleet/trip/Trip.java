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

    @Column(name = "customer_name")
    private String customerName;

    @Column(name = "planned_distance_km")
    private BigDecimal plannedDistanceKm;

    @Column(name = "load_weight_tonnes")
    private BigDecimal loadWeightTonnes;

    @Column(name = "fuel_cost")
    private BigDecimal fuelCost;

    @Column(name = "toll_cost")
    private BigDecimal tollCost;

    @Column(name = "driver_allowance")
    private BigDecimal driverAllowance;

    @Column(name = "loading_cost")
    private BigDecimal loadingCost;

    @Column(name = "unloading_cost")
    private BigDecimal unloadingCost;

    @Column(name = "other_cost")
    private BigDecimal otherCost;

    @Column(name = "advance_paid")
    private BigDecimal advancePaid;

    @Column(name = "amount_received")
    private BigDecimal amountReceived;

@jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    @Column(name = "distance_source", length = 20)
    private DistanceSource distanceSource;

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

    public String getCustomerName() { return customerName; }
    public void setCustomerName(String customerName) { this.customerName = customerName; }
    public BigDecimal getPlannedDistanceKm() { return plannedDistanceKm; }
    public void setPlannedDistanceKm(BigDecimal plannedDistanceKm) { this.plannedDistanceKm = plannedDistanceKm; }
    public BigDecimal getLoadWeightTonnes() { return loadWeightTonnes; }
    public void setLoadWeightTonnes(BigDecimal loadWeightTonnes) { this.loadWeightTonnes = loadWeightTonnes; }
    public BigDecimal getFuelCost() { return fuelCost; }
    public void setFuelCost(BigDecimal fuelCost) { this.fuelCost = fuelCost; }
    public BigDecimal getTollCost() { return tollCost; }
    public void setTollCost(BigDecimal tollCost) { this.tollCost = tollCost; }
    public BigDecimal getDriverAllowance() { return driverAllowance; }
    public void setDriverAllowance(BigDecimal driverAllowance) { this.driverAllowance = driverAllowance; }
    public BigDecimal getLoadingCost() { return loadingCost; }
    public void setLoadingCost(BigDecimal loadingCost) { this.loadingCost = loadingCost; }
    public BigDecimal getUnloadingCost() { return unloadingCost; }
    public void setUnloadingCost(BigDecimal unloadingCost) { this.unloadingCost = unloadingCost; }
    public BigDecimal getOtherCost() { return otherCost; }
    public void setOtherCost(BigDecimal otherCost) { this.otherCost = otherCost; }
    public BigDecimal getAdvancePaid() { return advancePaid; }
    public void setAdvancePaid(BigDecimal advancePaid) { this.advancePaid = advancePaid; }
    public BigDecimal getAmountReceived() { return amountReceived; }
    public void setAmountReceived(BigDecimal amountReceived) { this.amountReceived = amountReceived; }
    public DistanceSource getDistanceSource() { return distanceSource; }
    public void setDistanceSource(DistanceSource distanceSource) { this.distanceSource = distanceSource; }
}
