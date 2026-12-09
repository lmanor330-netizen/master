package com.fleetpro.fleet.maintenance;

import java.time.LocalDate;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.fleetpro.common.PageResponse;
import com.fleetpro.fleet.maintenance.MaintenanceService.MaintenanceRequest;
import com.fleetpro.fleet.maintenance.MaintenanceService.MaintenanceResponse;
import com.fleetpro.fleet.maintenance.MaintenanceService.UpcomingService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/maintenance")
public class MaintenanceController {

    private final MaintenanceService service;

    public MaintenanceController(MaintenanceService service) {
        this.service = service;
    }

    @GetMapping
    public PageResponse<MaintenanceResponse> list(@RequestParam(required = false) String q,
            @RequestParam(required = false) Long vehicleId, @RequestParam(required = false) MaintenanceStatus status,
            @RequestParam(required = false) ServiceType serviceType, @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort) {
        return service.list(q, vehicleId, status, serviceType, from, to, page, size, sort);
    }

    @GetMapping("/upcoming")
    public List<UpcomingService> upcoming(@RequestParam(defaultValue = "30") int days) {
        return service.upcoming(days);
    }

    @GetMapping("/{id}")
    public MaintenanceResponse get(@PathVariable long id) {
        return service.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public MaintenanceResponse create(@Valid @RequestBody MaintenanceRequest request) {
        return service.create(request);
    }

    @PutMapping("/{id}")
    public MaintenanceResponse update(@PathVariable long id, @Valid @RequestBody MaintenanceRequest request) {
        return service.update(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        service.delete(id);
    }
}
