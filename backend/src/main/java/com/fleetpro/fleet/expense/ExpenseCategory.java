package com.fleetpro.fleet.expense;

/**
 * Expense categories. Fuel is recorded under Fuel and workshop work under Maintenance, never here, so no cost is
 * counted twice in profitability.
 */
public enum ExpenseCategory {
    TOLL, PARKING, REPAIR, TYRES, INSURANCE, TAX, PERMIT, FINE, SALARY, LOADING, DRIVER_ADVANCE, ALLOWANCE, FOOD,
    ACCOMMODATION, OTHER
}
