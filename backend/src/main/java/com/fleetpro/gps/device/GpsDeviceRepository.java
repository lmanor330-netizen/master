package com.fleetpro.gps.device;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface GpsDeviceRepository extends JpaRepository<GpsDevice, Long>, JpaSpecificationExecutor<GpsDevice> {

    /** Includes archived devices, so a removed device is restored rather than duplicated. */
    Optional<GpsDevice> findByOrganizationIdAndUniqueIdIgnoreCase(long organizationId, String uniqueId);

    Optional<GpsDevice> findByTraccarDeviceId(Long traccarDeviceId);

    Optional<GpsDevice> findByRequestKey(String requestKey);

    Optional<GpsDevice> findByVehicleId(Long vehicleId);

    @Query("select d from GpsDevice d left join fetch d.vehicle where d.organizationId = :org")
    List<GpsDevice> findAllForOrganization(@Param("org") long organizationId);

    @Query("select d from GpsDevice d left join fetch d.vehicle where d.organizationId = :org and d.archivedAt is null")
    List<GpsDevice> findActiveForOrganization(@Param("org") long organizationId);
}
