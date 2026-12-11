package com.fleetpro.analytics;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Charts, page summaries, header alerts and the recent activity feed (read-only; any signed-in user). */
@RestController
@RequestMapping("/api/analytics")
public class AnalyticsController {

    private final AnalyticsService service;

    public AnalyticsController(AnalyticsService service) {
        this.service = service;
    }

    @GetMapping("/trends")
    public AnalyticsService.Trends trends(@RequestParam(defaultValue = "6") int months) {
        return service.trends(months);
    }

    @GetMapping("/summary")
    public AnalyticsService.Summary summary() {
        return service.summary();
    }

    @GetMapping("/alerts")
    public List<AnalyticsService.Alert> alerts() {
        return service.alerts();
    }

    @GetMapping("/activity")
    public List<AnalyticsService.Activity> activity(@RequestParam(defaultValue = "10") int limit,
            org.springframework.security.core.Authentication auth) {
        boolean finance = auth.getAuthorities().stream()
                .anyMatch(a -> com.fleetpro.auth.Permission.FINANCE_VIEW.authority().equals(a.getAuthority()));
        List<AnalyticsService.Activity> all = service.activity(limit);
        // Fuel and expense entries carry amounts: only roles that may see finance get them.
        return finance ? all : all.stream().filter(a -> !"FUEL".equals(a.type()) && !"EXPENSE".equals(a.type())).toList();
    }
}
