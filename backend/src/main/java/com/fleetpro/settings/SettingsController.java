package com.fleetpro.settings;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fleetpro.gps.TraccarSnapshotCache;
import com.fleetpro.gps.device.GpsPermissionService;
import com.fleetpro.gps.device.GpsServerConfigService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

/** Administrator settings (ADMIN only, enforced in SecurityConfig). */
@RestController
@RequestMapping("/api/settings")
public class SettingsController {

    private final TraccarSettingsService traccar;
    private final SettingsService settings;
    private final GpsServerConfigService gpsServer;
    private final GpsPermissionService gpsPermissions;
    private final TraccarSnapshotCache gpsCache;

    public SettingsController(TraccarSettingsService traccar, SettingsService settings,
            GpsServerConfigService gpsServer, GpsPermissionService gpsPermissions, TraccarSnapshotCache gpsCache) {
        this.traccar = traccar;
        this.settings = settings;
        this.gpsServer = gpsServer;
        this.gpsPermissions = gpsPermissions;
        this.gpsCache = gpsCache;
    }

    public record GpsServerRequest(@Size(max = 253) String deviceHost, @Size(max = 300) String clientUrl,
            @Size(max = 2000) String protocolPorts) {
    }

    /** Where devices send data (separate from the Traccar API URL). */
    @GetMapping("/gps")
    public GpsServerConfigService.ServerInfo gps() {
        return gpsServer.info();
    }

    @PutMapping("/gps")
    public GpsServerConfigService.ServerInfo saveGps(@Valid @RequestBody GpsServerRequest body, Authentication auth) {
        return gpsServer.save(body.deviceHost(), body.clientUrl(), body.protocolPorts(), auth.getName());
    }

    /** Whether FleetPro's GPS server account may register devices. Read-only check; changes nothing. */
    @PostMapping("/gps/permissions")
    public GpsPermissionService.Capability checkGpsPermissions() {
        return gpsPermissions.check();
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
        var view = traccar.save(body.url(), body.email(), body.password(), auth.getName());
        gpsPermissions.invalidate();
        gpsCache.invalidate();
        return view;
    }

    @DeleteMapping("/traccar")
    public TraccarSettingsService.TraccarSettingsView clearTraccar(Authentication auth) {
        var view = traccar.clear(auth.getName());
        gpsPermissions.invalidate();
        gpsCache.invalidate();
        return view;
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
