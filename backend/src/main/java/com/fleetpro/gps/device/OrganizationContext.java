package com.fleetpro.gps.device;

import org.springframework.stereotype.Component;

/**
 * The organization whose GPS data the current request may see. FleetPro currently runs a single
 * organization, so this is always {@link #DEFAULT_ORGANIZATION}. GPS device queries go through it so
 * that per-company isolation can be introduced here (from the signed-in user) without touching callers.
 */
@Component
public class OrganizationContext {

    public static final long DEFAULT_ORGANIZATION = 1L;

    public long currentOrganizationId() {
        return DEFAULT_ORGANIZATION;
    }
}
