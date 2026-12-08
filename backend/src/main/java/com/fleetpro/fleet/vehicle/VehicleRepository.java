package com.fleetpro.fleet.vehicle;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface VehicleRepository extends JpaRepository<Vehicle, Long>, JpaSpecificationExecutor<Vehicle> {

    Optional<Vehicle> findByDriverId(Long driverId);

    Optional<Vehicle> findByRegistrationNumberIgnoreCase(String registrationNumber);

    Optional<Vehicle> findByTraccarDeviceId(Long deviceId);

    long countByStatus(VehicleStatus status);
}
