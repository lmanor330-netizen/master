package com.fleetpro.fleet.expense;

import java.util.Map;
import java.math.BigDecimal;
import java.time.LocalDate;

import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fleetpro.common.NotFoundException;
import com.fleetpro.common.PageResponse;
import com.fleetpro.common.Sorting;
import com.fleetpro.common.Specs;
import com.fleetpro.common.Text;
import com.fleetpro.fleet.Refs.VehicleRef;
import com.fleetpro.fleet.vehicle.VehicleService;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Service
@Transactional
public class ExpenseService {

    /** Client sort keys for the list endpoint, mapped to entity properties. */
    static final Map<String, String> SORTS = Map.of("date", "expenseDate", "vehicle", "vehicle.registrationNumber",
            "category", "category", "amount", "amount");

    private final ExpenseRepository expenses;
    private final VehicleService vehicles;

    private final com.fleetpro.fleet.trip.TripLinks trips;
    private final com.fleetpro.fleet.driver.DriverRepository drivers;

    public ExpenseService(ExpenseRepository expenses, VehicleService vehicles, com.fleetpro.fleet.trip.TripLinks trips,
            com.fleetpro.fleet.driver.DriverRepository drivers) {
        this.trips = trips;
        this.drivers = drivers;
        this.expenses = expenses;
        this.vehicles = vehicles;
    }

    public record ExpenseRequest(
            @NotNull Long vehicleId,
            @NotNull LocalDate expenseDate,
            @NotNull ExpenseCategory category,
            @NotNull @DecimalMin(value = "0", inclusive = false) BigDecimal amount,
            @Size(max = 300) String description,
            @Size(max = 100) String reference,
            Long tripId,
            Long driverId,
            PaymentMethod paymentMethod) {

        public ExpenseRequest(Long vehicleId, LocalDate expenseDate, ExpenseCategory category, BigDecimal amount,
                String description, String reference) {
            this(vehicleId, expenseDate, category, amount, description, reference, null, null, null);
        }
    }

    public record ExpenseResponse(long id, VehicleRef vehicle, LocalDate expenseDate, ExpenseCategory category,
            BigDecimal amount, String description, String reference, Long tripId,
            com.fleetpro.fleet.Refs.DriverRef driver, PaymentMethod paymentMethod) {
    }

    @Transactional(readOnly = true)
    public PageResponse<ExpenseResponse> list(String q, Long vehicleId, ExpenseCategory category, LocalDate from,
            LocalDate to, Integer page, Integer size, String sort) {
        return list(q, vehicleId, null, null, category, from, to, page, size, sort);
    }

    @Transactional(readOnly = true)
    public PageResponse<ExpenseResponse> list(String q, Long vehicleId, Long driverId, Long tripId,
            ExpenseCategory category, LocalDate from, LocalDate to, Integer page, Integer size, String sort) {
        var spec = Specs.<Expense>all(Specs.search(q, "description", "reference", "vehicle.registrationNumber"),
                Specs.equal("vehicle.id", vehicleId), Specs.equal("category", category),
                Specs.equal("driver.id", driverId), Specs.equal("trip.id", tripId),
                Specs.between("expenseDate", from, to));
        var order = Sorting.parse(sort, SORTS, Sort.by(Sort.Order.desc("expenseDate"), Sort.Order.desc("id")));
        return PageResponse.of(expenses.findAll(spec, PageResponse.request(page, size, order)), ExpenseService::toResponse);
    }

    @Transactional(readOnly = true)
    public ExpenseResponse get(long id) {
        return toResponse(require(id));
    }

    public ExpenseResponse create(ExpenseRequest request) {
        Expense expense = new Expense();
        apply(expense, request);
        return toResponse(expenses.save(expense));
    }

    public ExpenseResponse update(long id, ExpenseRequest request) {
        Expense expense = require(id);
        apply(expense, request);
        return toResponse(expense);
    }

    public void delete(long id) {
        expenses.delete(require(id));
    }

    private Expense require(long id) {
        return expenses.findById(id).orElseThrow(() -> new NotFoundException("Expense", id));
    }

    private void apply(Expense e, ExpenseRequest r) {
        var vehicle = vehicles.requireReference(r.vehicleId());
        e.setVehicle(vehicle);
        e.setTrip(trips.tripOfVehicle(r.tripId(), vehicle));
        e.setDriver(r.driverId() == null ? null : drivers.findById(r.driverId())
                .orElseThrow(() -> new com.fleetpro.common.BadRequestException("Selected driver does not exist")));
        e.setPaymentMethod(r.paymentMethod());
        e.setExpenseDate(r.expenseDate());
        e.setCategory(r.category());
        e.setAmount(r.amount());
        e.setDescription(Text.clean(r.description()));
        e.setReference(Text.clean(r.reference()));
    }

    static ExpenseResponse toResponse(Expense e) {
        return new ExpenseResponse(e.getId(), VehicleRef.of(e.getVehicle()), e.getExpenseDate(), e.getCategory(),
                e.getAmount(), e.getDescription(), e.getReference(), e.getTrip() == null ? null : e.getTrip().getId(),
                com.fleetpro.fleet.Refs.DriverRef.of(e.getDriver()), e.getPaymentMethod());
    }
}
