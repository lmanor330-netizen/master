package com.fleetpro.gps.device;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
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

import com.fleetpro.gps.device.DeviceConnectionService.ConnectionCheck;
import com.fleetpro.gps.device.DeviceSetupGuide.Guide;
import com.fleetpro.gps.device.DeviceSyncService.SyncResult;
import com.fleetpro.gps.device.GpsDeviceService.AssignmentView;
import com.fleetpro.gps.device.GpsDeviceService.BulkResult;
import com.fleetpro.gps.device.GpsDeviceService.DeviceList;
import com.fleetpro.gps.device.GpsDeviceService.DeviceRequest;
import com.fleetpro.gps.device.GpsDeviceService.DeviceResponse;
import com.fleetpro.gps.device.GpsDeviceService.EventView;
import com.fleetpro.gps.device.GpsDeviceService.UpdateRequest;
import com.fleetpro.gps.device.GpsPermissionService.Capability;
import com.fleetpro.gps.device.GpsServerConfigService.ServerInfo;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * GPS device management. Reading needs any signed-in user; changes need MANAGER or ADMIN (SecurityConfig);
 * deleting a device from the GPS server, which erases its stored positions, needs ADMIN.
 * Responses never contain GPS server credentials or the GPS server's API address.
 */
@RestController
@RequestMapping("/api/gps-devices")
public class GpsDeviceController {

    private final GpsDeviceService service;
    private final DeviceConnectionService connection;
    private final DeviceSyncService sync;
    private final DeviceSetupGuide guide;
    private final DeviceCatalog catalog;
    private final GpsServerConfigService server;
    private final GpsPermissionService permissions;

    public GpsDeviceController(GpsDeviceService service, DeviceConnectionService connection, DeviceSyncService sync,
            DeviceSetupGuide guide, DeviceCatalog catalog, GpsServerConfigService server,
            GpsPermissionService permissions) {
        this.service = service;
        this.connection = connection;
        this.sync = sync;
        this.guide = guide;
        this.catalog = catalog;
        this.server = server;
        this.permissions = permissions;
    }

    @GetMapping
    public DeviceList list(@RequestParam(required = false) String q, @RequestParam(required = false) String status,
            @RequestParam(required = false) DeviceType type, @RequestParam(required = false) String sort,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return service.list(q, status, type, sort, page, size);
    }

    @GetMapping("/options")
    public List<DeviceResponse> options(@RequestParam(required = false) Long vehicleId) {
        return service.options(vehicleId);
    }

    public record CatalogResponse(List<DeviceCatalog.Manufacturer> manufacturers,
            List<GpsServerConfigService.ProtocolPort> protocols, ServerInfo server, Capability capability,
            Map<String, String> apps) {
    }

    /** Everything the connect wizard needs: verified models, protocol ports, device server and app links. */
    @GetMapping("/catalog")
    public CatalogResponse catalog() {
        return new CatalogResponse(catalog.manufacturers(), server.protocols(), server.info(),
                permissions.capability(),
                Map.of("android", DeviceSetupGuide.ANDROID_APP, "ios", DeviceSetupGuide.IOS_APP));
    }

    public record DeviceDetail(DeviceResponse device, Guide guide, List<AssignmentView> assignments,
            List<EventView> history) {
    }

    @GetMapping("/{id}")
    public DeviceDetail get(@PathVariable long id) {
        DeviceResponse device = service.get(id);
        return new DeviceDetail(device, guideFor(id), service.assignments(id), service.history(id, 50));
    }

    private Guide guideFor(long id) {
        return guide.forDevice(service.require(id));
    }

    @GetMapping("/{id}/connection")
    public ConnectionCheck connection(@PathVariable long id, Authentication auth) {
        return connection.check(id, auth.getName());
    }

    @PostMapping
    public ResponseEntity<DeviceResponse> register(@Valid @RequestBody DeviceRequest request, Authentication auth) {
        var result = service.register(request, auth.getName());
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.device());
    }

    @PutMapping("/{id}")
    public DeviceResponse update(@PathVariable long id, @Valid @RequestBody UpdateRequest request,
            Authentication auth) {
        return service.update(id, request, auth.getName());
    }

    @PostMapping("/{id}/register")
    public DeviceResponse retry(@PathVariable long id, Authentication auth) {
        permissions.invalidate();
        return service.retryRegistration(id, auth.getName());
    }

    public record ImportRequest(@NotNull DeviceType deviceType, Long vehicleId) {
    }

    @PostMapping("/{id}/import")
    public DeviceResponse importDevice(@PathVariable long id, @Valid @RequestBody ImportRequest request,
            Authentication auth) {
        return service.importDiscovered(id, request.deviceType(), request.vehicleId(), auth.getName());
    }

    @PostMapping("/import-discovered")
    public Map<String, Integer> importAll(Authentication auth) {
        return Map.of("imported", service.importAllDiscovered(auth.getName()));
    }

    public record LinkRequest(@NotNull Long vehicleId, Boolean replaceExisting) {
    }

    @PostMapping("/{id}/vehicle")
    public DeviceResponse link(@PathVariable long id, @Valid @RequestBody LinkRequest request, Authentication auth) {
        return service.linkVehicle(id, request.vehicleId(), Boolean.TRUE.equals(request.replaceExisting()), auth.getName());
    }

    @DeleteMapping("/{id}/vehicle")
    public DeviceResponse unlink(@PathVariable long id, Authentication auth) {
        return service.unlinkVehicle(id, auth.getName());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id, @RequestParam(defaultValue = "false") boolean removeFromServer,
            Authentication auth) {
        if (removeFromServer && auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals(com.fleetpro.auth.Permission.SETTINGS_MANAGE.authority()))) {
            throw new AccessDeniedException("Only administrators can delete devices from the GPS server");
        }
        service.delete(id, removeFromServer, auth.getName());
    }

    @PostMapping("/sync")
    public SyncResult syncNow(Authentication auth) {
        permissions.invalidate();
        return sync.sync(auth.getName(), true);
    }

    @GetMapping("/sync-history")
    public List<EventView> syncHistory() {
        return service.syncHistory(20);
    }

    public record BulkRequest(@NotNull @Size(max = 200_000) String csv, Boolean validateOnly) {
    }

    @PostMapping("/bulk")
    public BulkResult bulk(@Valid @RequestBody BulkRequest request, Authentication auth) {
        return service.bulkRegister(request.csv(), Boolean.TRUE.equals(request.validateOnly()), auth.getName());
    }

    @GetMapping(value = "/bulk/template", produces = "text/csv")
    public ResponseEntity<String> template() {
        String csv = String.join(",", GpsDeviceService.CSV_COLUMNS) + "\r\n"
                + "Truck 1 tracker,356307042441013,tracker,Teltonika,FMB003,teltonika,+91 98765 43210,TN 01 AB 1234,"
                + "2026-01-15,Under dashboard\r\n"
                + "Driver phone,48213977,android,,,,,,,\r\n";
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .header("Content-Disposition", "attachment; filename=\"gps-devices-template.csv\"")
                .body(csv);
    }
}
