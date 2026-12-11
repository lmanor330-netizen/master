package com.fleetpro.fleet.trip;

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
import com.fleetpro.fleet.trip.TripService.TripRequest;
import com.fleetpro.fleet.trip.TripService.TripResponse;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/trips")
public class TripController {

    private final TripService service;

    public TripController(TripService service) {
        this.service = service;
    }

    @GetMapping
    public PageResponse<TripResponse> list(@RequestParam(required = false) String q,
            @RequestParam(required = false) TripStatus status, @RequestParam(required = false) Long vehicleId,
            @RequestParam(required = false) Long driverId, @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort) {
        return service.list(q, status, vehicleId, driverId, from, to, page, size, sort);
    }

    @GetMapping("/{id}")
    public TripResponse get(@PathVariable long id) {
        return service.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TripResponse create(@Valid @RequestBody TripRequest request) {
        return service.create(request);
    }

    @PutMapping("/{id}")
    public TripResponse update(@PathVariable long id, @Valid @RequestBody TripRequest request) {
        return service.update(id, request);
    }

    @org.springframework.web.bind.annotation.PostMapping("/{id}/start")
    public TripResponse start(@PathVariable long id,
            @Valid @RequestBody(required = false) TripService.StartRequest request) {
        return service.start(id, request);
    }

    @org.springframework.web.bind.annotation.PostMapping("/{id}/complete")
    public TripResponse complete(@PathVariable long id,
            @Valid @RequestBody(required = false) TripService.CompleteRequest request) {
        return service.complete(id, request);
    }

    @org.springframework.web.bind.annotation.PostMapping("/{id}/cancel")
    public TripResponse cancel(@PathVariable long id) {
        return service.cancel(id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        service.delete(id);
    }
}
