package com.fleetpro.fleet.driver;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface DriverRepository extends JpaRepository<Driver, Long>, JpaSpecificationExecutor<Driver> {

    Optional<Driver> findByLicenceNumberIgnoreCase(String licenceNumber);

    List<Driver> findByLicenceExpiryLessThanEqualAndStatusNotOrderByLicenceExpiry(LocalDate date, DriverStatus status);

    long countByStatus(DriverStatus status);
}
