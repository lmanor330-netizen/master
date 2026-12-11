package com.fleetpro.organization;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OrganizationRepository extends JpaRepository<Organization, Long> {

    List<Organization> findByStatusOrderByIdAsc(String status);

    List<Organization> findAllByOrderByNameAsc();

    boolean existsByNameIgnoreCase(String name);
}
