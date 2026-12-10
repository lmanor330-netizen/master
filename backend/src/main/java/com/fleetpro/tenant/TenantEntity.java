package com.fleetpro.tenant;

import org.hibernate.annotations.TenantId;

import com.fleetpro.common.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;

/**
 * Business record owned by one organization. Hibernate fills {@code organization_id} from
 * {@link TenantContext} on insert and adds {@code organization_id = ?} to every query, including loads by id.
 */
@MappedSuperclass
public abstract class TenantEntity extends BaseEntity {

    @TenantId
    @Column(name = "organization_id", nullable = false, updatable = false)
    private Long organizationId;

    public Long getOrganizationId() {
        return organizationId;
    }
}
