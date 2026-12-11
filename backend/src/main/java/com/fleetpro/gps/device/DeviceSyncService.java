package com.fleetpro.gps.device;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.fleetpro.config.GpsProperties;
import com.fleetpro.organization.OrganizationRepository;
import com.fleetpro.tenant.TenantContext;
import com.fleetpro.gps.TraccarSnapshotCache;
import com.fleetpro.gps.TraccarSnapshotCache.Snapshot;
import com.fleetpro.traccar.TraccarException;
import com.fleetpro.traccar.dto.TraccarDevice;
import com.fleetpro.traccar.dto.TraccarPosition;

/**
 * Keeps FleetPro's device records in step with the GPS server: connection status, last communication and
 * last position; finds devices added on the server (offered for import, still shown on Live Tracking) and
 * devices removed there (marked missing, vehicle links kept). Runs in the background and on demand.
 */
@Service
public class DeviceSyncService {

    private static final Logger log = LoggerFactory.getLogger(DeviceSyncService.class);

    public record SyncResult(boolean success, String message, int checked, int updated, int discovered, int missing,
            int recovered, OffsetDateTime at) {
    }

    private final GpsDeviceRepository devices;
    private final GpsDeviceEventRepository events;
    private final DeviceLinker linker;
    private final TraccarSnapshotCache cache;
    private final OrganizationContext organization;
    private final GpsProperties gps;
    private final TransactionTemplate tx;
    private final OrganizationRepository organizations;
    /** One synchronization at a time per organization. */
    private final Map<Long, AtomicBoolean> running = new java.util.concurrent.ConcurrentHashMap<>();
    /** Last background failure per organization, so the same failure is logged once and not every cycle. */
    private final Map<Long, String> lastBackgroundProblem = new java.util.concurrent.ConcurrentHashMap<>();

    public DeviceSyncService(GpsDeviceRepository devices, GpsDeviceEventRepository events, DeviceLinker linker,
            TraccarSnapshotCache cache, OrganizationContext organization, GpsProperties gps,
            PlatformTransactionManager transactions, OrganizationRepository organizations) {
        this.organizations = organizations;
        this.devices = devices;
        this.events = events;
        this.linker = linker;
        this.cache = cache;
        this.organization = organization;
        this.gps = gps;
        this.tx = new TransactionTemplate(transactions);
    }

    /** Background synchronization. Skipped when the GPS server is not configured or a sync is running. */
    @Scheduled(initialDelayString = "${fleetpro.gps.sync-initial-delay:PT45S}",
            fixedDelayString = "${fleetpro.gps.sync-interval:PT2M}")
    public void scheduled() {
        if (!gps.autoSync()) {
            return;
        }
        // Each active organization is synchronized with its own GPS server, inside its own tenant context.
        for (var o : organizations.findByStatusOrderByIdAsc(com.fleetpro.organization.Organization.ACTIVE)) {
            long org = o.getId();
            try {
                TenantContext.runAs(org, () -> {
                    if (!cache.isConfigured()) {
                        return;
                    }
                    SyncResult result = sync("system", false);
                    // Log and record only changes of state, not the same failure every two minutes.
                    String problem = result.success() ? null : result.message();
                    if (problem != null && !problem.equals(lastBackgroundProblem.get(org))) {
                        log.warn("Background GPS device synchronization failed for organization {}: {}", org,
                                problem);
                    }
                    if (problem == null) {
                        lastBackgroundProblem.remove(org);
                    } else {
                        lastBackgroundProblem.put(org, problem);
                    }
                });
            } catch (RuntimeException e) {
                log.warn("Background GPS device synchronization error for organization {}: {}", org,
                        e.getClass().getSimpleName());
            }
        }
    }

    /** Synchronizes now. {@code manual} forces a fresh fetch and always records the result. */
    public SyncResult sync(String actor, boolean manual) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        if (!cache.isConfigured()) {
            return record(new SyncResult(false, "The GPS server is not configured. An administrator can connect it "
                    + "in Settings → Traccar GPS.", 0, 0, 0, 0, 0, now), actor, manual);
        }
        AtomicBoolean flag = running.computeIfAbsent(org(), k -> new AtomicBoolean());
        if (!flag.compareAndSet(false, true)) {
            return new SyncResult(false, "A synchronization is already running. Try again in a moment.", 0, 0, 0, 0,
                    0, now);
        }
        try {
            Snapshot snapshot;
            try {
                snapshot = manual ? cache.refresh() : cache.get();
            } catch (TraccarException e) {
                String message = GpsDeviceService.explain(e);
                tx.executeWithoutResult(s -> devices.findActiveForOrganization(org()).forEach(d -> {
                    if (d.getTraccarDeviceId() != null) {
                        d.setSyncError(message.length() > 500 ? message.substring(0, 500) : message);
                    }
                }));
                return record(new SyncResult(false, message, 0, 0, 0, 0, 0, now), actor,
                        manual || !message.equals(lastBackgroundProblem.get(org())));
            }
            SyncResult result = tx.execute(s -> apply(snapshot, actor, now));
            return record(result, actor, manual || result.discovered() > 0 || result.missing() > 0
                    || result.recovered() > 0);
        } finally {
            flag.set(false);
        }
    }

    private SyncResult apply(Snapshot snapshot, String actor, OffsetDateTime now) {
        Map<Long, TraccarDevice> remote = snapshot.devicesById();
        Map<String, TraccarDevice> remoteByUniqueId = new HashMap<>();
        snapshot.devices().forEach(d -> {
            if (d.uniqueId() != null) {
                remoteByUniqueId.put(d.uniqueId().toLowerCase(java.util.Locale.ROOT), d);
            }
        });
        List<GpsDevice> all = devices.findAllForOrganization(org());
        Set<Long> mapped = new HashSet<>();
        Set<String> knownIds = new HashSet<>();
        all.forEach(d -> {
            if (d.getTraccarDeviceId() != null) {
                mapped.add(d.getTraccarDeviceId());
            }
            if (d.getUniqueId() != null) {
                knownIds.add(d.getUniqueId().toLowerCase(java.util.Locale.ROOT));
            }
        });
        int updated = 0;
        int missing = 0;
        int recovered = 0;
        for (GpsDevice d : all) {
            if (d.isArchived()) {
                continue;
            }
            if (d.getTraccarDeviceId() == null) {
                // Recover a partial registration: created on the server, but FleetPro did not save the id.
                TraccarDevice match = d.getUniqueId() == null ? null
                        : remoteByUniqueId.get(d.getUniqueId().toLowerCase(java.util.Locale.ROOT));
                if (match != null && !mapped.contains(match.id())) {
                    d.setTraccarDeviceId(match.id());
                    d.setRegistrationStatus(RegistrationStatus.REGISTERED);
                    d.setRegisteredAt(d.getRegisteredAt() == null ? now : d.getRegisteredAt());
                    d.setRegistrationError(null);
                    mapped.add(match.id());
                    devices.flush();
                    linker.syncVehicleColumn(d);
                    events.save(new GpsDeviceEvent(org(), d.getId(), "REGISTERED", true,
                            "Found on the GPS server during synchronization (server id " + match.id() + ")", actor));
                    recovered++;
                    update(d, match, snapshot.positions().get(match.id()), now);
                }
                continue;
            }
            TraccarDevice r = remote.get(d.getTraccarDeviceId());
            if (r == null) {
                if (d.getRegistrationStatus() == RegistrationStatus.REGISTERED) {
                    d.setRegistrationStatus(RegistrationStatus.MISSING);
                    d.setConnectionStatus(null);
                    events.save(new GpsDeviceEvent(org(), d.getId(), "MISSING", false,
                            "Not found on the GPS server: deleted there, or FleetPro's account lost access. "
                                    + "Vehicle link kept.", actor));
                    missing++;
                } else if (d.getRegistrationStatus() == RegistrationStatus.DISCOVERED) {
                    events.save(new GpsDeviceEvent(org(), null, "DISCOVERED_REMOVED", true,
                            "Device \"" + d.getName() + "\" is no longer on the GPS server", actor));
                    devices.delete(d);
                    continue;
                }
                d.setLastSyncedAt(now);
                d.setSyncError(null);
                continue;
            }
            if (d.getRegistrationStatus() == RegistrationStatus.MISSING) {
                d.setRegistrationStatus(RegistrationStatus.REGISTERED);
                events.save(new GpsDeviceEvent(org(), d.getId(), "RESTORED", true,
                        "Available on the GPS server again", actor));
                recovered++;
            }
            if (d.getUniqueId() == null && r.uniqueId() != null
                    && !knownIds.contains(r.uniqueId().toLowerCase(java.util.Locale.ROOT))) {
                // Records created by the upgrade from vehicle-only links get their identifier here.
                d.setUniqueId(r.uniqueId());
                knownIds.add(r.uniqueId().toLowerCase(java.util.Locale.ROOT));
                if (d.getModel() == null) {
                    d.setModel(r.model());
                }
                if (d.getSimNumber() == null) {
                    d.setSimNumber(r.phone());
                }
                if (d.getVehicle() != null && d.getName().equals(d.getVehicle().getRegistrationNumber())
                        && r.name() != null) {
                    d.setName(r.name());
                }
            }
            if (update(d, r, snapshot.positions().get(r.id()), now)) {
                updated++;
            }
        }
        int discovered = 0;
        for (TraccarDevice r : snapshot.devices()) {
            if (mapped.contains(r.id())) {
                continue;
            }
            if (r.uniqueId() != null && knownIds.contains(r.uniqueId().toLowerCase(java.util.Locale.ROOT))) {
                continue; // an archived FleetPro device with the same identifier; not offered again
            }
            GpsDevice d = new GpsDevice();
            d.setName(r.name() == null || r.name().isBlank() ? "Device " + r.id() : truncate(r.name(), 100));
            d.setUniqueId(r.uniqueId() == null ? null : truncate(r.uniqueId(), 64));
            d.setModel(r.model() == null ? null : truncate(r.model(), 60));
            d.setSimNumber(r.phone() == null ? null : truncate(r.phone(), 30));
            d.setTraccarDeviceId(r.id());
            d.setRegistrationStatus(RegistrationStatus.DISCOVERED);
            d.setCreatedBy("sync");
            update(d, r, snapshot.positions().get(r.id()), now);
            devices.save(d);
            mapped.add(r.id());
            discovered++;
        }
        devices.flush();
        String message = "Checked " + snapshot.devices().size() + " device(s) on the GPS server"
                + (discovered > 0 ? "; " + discovered + " new device(s) found" : "")
                + (missing > 0 ? "; " + missing + " missing" : "")
                + (recovered > 0 ? "; " + recovered + " recovered" : "") + ".";
        return new SyncResult(true, message, snapshot.devices().size(), updated, discovered, missing, recovered, now);
    }

    /** Copies live state onto the record. Returns true if anything changed. */
    private static boolean update(GpsDevice d, TraccarDevice r, TraccarPosition p, OffsetDateTime now) {
        boolean changed = false;
        String status = r.status() == null ? "unknown" : r.status().toLowerCase(java.util.Locale.ROOT);
        if (!status.equals(d.getConnectionStatus())) {
            d.setConnectionStatus(status);
            changed = true;
        }
        if (r.lastUpdate() != null && !r.lastUpdate().equals(d.getLastCommunication())) {
            d.setLastCommunication(r.lastUpdate());
            changed = true;
        }
        if (DeviceConnectionService.isValidFix(p) && !p.fixTime().equals(d.getLastFixTime())) {
            DeviceConnectionService.applyFix(d, p);
            if (d.getFirstFixTime() == null) {
                d.setFirstFixTime(p.fixTime());
                d.setFirstLatitude(p.latitude());
                d.setFirstLongitude(p.longitude());
            }
            changed = true;
        }
        d.setLastSyncedAt(now);
        d.setSyncError(null);
        return changed;
    }

    private SyncResult record(SyncResult result, String actor, boolean save) {
        if (save) {
            tx.executeWithoutResult(s -> events.save(new GpsDeviceEvent(org(), null, "SYNC", result.success(),
                    result.message(), actor)));
        }
        return result;
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private long org() {
        return organization.currentOrganizationId();
    }
}
