package com.fleetpro.vehicle;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.constraints.Positive;

/** Authenticated endpoints exposing vehicle details and GPS positions. */
@RestController
@RequestMapping("/api")
public class VehicleController {

    private final VehicleService vehicleService;

    public VehicleController(VehicleService vehicleService) {
        this.vehicleService = vehicleService;
    }

    @GetMapping("/vehicles")
    public List<VehicleDto> vehicles() {
        return vehicleService.getVehicles();
    }

    @GetMapping("/vehicles/{id}")
    public VehicleDto vehicle(@PathVariable @Positive long id) {
        return vehicleService.getVehicle(id);
    }

    @GetMapping("/vehicles/{id}/position")
    public ResponseEntity<VehiclePositionDto> vehiclePosition(@PathVariable @Positive long id) {
        VehiclePositionDto position = vehicleService.getLatestPosition(id);
        return position == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(position);
    }

    @GetMapping("/positions")
    public List<VehiclePositionDto> positions() {
        return vehicleService.getLatestPositions();
    }
}
