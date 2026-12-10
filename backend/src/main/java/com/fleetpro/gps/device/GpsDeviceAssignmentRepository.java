package com.fleetpro.gps.device;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface GpsDeviceAssignmentRepository extends JpaRepository<GpsDeviceAssignment, Long> {

    Optional<GpsDeviceAssignment> findFirstByDeviceIdAndUnassignedAtIsNull(Long deviceId);

    List<GpsDeviceAssignment> findByDeviceIdOrderByAssignedAtDesc(Long deviceId);

    long countByDeviceId(Long deviceId);
}
