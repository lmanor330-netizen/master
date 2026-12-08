package com.fleetpro;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class FleetProApplication {

    public static void main(String[] args) {
        SpringApplication.run(FleetProApplication.class, args);
    }
}
