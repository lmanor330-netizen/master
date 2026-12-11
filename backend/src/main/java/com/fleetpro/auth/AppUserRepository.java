package com.fleetpro.auth;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AppUserRepository extends JpaRepository<AppUser, Long> {

    Optional<AppUser> findByUsernameIgnoreCase(String username);

    boolean existsByUsernameIgnoreCase(String username);

    long countByRoleAndEnabledTrue(Role role);

    List<AppUser> findByOrganizationIdOrderByUsernameAsc(Long organizationId);

    long countByOrganizationIdAndRoleInAndEnabledTrue(Long organizationId, java.util.Collection<Role> roles);

    long countByOrganizationId(Long organizationId);

    List<AppUser> findByEmailIgnoreCase(String email);
}
