package com.fleetpro.gps.device;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.fleetpro.common.BadRequestException;
import com.fleetpro.common.ConflictException;
import com.fleetpro.common.CsvReader;
import com.fleetpro.common.NotFoundException;
import com.fleetpro.common.PageResponse;
import com.fleetpro.common.Text;
import com.fleetpro.config.GpsProperties;
import com.fleetpro.fleet.vehicle.FuelType;
import com.fleetpro.fleet.vehicle.Vehicle;
import com.fleetpro.fleet.vehicle.VehicleRepository;
import com.fleetpro.fleet.vehicle.VehicleService;
import com.fleetpro.fleet.vehicle.VehicleService.VehicleRequest;
import com.fleetpro.fleet.vehicle.VehicleType;
import com.fleetpro.gps.TraccarSnapshotCache;
import com.fleetpro.gps.TraccarSnapshotCache.Snapshot;
import com.fleetpro.traccar.TraccarClient;
import com.fleetpro.traccar.TraccarClient.DeviceFields;
import com.fleetpro.traccar.TraccarException;
import com.fleetpro.traccar.dto.TraccarDevice;
import com.fleetpro.traccar.dto.TraccarPosition;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * GPS devices managed in FleetPro: registration on the GPS server (Traccar), editing, vehicle links,
 * removal and bulk import. Calls to Traccar are made outside database transactions; each step that changes
 * FleetPro data runs in its own short transaction so a slow or failing GPS server never holds locks, and a
 * failure part-way leaves a record that can be retried safely.
 */
@Service
public class GpsDeviceService {

    private static final Logger log = LoggerFactory.getLogger(GpsDeviceService.class);

    static final int MAX_BULK_ROWS = 200;
    private static final Pattern TRACKER_ID = Pattern.compile("[0-9]{5,20}");
    private static final Pattern PHONE_ID = Pattern.compile("[A-Za-z0-9._-]{4,64}");
    private static final Pattern SIM = Pattern.compile("\\+?[0-9 ()-]{5,30}");
    private static final Pattern REQUEST_KEY = Pattern.compile("[A-Za-z0-9-]{8,64}");

    /** The device's state as shown to users, combining registration and connectivity. */
    public enum DeviceState { CONNECTED, OFFLINE, AWAITING_DATA, PENDING, MISSING, DISCOVERED }

    public record NewVehicle(@NotBlank @Size(max = 30) String registrationNumber, @Size(max = 100) String name,
            VehicleType vehicleType, FuelType fuelType) {
    }

    public record DeviceRequest(
            @Size(max = 64) String requestKey,
            @NotNull DeviceType deviceType,
            @NotBlank @Size(max = 100) String name,
            @Size(max = 60) String manufacturer,
            @Size(max = 60) String model,
            @Size(max = 40) String protocol,
            @NotBlank @Size(max = 64) String uniqueId,
            @Size(max = 30) String simNumber,
            Long vehicleId,
            @Valid NewVehicle newVehicle,
            Boolean replaceExisting,
            LocalDate installationDate,
            @Size(max = 1000) String description) {
    }

    public record UpdateRequest(
            @NotNull DeviceType deviceType,
            @NotBlank @Size(max = 100) String name,
            @Size(max = 60) String manufacturer,
            @Size(max = 60) String model,
            @Size(max = 40) String protocol,
            @NotBlank @Size(max = 64) String uniqueId,
            @Size(max = 30) String simNumber,
            LocalDate installationDate,
            @Size(max = 1000) String description) {
    }

    public record VehicleRef(long id, String registrationNumber, String name) {
        static VehicleRef of(Vehicle v) {
            return v == null ? null : new VehicleRef(v.getId(), v.getRegistrationNumber(), v.getName());
        }
    }

    public record DeviceResponse(long id, String name, String uniqueId, DeviceType deviceType, String manufacturer,
            String model, String protocol, String simNumber, LocalDate installationDate, String description,
            Long traccarDeviceId, RegistrationStatus registrationStatus, String registrationError,
            String registrationProblem, OffsetDateTime registeredAt, VehicleRef vehicle, DeviceState state,
            String connection, OffsetDateTime lastCommunication, OffsetDateTime lastFixTime, Double latitude,
            Double longitude, Double accuracy, boolean positionStale, OffsetDateTime lastSyncedAt, String syncError,
            OffsetDateTime createdAt, boolean live) {
    }

    public record Summary(int total, int connected, int offline, int pending, int unassigned, int discovered,
            int missing) {
    }

    public record DeviceList(PageResponse<DeviceResponse> page, Summary summary, String gpsServerProblem) {
    }

    public record RegistrationResult(DeviceResponse device, boolean created) {
    }

    public record BulkRow(int row, String name, String uniqueId, String status, String message, Long deviceId) {
    }

    public record BulkResult(boolean validateOnly, int total, int valid, int created, int failed,
            List<BulkRow> rows) {
    }

    private final GpsDeviceRepository devices;

    @org.springframework.beans.factory.annotation.Autowired
    private com.fleetpro.organization.SubscriptionService subscriptions;
    private final GpsDeviceAssignmentRepository assignments;
    private final GpsDeviceEventRepository events;
    private final VehicleRepository vehicles;
    private final VehicleService vehicleService;
    private final DeviceLinker linker;
    private final TraccarClient traccar;
    private final TraccarSnapshotCache cache;
    private final OrganizationContext organization;
    private final DeviceCatalog catalog;
    private final GpsProperties gps;
    private final TransactionTemplate tx;
    private final TransactionTemplate readTx;

    public GpsDeviceService(GpsDeviceRepository devices, GpsDeviceAssignmentRepository assignments,
            GpsDeviceEventRepository events, VehicleRepository vehicles, VehicleService vehicleService,
            DeviceLinker linker, TraccarClient traccar, TraccarSnapshotCache cache, OrganizationContext organization,
            DeviceCatalog catalog, GpsProperties gps, PlatformTransactionManager transactions) {
        this.devices = devices;
        this.assignments = assignments;
        this.events = events;
        this.vehicles = vehicles;
        this.vehicleService = vehicleService;
        this.linker = linker;
        this.traccar = traccar;
        this.cache = cache;
        this.organization = organization;
        this.catalog = catalog;
        this.gps = gps;
        this.tx = new TransactionTemplate(transactions);
        this.readTx = new TransactionTemplate(transactions);
        this.readTx.setReadOnly(true);
    }

    // ------------------------------------------------------------------ reading

    /**
     * Devices with live connection details. The device list of one organization is small (a fleet of 80
     * trucks has about 80 devices), so filters on live state, sorting and paging are applied in memory
     * after one database query and one cached GPS server snapshot.
     */
    public DeviceList list(String q, String state, DeviceType type, String sort, Integer page, Integer size) {
        Live live = live();
        List<DeviceResponse> all = readTx.execute(s -> devices.findActiveForOrganization(org()).stream()
                .map(d -> toResponse(d, live))
                .toList());
        Summary summary = summarize(all);
        String query = Text.clean(q) == null ? null : q.trim().toLowerCase(Locale.ROOT);
        List<DeviceResponse> filtered = all.stream()
                .filter(d -> query == null || matches(d, query))
                .filter(d -> type == null || d.deviceType() == type)
                .filter(d -> matchesState(d, state))
                .sorted(comparator(sort))
                .toList();
        int s = (size == null || size < 1) ? PageResponse.DEFAULT_SIZE : Math.min(size, PageResponse.MAX_SIZE);
        int p = (page == null || page < 0) ? 0 : page;
        List<DeviceResponse> items = filtered.stream().skip((long) p * s).limit(s).toList();
        return new DeviceList(new PageResponse<>(items, filtered.size(), p, s), summary, live.problem());
    }

    /** Devices that can be linked to a vehicle: active, not discovered-only, and not linked elsewhere. */
    public List<DeviceResponse> options(Long forVehicleId) {
        Live live = live();
        return readTx.execute(s -> devices.findActiveForOrganization(org()).stream()
                .filter(d -> d.getRegistrationStatus() != RegistrationStatus.DISCOVERED)
                .filter(d -> d.getVehicle() == null
                        || (forVehicleId != null && forVehicleId.equals(d.getVehicle().getId())))
                .sorted(Comparator.comparing(GpsDevice::getName, String.CASE_INSENSITIVE_ORDER))
                .map(d -> toResponse(d, live))
                .toList());
    }

    public DeviceResponse get(long id) {
        Live live = live();
        return readTx.execute(s -> toResponse(require(id), live));
    }

    public record AssignmentView(long vehicleId, String registrationNumber, OffsetDateTime assignedAt,
            OffsetDateTime unassignedAt, String assignedBy, String unassignedBy) {
    }

    public record EventView(String type, boolean success, String message, String actor, OffsetDateTime at) {
    }

    public List<AssignmentView> assignments(long id) {
        return readTx.execute(s -> {
            require(id);
            Map<Long, String> regs = new HashMap<>();
            return assignments.findByDeviceIdOrderByAssignedAtDesc(id).stream()
                    .map(a -> new AssignmentView(a.getVehicleId(), regs.computeIfAbsent(a.getVehicleId(),
                            v -> vehicles.findById(v).map(Vehicle::getRegistrationNumber).orElse("(deleted vehicle)")),
                            a.getAssignedAt(), a.getUnassignedAt(), a.getAssignedBy(), a.getUnassignedBy()))
                    .toList();
        });
    }

    public List<EventView> history(long id, int limit) {
        return readTx.execute(s -> {
            require(id);
            return events.findByDeviceIdOrderByCreatedAtDescIdDesc(id, PageRequest.of(0, Math.min(limit, 200)))
                    .stream().map(GpsDeviceService::view).toList();
        });
    }

    public List<EventView> syncHistory(int limit) {
        return readTx.execute(s -> events.findByOrganizationIdAndDeviceIdIsNullOrderByCreatedAtDescIdDesc(org(),
                PageRequest.of(0, Math.min(limit, 100))).stream().map(GpsDeviceService::view).toList());
    }

    private static EventView view(GpsDeviceEvent e) {
        return new EventView(e.getEventType(), e.isSuccess(), e.getMessage(), e.getActor(), e.getCreatedAt());
    }

    // ------------------------------------------------------------------ registration

    /**
     * Registers a device: saves it in FleetPro, creates (or adopts) it on the GPS server and links the vehicle.
     * Idempotent: a repeated request with the same {@code requestKey} returns the device created the first
     * time, and an identifier that already exists on the GPS server for this account is adopted, not duplicated.
     */
    public RegistrationResult register(DeviceRequest r, String actor) {
        String key = Text.clean(r.requestKey());
        if (key != null && !REQUEST_KEY.matcher(key).matches()) {
            throw new BadRequestException("Invalid request key");
        }
        if (key != null) {
            Optional<Long> existing = readTx.execute(s -> devices.findByRequestKey(key).map(GpsDevice::getId));
            if (existing.isPresent()) {
                return new RegistrationResult(get(existing.get()), false);
            }
        }
        String uniqueId = normalizeIdentifier(r.deviceType(), r.uniqueId());
        String protocol = normalizeProtocol(r.deviceType(), r.protocol(), r.manufacturer());
        String sim = normalizeSim(r.simNumber());
        if (r.vehicleId() != null && r.newVehicle() != null) {
            throw new BadRequestException("Choose an existing vehicle or add a new one, not both");
        }
        if (r.newVehicle() != null && !currentUserHas(com.fleetpro.auth.Permission.FLEET_EDIT)) {
            // Adding a vehicle is a fleet change: GPS operators link devices to existing vehicles only.
            throw new org.springframework.security.access.AccessDeniedException("Adding vehicles needs fleet edit access");
        }
        Long id = tx.execute(s -> {
            GpsDevice device = devices.findByOrganizationIdAndUniqueIdIgnoreCase(org(), uniqueId).orElse(null);
            if (device != null && !device.isArchived() && device.getRegistrationStatus() != RegistrationStatus.DISCOVERED) {
                throw new ConflictException("Device identifier " + uniqueId + " is already registered as \""
                        + device.getName() + "\"" + (device.getVehicle() == null ? ""
                                : " on vehicle " + device.getVehicle().getRegistrationNumber()) + ".");
            }
            subscriptions.checkCanAdd(com.fleetpro.organization.SubscriptionService.Resource.GPS_DEVICES, 1);
            boolean restored = device != null;
            if (device == null) {
                device = new GpsDevice();
                device.setCreatedBy(actor);
            }
            String previousStatus = restored ? device.getRegistrationStatus().name() : null;
            device.setArchivedAt(null);
            device.setUniqueId(uniqueId);
            device.setDeviceType(r.deviceType());
            device.setName(requireText(r.name(), "Device name"));
            device.setManufacturer(r.deviceType().isPhone() ? (r.deviceType() == DeviceType.IPHONE ? "Apple"
                    : Text.clean(r.manufacturer())) : Text.clean(r.manufacturer()));
            device.setModel(Text.clean(r.model()));
            device.setProtocol(protocol);
            device.setSimNumber(sim);
            device.setInstallationDate(r.installationDate());
            device.setDescription(Text.clean(r.description()));
            device.setRequestKey(key);
            if (device.getRegistrationStatus() == RegistrationStatus.DISCOVERED) {
                device.setRegistrationStatus(RegistrationStatus.REGISTERED);
                device.setRegisteredAt(now());
            } else if (device.getTraccarDeviceId() == null) {
                device.setRegistrationStatus(RegistrationStatus.PENDING);
            }
            device = devices.saveAndFlush(device);
            events.save(new GpsDeviceEvent(org(), device.getId(), restored ? "RESTORED" : "CREATED", true,
                    restored ? "Device added again (was " + previousStatus.toLowerCase(Locale.ROOT) + ")"
                            : "Device added (" + label(r.deviceType()) + ")", actor));
            Vehicle vehicle = resolveVehicle(r);
            if (vehicle != null) {
                linker.link(device, vehicle, Boolean.TRUE.equals(r.replaceExisting()), actor);
            }
            return device.getId();
        });
        registerRemote(id, actor);
        return new RegistrationResult(get(id), true);
    }

    /** Retries registration of a device saved while the GPS server could not register it. */
    public DeviceResponse retryRegistration(long id, String actor) {
        readTx.execute(s -> {
            GpsDevice d = require(id);
            if (d.getUniqueId() == null) {
                throw new BadRequestException("The device has no identifier. Edit it and enter the identifier first.");
            }
            return d;
        });
        registerRemote(id, actor);
        return get(id);
    }

    /** Brings a device found on the GPS server into FleetPro. */
    public DeviceResponse importDiscovered(long id, DeviceType type, Long vehicleId, String actor) {
        tx.executeWithoutResult(s -> {
            GpsDevice d = require(id);
            if (d.getRegistrationStatus() != RegistrationStatus.DISCOVERED) {
                throw new ConflictException("Device \"" + d.getName() + "\" is already managed in FleetPro");
            }
            subscriptions.checkCanAdd(com.fleetpro.organization.SubscriptionService.Resource.GPS_DEVICES, 1);
            d.setDeviceType(type);
            if (type == DeviceType.IPHONE) {
                d.setManufacturer("Apple");
            }
            if (type.isPhone()) {
                d.setProtocol("osmand");
            }
            d.setRegistrationStatus(RegistrationStatus.REGISTERED);
            d.setRegisteredAt(now());
            events.save(new GpsDeviceEvent(org(), d.getId(), "IMPORTED", true,
                    "Imported from the GPS server (" + label(type) + ")", actor));
            if (vehicleId != null) {
                linker.link(d, vehicleService.requireReference(vehicleId), false, actor);
            }
        });
        return get(id);
    }

    /** Imports every discovered device, keeping its existing vehicle link if one exists. */
    public int importAllDiscovered(String actor) {
        return tx.execute(s -> {
            int n = 0;
            subscriptions.checkCanAdd(com.fleetpro.organization.SubscriptionService.Resource.GPS_DEVICES, (int) devices.findActiveForOrganization(org()).stream()
                    .filter(d -> d.getRegistrationStatus() == RegistrationStatus.DISCOVERED).count());
            for (GpsDevice d : devices.findActiveForOrganization(org())) {
                if (d.getRegistrationStatus() == RegistrationStatus.DISCOVERED) {
                    d.setDeviceType(d.getDeviceType() == null ? DeviceType.TRACKER : d.getDeviceType());
                    d.setRegistrationStatus(RegistrationStatus.REGISTERED);
                    d.setRegisteredAt(now());
                    events.save(new GpsDeviceEvent(org(), d.getId(), "IMPORTED", true,
                            "Imported from the GPS server", actor));
                    n++;
                }
            }
            return n;
        });
    }

    private void registerRemote(long id, String actor) {
        GpsDevice snapshot = readTx.execute(s -> require(id));
        if (snapshot.getRegistrationStatus() == RegistrationStatus.REGISTERED && snapshot.getTraccarDeviceId() != null) {
            return;
        }
        if (!traccar.isConfigured()) {
            fail(id, "GPS_NOT_CONFIGURED", "The device is saved, but the GPS server is not configured yet. "
                    + "An administrator must connect it in Settings → Traccar GPS; then choose Retry registration.",
                    actor);
            return;
        }
        DeviceFields fields = new DeviceFields(snapshot.getName(), snapshot.getUniqueId(),
                snapshot.getSimNumber() == null ? "" : snapshot.getSimNumber(), modelLabel(snapshot),
                category(snapshot));
        TraccarDevice remote;
        boolean adopted = false;
        try {
            Optional<TraccarDevice> existing = traccar.findByUniqueId(snapshot.getUniqueId());
            if (existing.isPresent()) {
                long remoteId = existing.get().id();
                Optional<GpsDevice> owner = readTx.execute(s -> devices.findByTraccarDeviceId(remoteId)
                        .filter(o -> !o.getId().equals(id)));
                if (owner.isPresent() && !owner.get().isArchived()
                        && owner.get().getRegistrationStatus() != RegistrationStatus.DISCOVERED) {
                    fail(id, "DUPLICATE", "This identifier is already used by FleetPro device \""
                            + owner.get().getName() + "\".", actor);
                    return;
                }
                if (owner.isPresent()) {
                    // An archived or discovered record of the same server device: hand the mapping over.
                    tx.executeWithoutResult(s -> {
                        GpsDevice o = require(owner.get().getId());
                        o.setTraccarDeviceId(null);
                        o.setArchivedAt(o.getArchivedAt() == null ? now() : o.getArchivedAt());
                        devices.flush();
                    });
                }
                adopted = true;
                remote = existing.get();
                try {
                    remote = traccar.updateDevice(remote.id(), fields);
                } catch (TraccarException.PermissionDenied e) {
                    log.info("Adopted GPS device {} without updating its details: no write permission", remote.id());
                }
            } else {
                remote = traccar.createDevice(fields);
            }
        } catch (TraccarException e) {
            fail(id, problemCode(e), explain(e), actor);
            return;
        }
        long remoteId = remote.id();
        boolean wasAdopted = adopted;
        tx.executeWithoutResult(s -> {
            GpsDevice d = require(id);
            d.setTraccarDeviceId(remoteId);
            d.setRegistrationStatus(RegistrationStatus.REGISTERED);
            d.setRegisteredAt(d.getRegisteredAt() == null ? now() : d.getRegisteredAt());
            d.setRegistrationError(null);
            devices.flush();
            linker.syncVehicleColumn(d);
            events.save(new GpsDeviceEvent(org(), id, "REGISTERED", true, wasAdopted
                    ? "Linked to the existing device on the GPS server (server id " + remoteId + ")"
                    : "Registered on the GPS server (server id " + remoteId + ")", actor));
        });
        for (Long userId : gps.shareUserIds()) {
            try {
                traccar.grantDeviceToUser(userId, remoteId);
            } catch (TraccarException e) {
                tx.executeWithoutResult(s -> events.save(new GpsDeviceEvent(org(), id, "PERMISSION", false,
                        "Could not give GPS server user " + userId + " access: " + e.getMessage(), actor)));
            }
        }
        cache.invalidate();
    }

    private void fail(long id, String code, String message, String actor) {
        tx.executeWithoutResult(s -> {
            GpsDevice d = require(id);
            d.setRegistrationStatus(d.getTraccarDeviceId() == null ? RegistrationStatus.PENDING
                    : d.getRegistrationStatus());
            d.setRegistrationError("[" + code + "] " + message);
            events.save(new GpsDeviceEvent(org(), id, "REGISTRATION_FAILED", false, message, actor));
        });
    }

    // ------------------------------------------------------------------ editing

    public DeviceResponse update(long id, UpdateRequest r, String actor) {
        String uniqueId = normalizeIdentifier(r.deviceType(), r.uniqueId());
        String protocol = normalizeProtocol(r.deviceType(), r.protocol(), r.manufacturer());
        String sim = normalizeSim(r.simNumber());
        GpsDevice before = readTx.execute(s -> {
            GpsDevice d = require(id);
            devices.findByOrganizationIdAndUniqueIdIgnoreCase(org(), uniqueId)
                    .filter(o -> !o.getId().equals(id))
                    .ifPresent(o -> {
                        throw new ConflictException("Device identifier " + uniqueId + " is already used by \""
                                + o.getName() + "\"" + (o.isArchived() ? " (removed device)" : ""));
                    });
            return d;
        });
        if (before.getRegistrationStatus() == RegistrationStatus.REGISTERED && before.getTraccarDeviceId() != null) {
            GpsDevice probe = new GpsDevice();
            probe.setDeviceType(r.deviceType());
            probe.setManufacturer(Text.clean(r.manufacturer()));
            probe.setModel(Text.clean(r.model()));
            try {
                traccar.updateDevice(before.getTraccarDeviceId(), new DeviceFields(requireText(r.name(), "Device name"),
                        uniqueId, sim == null ? "" : sim, modelLabel(probe), category(probe)));
                cache.invalidate();
            } catch (TraccarException e) {
                tx.executeWithoutResult(s -> events.save(new GpsDeviceEvent(org(), id, "UPDATE_FAILED", false,
                        explain(e), actor)));
                throw new GpsServerException(e, explain(e));
            }
        }
        tx.executeWithoutResult(s -> {
            GpsDevice d = require(id);
            boolean idChanged = !Objects.equals(d.getUniqueId(), uniqueId);
            d.setDeviceType(r.deviceType());
            d.setName(requireText(r.name(), "Device name"));
            d.setManufacturer(r.deviceType() == DeviceType.IPHONE ? "Apple" : Text.clean(r.manufacturer()));
            d.setModel(Text.clean(r.model()));
            d.setProtocol(protocol);
            d.setUniqueId(uniqueId);
            d.setSimNumber(sim);
            d.setInstallationDate(r.installationDate());
            d.setDescription(Text.clean(r.description()));
            events.save(new GpsDeviceEvent(org(), id, "UPDATED", true,
                    idChanged ? "Details updated; identifier changed to " + uniqueId : "Details updated", actor));
        });
        return get(id);
    }

    public DeviceResponse linkVehicle(long id, long vehicleId, boolean replaceExisting, String actor) {
        tx.executeWithoutResult(s -> {
            GpsDevice d = require(id);
            if (d.getRegistrationStatus() == RegistrationStatus.DISCOVERED) {
                throw new ConflictException("Import the device into FleetPro before linking it to a vehicle");
            }
            linker.link(d, vehicleService.requireReference(vehicleId), replaceExisting, actor);
        });
        return get(id);
    }

    public DeviceResponse unlinkVehicle(long id, String actor) {
        tx.executeWithoutResult(s -> linker.unlink(require(id), actor, null));
        return get(id);
    }

    /**
     * Removes a device from FleetPro. A device linked to a vehicle must be unlinked first. Devices with
     * vehicle history are archived (history kept); others are deleted. With {@code removeFromServer} the
     * device and its stored positions are also deleted from the GPS server; that cannot be undone.
     */
    public void delete(long id, boolean removeFromServer, String actor) {
        GpsDevice d = readTx.execute(s -> {
            GpsDevice device = require(id);
            if (device.getVehicle() != null) {
                throw new ConflictException("Device \"" + device.getName() + "\" is linked to vehicle "
                        + device.getVehicle().getRegistrationNumber() + ". Unlink it first.");
            }
            return device;
        });
        if (removeFromServer && d.getTraccarDeviceId() != null) {
            try {
                traccar.deleteDevice(d.getTraccarDeviceId());
            } catch (TraccarException.DeviceNotFound e) {
                log.info("GPS device {} was already gone from the GPS server", d.getTraccarDeviceId());
            } catch (TraccarException e) {
                tx.executeWithoutResult(s -> events.save(new GpsDeviceEvent(org(), id, "DELETE_FAILED", false,
                        explain(e), actor)));
                throw new GpsServerException(e, explain(e));
            }
            cache.invalidate();
        }
        tx.executeWithoutResult(s -> {
            GpsDevice device = require(id);
            if (removeFromServer) {
                device.setTraccarDeviceId(null);
            }
            boolean hasHistory = assignments.countByDeviceId(id) > 0;
            if (hasHistory || device.getTraccarDeviceId() != null) {
                // Keep the record: assignment history, and (if still on the server) so synchronization
                // does not offer it again as a newly discovered device.
                device.setArchivedAt(now());
                device.setRequestKey(null);
                events.save(new GpsDeviceEvent(org(), id, "REMOVED", true, removeFromServer
                        ? "Removed from FleetPro and deleted from the GPS server"
                        : "Removed from FleetPro (kept on the GPS server with its history)", actor));
            } else {
                events.save(new GpsDeviceEvent(org(), null, "REMOVED", true,
                        "Device \"" + device.getName() + "\" (" + device.getUniqueId() + ") deleted", actor));
                devices.delete(device);
            }
        });
    }

    // ------------------------------------------------------------------ bulk CSV

    static final List<String> CSV_COLUMNS = List.of("name", "identifier", "type", "manufacturer", "model",
            "protocol", "sim_number", "vehicle_registration", "installation_date", "description");

    /**
     * Registers devices from CSV. Columns (header row required, any order): name, identifier, type
     * (tracker, android, iphone), manufacturer, model, protocol, sim_number, vehicle_registration,
     * installation_date (YYYY-MM-DD), description. All rows are validated first; with {@code validateOnly}
     * nothing is saved. Each row is registered idempotently, so uploading the same file twice is safe.
     */
    public BulkResult bulkRegister(String csv, boolean validateOnly, String actor) {
        List<List<String>> rows = CsvReader.parse(csv);
        if (rows.isEmpty()) {
            throw new BadRequestException("The CSV file is empty");
        }
        Map<String, Integer> header = new HashMap<>();
        List<String> head = rows.get(0);
        for (int i = 0; i < head.size(); i++) {
            header.put(head.get(i).trim().toLowerCase(Locale.ROOT).replace(' ', '_'), i);
        }
        for (String required : List.of("name", "identifier", "type")) {
            if (!header.containsKey(required)) {
                throw new BadRequestException("The CSV header must include the columns name, identifier and type. "
                        + "Allowed columns: " + String.join(", ", CSV_COLUMNS));
            }
        }
        if (rows.size() - 1 > MAX_BULK_ROWS) {
            throw new BadRequestException("A CSV file can register at most " + MAX_BULK_ROWS + " devices");
        }
        Map<String, Long> vehicleIds = readTx.execute(s -> {
            Map<String, Long> m = new HashMap<>();
            vehicles.findAll().forEach(v -> m.put(v.getRegistrationNumber().toUpperCase(Locale.ROOT), v.getId()));
            return m;
        });
        // Vehicle id -> request key of the device linked to it ("" when unknown), so a re-uploaded row that
        // created the link itself is not reported as a conflict.
        Map<Long, String> linkedVehicles = readTx.execute(s -> {
            Map<Long, String> set = new HashMap<>();
            devices.findActiveForOrganization(org()).forEach(d -> {
                if (d.getVehicle() != null) {
                    set.put(d.getVehicle().getId(), d.getRequestKey() == null ? "" : d.getRequestKey());
                }
            });
            vehicles.findAll().forEach(v -> {
                if (v.getTraccarDeviceId() != null) {
                    set.putIfAbsent(v.getId(), "");
                }
            });
            return set;
        });
        List<BulkRow> results = new ArrayList<>();
        List<DeviceRequest> valid = new ArrayList<>();
        List<Integer> validRows = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();
        Set<Long> seenVehicles = new HashSet<>();
        for (int i = 1; i < rows.size(); i++) {
            List<String> row = rows.get(i);
            Function<String, String> col = name -> {
                Integer idx = header.get(name);
                return idx == null || idx >= row.size() ? null : Text.clean(row.get(idx));
            };
            String name = col.apply("name");
            String rawId = col.apply("identifier");
            try {
                if (name == null) {
                    throw new BadRequestException("Name is required");
                }
                if (name.length() > 100) {
                    throw new BadRequestException("Name must be at most 100 characters");
                }
                DeviceType type = parseType(col.apply("type"));
                String uniqueId = normalizeIdentifier(type, rawId);
                if (!seenIds.add(uniqueId.toLowerCase(Locale.ROOT))) {
                    throw new BadRequestException("Identifier " + uniqueId + " appears more than once in the file");
                }
                // A device created by an earlier upload of the same row is fine (reported as unchanged);
                // any other FleetPro device with this identifier is a conflict.
                String key = bulkKey(type, uniqueId);
                boolean taken = Boolean.TRUE.equals(readTx.execute(s -> devices
                        .findByOrganizationIdAndUniqueIdIgnoreCase(org(), uniqueId)
                        .filter(d -> !d.isArchived() && d.getRegistrationStatus() != RegistrationStatus.DISCOVERED)
                        .filter(d -> !key.equals(d.getRequestKey()))
                        .isPresent()));
                if (taken) {
                    throw new ConflictException("Identifier " + uniqueId + " is already registered in FleetPro");
                }
                String protocol = normalizeProtocol(type, col.apply("protocol"), col.apply("manufacturer"));
                String sim = normalizeSim(col.apply("sim_number"));
                Long vehicleId = null;
                String registration = Text.identifier(col.apply("vehicle_registration"));
                if (registration != null) {
                    vehicleId = vehicleIds.get(registration);
                    if (vehicleId == null) {
                        throw new BadRequestException("Vehicle " + registration + " does not exist");
                    }
                    String owner = linkedVehicles.get(vehicleId);
                    if ((owner != null && !owner.equals(key)) || !seenVehicles.add(vehicleId)) {
                        throw new ConflictException("Vehicle " + registration + " already has a GPS device");
                    }
                }
                LocalDate installed = null;
                String date = col.apply("installation_date");
                if (date != null) {
                    try {
                        installed = LocalDate.parse(date);
                    } catch (DateTimeParseException e) {
                        throw new BadRequestException("Installation date must be YYYY-MM-DD");
                    }
                }
                String description = col.apply("description");
                if (description != null && description.length() > 1000) {
                    throw new BadRequestException("Description must be at most 1000 characters");
                }
                String manufacturer = col.apply("manufacturer");
                String model = col.apply("model");
                if ((manufacturer != null && manufacturer.length() > 60) || (model != null && model.length() > 60)) {
                    throw new BadRequestException("Manufacturer and model must be at most 60 characters");
                }
                valid.add(new DeviceRequest(bulkKey(type, uniqueId), type, name, manufacturer, model, protocol,
                        uniqueId, sim, vehicleId, null, false, installed, description));
                validRows.add(i + 1);
                results.add(new BulkRow(i + 1, name, uniqueId, "VALID", null, null));
            } catch (BadRequestException | ConflictException e) {
                results.add(new BulkRow(i + 1, name, rawId, "ERROR", e.getMessage(), null));
            }
        }
        if (validateOnly) {
            return new BulkResult(true, rows.size() - 1, valid.size(), 0, results.size() - valid.size(), results);
        }
        int created = 0;
        int failed = results.size() - valid.size();
        Map<Integer, BulkRow> byRow = new HashMap<>();
        for (int i = 0; i < valid.size(); i++) {
            DeviceRequest request = valid.get(i);
            int rowNumber = validRows.get(i);
            BulkRow result;
            try {
                RegistrationResult r = register(request, actor);
                DeviceResponse d = r.device();
                if (d.registrationStatus() == RegistrationStatus.REGISTERED) {
                    created += r.created() ? 1 : 0;
                    result = new BulkRow(rowNumber, d.name(), d.uniqueId(), r.created() ? "REGISTERED" : "UNCHANGED",
                            r.created() ? null : "Already registered from an earlier upload", d.id());
                } else {
                    failed++;
                    result = new BulkRow(rowNumber, d.name(), d.uniqueId(), "SAVED_NOT_REGISTERED",
                            stripCode(d.registrationError()), d.id());
                }
            } catch (BadRequestException | ConflictException e) {
                failed++;
                result = new BulkRow(rowNumber, request.name(), request.uniqueId(), "ERROR", e.getMessage(), null);
            }
            byRow.put(rowNumber, result);
        }
        List<BulkRow> merged = results.stream().map(r -> byRow.getOrDefault(r.row(), r)).toList();
        tx.executeWithoutResult(s -> events.save(new GpsDeviceEvent(org(), null, "BULK_IMPORT", true,
                "CSV upload: " + valid.size() + " valid row(s), " + byRow.values().stream()
                        .filter(r -> r.status().equals("REGISTERED")).count() + " registered", actor)));
        return new BulkResult(false, rows.size() - 1, valid.size(), created, failed, merged);
    }

    private static String bulkKey(DeviceType type, String uniqueId) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((type + ":" + uniqueId.toLowerCase(Locale.ROOT)).getBytes(StandardCharsets.UTF_8));
            return "csv-" + HexFormat.of().formatHex(hash, 0, 24);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static DeviceType parseType(String value) {
        String v = value == null ? "" : value.trim().toLowerCase(Locale.ROOT).replace(" ", "");
        return switch (v) {
            case "tracker", "gpstracker", "physical", "physicalgpstracker", "hardware" -> DeviceType.TRACKER;
            case "android", "androidphone" -> DeviceType.ANDROID;
            case "iphone", "ios" -> DeviceType.IPHONE;
            default -> throw new BadRequestException("Type must be tracker, android or iphone");
        };
    }

    // ------------------------------------------------------------------ validation

    /**
     * Normalizes and validates an identifier for the device type. Trackers: the digits of the IMEI or serial
     * (5-20 digits; a 15-digit IMEI must pass its check digit). Phones: the Traccar Client "Device identifier"
     * (4-64 letters, digits, dot, dash or underscore).
     */
    public static String normalizeIdentifier(DeviceType type, String value) {
        String raw = Text.clean(value);
        if (raw == null) {
            throw new BadRequestException("Device identifier is required");
        }
        if (type == DeviceType.TRACKER) {
            String digits = raw.replaceAll("[\\s-]", "");
            if (!TRACKER_ID.matcher(digits).matches()) {
                throw new BadRequestException("A tracker identifier is the IMEI or serial number printed on the "
                        + "device: 5 to 20 digits, no letters");
            }
            if (digits.length() == 15 && !luhn(digits)) {
                throw new BadRequestException("This 15-digit number is not a valid IMEI (the last digit does not "
                        + "match). Check the number on the device label or box.");
            }
            return digits;
        }
        if (!PHONE_ID.matcher(raw).matches()) {
            throw new BadRequestException("Enter the Device identifier shown in the Traccar Client app: 4 to 64 "
                    + "letters or digits (dot, dash and underscore allowed), no spaces");
        }
        return raw;
    }

    static boolean luhn(String digits) {
        int sum = 0;
        for (int i = 0; i < digits.length(); i++) {
            int d = digits.charAt(digits.length() - 1 - i) - '0';
            if (i % 2 == 1) {
                d *= 2;
                if (d > 9) {
                    d -= 9;
                }
            }
            sum += d;
        }
        return sum % 10 == 0;
    }

    private String normalizeProtocol(DeviceType type, String protocol, String manufacturer) {
        if (type.isPhone()) {
            return "osmand"; // Traccar Client reports with the OsmAnd protocol
        }
        String p = Text.clean(protocol);
        if (p == null) {
            return catalog.manufacturerByName(manufacturer).map(DeviceCatalog.Manufacturer::protocol).orElse(null);
        }
        p = p.toLowerCase(Locale.ROOT);
        if (!catalog.isKnownProtocol(p)) {
            throw new BadRequestException("Unknown GPS protocol '" + p + "'. Choose one from the list.");
        }
        return p;
    }

    private static String normalizeSim(String value) {
        String sim = Text.clean(value);
        if (sim != null && !SIM.matcher(sim).matches()) {
            throw new BadRequestException("SIM mobile number may contain only digits, spaces, +, - and brackets");
        }
        return sim;
    }

    private static String requireText(String value, String label) {
        String v = Text.clean(value);
        if (v == null) {
            throw new BadRequestException(label + " is required");
        }
        return v;
    }

    private Vehicle resolveVehicle(DeviceRequest r) {
        if (r.vehicleId() != null) {
            return vehicleService.requireReference(r.vehicleId());
        }
        NewVehicle nv = r.newVehicle();
        if (nv == null) {
            return null;
        }
        long vehicleId = vehicleService.create(new VehicleRequest(nv.registrationNumber(), nv.name(),
                nv.vehicleType() == null ? VehicleType.TRUCK : nv.vehicleType(), null, null, null,
                nv.fuelType() == null ? FuelType.DIESEL : nv.fuelType(), null, null, null, null, null, null))
                .id();
        return vehicleService.require(vehicleId);
    }

    // ------------------------------------------------------------------ mapping

    /** Live GPS server data for responses, or the reason it is unavailable. */
    record Live(Map<Long, TraccarDevice> devices, Map<Long, TraccarPosition> positions, String problem,
            boolean available) {
        static Live none(String problem) {
            return new Live(Map.of(), Map.of(), problem, false);
        }
    }

    Live live() {
        if (!cache.isConfigured()) {
            return Live.none("The GPS server is not configured. An administrator can connect it in Settings → "
                    + "Traccar GPS.");
        }
        try {
            Snapshot s = cache.get();
            return new Live(s.devicesById(), s.positions(), null, true);
        } catch (TraccarException e) {
            return Live.none(explain(e) + " Showing the last known details.");
        }
    }

    DeviceResponse toResponse(GpsDevice d, Live live) {
        TraccarDevice remote = d.getTraccarDeviceId() == null ? null : live.devices().get(d.getTraccarDeviceId());
        TraccarPosition position = d.getTraccarDeviceId() == null ? null : live.positions().get(d.getTraccarDeviceId());
        String connection = remote != null ? lower(remote.status())
                : (live.available() ? null : lower(d.getConnectionStatus()));
        OffsetDateTime lastComm = remote != null && remote.lastUpdate() != null ? remote.lastUpdate()
                : d.getLastCommunication();
        boolean validFix = position != null && DeviceConnectionService.isValidFix(position);
        OffsetDateTime lastFix = validFix ? position.fixTime() : d.getLastFixTime();
        Double lat = validFix ? Double.valueOf(position.latitude()) : d.getLastLatitude();
        Double lon = validFix ? Double.valueOf(position.longitude()) : d.getLastLongitude();
        Double accuracy = validFix ? positiveOrNull(position.accuracy()) : d.getLastAccuracy();
        boolean stale = lastFix != null && lastFix.plus(gps.staleAfter()).isBefore(now());
        DeviceState state = state(d, connection, lastComm, live.available() && remote == null);
        return new DeviceResponse(d.getId(), d.getName(), d.getUniqueId(), d.getDeviceType(), d.getManufacturer(),
                d.getModel(), d.getProtocol(), d.getSimNumber(), d.getInstallationDate(), d.getDescription(),
                d.getTraccarDeviceId(), d.getRegistrationStatus(), stripCode(d.getRegistrationError()),
                code(d.getRegistrationError()), d.getRegisteredAt(), VehicleRef.of(d.getVehicle()), state, connection,
                lastComm, lastFix, lat, lon, accuracy, stale, d.getLastSyncedAt(), d.getSyncError(), d.getCreatedAt(),
                remote != null);
    }

    private static DeviceState state(GpsDevice d, String connection, OffsetDateTime lastComm, boolean goneFromServer) {
        return switch (d.getRegistrationStatus()) {
            case DISCOVERED -> DeviceState.DISCOVERED;
            case PENDING -> DeviceState.PENDING;
            case MISSING -> DeviceState.MISSING;
            case REGISTERED -> {
                if (goneFromServer) {
                    yield DeviceState.MISSING;
                }
                if ("online".equals(connection)) {
                    yield DeviceState.CONNECTED;
                }
                yield lastComm == null ? DeviceState.AWAITING_DATA : DeviceState.OFFLINE;
            }
        };
    }

    static Summary summarize(List<DeviceResponse> all) {
        int total = 0, connected = 0, offline = 0, pending = 0, unassigned = 0, discovered = 0, missing = 0;
        for (DeviceResponse d : all) {
            if (d.state() == DeviceState.DISCOVERED) {
                discovered++;
                continue;
            }
            total++;
            switch (d.state()) {
                case CONNECTED -> connected++;
                case OFFLINE -> offline++;
                case PENDING, AWAITING_DATA -> pending++;
                case MISSING -> missing++;
                default -> { }
            }
            if (d.vehicle() == null) {
                unassigned++;
            }
        }
        return new Summary(total, connected, offline, pending, unassigned, discovered, missing);
    }

    private static boolean matches(DeviceResponse d, String q) {
        return contains(d.name(), q) || contains(d.uniqueId(), q) || contains(d.manufacturer(), q)
                || contains(d.model(), q) || contains(d.simNumber(), q)
                || (d.vehicle() != null && (contains(d.vehicle().registrationNumber(), q)
                        || contains(d.vehicle().name(), q)));
    }

    private static boolean contains(String value, String q) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(q);
    }

    private static boolean matchesState(DeviceResponse d, String state) {
        if (state == null || state.isBlank()) {
            return true;
        }
        return switch (state.trim().toUpperCase(Locale.ROOT)) {
            case "CONNECTED" -> d.state() == DeviceState.CONNECTED;
            case "OFFLINE" -> d.state() == DeviceState.OFFLINE;
            case "PENDING" -> d.state() == DeviceState.PENDING || d.state() == DeviceState.AWAITING_DATA;
            case "UNASSIGNED" -> d.vehicle() == null && d.state() != DeviceState.DISCOVERED;
            case "DISCOVERED" -> d.state() == DeviceState.DISCOVERED;
            case "MISSING" -> d.state() == DeviceState.MISSING;
            case "MANAGED" -> d.state() != DeviceState.DISCOVERED;
            default -> throw new BadRequestException(
                    "Status filter must be connected, offline, pending, unassigned, discovered or missing");
        };
    }

    static final Map<String, Comparator<DeviceResponse>> SORTS = Map.of(
            "name", Comparator.comparing(DeviceResponse::name, String.CASE_INSENSITIVE_ORDER),
            "uniqueId", Comparator.comparing(DeviceResponse::uniqueId, nullsLast(String.CASE_INSENSITIVE_ORDER)),
            "type", Comparator.comparing(d -> d.deviceType() == null ? "" : d.deviceType().name()),
            "manufacturer", Comparator.comparing(DeviceResponse::manufacturer, nullsLast(String.CASE_INSENSITIVE_ORDER)),
            "model", Comparator.comparing(DeviceResponse::model, nullsLast(String.CASE_INSENSITIVE_ORDER)),
            "vehicle", Comparator.comparing(d -> d.vehicle() == null ? null : d.vehicle().registrationNumber(),
                    nullsLast(String.CASE_INSENSITIVE_ORDER)),
            "status", Comparator.comparing(d -> d.state().ordinal()),
            "lastCommunication", Comparator.comparing(DeviceResponse::lastCommunication,
                    Comparator.nullsFirst(Comparator.<OffsetDateTime>naturalOrder())),
            "lastFix", Comparator.comparing(DeviceResponse::lastFixTime,
                    Comparator.nullsFirst(Comparator.<OffsetDateTime>naturalOrder())));

    private static <T> Comparator<T> nullsLast(Comparator<T> c) {
        return Comparator.nullsLast(c);
    }

    private static Comparator<DeviceResponse> comparator(String sort) {
        if (sort == null || sort.isBlank()) {
            return SORTS.get("name");
        }
        String[] parts = sort.trim().split(",", 2);
        Comparator<DeviceResponse> c = SORTS.get(parts[0].trim());
        if (c == null) {
            throw new BadRequestException("Cannot sort by '" + parts[0].trim() + "'. Allowed: "
                    + String.join(", ", new java.util.TreeSet<>(SORTS.keySet())));
        }
        if (parts.length > 1) {
            String dir = parts[1].trim().toLowerCase(Locale.ROOT);
            if (dir.equals("desc")) {
                c = c.reversed();
            } else if (!dir.equals("asc")) {
                throw new BadRequestException("Sort direction must be asc or desc");
            }
        }
        return c.thenComparing(DeviceResponse::id);
    }

    // ------------------------------------------------------------------ helpers

    /** Text shown to users for a GPS server failure: what happened and what to do. */
    public static String explain(TraccarException e) {
        if (e instanceof TraccarException.PermissionDenied) {
            return "The GPS server account used by FleetPro can read devices but is not allowed to create, change "
                    + "or delete them. An administrator must give that account device management rights on the GPS "
                    + "server (not read-only, device editing allowed, device limit not reached), or enter an account "
                    + "that has them in Settings → Traccar GPS.";
        }
        if (e instanceof TraccarException.AuthenticationFailed) {
            return "The GPS server rejected FleetPro's sign-in. An administrator must check the email and password "
                    + "in Settings → Traccar GPS.";
        }
        if (e instanceof TraccarException.DuplicateIdentifier) {
            return "This identifier is already registered on the GPS server under another account. Check the "
                    + "identifier; if the device is yours, ask the GPS server administrator to move it to "
                    + "FleetPro's account.";
        }
        if (e instanceof TraccarException.Timeout) {
            return "The GPS server did not answer in time. Try again in a minute.";
        }
        if (e instanceof TraccarException.Unavailable) {
            return "The GPS server cannot be reached. Try again later; if it continues, an administrator should "
                    + "check the server address in Settings → Traccar GPS.";
        }
        if (e instanceof TraccarException.NotConfigured) {
            return "The GPS server is not configured. An administrator can connect it in Settings → Traccar GPS.";
        }
        if (e instanceof TraccarException.InvalidRequest) {
            return "The GPS server rejected the device details. Check the name and identifier and try again.";
        }
        if (e instanceof TraccarException.DeviceNotFound) {
            return "The device no longer exists on the GPS server. Choose Retry registration to create it again.";
        }
        return e.getMessage() + ".";
    }

    public static String problemCode(TraccarException e) {
        if (e instanceof TraccarException.PermissionDenied) {
            return "TRACCAR_PERMISSION";
        }
        if (e instanceof TraccarException.AuthenticationFailed) {
            return "TRACCAR_AUTH";
        }
        if (e instanceof TraccarException.DuplicateIdentifier) {
            return "DUPLICATE";
        }
        if (e instanceof TraccarException.Timeout || e instanceof TraccarException.Unavailable) {
            return "TRACCAR_UNAVAILABLE";
        }
        if (e instanceof TraccarException.NotConfigured) {
            return "GPS_NOT_CONFIGURED";
        }
        if (e instanceof TraccarException.InvalidRequest) {
            return "INVALID";
        }
        return "TRACCAR_ERROR";
    }

    static String code(String error) {
        if (error == null || !error.startsWith("[")) {
            return null;
        }
        int end = error.indexOf(']');
        return end > 1 ? error.substring(1, end) : null;
    }

    static String stripCode(String error) {
        if (error == null || !error.startsWith("[")) {
            return error;
        }
        int end = error.indexOf(']');
        return end > 0 ? error.substring(end + 1).trim() : error;
    }

    private static String modelLabel(GpsDevice d) {
        if (d.getDeviceType() != null && d.getDeviceType().isPhone()) {
            String phone = d.getDeviceType() == DeviceType.IPHONE ? "iPhone" : "Android";
            return d.getModel() == null ? phone : d.getModel();
        }
        String m = String.join(" ", java.util.stream.Stream.of(d.getManufacturer(), d.getModel())
                .filter(Objects::nonNull).toList());
        return m.isBlank() ? "" : (m.length() > 120 ? m.substring(0, 120) : m);
    }

    private static String category(GpsDevice d) {
        return d.getDeviceType() != null && d.getDeviceType().isPhone() ? "person" : "truck";
    }

    private static String label(DeviceType type) {
        return switch (type) {
            case TRACKER -> "GPS tracker";
            case ANDROID -> "Android phone";
            case IPHONE -> "iPhone";
        };
    }

    private static String lower(String s) {
        return s == null ? null : s.toLowerCase(Locale.ROOT);
    }

    private static Double positiveOrNull(Double v) {
        return v == null || v <= 0 || !Double.isFinite(v) ? null : v;
    }

    GpsDevice require(long id) {
        return devices.findById(id)
                .filter(d -> d.getOrganizationId() == org() && !d.isArchived())
                .orElseThrow(() -> new NotFoundException("GPS device", id));
    }

    private long org() {
        return organization.currentOrganizationId();
    }

    private static OffsetDateTime now() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }

    private static boolean currentUserHas(com.fleetpro.auth.Permission p) {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> p.authority().equals(a.getAuthority()));
    }
}
