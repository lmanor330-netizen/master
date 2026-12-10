package com.fleetpro.fleet.fuel;

import java.time.LocalDate;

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
import com.fleetpro.fleet.fuel.FuelService.FuelRequest;
import com.fleetpro.fleet.fuel.FuelService.FuelResponse;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/fuel")
public class FuelController {

    private final FuelService service;

    public FuelController(FuelService service) {
        this.service = service;
    }

    @GetMapping
    public PageResponse<FuelResponse> list(@RequestParam(required = false) String q,
            @RequestParam(required = false) Long vehicleId, @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to, @RequestParam(required = false) Long driverId,
            @RequestParam(required = false) Long tripId,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort) {
        return service.list(q, vehicleId, driverId, tripId, from, to, page, size, sort);
    }

    @GetMapping("/{id}")
    public FuelResponse get(@PathVariable long id) {
        return service.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public FuelResponse create(@Valid @RequestBody FuelRequest request) {
        return service.create(request);
    }

    @PutMapping("/{id}")
    public FuelResponse update(@PathVariable long id, @Valid @RequestBody FuelRequest request) {
        return service.update(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        service.delete(id);
    }
}
