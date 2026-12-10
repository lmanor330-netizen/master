package com.fleetpro.fleet.fuel;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.fleetpro.tenant.TenantEntity;
import com.fleetpro.fleet.driver.Driver;
import com.fleetpro.fleet.vehicle.Vehicle;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "fuel_entry")
public class FuelEntry extends TenantEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "vehicle_id", nullable = false)
    private Vehicle vehicle;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "driver_id")
    private Driver driver;
    @Column(name = "fuel_date", nullable = false)
    private LocalDate fuelDate;
    @Column(nullable = false)
    private BigDecimal litres;
    @Column(name = "total_cost", nullable = false)
    private BigDecimal totalCost;
    @Column(name = "odometer_km", nullable = false)
    private BigDecimal odometerKm;
    @Column(name = "full_tank", nullable = false)
    private boolean fullTank = true;
    private String station;
    private String notes;

    public Vehicle getVehicle() { return vehicle; }
    public void setVehicle(Vehicle vehicle) { this.vehicle = vehicle; }
    public Driver getDriver() { return driver; }
    public void setDriver(Driver driver) { this.driver = driver; }
    public LocalDate getFuelDate() { return fuelDate; }
    public void setFuelDate(LocalDate fuelDate) { this.fuelDate = fuelDate; }
    public BigDecimal getLitres() { return litres; }
    public void setLitres(BigDecimal litres) { this.litres = litres; }
    public BigDecimal getTotalCost() { return totalCost; }
    public void setTotalCost(BigDecimal totalCost) { this.totalCost = totalCost; }
    public BigDecimal getOdometerKm() { return odometerKm; }
    public void setOdometerKm(BigDecimal odometerKm) { this.odometerKm = odometerKm; }
    public boolean isFullTank() { return fullTank; }
    public void setFullTank(boolean fullTank) { this.fullTank = fullTank; }
    public String getStation() { return station; }
    public void setStation(String station) { this.station = station; }
    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }
}
