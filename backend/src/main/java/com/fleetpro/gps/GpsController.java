package com.fleetpro.gps;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.constraints.Positive;

/** Authenticated, read-only view of the devices and latest positions reported by Traccar. */
@RestController
@RequestMapping("/api/gps")
public class GpsController {

    private final GpsService vehicleService;

    public GpsController(GpsService vehicleService) {
        this.vehicleService = vehicleService;
    }

    @GetMapping("/devices")
    public List<GpsDeviceDto> vehicles() {
        return vehicleService.getVehicles();
    }

    @GetMapping("/devices/{id}")
    public GpsDeviceDto vehicle(@PathVariable @Positive long id) {
        return vehicleService.getVehicle(id);
    }

    @GetMapping("/devices/{id}/position")
    public ResponseEntity<GpsPositionDto> vehiclePosition(@PathVariable @Positive long id) {
        GpsPositionDto position = vehicleService.getLatestPosition(id);
        return position == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(position);
    }

    @GetMapping("/positions")
    public List<GpsPositionDto> positions() {
        return vehicleService.getLatestPositions();
    }
}
