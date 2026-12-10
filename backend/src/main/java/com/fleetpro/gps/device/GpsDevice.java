package com.fleetpro.gps.device;

import java.time.LocalDate;
import java.time.OffsetDateTime;

import com.fleetpro.common.BaseEntity;
import com.fleetpro.fleet.vehicle.Vehicle;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

/** A GPS device managed in FleetPro and (once registered) mapped to a device on the Traccar server. */
@Entity
@Table(name = "gps_device")
public class GpsDevice extends BaseEntity {

    @Column(name = "organization_id", nullable = false)
    private long organizationId = OrganizationContext.DEFAULT_ORGANIZATION;
    @Column(nullable = false, length = 100)
    private String name;
    @Column(name = "unique_id", length = 64)
    private String uniqueId;
    @Enumerated(EnumType.STRING)
    @Column(name = "device_type", length = 20)
    private DeviceType deviceType;
    private String manufacturer;
    private String model;
    private String protocol;
    @Column(name = "sim_number")
    private String simNumber;
    @Column(name = "installation_date")
    private LocalDate installationDate;
    private String description;
    @Column(name = "traccar_device_id")
    private Long traccarDeviceId;
    @Enumerated(EnumType.STRING)
    @Column(name = "registration_status", nullable = false, length = 20)
    private RegistrationStatus registrationStatus = RegistrationStatus.PENDING;
    @Column(name = "registration_error")
    private String registrationError;
    @Column(name = "registered_at")
    private OffsetDateTime registeredAt;
    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vehicle_id")
    private Vehicle vehicle;
    @Column(name = "request_key")
    private String requestKey;
    @Column(name = "connection_status")
    private String connectionStatus;
    @Column(name = "last_communication")
    private OffsetDateTime lastCommunication;
    @Column(name = "last_fix_time")
    private OffsetDateTime lastFixTime;
    @Column(name = "last_latitude")
    private Double lastLatitude;
    @Column(name = "last_longitude")
    private Double lastLongitude;
    @Column(name = "last_accuracy")
    private Double lastAccuracy;
    @Column(name = "first_fix_time")
    private OffsetDateTime firstFixTime;
    @Column(name = "first_latitude")
    private Double firstLatitude;
    @Column(name = "first_longitude")
    private Double firstLongitude;
    @Column(name = "last_synced_at")
    private OffsetDateTime lastSyncedAt;
    @Column(name = "sync_error")
    private String syncError;
    @Column(name = "archived_at")
    private OffsetDateTime archivedAt;
    @Column(name = "created_by")
    private String createdBy;

    public boolean isArchived() { return archivedAt != null; }

    public long getOrganizationId() { return organizationId; }
    public void setOrganizationId(long organizationId) { this.organizationId = organizationId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getUniqueId() { return uniqueId; }
    public void setUniqueId(String uniqueId) { this.uniqueId = uniqueId; }
    public DeviceType getDeviceType() { return deviceType; }
    public void setDeviceType(DeviceType deviceType) { this.deviceType = deviceType; }
    public String getManufacturer() { return manufacturer; }
    public void setManufacturer(String manufacturer) { this.manufacturer = manufacturer; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public String getProtocol() { return protocol; }
    public void setProtocol(String protocol) { this.protocol = protocol; }
    public String getSimNumber() { return simNumber; }
    public void setSimNumber(String simNumber) { this.simNumber = simNumber; }
    public LocalDate getInstallationDate() { return installationDate; }
    public void setInstallationDate(LocalDate installationDate) { this.installationDate = installationDate; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Long getTraccarDeviceId() { return traccarDeviceId; }
    public void setTraccarDeviceId(Long traccarDeviceId) { this.traccarDeviceId = traccarDeviceId; }
    public RegistrationStatus getRegistrationStatus() { return registrationStatus; }
    public void setRegistrationStatus(RegistrationStatus registrationStatus) { this.registrationStatus = registrationStatus; }
    public String getRegistrationError() { return registrationError; }
    public void setRegistrationError(String registrationError) { this.registrationError = registrationError; }
    public OffsetDateTime getRegisteredAt() { return registeredAt; }
    public void setRegisteredAt(OffsetDateTime registeredAt) { this.registeredAt = registeredAt; }
    public Vehicle getVehicle() { return vehicle; }
    public void setVehicle(Vehicle vehicle) { this.vehicle = vehicle; }
    public String getRequestKey() { return requestKey; }
    public void setRequestKey(String requestKey) { this.requestKey = requestKey; }
    public String getConnectionStatus() { return connectionStatus; }
    public void setConnectionStatus(String connectionStatus) { this.connectionStatus = connectionStatus; }
    public OffsetDateTime getLastCommunication() { return lastCommunication; }
    public void setLastCommunication(OffsetDateTime lastCommunication) { this.lastCommunication = lastCommunication; }
    public OffsetDateTime getLastFixTime() { return lastFixTime; }
    public void setLastFixTime(OffsetDateTime lastFixTime) { this.lastFixTime = lastFixTime; }
    public Double getLastLatitude() { return lastLatitude; }
    public void setLastLatitude(Double lastLatitude) { this.lastLatitude = lastLatitude; }
    public Double getLastLongitude() { return lastLongitude; }
    public void setLastLongitude(Double lastLongitude) { this.lastLongitude = lastLongitude; }
    public Double getLastAccuracy() { return lastAccuracy; }
    public void setLastAccuracy(Double lastAccuracy) { this.lastAccuracy = lastAccuracy; }
    public OffsetDateTime getFirstFixTime() { return firstFixTime; }
    public void setFirstFixTime(OffsetDateTime firstFixTime) { this.firstFixTime = firstFixTime; }
    public Double getFirstLatitude() { return firstLatitude; }
    public void setFirstLatitude(Double firstLatitude) { this.firstLatitude = firstLatitude; }
    public Double getFirstLongitude() { return firstLongitude; }
    public void setFirstLongitude(Double firstLongitude) { this.firstLongitude = firstLongitude; }
    public OffsetDateTime getLastSyncedAt() { return lastSyncedAt; }
    public void setLastSyncedAt(OffsetDateTime lastSyncedAt) { this.lastSyncedAt = lastSyncedAt; }
    public String getSyncError() { return syncError; }
    public void setSyncError(String syncError) { this.syncError = syncError; }
    public OffsetDateTime getArchivedAt() { return archivedAt; }
    public void setArchivedAt(OffsetDateTime archivedAt) { this.archivedAt = archivedAt; }
    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String createdBy) { this.createdBy = createdBy; }
}
