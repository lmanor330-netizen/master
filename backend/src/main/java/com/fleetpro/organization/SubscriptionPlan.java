package com.fleetpro.organization;

import java.math.BigDecimal;

import com.fleetpro.common.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * A plan defined by the platform administrator: limits plus an optional price for display. The application holds no
 * prices of its own and takes no payments; subscription status is maintained by the platform administrator.
 */
@Entity
@Table(name = "subscription_plan")
public class SubscriptionPlan extends BaseEntity {

    @Column(nullable = false, length = 60)
    private String name;

    @Column(length = 300)
    private String description;

    /** Null = unlimited. */
    @Column(name = "max_vehicles")
    private Integer maxVehicles;

    @Column(name = "max_users")
    private Integer maxUsers;

    @Column(name = "max_gps_devices")
    private Integer maxGpsDevices;

    @Column(name = "price_amount", precision = 12, scale = 2)
    private BigDecimal priceAmount;

    @Column(name = "price_currency", length = 3)
    private String priceCurrency;

    @Column(name = "billing_period", length = 10)
    private String billingPeriod;

    @Column(nullable = false)
    private boolean active = true;

    protected SubscriptionPlan() {
    }

    public SubscriptionPlan(String name) {
        this.name = name;
    }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Integer getMaxVehicles() { return maxVehicles; }
    public void setMaxVehicles(Integer maxVehicles) { this.maxVehicles = maxVehicles; }
    public Integer getMaxUsers() { return maxUsers; }
    public void setMaxUsers(Integer maxUsers) { this.maxUsers = maxUsers; }
    public Integer getMaxGpsDevices() { return maxGpsDevices; }
    public void setMaxGpsDevices(Integer maxGpsDevices) { this.maxGpsDevices = maxGpsDevices; }
    public BigDecimal getPriceAmount() { return priceAmount; }
    public void setPriceAmount(BigDecimal priceAmount) { this.priceAmount = priceAmount; }
    public String getPriceCurrency() { return priceCurrency; }
    public void setPriceCurrency(String priceCurrency) { this.priceCurrency = priceCurrency; }
    public String getBillingPeriod() { return billingPeriod; }
    public void setBillingPeriod(String billingPeriod) { this.billingPeriod = billingPeriod; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}
