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

    public ExpenseService(ExpenseRepository expenses, VehicleService vehicles) {
        this.expenses = expenses;
        this.vehicles = vehicles;
    }

    public record ExpenseRequest(
            @NotNull Long vehicleId,
            @NotNull LocalDate expenseDate,
            @NotNull ExpenseCategory category,
            @NotNull @DecimalMin(value = "0", inclusive = false) BigDecimal amount,
            @Size(max = 300) String description,
            @Size(max = 100) String reference) {
    }

    public record ExpenseResponse(long id, VehicleRef vehicle, LocalDate expenseDate, ExpenseCategory category,
            BigDecimal amount, String description, String reference) {
    }

    @Transactional(readOnly = true)
    public PageResponse<ExpenseResponse> list(String q, Long vehicleId, ExpenseCategory category, LocalDate from,
            LocalDate to, Integer page, Integer size, String sort) {
        var spec = Specs.<Expense>all(Specs.search(q, "description", "reference", "vehicle.registrationNumber"),
                Specs.equal("vehicle.id", vehicleId), Specs.equal("category", category),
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
        e.setVehicle(vehicles.requireReference(r.vehicleId()));
        e.setExpenseDate(r.expenseDate());
        e.setCategory(r.category());
        e.setAmount(r.amount());
        e.setDescription(Text.clean(r.description()));
        e.setReference(Text.clean(r.reference()));
    }

    static ExpenseResponse toResponse(Expense e) {
        return new ExpenseResponse(e.getId(), VehicleRef.of(e.getVehicle()), e.getExpenseDate(), e.getCategory(),
                e.getAmount(), e.getDescription(), e.getReference());
    }
}
