package com.fleetpro.auth;

import com.fleetpro.common.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

@Entity
@Table(name = "app_user")
public class AppUser extends BaseEntity {

    @Column(nullable = false, length = 100)
    private String username;

    @Column(name = "full_name", length = 150)
    private String fullName;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(name = "session_version", nullable = false)
    private int sessionVersion;

    /** Home organization. Plain column, not a tenant filter: login must find the user before any tenant is known. */
    @Column(name = "organization_id", nullable = false)
    private Long organizationId;

    @Column(length = 150)
    private String email;

    @Column(name = "last_login_at")
    private java.time.OffsetDateTime lastLoginAt;

    /** Whether alert emails reach this user (only when SMTP is configured and a rule asks for email). */
    @Column(name = "alert_emails", nullable = false)
    private boolean alertEmails = true;

    /** Created by invitation and not yet accepted: no usable password. */
    @Column(name = "invitation_pending", nullable = false)
    private boolean invitationPending;

    public boolean isInvitationPending() {
        return invitationPending;
    }

    public void setInvitationPending(boolean invitationPending) {
        this.invitationPending = invitationPending;
    }

    public boolean isAlertEmails() {
        return alertEmails;
    }

    public void setAlertEmails(boolean alertEmails) {
        this.alertEmails = alertEmails;
    }

    protected AppUser() {
    }

    public AppUser(String username, String fullName, String passwordHash, Role role) {
        this(username, fullName, passwordHash, role, 1L);
    }

    public AppUser(String username, String fullName, String passwordHash, Role role, Long organizationId) {
        this.organizationId = organizationId;
        this.username = username;
        this.fullName = fullName;
        this.passwordHash = passwordHash;
        this.role = role;
    }

    /** Ends existing sessions of this user at their next request. */
    public void invalidateSessions() {
        sessionVersion++;
    }

    public String getUsername() {
        return username;
    }

    public String getFullName() {
        return fullName;
    }

    public void setFullName(String fullName) {
        this.fullName = fullName;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public Role getRole() {
        return role;
    }

    public void setRole(Role role) {
        this.role = role;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getSessionVersion() {
        return sessionVersion;
    }

    public Long getOrganizationId() {
        return organizationId;
    }

    public void setOrganizationId(Long organizationId) {
        this.organizationId = organizationId;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public java.time.OffsetDateTime getLastLoginAt() {
        return lastLoginAt;
    }

    public void setLastLoginAt(java.time.OffsetDateTime lastLoginAt) {
        this.lastLoginAt = lastLoginAt;
    }

    @Override
    public String toString() {
        return "AppUser[id=" + getId() + ", username=" + username + ", org=" + organizationId + ", role=" + role + ", enabled=" + enabled + "]";
    }
}
