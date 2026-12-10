package com.fleetpro.geofence;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.fleetpro.geofence.GeofenceService.GeofenceRequest;
import com.fleetpro.geofence.GeofenceService.GeofenceResponse;

import jakarta.validation.Valid;

/** Geofences (read: GPS_VIEW, write: GPS_MANAGE). */
@RestController
@RequestMapping("/api/geofences")
public class GeofenceController {

    private final GeofenceService service;

    public GeofenceController(GeofenceService service) {
        this.service = service;
    }

    @GetMapping
    public List<GeofenceResponse> list() {
        return service.list();
    }

    @GetMapping("/{id}")
    public GeofenceResponse get(@PathVariable long id) {
        return service.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public GeofenceResponse create(@Valid @RequestBody GeofenceRequest request) {
        return service.create(request);
    }

    @PutMapping("/{id}")
    public GeofenceResponse update(@PathVariable long id, @Valid @RequestBody GeofenceRequest request) {
        return service.update(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        service.delete(id);
    }
}
