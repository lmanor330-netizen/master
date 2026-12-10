package com.fleetpro.finance;

import java.time.LocalDate;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Trip and vehicle profitability (FINANCE_VIEW). */
@RestController
public class ProfitabilityController {

    private final ProfitabilityService service;

    public ProfitabilityController(ProfitabilityService service) {
        this.service = service;
    }

    @GetMapping("/api/profitability")
    public ProfitabilityService.Report report(@RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to, @RequestParam(required = false) Long vehicleId) {
        return service.report(from, to, vehicleId);
    }
}
