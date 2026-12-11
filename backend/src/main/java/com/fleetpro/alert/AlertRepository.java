package com.fleetpro.alert;

import java.time.OffsetDateTime;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AlertRepository extends JpaRepository<Alert, Long>, JpaSpecificationExecutor<Alert> {

    List<Alert> findByResolvedAtIsNull();

    List<Alert> findByTypeAndResolvedAtIsNull(AlertType type);

    @Modifying
    @Query("delete from Alert a where a.occurredAt < :before")
    int deleteOlderThan(@Param("before") OffsetDateTime before);
}
