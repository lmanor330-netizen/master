package com.fleetpro.geofence;

import java.util.List;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GeofenceRepository extends JpaRepository<Geofence, Long> {

    @EntityGraph(attributePaths = "vehicles")
    List<Geofence> findAllByOrderByNameAsc();

    @EntityGraph(attributePaths = "vehicles")
    List<Geofence> findByActiveTrueOrderByNameAsc();

    boolean existsByNameIgnoreCase(String name);

    boolean existsByNameIgnoreCaseAndIdNot(String name, Long id);
}
