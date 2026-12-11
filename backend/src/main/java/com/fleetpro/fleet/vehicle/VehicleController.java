package com.fleetpro.fleet.vehicle;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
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
import com.fleetpro.fleet.vehicle.VehicleService.VehicleOption;
import com.fleetpro.fleet.vehicle.VehicleService.VehicleRequest;
import com.fleetpro.fleet.vehicle.VehicleService.VehicleResponse;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/vehicles")
public class VehicleController {

    private final VehicleService service;

    public VehicleController(VehicleService service) {
        this.service = service;
    }

    @GetMapping
    public PageResponse<VehicleResponse> list(@RequestParam(required = false) String q,
            @RequestParam(required = false) VehicleStatus status, @RequestParam(required = false) VehicleType type,
            @RequestParam(required = false) Boolean hasGps, @RequestParam(defaultValue = "false") boolean archived,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort) {
        return service.list(q, status, type, hasGps, archived, page, size, sort);
    }

    @GetMapping("/{id}/assignments")
    public List<VehicleService.AssignmentView> assignments(@PathVariable long id) {
        return service.assignments(id);
    }

    /** Hides the vehicle from lists and pickers; its history stays in reports. */
    @PostMapping("/{id}/archive")
    public VehicleResponse archive(@PathVariable long id, Authentication auth) {
        return service.archive(id, auth.getName());
    }

    @PostMapping("/{id}/restore")
    public VehicleResponse restore(@PathVariable long id) {
        return service.restore(id);
    }

    @GetMapping("/options")
    public List<VehicleOption> options() {
        return service.options();
    }

    @GetMapping("/{id}")
    public VehicleResponse get(@PathVariable long id) {
        return service.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public VehicleResponse create(@Valid @RequestBody VehicleRequest request, Authentication auth) {
        return service.create(request, auth.getName());
    }

    @PutMapping("/{id}")
    public VehicleResponse update(@PathVariable long id, @Valid @RequestBody VehicleRequest request,
            Authentication auth) {
        return service.update(id, request, auth.getName());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        service.delete(id);
    }
}
