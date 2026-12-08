package com.fleetpro.fleet.trip;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface TripRepository extends JpaRepository<Trip, Long>, JpaSpecificationExecutor<Trip> {

    long countByStatus(TripStatus status);

    List<Trip> findByStatusOrderByActualStartDesc(TripStatus status);
}
