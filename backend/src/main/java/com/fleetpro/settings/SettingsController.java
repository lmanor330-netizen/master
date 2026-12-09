package com.fleetpro.settings;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

/** Administrator settings (ADMIN only, enforced in SecurityConfig). */
@RestController
@RequestMapping("/api/settings")
public class SettingsController {

    private final TraccarSettingsService traccar;
    private final SettingsService settings;

    public SettingsController(TraccarSettingsService traccar, SettingsService settings) {
        this.traccar = traccar;
        this.settings = settings;
    }

    public record TraccarSettingsRequest(@Size(max = 500) String url, @Size(max = 150) String email,
            @Size(max = 200) String password) {
    }

    public record GeneralSettingsRequest(@Size(max = 3) String currency, Boolean demoMode, @Size(max = 60) String companyName,
            @Size(max = 7) String accentColor) {
    }

    @GetMapping("/traccar")
    public TraccarSettingsService.TraccarSettingsView traccar() {
        return traccar.view();
    }

    @PutMapping("/traccar")
    public TraccarSettingsService.TraccarSettingsView saveTraccar(@Valid @RequestBody TraccarSettingsRequest body,
            Authentication auth) {
        return traccar.save(body.url(), body.email(), body.password(), auth.getName());
    }

    @DeleteMapping("/traccar")
    public TraccarSettingsService.TraccarSettingsView clearTraccar(Authentication auth) {
        return traccar.clear(auth.getName());
    }

    @PostMapping("/traccar/test")
    public TraccarSettingsService.ConnectionTestResult testTraccar(@Valid @RequestBody TraccarSettingsRequest body) {
        return traccar.test(body.url(), body.email(), body.password());
    }

    @GetMapping("/general")
    public SettingsService.GeneralSettings general() {
        return settings.general();
    }

    @PutMapping("/general")
    public SettingsService.GeneralSettings saveGeneral(@Valid @RequestBody GeneralSettingsRequest body,
            Authentication auth) {
        return settings.updateGeneral(body.currency(), body.demoMode(), body.companyName(), body.accentColor(), auth.getName());
    }
}
