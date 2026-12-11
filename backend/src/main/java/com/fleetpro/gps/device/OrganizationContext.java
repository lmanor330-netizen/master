package com.fleetpro.gps.device;

import org.springframework.stereotype.Component;

/**
 * The organization whose GPS data the current request may see: the signed-in user's organization (or, for
 * background jobs, the organization being processed). See {@link com.fleetpro.tenant.TenantContext}.
 */
@Component
public class OrganizationContext {

    public long currentOrganizationId() {
        return com.fleetpro.tenant.TenantContext.require();
    }
}
