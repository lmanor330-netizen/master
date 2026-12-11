package com.fleetpro.fleet.fuel;

import java.util.Map;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;

import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fleetpro.common.BadRequestException;
import com.fleetpro.common.NotFoundException;
import com.fleetpro.common.PageResponse;
import com.fleetpro.common.Sorting;
import com.fleetpro.common.Specs;
import com.fleetpro.common.Text;
import com.fleetpro.fleet.Refs.DriverRef;
import com.fleetpro.fleet.Refs.VehicleRef;
import com.fleetpro.fleet.driver.DriverRepository;
import com.fleetpro.fleet.vehicle.Vehicle;
import com.fleetpro.fleet.vehicle.VehicleService;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Service
@Transactional
public class FuelService {

    /** Client sort keys for the list endpoint, mapped to entity properties. */
    static final Map<String, String> SORTS = Map.of("date", "fuelDate", "vehicle", "vehicle.registrationNumber", "litres", "litres",
            "cost", "totalCost", "odometer", "odometerKm");

    private final FuelEntryRepository entries;
    private final VehicleService vehicles;
    private final DriverRepository drivers;

    private final com.fleetpro.fleet.trip.TripLinks trips;

    public FuelService(FuelEntryRepository entries, VehicleService vehicles, DriverRepository drivers,
            com.fleetpro.fleet.trip.TripLinks trips) {
        this.trips = trips;
        this.entries = entries;
        this.vehicles = vehicles;
        this.drivers = drivers;
    }

    public record FuelRequest(
            @NotNull Long vehicleId,
            Long driverId,
            @NotNull LocalDate fuelDate,
            @NotNull @DecimalMin(value = "0", inclusive = false) BigDecimal litres,
            @NotNull @DecimalMin("0") BigDecimal totalCost,
            @NotNull @DecimalMin("0") BigDecimal odometerKm,
            Boolean fullTank,
            @Size(max = 150) String station,
            @Size(max = 1000) String notes,
            com.fleetpro.fleet.vehicle.FuelType fuelType,
            @DecimalMin("0") BigDecimal pricePerLitre,
            com.fleetpro.fleet.expense.PaymentMethod paymentMethod,
            @Size(max = 100) String reference,
            Long tripId) {

        public FuelRequest(Long vehicleId, Long driverId, LocalDate fuelDate, BigDecimal litres, BigDecimal totalCost,
                BigDecimal odometerKm, Boolean fullTank, String station, String notes) {
            this(vehicleId, driverId, fuelDate, litres, totalCost, odometerKm, fullTank, station, notes, null, null,
                    null, null, null);
        }
    }

    /**
     * @param distanceKm      kilometres since the previous fill-up of the same vehicle
     * @param mileageKmPerLitre distance divided by litres of this fill-up (fill-to-fill estimate)
     */
    public record FuelResponse(long id, VehicleRef vehicle, DriverRef driver, LocalDate fuelDate, BigDecimal litres,
            BigDecimal totalCost, BigDecimal pricePerLitre, BigDecimal odometerKm, boolean fullTank, String station,
            String notes, BigDecimal distanceKm, BigDecimal mileageKmPerLitre,
            com.fleetpro.fleet.vehicle.FuelType fuelType, com.fleetpro.fleet.expense.PaymentMethod paymentMethod,
            String reference, Long tripId, BigDecimal costPerKm) {
    }

    @Transactional(readOnly = true)
    public PageResponse<FuelResponse> list(String q, Long vehicleId, LocalDate from, LocalDate to, Integer page,
            Integer size, String sort) {
        return list(q, vehicleId, null, null, from, to, page, size, sort);
    }

    @Transactional(readOnly = true)
    public PageResponse<FuelResponse> list(String q, Long vehicleId, Long driverId, Long tripId, LocalDate from,
            LocalDate to, Integer page, Integer size, String sort) {
        var spec = Specs.<FuelEntry>all(Specs.search(q, "station", "notes", "reference", "vehicle.registrationNumber"),
                Specs.equal("vehicle.id", vehicleId), Specs.equal("driver.id", driverId),
                Specs.equal("trip.id", tripId), Specs.between("fuelDate", from, to));
        var order = Sorting.parse(sort, SORTS, Sort.by(Sort.Order.desc("fuelDate"), Sort.Order.desc("odometerKm")));
        return PageResponse.of(entries.findAll(spec, PageResponse.request(page, size, order)), this::toResponse);
    }

    @Transactional(readOnly = true)
    public FuelResponse get(long id) {
        return toResponse(require(id));
    }

    public FuelResponse create(FuelRequest request) {
        FuelEntry entry = new FuelEntry();
        apply(entry, request);
        return toResponse(entries.save(entry));
    }

    public FuelResponse update(long id, FuelRequest request) {
        FuelEntry entry = require(id);
        apply(entry, request);
        return toResponse(entry);
    }

    public void delete(long id) {
        entries.delete(require(id));
    }

    private FuelEntry require(long id) {
        return entries.findById(id).orElseThrow(() -> new NotFoundException("Fuel record", id));
    }

    private void apply(FuelEntry e, FuelRequest r) {
        Vehicle vehicle = vehicles.requireReference(r.vehicleId());
        e.setVehicle(vehicle);
        e.setDriver(r.driverId() == null ? null : drivers.findById(r.driverId())
                .orElseThrow(() -> new BadRequestException("Selected driver does not exist")));
        e.setFuelDate(r.fuelDate());
        e.setLitres(r.litres());
        e.setTotalCost(r.totalCost());
        e.setOdometerKm(r.odometerKm());
        e.setFullTank(r.fullTank() == null || r.fullTank());
        e.setStation(Text.clean(r.station()));
        e.setNotes(Text.clean(r.notes()));
        e.setFuelType(r.fuelType() == null ? vehicle.getFuelType() : r.fuelType());
        // Price per litre is always derived from what was paid, so the two can never disagree.
        e.setPricePerLitre(r.litres().signum() > 0 ? r.totalCost().divide(r.litres(), 2, RoundingMode.HALF_UP) : null);
        e.setPaymentMethod(r.paymentMethod());
        e.setReference(Text.clean(r.reference()));
        e.setTrip(trips.tripOfVehicle(r.tripId(), vehicle));
        vehicle.advanceOdometer(r.odometerKm());
    }

    FuelResponse toResponse(FuelEntry e) {
        BigDecimal price = e.getLitres().signum() > 0
                ? e.getTotalCost().divide(e.getLitres(), 2, RoundingMode.HALF_UP) : null;
        BigDecimal distance = null;
        BigDecimal mileage = null;
        var previous = entries.findFirstByVehicleIdAndOdometerKmLessThanOrderByOdometerKmDesc(
                e.getVehicle().getId(), e.getOdometerKm());
        if (previous.isPresent()) {
            distance = e.getOdometerKm().subtract(previous.get().getOdometerKm());
            mileage = distance.divide(e.getLitres(), 2, RoundingMode.HALF_UP);
        }
        return new FuelResponse(e.getId(), VehicleRef.of(e.getVehicle()), DriverRef.of(e.getDriver()), e.getFuelDate(),
                e.getLitres(), e.getTotalCost(), price, e.getOdometerKm(), e.isFullTank(), e.getStation(), e.getNotes(),
                distance, mileage, e.getFuelType(), e.getPaymentMethod(), e.getReference(),
                e.getTrip() == null ? null : e.getTrip().getId(),
                distance == null || distance.signum() <= 0 ? null
                        : e.getTotalCost().divide(distance, 2, RoundingMode.HALF_UP));
    }
}
