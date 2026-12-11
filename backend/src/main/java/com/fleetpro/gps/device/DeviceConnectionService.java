package com.fleetpro.gps.device;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.fleetpro.config.GpsProperties;
import com.fleetpro.gps.GpsService;
import com.fleetpro.gps.TraccarSnapshotCache;
import com.fleetpro.traccar.TraccarClient;
import com.fleetpro.traccar.TraccarException;
import com.fleetpro.traccar.dto.TraccarDevice;
import com.fleetpro.traccar.dto.TraccarPosition;

/**
 * Checks whether a device is really sending GPS data, step by step, and explains what to fix when it is
 * not. "Connected" is only reported once the GPS server holds a valid position from the device.
 */
@Service
public class DeviceConnectionService {

    /** After this long without any data from a registered device, the checklist is shown as a warning. */
    static final Duration EXPECT_DATA_WITHIN = Duration.ofMinutes(5);

    public enum StageState { DONE, ACTIVE, PENDING, ERROR }

    public record Stage(String key, String label, StageState state, String detail) {
    }

    public record Issue(String code, String severity, String title, List<String> steps) {
    }

    public record PositionView(double latitude, double longitude, Double accuracy, OffsetDateTime fixTime,
            Double speedKmh, String address) {
    }

    public record ConnectionCheck(long deviceId, boolean connected, String connection,
            OffsetDateTime lastCommunication, PositionView firstPosition, PositionView latestPosition,
            boolean positionStale, List<Stage> stages, List<Issue> issues, OffsetDateTime checkedAt) {
    }

    private final GpsDeviceService devices;
    private final GpsDeviceRepository repository;
    private final GpsDeviceEventRepository events;
    private final TraccarClient traccar;
    private final GpsServerConfigService server;
    private final GpsProperties gps;
    private final TransactionTemplate tx;
    private final TraccarSnapshotCache cache;

    public DeviceConnectionService(GpsDeviceService devices, GpsDeviceRepository repository,
            GpsDeviceEventRepository events, TraccarClient traccar, GpsServerConfigService server, GpsProperties gps,
            PlatformTransactionManager transactions, TraccarSnapshotCache cache) {
        this.devices = devices;
        this.repository = repository;
        this.events = events;
        this.traccar = traccar;
        this.server = server;
        this.gps = gps;
        this.tx = new TransactionTemplate(transactions);
        this.cache = cache;
    }

    /** True for a position that can be shown on a map: flagged valid by the device, with real coordinates. */
    public static boolean isValidFix(TraccarPosition p) {
        return p != null && Boolean.TRUE.equals(p.valid()) && p.fixTime() != null
                && Double.isFinite(p.latitude()) && Double.isFinite(p.longitude())
                && Math.abs(p.latitude()) <= 90 && Math.abs(p.longitude()) <= 180
                && !(p.latitude() == 0.0 && p.longitude() == 0.0);
    }

    public ConnectionCheck check(long id, String actor) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        GpsDevice d = tx.execute(s -> devices.require(id));
        boolean phone = d.getDeviceType() != null && d.getDeviceType().isPhone();
        List<Stage> stages = new ArrayList<>();
        List<Issue> issues = new ArrayList<>();

        if (d.getRegistrationStatus() != RegistrationStatus.REGISTERED || d.getTraccarDeviceId() == null) {
            String code = GpsDeviceService.code(d.getRegistrationError());
            String message = GpsDeviceService.stripCode(d.getRegistrationError());
            stages.add(new Stage("registered", "Device registered", StageState.ERROR,
                    message != null ? message : "The device is not registered on the GPS server yet."));
            addPending(stages, phone);
            issues.add(registrationIssue(code, message));
            return new ConnectionCheck(id, false, null, null, null, null, false, stages, issues, now);
        }

        Optional<TraccarDevice> remote;
        TraccarPosition position = null;
        try {
            remote = traccar.getDevice(d.getTraccarDeviceId());
            if (remote.isPresent()) {
                position = traccar.getLatestPosition(d.getTraccarDeviceId()).orElse(null);
            }
        } catch (TraccarException e) {
            stages.add(new Stage("registered", "Device registered", StageState.DONE, null));
            stages.add(new Stage("configured", "Configuration pending", StageState.PENDING, null));
            stages.add(new Stage("communication", "Waiting for device communication", StageState.ERROR,
                    "Cannot check right now: " + GpsDeviceService.explain(e)));
            stages.add(new Stage("fix", "Waiting for valid GPS location", StageState.PENDING, null));
            stages.add(new Stage("connected", "GPS connected successfully", StageState.PENDING, null));
            issues.add(serverIssue(e));
            return new ConnectionCheck(id, false, null, d.getLastCommunication(), firstView(d), null, false, stages,
                    issues, now);
        }
        if (remote.isEmpty()) {
            stages.add(new Stage("registered", "Device registered", StageState.ERROR,
                    "The device is no longer on the GPS server."));
            addPending(stages, phone);
            issues.add(new Issue("DEVICE_MISSING", "error", "Device not found on the GPS server", List.of(
                    "The device was deleted on the GPS server, or FleetPro's GPS server account no longer has access "
                            + "to it.",
                    "Choose Sync devices to refresh. To register it again, remove it from FleetPro and connect it "
                            + "again, or ask the GPS server administrator to restore access.")));
            return new ConnectionCheck(id, false, null, d.getLastCommunication(), firstView(d), null, false, stages,
                    issues, now);
        }

        TraccarDevice device = remote.get();
        String connection = device.status() == null ? "unknown" : device.status().toLowerCase(Locale.ROOT);
        OffsetDateTime lastComm = device.lastUpdate();
        boolean communicated = lastComm != null;
        boolean online = "online".equals(connection);
        boolean validFix = isValidFix(position);
        boolean stale = validFix && position.fixTime().plus(gps.staleAfter()).isBefore(now);
        persist(id, connection, lastComm, validFix ? position : null, actor);
        GpsDevice updated = tx.execute(s -> devices.require(id));

        stages.add(new Stage("registered", "Device registered", StageState.DONE,
                "Registered on the GPS server" + (updated.getRegisteredAt() == null ? ""
                        : " " + ago(updated.getRegisteredAt(), now))));
        stages.add(new Stage("configured", communicated ? "Device configured" : "Configuration pending",
                communicated ? StageState.DONE : StageState.ACTIVE, communicated ? null : phone
                        ? "Enter the identifier and server URL in Traccar Client and start tracking."
                        : "Set the server address, port and APN in the tracker."));
        stages.add(new Stage("communication", communicated ? "Device communicating" : "Waiting for device communication",
                communicated ? (online ? StageState.DONE : StageState.ERROR) : StageState.ACTIVE,
                communicated ? (online ? "Last data " + ago(lastComm, now) : "Device is offline. Last data "
                        + ago(lastComm, now)) : "No data received from this device yet."));
        stages.add(new Stage("fix", validFix ? "Valid GPS location received" : "Waiting for valid GPS location",
                validFix ? StageState.DONE : communicated ? StageState.ACTIVE : StageState.PENDING,
                validFix ? "Position from " + ago(position.fixTime(), now)
                        : communicated ? "The device is communicating but has not reported a valid GPS position."
                                : null));
        boolean connected = validFix && communicated;
        stages.add(new Stage("connected", "GPS connected successfully", connected ? StageState.DONE : StageState.PENDING,
                connected ? (online ? "The vehicle now appears on Live Tracking." : "Connected before; currently "
                        + "offline, showing the last known position.") : null));

        if (!communicated) {
            boolean overdue = updated.getRegisteredAt() != null
                    && updated.getRegisteredAt().plus(EXPECT_DATA_WITHIN).isBefore(now);
            issues.add(noCommunicationIssue(updated, phone, overdue));
        } else if (!online) {
            issues.add(offlineIssue(phone, lastComm, now));
        }
        if (communicated && !validFix) {
            issues.add(position != null && !Boolean.TRUE.equals(position.valid())
                    ? noFixIssue(phone, true) : noFixIssue(phone, false));
        }
        if (stale && online) {
            issues.add(new Issue("STALE_POSITION", "warning", "GPS location is out of date", List.of(
                    "The device is connected but its last valid position is from " + ago(position.fixTime(), now) + ".",
                    phone ? "Open Traccar Client, check that tracking is running and location permission is still "
                            + "set to Always / Allow all the time."
                            : "The tracker may have lost GPS signal (covered antenna, parked indoors or underground).",
                    "Some devices send fewer updates while parked; the position refreshes when the vehicle moves.")));
        }
        PositionView latest = validFix ? view(position) : null;
        return new ConnectionCheck(id, connected, connection, lastComm, firstView(updated), latest, stale, stages,
                issues, now);
    }

    private void persist(long id, String connection, OffsetDateTime lastComm, TraccarPosition fix, String actor) {
        boolean changed = Boolean.TRUE.equals(tx.execute(s -> {
            GpsDevice d = devices.require(id);
            boolean connectionChanged = !Objects.equals(d.getConnectionStatus(), connection);
            d.setConnectionStatus(connection);
            if (lastComm != null) {
                d.setLastCommunication(lastComm);
            }
            if (fix != null) {
                applyFix(d, fix);
                if (d.getFirstFixTime() == null) {
                    connectionChanged = true;
                    d.setFirstFixTime(fix.fixTime());
                    d.setFirstLatitude(fix.latitude());
                    d.setFirstLongitude(fix.longitude());
                    events.save(new GpsDeviceEvent(d.getOrganizationId(), id, "FIRST_FIX", true,
                            "First valid GPS location received", actor));
                }
            }
            repository.flush();
            return connectionChanged;
        }));
        if (changed) {
            // The device list, details page and live map read a short-lived snapshot of the GPS server. When this
            // check sees a newer state (e.g. the device just came online), drop the snapshot so they show it too.
            cache.invalidate();
        }
    }

    static void applyFix(GpsDevice d, TraccarPosition fix) {
        d.setLastFixTime(fix.fixTime());
        d.setLastLatitude(fix.latitude());
        d.setLastLongitude(fix.longitude());
        d.setLastAccuracy(fix.accuracy() == null || fix.accuracy() <= 0 ? null : fix.accuracy());
    }

    private static PositionView view(TraccarPosition p) {
        return new PositionView(p.latitude(), p.longitude(),
                p.accuracy() == null || p.accuracy() <= 0 ? null : p.accuracy(), p.fixTime(),
                GpsService.knotsToKmh(p.speed()), p.address());
    }

    private static PositionView firstView(GpsDevice d) {
        if (d.getFirstFixTime() == null || d.getFirstLatitude() == null || d.getFirstLongitude() == null) {
            return null;
        }
        return new PositionView(d.getFirstLatitude(), d.getFirstLongitude(), null, d.getFirstFixTime(), null, null);
    }

    private static void addPending(List<Stage> stages, boolean phone) {
        stages.add(new Stage("configured", "Configuration pending", StageState.PENDING, null));
        stages.add(new Stage("communication", "Waiting for device communication", StageState.PENDING, null));
        stages.add(new Stage("fix", "Waiting for valid GPS location", StageState.PENDING, null));
        stages.add(new Stage("connected", "GPS connected successfully", StageState.PENDING, null));
    }

    private Issue noCommunicationIssue(GpsDevice d, boolean phone, boolean overdue) {
        var info = server.info();
        String severity = overdue ? "warning" : "info";
        String title = overdue ? "No data received from the device yet" : "Waiting for the device to connect";
        if (phone) {
            return new Issue("NO_COMMUNICATION", severity, title, List.of(
                    "Incorrect device identifier: in Traccar Client, Device identifier must be exactly "
                            + d.getUniqueId() + " (same letters and digits, no spaces).",
                    "Incorrect server URL: Server URL must be " + (info.clientUrl() == null
                            ? "the device data address your administrator configured"
                            : info.clientUrl()) + ". This is not the FleetPro website address.",
                    "Tracking off: turn on Continuous tracking (or tap Start service) in Traccar Client.",
                    "Location permission: allow location Always (iPhone) or Allow all the time (Android), with "
                            + "precise location on.",
                    "Internet connection unavailable: check the phone has mobile data or Wi-Fi, and that data is "
                            + "allowed for Traccar Client.",
                    "Android only: turn off battery optimization for Traccar Client so it keeps running."));
        }
        Integer port = server.portFor(d.getProtocol());
        List<String> steps = new ArrayList<>();
        steps.add("Incorrect device identifier: the tracker must report identifier " + d.getUniqueId()
                + " (normally the IMEI on its label). Correct it with Edit device if it differs.");
        steps.add("Incorrect server address: the tracker must send to " + (info.deviceHost() == null
                ? "the device server your administrator configured" : info.deviceHost()) + ".");
        steps.add(d.getProtocol() == null
                ? "Unknown protocol: choose the tracker's protocol with Edit device; the port depends on it."
                : "Incorrect port or protocol: the " + d.getProtocol() + " protocol uses port " + port
                        + ". A tracker sending to another port is not recognized.");
        steps.add("Internet connection unavailable: check the SIM has an active data plan, credit and no PIN lock, "
                + "and that the APN of your mobile operator is set in the tracker.");
        steps.add("Power: check the tracker is powered (vehicle ignition or battery) and its status lights are on.");
        return new Issue("NO_COMMUNICATION", severity, title, steps);
    }

    private static Issue offlineIssue(boolean phone, OffsetDateTime lastComm, OffsetDateTime now) {
        return new Issue("OFFLINE", "warning", "Device is offline", phone ? List.of(
                "Last data was received " + ago(lastComm, now) + ".",
                "Internet connection unavailable: check the phone has mobile data or Wi-Fi.",
                "Check Traccar Client is still running and tracking is on; phones may stop apps to save battery.",
                "The last known position stays on the map until new data arrives.") : List.of(
                "Last data was received " + ago(lastComm, now) + ".",
                "Internet connection unavailable: the SIM may be out of data or credit, or the vehicle is outside "
                        + "mobile coverage.",
                "Power: the tracker may be switched off or disconnected from the vehicle battery.",
                "The last known position stays on the map until new data arrives."));
    }

    private static Issue noFixIssue(boolean phone, boolean invalidReported) {
        return new Issue("NO_GPS_FIX", "warning", invalidReported ? "GPS signal unavailable (invalid position reported)"
                : "No valid GPS location yet", phone ? List.of(
                "The phone is sending data, but without a valid GPS location.",
                "Move outdoors or near a window with a clear view of the sky for a few minutes.",
                "Check that precise location is allowed for Traccar Client and Location accuracy is set to High.")
                : List.of(
                "The tracker is communicating, but without a valid GPS location.",
                "GPS signal unavailable: move the vehicle outdoors with a clear view of the sky; a first fix can "
                        + "take a few minutes.",
                "Check the GPS antenna is connected and not covered by metal (for example, placed under the "
                        + "dashboard facing up)."));
    }

    static Issue registrationIssue(String code, String message) {
        if (code == null) {
            return new Issue("NOT_REGISTERED", "error", "Device not registered on the GPS server",
                    List.of(message == null ? "Choose Retry registration." : message));
        }
        return switch (code) {
            case "TRACCAR_PERMISSION" -> new Issue(code, "error", "GPS server account cannot manage devices", List.of(
                    message,
                    "Until then, devices can be saved in FleetPro and registered later with Retry registration."));
            case "TRACCAR_AUTH" -> new Issue(code, "error", "GPS server sign-in failed", List.of(message));
            case "TRACCAR_UNAVAILABLE" -> new Issue(code, "error", "GPS server unavailable", List.of(message,
                    "Choose Retry registration when the server is back."));
            case "GPS_NOT_CONFIGURED" -> new Issue(code, "error", "GPS server not configured", List.of(message));
            case "DUPLICATE" -> new Issue(code, "error", "Identifier already in use", List.of(message,
                    "Check the identifier on the device label. If it was mistyped, correct it with Edit device and "
                            + "choose Retry registration."));
            default -> new Issue(code, "error", "Registration failed", List.of(message,
                    "Check the device details with Edit device, then choose Retry registration."));
        };
    }

    static Issue serverIssue(TraccarException e) {
        String code = GpsDeviceService.problemCode(e);
        String title = switch (code) {
            case "TRACCAR_AUTH" -> "GPS server sign-in failed";
            case "TRACCAR_PERMISSION" -> "GPS server account cannot read this device";
            case "TRACCAR_UNAVAILABLE" -> "GPS server unavailable";
            case "GPS_NOT_CONFIGURED" -> "GPS server not configured";
            default -> "GPS server error";
        };
        return new Issue(code, "error", title, List.of(GpsDeviceService.explain(e)));
    }

    static String ago(OffsetDateTime time, OffsetDateTime now) {
        Duration d = Duration.between(time, now);
        if (d.isNegative() || d.toSeconds() < 60) {
            return "just now";
        }
        if (d.toMinutes() < 60) {
            return d.toMinutes() + " min ago";
        }
        if (d.toHours() < 48) {
            return d.toHours() + " h ago";
        }
        return d.toDays() + " days ago";
    }
}
