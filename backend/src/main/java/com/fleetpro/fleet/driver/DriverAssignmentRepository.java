package com.fleetpro.fleet.driver;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DriverAssignmentRepository extends JpaRepository<DriverAssignment, Long> {

    List<DriverAssignment> findByVehicleIdAndUnassignedAtIsNull(Long vehicleId);

    List<DriverAssignment> findByVehicleIdOrderByAssignedAtDesc(Long vehicleId);

    List<DriverAssignment> findByDriverIdOrderByAssignedAtDesc(Long driverId);

    List<DriverAssignment> findByDriverId(Long driverId);

    List<DriverAssignment> findByVehicleId(Long vehicleId);
}
