package com.fleetpro.fleet.maintenance;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.fleetpro.tenant.TenantEntity;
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
@Table(name = "maintenance_record")
public class MaintenanceRecord extends TenantEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "vehicle_id", nullable = false)
    private Vehicle vehicle;
    @Enumerated(EnumType.STRING)
    @Column(name = "service_type", nullable = false, length = 30)
    private ServiceType serviceType;
    private String description;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MaintenanceStatus status = MaintenanceStatus.SCHEDULED;
    @Column(name = "scheduled_date")
    private LocalDate scheduledDate;
    @Column(name = "completed_date")
    private LocalDate completedDate;
    @Column(name = "odometer_km")
    private BigDecimal odometerKm;
    private BigDecimal cost;
    private String vendor;
    @Column(name = "next_service_date")
    private LocalDate nextServiceDate;
    @Column(name = "next_service_odometer")
    private BigDecimal nextServiceOdometer;
    private String notes;

    @Column(name = "parts")
    private String parts;

    @Column(name = "parts_cost")
    private BigDecimal partsCost;

    @Column(name = "labour_cost")
    private BigDecimal labourCost;

    @Column(name = "invoice_number")
    private String invoiceNumber;

    @Column(name = "downtime_days")
    private BigDecimal downtimeDays;

    @Column(name = "interval_km")
    private BigDecimal intervalKm;

    @Column(name = "interval_days")
    private Integer intervalDays;

    public Vehicle getVehicle() { return vehicle; }
    public void setVehicle(Vehicle vehicle) { this.vehicle = vehicle; }
    public ServiceType getServiceType() { return serviceType; }
    public void setServiceType(ServiceType serviceType) { this.serviceType = serviceType; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public MaintenanceStatus getStatus() { return status; }
    public void setStatus(MaintenanceStatus status) { this.status = status; }
    public LocalDate getScheduledDate() { return scheduledDate; }
    public void setScheduledDate(LocalDate scheduledDate) { this.scheduledDate = scheduledDate; }
    public LocalDate getCompletedDate() { return completedDate; }
    public void setCompletedDate(LocalDate completedDate) { this.completedDate = completedDate; }
    public BigDecimal getOdometerKm() { return odometerKm; }
    public void setOdometerKm(BigDecimal odometerKm) { this.odometerKm = odometerKm; }
    public BigDecimal getCost() { return cost; }
    public void setCost(BigDecimal cost) { this.cost = cost; }
    public String getVendor() { return vendor; }
    public void setVendor(String vendor) { this.vendor = vendor; }
    public LocalDate getNextServiceDate() { return nextServiceDate; }
    public void setNextServiceDate(LocalDate nextServiceDate) { this.nextServiceDate = nextServiceDate; }
    public BigDecimal getNextServiceOdometer() { return nextServiceOdometer; }
    public void setNextServiceOdometer(BigDecimal nextServiceOdometer) { this.nextServiceOdometer = nextServiceOdometer; }
    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    public String getParts() { return parts; }
    public void setParts(String parts) { this.parts = parts; }
    public BigDecimal getPartsCost() { return partsCost; }
    public void setPartsCost(BigDecimal partsCost) { this.partsCost = partsCost; }
    public BigDecimal getLabourCost() { return labourCost; }
    public void setLabourCost(BigDecimal labourCost) { this.labourCost = labourCost; }
    public String getInvoiceNumber() { return invoiceNumber; }
    public void setInvoiceNumber(String invoiceNumber) { this.invoiceNumber = invoiceNumber; }
    public BigDecimal getDowntimeDays() { return downtimeDays; }
    public void setDowntimeDays(BigDecimal downtimeDays) { this.downtimeDays = downtimeDays; }
    public BigDecimal getIntervalKm() { return intervalKm; }
    public void setIntervalKm(BigDecimal intervalKm) { this.intervalKm = intervalKm; }
    public Integer getIntervalDays() { return intervalDays; }
    public void setIntervalDays(Integer intervalDays) { this.intervalDays = intervalDays; }
}
