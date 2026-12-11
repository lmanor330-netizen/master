package com.fleetpro.organization;

import com.fleetpro.common.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** A customer company. Every fleet record belongs to exactly one organization. Not itself tenant-filtered. */
@Entity
@Table(name = "organization")
public class Organization extends BaseEntity {

    public static final String ACTIVE = "ACTIVE";
    public static final String SUSPENDED = "SUSPENDED";

    @Column(nullable = false, length = 120)
    private String name;

    @Column(nullable = false, length = 20)
    private String status = ACTIVE;

    @Column(name = "contact_name", length = 150)
    private String contactName;

    @Column(name = "contact_email", length = 150)
    private String contactEmail;

    @Column(name = "contact_phone", length = 30)
    private String contactPhone;

    @Column(length = 300)
    private String address;

    @Column(length = 20)
    private String gstin;

    @Column(name = "onboarding_completed", nullable = false)
    private boolean onboardingCompleted;

    /** Plan chosen by the platform administrator; null = no plan and no limits. */
    @Column(name = "plan_id")
    private Long planId;

    /** NONE, TRIAL, ACTIVE, PAST_DUE or CANCELLED. Set by the platform administrator (no payment gateway). */
    @Column(name = "subscription_status", nullable = false, length = 20)
    private String subscriptionStatus = "NONE";

    @Column(name = "trial_ends_on")
    private java.time.LocalDate trialEndsOn;

    @Column(name = "paid_until")
    private java.time.LocalDate paidUntil;

    @Column(name = "billing_note", length = 300)
    private String billingNote;

    protected Organization() {
    }

    public Organization(String name) {
        this.name = name;
    }

    public boolean isActive() {
        return ACTIVE.equals(status);
    }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getContactName() { return contactName; }
    public void setContactName(String contactName) { this.contactName = contactName; }
    public String getContactEmail() { return contactEmail; }
    public void setContactEmail(String contactEmail) { this.contactEmail = contactEmail; }
    public String getContactPhone() { return contactPhone; }
    public void setContactPhone(String contactPhone) { this.contactPhone = contactPhone; }
    public String getAddress() { return address; }
    public void setAddress(String address) { this.address = address; }
    public String getGstin() { return gstin; }
    public void setGstin(String gstin) { this.gstin = gstin; }
    public boolean isOnboardingCompleted() { return onboardingCompleted; }
    public void setOnboardingCompleted(boolean onboardingCompleted) { this.onboardingCompleted = onboardingCompleted; }
    public Long getPlanId() { return planId; }
    public void setPlanId(Long planId) { this.planId = planId; }
    public String getSubscriptionStatus() { return subscriptionStatus; }
    public void setSubscriptionStatus(String subscriptionStatus) { this.subscriptionStatus = subscriptionStatus; }
    public java.time.LocalDate getTrialEndsOn() { return trialEndsOn; }
    public void setTrialEndsOn(java.time.LocalDate trialEndsOn) { this.trialEndsOn = trialEndsOn; }
    public java.time.LocalDate getPaidUntil() { return paidUntil; }
    public void setPaidUntil(java.time.LocalDate paidUntil) { this.paidUntil = paidUntil; }
    public String getBillingNote() { return billingNote; }
    public void setBillingNote(String billingNote) { this.billingNote = billingNote; }
}
