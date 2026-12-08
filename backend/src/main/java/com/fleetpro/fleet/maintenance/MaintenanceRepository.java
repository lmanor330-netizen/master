package com.fleetpro.fleet.maintenance;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

public interface MaintenanceRepository extends JpaRepository<MaintenanceRecord, Long>,
        JpaSpecificationExecutor<MaintenanceRecord> {

    List<MaintenanceRecord> findByStatus(MaintenanceStatus status);

    /** Latest completed record of each vehicle that names a next service date or odometer. */
    @Query("""
            select m from MaintenanceRecord m
            where m.status = com.fleetpro.fleet.maintenance.MaintenanceStatus.COMPLETED
              and (m.nextServiceDate is not null or m.nextServiceOdometer is not null)
              and m.completedDate = (select max(m2.completedDate) from MaintenanceRecord m2
                    where m2.vehicle = m.vehicle
                      and m2.status = com.fleetpro.fleet.maintenance.MaintenanceStatus.COMPLETED)
            """)
    List<MaintenanceRecord> findLatestCompletedWithNextService();
}
