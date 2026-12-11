# FleetPro GPS guide

FleetPro shows live positions, route history, geofence events and GPS alerts using a **Traccar** GPS server.
Trackers and phones send their data to Traccar; FleetPro reads it through Traccar's REST API. Each company
connects its own Traccar account, and the Traccar password never reaches the browser.

FleetPro does not include or host a Traccar server. Use your own Traccar server, or a Traccar service you
subscribe to. Traccar's public demo server is fine for a trial but is not meant for production fleets.

---

## 1. Connect the GPS server (once per company, Organization Admin)

1. **Settings → GPS server**: enter the Traccar URL (for example `https://gps.example.com`), the account
   e-mail and the password, then **Test connection** and **Save**.
   - The password is stored encrypted (AES-256-GCM, needs `FLEETPRO_ENCRYPTION_KEY` on the server) and is never
     shown again. Changing the URL requires entering the password again, so a saved password cannot be sent to
     a different server.
   - For security, URLs that point at private or internal addresses (localhost, 10.x, 192.168.x, cloud
     metadata addresses, …) are refused. A platform operator who runs Traccar on the same private network can
     allow them with `FLEETPRO_TRACCAR_ALLOW_PRIVATE_HOSTS=true`.
2. **Device connection** (same tab): the host name trackers send data to (defaults to the Traccar URL's host),
   the server URL for the Traccar Client phone app (default `http://<device host>:5055`) and port overrides if
   your Traccar server does not use its default ports.
3. **Check device permissions**: confirms the Traccar account may create and edit devices.

### Traccar account requirements

- *Readonly* and *Device Readonly* cleared on the Traccar user; the server not in read-only mode.
- *Device Limit* `-1` (unlimited) or high enough for the fleet (in Traccar `0` means no devices).
- An administrator account works; for production a dedicated non-administrator account with the rights above
  is recommended.

---

## 2. Connect a device (3 steps)

**GPS & Telematics → GPS Devices → Connect device** (Organization Admin, Fleet Manager or GPS Operator).

| Step | What happens |
|------|--------------|
| **1. Choose device** | Hardware GPS tracker, Android phone or iPhone (phones use the free *Traccar Client* app). |
| **2. Connect & assign** | Name, identifier (IMEI for trackers: 15 digits with a valid check digit), manufacturer/model (selects the protocol and port), SIM number, and the vehicle: existing, new (Fleet Manager and Admin only) or link later. FleetPro registers the device in Traccar and then shows the exact **server host, port, protocol and identifier** to enter in the device or app, with copy buttons and, for phones, the app-store links. |
| **3. Verify** | FleetPro checks Traccar until the device is online **and** has sent a valid, recent position (not 0,0, not flagged invalid, not older than `GPS_STALE_AFTER`, default 30 minutes). Success is shown only then. You can close the wizard and check later on the device page. |

Registration is safe to retry: the same request never creates a second device, and a device Traccar already has
with the same identifier is adopted. If Traccar refuses (read-only account, device limit, server down), the device
is saved as **Not registered** with the reason and can be registered later with **Retry**.

**Ports and protocols** come from Traccar's documented default port list or your overrides. FleetPro does
**not** generate SMS commands for trackers; use the manufacturer's manual or configuration tool to set the
server host and port shown in step 2.

### Other ways to add devices

- **Bulk import (CSV)**: columns `name`, `identifier`, `type` (`tracker`, `android`, `iphone`) and optional
  `manufacturer`, `model`, `protocol`, `sim_number`, `vehicle_registration`, `installation_date`, `description`.
  Download the template from the import dialog; *Check file* validates without saving.
- **Import from Traccar**: devices that exist in Traccar but not in FleetPro appear as **Found on server** after
  a sync; import them one by one or all at once.

Plan limits apply: when the company's plan allows N GPS devices, the next registration or import is refused
with a clear message.

---

## 3. Device statuses

| Status | Meaning |
|--------|---------|
| Connected | Registered and Traccar reports the device online. |
| Offline | Registered, has reported before, Traccar reports it offline. |
| Awaiting data | Registered but no data received yet. |
| Not registered | Saved in FleetPro, not yet in Traccar (reason shown; **Retry**). |
| Found on server | In Traccar but not yet in FleetPro (**Import**). |
| Missing on server | Registered earlier but deleted from Traccar. |

Synchronisation runs every `GPS_SYNC_INTERVAL` (default 2 minutes) and with **Sync now**.

---

## 4. Live tracking

- Vehicle status: **Moving** (Traccar motion, or speed ≥ 5 km/h), **Idling** (ignition reported on, not
  moving), **Parked**, **Offline**, **Unknown** (no position yet), **No GPS** (no device linked).
- Connection (online/offline) and the age of the last GPS fix are shown separately; an old fix is marked
  *stale*.
- Ignition, battery, fuel level and other sensor values are shown only when the device actually reports them.
- The map and list refresh every 15 seconds. Map tiles come from OpenStreetMap.

## 5. Route history

Choose a vehicle and a period of up to 7 days (`FLEETPRO_HISTORY_MAX_DAYS`): FleetPro draws the route from the
positions stored in Traccar, with playback, stops, top speed and ignition where reported, and exports CSV. Very
long routes are thinned to at most 3,000 points on the map (`FLEETPRO_HISTORY_MAX_MAP_POINTS`); the CSV contains
every position.

## 6. Geofences

Circles or polygons (warehouse, customer site, parking, restricted area, other), applied to all vehicles or to
chosen ones. FleetPro evaluates entries and exits itself from the positions it reads (Traccar's own geofences
are not used), every `FLEETPRO_ALERTS_INTERVAL` (default 30 seconds). A geofence event is therefore detected at
the next evaluation after the position arrives.

## 7. Alerts

Configure them in **Alerts → Rules**: on/off, threshold and, for most types, per-vehicle overrides.

| Alert | Based on |
|-------|----------|
| Overspeed | Reported speed above the threshold (default 80 km/h). |
| Geofence entry / exit | Position inside / outside a geofence. |
| Device offline | No communication for the set time (default 30 min). |
| Movement outside working hours | Movement above 5 km/h outside the configured hours. |
| Idling | Ignition on and not moving for the set time (needs an ignition input). |
| Long stop | Stopped longer than the set time. |
| Ignition on / off | Ignition changes (needs an ignition input). |
| Low device battery | Battery level the device reports below the threshold. |
| Low fuel level | Fuel level **from a fuel sensor** the device reports, in the sensor's units. |
| Maintenance due / document expiring | FleetPro records, not GPS. |

FleetPro does **not** detect fuel theft from GPS position alone. A fuel-level alert needs a fuel sensor
connected to the tracker and reported through Traccar.

Alerts appear in the bell menu and on the Alerts page. They are e-mailed to opted-in users only when the server
has e-mail configured (`SPRING_MAIL_*` and `FLEETPRO_ALERT_MAIL_FROM`), at most `FLEETPRO_ALERT_MAIL_PER_HOUR`
(default 60) per hour. Alerts older than `FLEETPRO_ALERTS_RETENTION_DAYS` (default 365) are deleted.

---

## 8. Troubleshooting

The device page re-checks the connection every 30 seconds and lists the most likely cause. Check, in order:

1. The identifier is exactly as on the device label or in the app.
2. Server host and port (and protocol for trackers) match step 2 of the wizard.
3. The SIM has a data plan and the correct APN; the tracker has power and its GPS antenna sees the sky.
4. For phones: tracking is started in the app, location permission is *Always*, battery optimisation is off.
5. The GPS server is reachable from FleetPro (**Settings → GPS server → Test connection**).

## 9. What has and has not been tested

- Automated tests and benchmarks use a **simulated Traccar server**. FleetPro has **not** yet been tested with
  real trackers or a real Traccar server. Use the [real-device checklist](real-device-checklist.md) before
  relying on it in production.
- See the [performance report](performance.md) for measured fleet sizes.
