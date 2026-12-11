package com.fleetpro.fleet.driver;

import java.time.LocalDate;

import com.fleetpro.tenant.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

@Entity
@Table(name = "driver")
public class Driver extends TenantEntity {

    @Column(nullable = false, length = 150)
    private String name;
    private String phone;
    private String email;
    private String address;
    @Column(name = "licence_number", nullable = false, length = 50)
    private String licenceNumber;
    @Column(name = "licence_class")
    private String licenceClass;
    @Column(name = "licence_expiry")
    private LocalDate licenceExpiry;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DriverStatus status = DriverStatus.ACTIVE;
    private String notes;

    @Column(name = "emergency_contact_name")
    private String emergencyContactName;

    @Column(name = "emergency_contact_phone")
    private String emergencyContactPhone;

    @Column(name = "date_of_birth")
    private java.time.LocalDate dateOfBirth;

    @Column(name = "joined_on")
    private java.time.LocalDate joinedOn;

    @Column(name = "monthly_salary")
    private java.math.BigDecimal monthlySalary;

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getAddress() { return address; }
    public void setAddress(String address) { this.address = address; }
    public String getLicenceNumber() { return licenceNumber; }
    public void setLicenceNumber(String licenceNumber) { this.licenceNumber = licenceNumber; }
    public String getLicenceClass() { return licenceClass; }
    public void setLicenceClass(String licenceClass) { this.licenceClass = licenceClass; }
    public LocalDate getLicenceExpiry() { return licenceExpiry; }
    public void setLicenceExpiry(LocalDate licenceExpiry) { this.licenceExpiry = licenceExpiry; }
    public DriverStatus getStatus() { return status; }
    public void setStatus(DriverStatus status) { this.status = status; }
    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    public String getEmergencyContactName() { return emergencyContactName; }
    public void setEmergencyContactName(String emergencyContactName) { this.emergencyContactName = emergencyContactName; }
    public String getEmergencyContactPhone() { return emergencyContactPhone; }
    public void setEmergencyContactPhone(String emergencyContactPhone) { this.emergencyContactPhone = emergencyContactPhone; }
    public java.time.LocalDate getDateOfBirth() { return dateOfBirth; }
    public void setDateOfBirth(java.time.LocalDate dateOfBirth) { this.dateOfBirth = dateOfBirth; }
    public java.time.LocalDate getJoinedOn() { return joinedOn; }
    public void setJoinedOn(java.time.LocalDate joinedOn) { this.joinedOn = joinedOn; }
    public java.math.BigDecimal getMonthlySalary() { return monthlySalary; }
    public void setMonthlySalary(java.math.BigDecimal monthlySalary) { this.monthlySalary = monthlySalary; }
}
