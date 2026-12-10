package com.fleetpro.gps.device;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Upgrading an existing database: vehicles linked to Traccar before the GPS device feature keep their link
 * and get a device record with assignment history. Runs the real Flyway migrations on a fresh H2 database in
 * PostgreSQL mode (production uses PostgreSQL).
 */
class GpsDeviceMigrationTest {

    @Test
    void existingVehicleLinksBecomeDeviceRecords() {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:migration-" + UUID.randomUUID()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        ds.setPassword("");

        Flyway.configure().dataSource(ds).locations("classpath:db/migration").target("1").load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        jdbc.update("insert into vehicle (registration_number, vehicle_type, fuel_type, status, traccar_device_id, "
                + "created_at, updated_at) values ('TN 01 AB 1234', 'TRUCK', 'DIESEL', 'ACTIVE', 42, "
                + "current_timestamp, current_timestamp)");
        jdbc.update("insert into vehicle (registration_number, vehicle_type, fuel_type, status, "
                + "created_at, updated_at) values ('TN 02 CD 5678', 'TRUCK', 'DIESEL', 'ACTIVE', "
                + "current_timestamp, current_timestamp)");

        Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();

        List<Map<String, Object>> devices = jdbc.queryForList("select * from gps_device");
        assertThat(devices).hasSize(1);
        Map<String, Object> d = devices.get(0);
        assertThat(d.get("traccar_device_id")).isEqualTo(42L);
        assertThat(d.get("registration_status")).isEqualTo("REGISTERED");
        assertThat(d.get("name")).isEqualTo("TN 01 AB 1234");
        assertThat(d.get("organization_id")).isEqualTo(1L);
        assertThat(jdbc.queryForObject("select traccar_device_id from vehicle where registration_number = 'TN 01 AB 1234'",
                Long.class)).isEqualTo(42L);
        assertThat(jdbc.queryForObject("select count(*) from gps_device_assignment where unassigned_at is null",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from organization", Integer.class)).isEqualTo(1);
        // New organizations would not collide with the default one.
        jdbc.update("insert into organization (name, created_at, updated_at) values ('Second', current_timestamp, current_timestamp)");
        assertThat(jdbc.queryForObject("select max(id) from organization", Long.class)).isEqualTo(2L);
    }
}
