package com.fleetpro.geofence;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fleetpro.common.BadRequestException;
import com.fleetpro.common.ConflictException;
import com.fleetpro.common.NotFoundException;
import com.fleetpro.common.Text;
import com.fleetpro.fleet.vehicle.Vehicle;
import com.fleetpro.fleet.vehicle.VehicleRepository;
import com.fleetpro.geofence.Geofence.Category;
import com.fleetpro.geofence.Geofence.Shape;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Service
public class GeofenceService {

    static final double MIN_RADIUS = 20;
    static final double MAX_RADIUS = 100_000;
    static final int MAX_POLYGON_POINTS = 500;

    public record GeofenceRequest(@NotBlank @Size(max = 120) String name, @NotNull Category category,
            @NotNull Shape shape, Double centerLatitude, Double centerLongitude, Double radiusMeters,
            List<List<Double>> polygon, @Size(max = 500) String description, Boolean alertOnEnter,
            Boolean alertOnExit, Boolean allVehicles, List<Long> vehicleIds, Boolean active) {
    }

    public record VehicleRef(long id, String registrationNumber) {
    }

    public record GeofenceResponse(long id, String name, Category category, Shape shape, Double centerLatitude,
            Double centerLongitude, Double radiusMeters, List<double[]> polygon, String description,
            boolean alertOnEnter, boolean alertOnExit, boolean allVehicles, boolean active, List<VehicleRef> vehicles) {
    }

    private final GeofenceRepository repository;
    private final VehicleRepository vehicles;

    public GeofenceService(GeofenceRepository repository, VehicleRepository vehicles) {
        this.repository = repository;
        this.vehicles = vehicles;
    }

    @Transactional(readOnly = true)
    public List<GeofenceResponse> list() {
        return repository.findAllByOrderByNameAsc().stream().map(GeofenceService::response).toList();
    }

    @Transactional(readOnly = true)
    public GeofenceResponse get(long id) {
        return response(find(id));
    }

    @Transactional
    public GeofenceResponse create(GeofenceRequest request) {
        if (repository.existsByNameIgnoreCase(Text.clean(request.name()))) {
            throw new ConflictException("A geofence with this name already exists.");
        }
        Geofence g = new Geofence();
        apply(g, request);
        return response(repository.save(g));
    }

    @Transactional
    public GeofenceResponse update(long id, GeofenceRequest request) {
        Geofence g = find(id);
        if (repository.existsByNameIgnoreCaseAndIdNot(Text.clean(request.name()), id)) {
            throw new ConflictException("A geofence with this name already exists.");
        }
        apply(g, request);
        return response(g);
    }

    @Transactional
    public void delete(long id) {
        repository.delete(find(id));
    }

    private Geofence find(long id) {
        return repository.findById(id).orElseThrow(() -> new NotFoundException("Geofence", id));
    }

    private void apply(Geofence g, GeofenceRequest r) {
        g.setName(Text.clean(r.name()));
        g.setCategory(r.category());
        g.setShape(r.shape());
        g.setDescription(Text.clean(r.description()));
        if (r.shape() == Shape.CIRCLE) {
            if (!validLatLon(r.centerLatitude(), r.centerLongitude())) {
                throw new BadRequestException("Choose the centre of the circle on the map.");
            }
            if (r.radiusMeters() == null || r.radiusMeters() < MIN_RADIUS || r.radiusMeters() > MAX_RADIUS) {
                throw new BadRequestException("The radius must be between 20 m and 100 km.");
            }
            g.setCenterLatitude(r.centerLatitude());
            g.setCenterLongitude(r.centerLongitude());
            g.setRadiusMeters(r.radiusMeters());
            g.setPolygon(null);
        } else {
            List<List<Double>> points = r.polygon() == null ? List.of() : r.polygon();
            if (points.size() < 3 || points.size() > MAX_POLYGON_POINTS) {
                throw new BadRequestException("A polygon needs between 3 and " + MAX_POLYGON_POINTS + " corners.");
            }
            for (List<Double> p : points) {
                if (p == null || p.size() != 2 || !validLatLon(p.get(0), p.get(1))) {
                    throw new BadRequestException("Every polygon corner needs a valid latitude and longitude.");
                }
            }
            g.setPolygon(GeofenceGeometry.format(points));
            // Centre of the corners, used to label the geofence on the map.
            g.setCenterLatitude(points.stream().mapToDouble(p -> p.get(0)).average().orElse(0));
            g.setCenterLongitude(points.stream().mapToDouble(p -> p.get(1)).average().orElse(0));
            g.setRadiusMeters(null);
        }
        g.setAlertOnEnter(r.alertOnEnter() == null || r.alertOnEnter());
        g.setAlertOnExit(r.alertOnExit() == null || r.alertOnExit());
        g.setActive(r.active() == null || r.active());
        List<Long> ids = r.vehicleIds() == null ? List.of() : r.vehicleIds().stream().distinct().toList();
        boolean all = r.allVehicles() == null ? ids.isEmpty() : r.allVehicles();
        g.setAllVehicles(all);
        g.getVehicles().clear();
        if (!all) {
            if (ids.isEmpty()) {
                throw new BadRequestException("Choose the vehicles this geofence applies to, or apply it to all vehicles.");
            }
            List<Vehicle> found = vehicles.findAllById(ids);
            if (found.size() != ids.size()) {
                throw new BadRequestException("One of the chosen vehicles does not exist.");
            }
            g.getVehicles().addAll(found);
        }
    }

    private static boolean validLatLon(Double lat, Double lon) {
        return lat != null && lon != null && Double.isFinite(lat) && Double.isFinite(lon) && Math.abs(lat) <= 90
                && Math.abs(lon) <= 180 && !(lat == 0 && lon == 0);
    }

    static GeofenceResponse response(Geofence g) {
        return new GeofenceResponse(g.getId(), g.getName(), g.getCategory(), g.getShape(), g.getCenterLatitude(),
                g.getCenterLongitude(), g.getRadiusMeters(),
                g.getShape() == Shape.POLYGON ? GeofenceGeometry.parse(g.getPolygon()) : List.of(),
                g.getDescription(), g.isAlertOnEnter(), g.isAlertOnExit(), g.isAllVehicles(), g.isActive(),
                g.getVehicles().stream().map(v -> new VehicleRef(v.getId(), v.getRegistrationNumber())).toList());
    }
}
