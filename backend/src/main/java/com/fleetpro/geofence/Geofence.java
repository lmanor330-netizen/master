package com.fleetpro.geofence;

import java.util.LinkedHashSet;
import java.util.Set;

import com.fleetpro.fleet.vehicle.Vehicle;
import com.fleetpro.tenant.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.Table;

/**
 * A circle (centre and radius in metres) or polygon (points as {@code [[lat, lon], ...]} JSON). When
 * {@code allVehicles} is false only the assigned vehicles are watched.
 */
@Entity
@Table(name = "geofence")
public class Geofence extends TenantEntity {

    public enum Category { WAREHOUSE, CUSTOMER, PARKING, RESTRICTED, OTHER }

    public enum Shape { CIRCLE, POLYGON }

    @Column(nullable = false, length = 120)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Category category = Category.OTHER;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Shape shape = Shape.CIRCLE;

    @Column(name = "center_latitude")
    private Double centerLatitude;

    @Column(name = "center_longitude")
    private Double centerLongitude;

    @Column(name = "radius_meters")
    private Double radiusMeters;

    @Column(length = 20000)
    private String polygon;

    @Column(length = 500)
    private String description;

    @Column(name = "alert_on_enter", nullable = false)
    private boolean alertOnEnter = true;

    @Column(name = "alert_on_exit", nullable = false)
    private boolean alertOnExit = true;

    @Column(name = "all_vehicles", nullable = false)
    private boolean allVehicles = true;

    @Column(nullable = false)
    private boolean active = true;

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(name = "geofence_vehicle", joinColumns = @JoinColumn(name = "geofence_id"),
            inverseJoinColumns = @JoinColumn(name = "vehicle_id"))
    private Set<Vehicle> vehicles = new LinkedHashSet<>();

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public Category getCategory() { return category; }
    public void setCategory(Category category) { this.category = category; }
    public Shape getShape() { return shape; }
    public void setShape(Shape shape) { this.shape = shape; }
    public Double getCenterLatitude() { return centerLatitude; }
    public void setCenterLatitude(Double centerLatitude) { this.centerLatitude = centerLatitude; }
    public Double getCenterLongitude() { return centerLongitude; }
    public void setCenterLongitude(Double centerLongitude) { this.centerLongitude = centerLongitude; }
    public Double getRadiusMeters() { return radiusMeters; }
    public void setRadiusMeters(Double radiusMeters) { this.radiusMeters = radiusMeters; }
    public String getPolygon() { return polygon; }
    public void setPolygon(String polygon) { this.polygon = polygon; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public boolean isAlertOnEnter() { return alertOnEnter; }
    public void setAlertOnEnter(boolean alertOnEnter) { this.alertOnEnter = alertOnEnter; }
    public boolean isAlertOnExit() { return alertOnExit; }
    public void setAlertOnExit(boolean alertOnExit) { this.alertOnExit = alertOnExit; }
    public boolean isAllVehicles() { return allVehicles; }
    public void setAllVehicles(boolean allVehicles) { this.allVehicles = allVehicles; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public Set<Vehicle> getVehicles() { return vehicles; }
}
