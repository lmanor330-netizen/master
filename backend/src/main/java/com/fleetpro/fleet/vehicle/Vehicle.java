package com.fleetpro.fleet.vehicle;

import java.math.BigDecimal;

import com.fleetpro.tenant.TenantEntity;
import com.fleetpro.fleet.driver.Driver;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "vehicle")
public class Vehicle extends TenantEntity {

    @Column(name = "registration_number", nullable = false, length = 30)
    private String registrationNumber;
    private String name;
    @Enumerated(EnumType.STRING)
    @Column(name = "vehicle_type", nullable = false, length = 20)
    private VehicleType vehicleType = VehicleType.TRUCK;
    private String make;
    private String model;
    @Column(name = "manufacture_year")
    private Integer manufactureYear;
    @Enumerated(EnumType.STRING)
    @Column(name = "fuel_type", nullable = false, length = 20)
    private FuelType fuelType = FuelType.DIESEL;
    @Column(name = "capacity_tonnes")
    private BigDecimal capacityTonnes;
    @Column(name = "odometer_km")
    private BigDecimal odometerKm;
    @Column(name = "traccar_device_id")
    private Long traccarDeviceId;
    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "driver_id")
    private Driver driver;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private VehicleStatus status = VehicleStatus.ACTIVE;
    private String notes;

    /** Raises the odometer to {@code km} if that is higher than the current reading. */
    public void advanceOdometer(BigDecimal km) {
        if (km != null && (odometerKm == null || km.compareTo(odometerKm) > 0)) {
            odometerKm = km;
        }
    }

    public String getRegistrationNumber() { return registrationNumber; }
    public void setRegistrationNumber(String registrationNumber) { this.registrationNumber = registrationNumber; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public VehicleType getVehicleType() { return vehicleType; }
    public void setVehicleType(VehicleType vehicleType) { this.vehicleType = vehicleType; }
    public String getMake() { return make; }
    public void setMake(String make) { this.make = make; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public Integer getManufactureYear() { return manufactureYear; }
    public void setManufactureYear(Integer manufactureYear) { this.manufactureYear = manufactureYear; }
    public FuelType getFuelType() { return fuelType; }
    public void setFuelType(FuelType fuelType) { this.fuelType = fuelType; }
    public BigDecimal getCapacityTonnes() { return capacityTonnes; }
    public void setCapacityTonnes(BigDecimal capacityTonnes) { this.capacityTonnes = capacityTonnes; }
    public BigDecimal getOdometerKm() { return odometerKm; }
    public void setOdometerKm(BigDecimal odometerKm) { this.odometerKm = odometerKm; }
    public Long getTraccarDeviceId() { return traccarDeviceId; }
    public void setTraccarDeviceId(Long traccarDeviceId) { this.traccarDeviceId = traccarDeviceId; }
    public Driver getDriver() { return driver; }
    public void setDriver(Driver driver) { this.driver = driver; }
    public VehicleStatus getStatus() { return status; }
    public void setStatus(VehicleStatus status) { this.status = status; }
    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }
}
