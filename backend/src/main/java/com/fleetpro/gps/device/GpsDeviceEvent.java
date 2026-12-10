package com.fleetpro.gps.device;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Audit entry for a device: registration, edits, links, synchronization results. */
@Entity
@Table(name = "gps_device_event")
public class GpsDeviceEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "organization_id", nullable = false)
    private long organizationId;
    @Column(name = "device_id")
    private Long deviceId;
    @Column(name = "event_type", nullable = false, length = 40)
    private String eventType;
    @Column(nullable = false)
    private boolean success;
    private String message;
    private String actor;
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    protected GpsDeviceEvent() {
    }

    public GpsDeviceEvent(long organizationId, Long deviceId, String eventType, boolean success, String message,
            String actor) {
        this.organizationId = organizationId;
        this.deviceId = deviceId;
        this.eventType = eventType;
        this.success = success;
        this.message = message == null || message.length() <= 500 ? message : message.substring(0, 500);
        this.actor = actor;
        this.createdAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    public Long getId() { return id; }
    public long getOrganizationId() { return organizationId; }
    public Long getDeviceId() { return deviceId; }
    public String getEventType() { return eventType; }
    public boolean isSuccess() { return success; }
    public String getMessage() { return message; }
    public String getActor() { return actor; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
}
