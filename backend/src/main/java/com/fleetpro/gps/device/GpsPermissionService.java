package com.fleetpro.gps.device;

import java.time.Duration;
import java.time.Instant;

import org.springframework.stereotype.Service;

import com.fleetpro.traccar.TraccarClient;
import com.fleetpro.traccar.TraccarException;
import com.fleetpro.traccar.dto.TraccarServerInfo;
import com.fleetpro.traccar.dto.TraccarUser;

/**
 * Finds out whether FleetPro's GPS server account may register devices, using the same rules as the
 * Traccar server (administrator, or not read-only, device editing allowed and device limit not reached).
 * Nothing is changed on the server: FleetPro never grants itself extra permissions.
 */
@Service
public class GpsPermissionService {

    static final Duration TTL = Duration.ofMinutes(5);

    /** {@code canManageDevices} is null when it could not be determined. */
    public record Capability(boolean configured, Boolean canManageDevices, boolean administrator, String message,
            Instant checkedAt) {
    }

    private final TraccarClient traccar;
    /** Last capability check per organization. */
    private final java.util.Map<Long, Capability> cached = new java.util.concurrent.ConcurrentHashMap<>();

    public GpsPermissionService(TraccarClient traccar) {
        this.traccar = traccar;
    }

    public Capability capability() {
        Capability c = cached.get(com.fleetpro.tenant.TenantContext.current());
        if (c != null && c.checkedAt().plus(TTL).isAfter(Instant.now())) {
            return c;
        }
        return check();
    }

    public void invalidate() {
        long org = com.fleetpro.tenant.TenantContext.current();
        if (org > 0) {
            cached.remove(org);
        } else {
            cached.clear();
        }
    }

    public synchronized Capability check() {
        Capability result;
        if (!traccar.isConfigured()) {
            result = new Capability(false, false, false, "The GPS server is not configured. An administrator can "
                    + "connect it in Settings → Traccar GPS.", Instant.now());
        } else {
            try {
                TraccarUser user = traccar.getSessionUser();
                TraccarServerInfo server = traccar.getServerInfo();
                result = evaluate(user, server);
            } catch (TraccarException.AuthenticationFailed e) {
                result = new Capability(true, false, false, GpsDeviceService.explain(e), Instant.now());
            } catch (TraccarException e) {
                // Older servers or proxies may not answer /api/session for Basic authentication: registration is
                // still attempted and a permission failure is then reported precisely.
                result = new Capability(true, null, false, "Could not check the GPS server account's permissions ("
                        + e.getMessage() + "). Registration will be attempted and any problem reported.",
                        Instant.now());
            }
        }
        long org = com.fleetpro.tenant.TenantContext.current();
        if (org > 0) {
            cached.put(org, result);
        }
        return result;
    }

    static Capability evaluate(TraccarUser user, TraccarServerInfo server) {
        if (user.isAdministrator()) {
            return new Capability(true, true, true, "The GPS server account is an administrator and can register "
                    + "devices. For production, a dedicated non-administrator account with device rights is "
                    + "recommended.", Instant.now());
        }
        String reason = null;
        if (server != null && Boolean.TRUE.equals(server.readonly())) {
            reason = "the GPS server is in read-only mode";
        } else if (Boolean.TRUE.equals(user.readonly())) {
            reason = "the account is read-only";
        } else if (server != null && Boolean.TRUE.equals(server.deviceReadonly())) {
            reason = "device editing is disabled on the GPS server";
        } else if (Boolean.TRUE.equals(user.deviceReadonly())) {
            reason = "device editing is disabled for the account";
        } else if (user.deviceLimit() != null && user.deviceLimit() == 0) {
            reason = "the account's device limit is 0";
        }
        if (reason != null) {
            return new Capability(true, false, false, "FleetPro can read GPS data but cannot register devices: "
                    + reason + ". In the GPS server's user settings, an administrator must clear Readonly and Device "
                    + "Readonly and set Device Limit to -1 (unlimited) or enough for the fleet, or enter an account "
                    + "that has these rights in Settings → Traccar GPS.", Instant.now());
        }
        String limit = user.deviceLimit() != null && user.deviceLimit() > 0
                ? " The account may own at most " + user.deviceLimit() + " devices." : "";
        return new Capability(true, true, false, "The GPS server account can register devices." + limit,
                Instant.now());
    }
}
