package com.fleetpro.gps.device;

import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GpsDeviceEventRepository extends JpaRepository<GpsDeviceEvent, Long> {

    List<GpsDeviceEvent> findByDeviceIdOrderByCreatedAtDescIdDesc(Long deviceId, Pageable page);

    List<GpsDeviceEvent> findByOrganizationIdAndDeviceIdIsNullOrderByCreatedAtDescIdDesc(long organizationId,
            Pageable page);
}
