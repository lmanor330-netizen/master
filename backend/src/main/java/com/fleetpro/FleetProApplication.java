package com.fleetpro;

import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class FleetProApplication {

    /** Time zone for "today" (licence expiry, upcoming services, report dates). Data is stored in UTC. */
    static final String DEFAULT_TIME_ZONE = "Asia/Kolkata";

    public static void main(String[] args) {
        String zone = System.getenv("FLEETPRO_TIME_ZONE");
        TimeZone.setDefault(TimeZone.getTimeZone(zone == null || zone.isBlank() ? DEFAULT_TIME_ZONE : zone.trim()));
        SpringApplication.run(FleetProApplication.class, args);
    }
}
