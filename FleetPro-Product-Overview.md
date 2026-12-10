# FleetPro – Product Overview

This document explains what FleetPro is, what it does, how it is built and how GPS tracking works.
It is meant as background for someone (or an AI assistant) who needs to understand the product.

---

## 1. What FleetPro is

FleetPro is a web application for managing a fleet of about **80 trucks**. It covers vehicles,
drivers, trips, fuel, expenses, maintenance, reports and **live GPS tracking**.

- **One application**: a Spring Boot service (Java 21) that serves both the REST API and the web app.
- **Database**: PostgreSQL (schema managed by Flyway migrations).
- **GPS data**: comes from a **Traccar** server (open-source GPS tracking server). FleetPro talks to
  Traccar's REST API from the backend only; the browser never sees Traccar credentials.
- **Hosting**: Render (Docker web service, free 512 MB instance) with a Render PostgreSQL database.
- **Code**: GitHub repository; changes go through pull requests.

Tools used:
- Traccar: GPS
- GitHub: Code
- Render: Hosting + Database

---

## 2. Features (pages in the web app)

| Area | What it does |
|------|--------------|
| **Dashboard** | Totals for moving / idling / parked / offline vehicles, drivers, trips, services due, monthly costs, live mini-map, trends and alerts (refresh every 15 s) |
| **Live Tracking** | Map with marker clustering and a vehicle list: driver, GPS device, speed, status (moving, idling, parked, offline, no GPS), last GPS fix age and connection shown separately; search and status filters; refresh every 15 s |
| **GPS Devices** | Register and manage GPS trackers and phones; summary cards; search, filters, sorting, paging; link/unlink vehicles; sync with Traccar; bulk CSV import |
| **Connect device wizard** | Five steps to connect a new device and verify it really sends GPS data (details in section 4) |
| **Device details** | Status, hardware, linked vehicle and link history, reported sensor values, setup instructions, troubleshooting, event history |
| **Vehicles** | Add / edit / view / delete; assign a driver; connect, select, replace or unlink a GPS device |
| **Drivers** | Licence number, class and expiry (expired / expiring-soon warnings), contact details, status, vehicle assignment |
| **Trips** | Source, destination, times, odometer, calculated distance, cargo, revenue, status workflow |
| **Fuel** | Litres, cost, price per litre, odometer; mileage (km/L) calculated from the previous full fill-up |
| **Expenses** | By category: toll, repair, insurance, permit, etc. |
| **Maintenance** | Service history, scheduled services, upcoming / overdue by date or kilometres, costs |
| **Reports** | Utilization, trips, fuel and expenses per vehicle for any date range; CSV export |
| **Settings** | Traccar connection (password stored encrypted, connection test), device connection (host, ports, phone-app URL, permission check), currency, company name, brand colour, light/dark theme, users and roles, own password |

### User roles

| Role | Can |
|------|-----|
| Viewer | See all data, live tracking and reports |
| Manager | Viewer + create, edit and delete fleet records and GPS devices |
| Admin | Manager + settings, Traccar connection and user administration |

---

## 3. Architecture

```
Browser ──HTTPS (session cookie + CSRF token)──▶ FleetPro (Spring Boot on Render)
                                                  ├─ web app (plain HTML/CSS/JS modules, Leaflet maps)
                                                  ├─ auth, users, roles
                                                  ├─ fleet: vehicles, drivers, trips, fuel, expenses, maintenance
                                                  ├─ gps: live snapshot (vehicles + Traccar positions, 10 s cache)
                                                  ├─ gps/device: device registry, wizard, Traccar registration, sync
                                                  ├─ reports, analytics, settings
                                                  │
                                                  ├──▶ PostgreSQL
                                                  └──HTTPS──▶ Traccar REST API (devices, positions, permissions)

GPS tracker / phone ──(GPS protocol, e.g. port 5055 or 5023)──▶ Traccar server
```

Key points:
- The browser only talks to FleetPro. No CORS, no Traccar credentials in the frontend.
- GPS devices send their data **to Traccar**, not to FleetPro. FleetPro reads it from Traccar.
- Strict security: BCrypt passwords, session cookies (HttpOnly, SameSite), CSRF protection,
  login lockout after repeated failures, strict Content-Security-Policy, Traccar password encrypted
  with AES-256-GCM.

---

## 4. How GPS tracking works

### One-time setup (admin)
1. **Settings → Traccar GPS**: enter the Traccar URL, account email and password → Test connection → Save.
2. **Settings → Device connection**: the host trackers send data to, the phone-app server URL
   (default `http://<host>:5055`), port overrides if needed → **Check device permissions**.

### Connecting a device (wizard)
1. **Type**: hardware GPS tracker, Android phone or iPhone (phones use the free *Traccar Client* app).
2. **Details**: name, identifier (IMEI for trackers, validated), manufacturer/model (selects the
   protocol), SIM number, vehicle (existing, new or none).
3. **Register**: FleetPro creates the device in Traccar automatically. Safe to retry (no duplicates).
   If Traccar refuses (for example a read-only account), the device is saved as *not registered*
   with the reason and a **Retry** button.
4. **Configure**: shows exact values to enter on the device or phone app: server host, port,
   protocol and identifier, with copy buttons. Ports come from Traccar's documented defaults.
   FleetPro does not guess SMS commands; the tracker's manual is used for those.
5. **Verify**: FleetPro waits until the device is online **and** has sent a valid, recent position
   (not 0,0, not invalid, not stale). Only then is success shown.

Devices can also be imported from Traccar (shown as "found on server") or added in bulk from a CSV file.

### Device statuses
| Status | Meaning |
|--------|---------|
| Connected | Registered and online in Traccar |
| Offline | Registered, has reported before, currently offline |
| Awaiting data | Registered but no data received yet |
| Not registered | Saved in FleetPro, not yet in Traccar (Retry available) |
| Found on server | Exists in Traccar but not yet in FleetPro (Import available) |
| Missing on server | Was registered but no longer exists in Traccar |

### Synchronisation
Every 2 minutes (and on "Sync now") FleetPro reads Traccar's device list, updates statuses,
finds new devices, marks deleted ones as missing and completes registrations whose response was lost.

### Required Traccar permissions
The Traccar account FleetPro uses must have *Readonly* and *Device Readonly* turned off and
*Device Limit* set to -1 (unlimited) or high enough. An administrator account also works.

---

## 5. Configuration (environment variables on Render)

| Variable | Purpose |
|----------|---------|
| `DATABASE_URL` | PostgreSQL connection (Render internal database URL) |
| `FLEETPRO_API_USERNAME` / `FLEETPRO_API_PASSWORD` | First admin account, created on first start |
| `FLEETPRO_ENCRYPTION_KEY` | Key used to encrypt the saved Traccar password |
| `FLEETPRO_TIME_ZONE` | Business time zone (default Asia/Kolkata) |
| `TRACCAR_URL`, `TRACCAR_EMAIL`, `TRACCAR_PASSWORD` | Optional fallback; normally set in Settings |
| `GPS_DEVICE_HOST`, `GPS_CLIENT_URL`, `GPS_PROTOCOL_PORTS` | Where devices send data; optional, also in Settings |
| `GPS_AUTO_SYNC`, `GPS_SYNC_INTERVAL`, `GPS_STALE_AFTER` | Sync on/off (default on), interval (2m), stale fix age (30m) |

Secrets are only set in Render, never in the code repository.

---

## 6. Testing and quality

- 123 automated backend tests, all passing. GPS tests run against a **simulated** Traccar server.
- Browser tests (Playwright) of the GPS pages in light and dark themes: 30/30 steps passed with no errors.
- Simulated performance with 85 devices: API responses under 15 ms, live map renders 80 vehicles in
  under 70 ms, about 410 MB memory with a 512 MB limit.

---

## 7. Limitations and roadmap

Current limitations:
- Tested only with a simulated Traccar server; real trackers should be verified after deployment.
- Load-tested only up to about 85 devices.
- Single organization (the data model is ready for multiple organizations later).
- No SMS or device commands.
- Positions are refreshed every 15 seconds (no real-time push).

Possible next steps:
- Real-time updates via Traccar WebSocket.
- Geofences and alerts (overspeed, long idling).
- Document uploads (insurance, permits) with expiry reminders.
