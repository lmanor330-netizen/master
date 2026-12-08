package com.fleetpro.fleet.fuel;

import java.math.BigDecimal;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface FuelEntryRepository extends JpaRepository<FuelEntry, Long>, JpaSpecificationExecutor<FuelEntry> {

    /** The previous fill-up of a vehicle: highest odometer below the given reading. */
    Optional<FuelEntry> findFirstByVehicleIdAndOdometerKmLessThanOrderByOdometerKmDesc(Long vehicleId,
            BigDecimal odometerKm);
}
