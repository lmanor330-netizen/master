package com.fleetpro.alert;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AlertRuleRepository extends JpaRepository<AlertRule, Long> {

    Optional<AlertRule> findByTypeAndVehicleIdIsNull(AlertType type);

    Optional<AlertRule> findByTypeAndVehicleId(AlertType type, Long vehicleId);

    List<AlertRule> findAllByOrderByTypeAscVehicleIdAsc();
}
