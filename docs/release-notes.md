# FleetPro release notes: production release (December 2026)

This release turns FleetPro from a single-company tool into a multi-company (SaaS) fleet platform. It upgrades
the database from schema V2 to V6; take a backup first (see [deployment](deployment.md)).

## New

**Multi-company and administration**
- Companies (organizations) with fully separated data; platform super admin can create, suspend and switch
  into companies, with a banner and audit trail.
- Six roles: Platform Super Admin, Organization Admin, Fleet Manager, Accountant, GPS Operator, Viewer. Pages
  and buttons follow the role; money is hidden from roles without finance access.
- User invitations and password-reset links (one-time, time-limited; e-mailed when e-mail is configured).
- Subscription plans with your own prices and vehicle/user/GPS-device limits (no built-in pricing, no payment
  gateway); company subscription status, trial and paid-until dates; usage meters.
- Audit log with filters and change details.
- Company profile (GSTIN, contacts) and company data export (ZIP of CSV files).
- Getting-started checklist for new companies.
- Global search (Ctrl K / ⌘ K) across pages, vehicles, drivers, trips, GPS devices and geofences.

**GPS & telematics**
- Three-step device onboarding (choose device → connect & assign → verify with a real, recent fix).
- Route history with playback, stops, speed and ignition; CSV export.
- Geofences (circle and polygon) with entry/exit events.
- Alerts: overspeed, geofence, offline, movement outside working hours, idling, long stop, ignition, low
  battery, low fuel (sensor), maintenance due, document expiry; per-vehicle rules; in-app notifications and
  optional e-mail.
- Live map: idling status, stale-fix labels, filters.

**Fleet and finance**
- Vehicle registration, insurance, ownership and purchase details; archive/restore; vehicle detail page.
- Driver emergency contacts, salary, assignment history; driver detail page.
- Trip customer, planned distance, load, trip costs, advance and amount received.
- Maintenance parts, labour, invoice, downtime and service intervals.
- Documents (RC, insurance, fitness, PUC, permits, road tax, licences) with files, versions and expiry reminders.
- Trip profitability per trip and per vehicle.

**Reports**
- New: alerts, geofence events, GPS device availability, vehicle status, driver activity, maintenance and
  document expiry, alongside utilization, trips and fuel & expenses. Paging, CSV export and print for all.

**Dashboard**
- Clickable cards from real data: fleet status, idling, without GPS, open alerts, documents expiring.

**Operations and security**
- `/api/health/ready` readiness check (database).
- Daily retention clean-up (alerts, device events, expired tokens; audit log optional).
- Permissions-Policy and Cross-Origin-Opener-Policy headers; GPS-server URL guard against internal addresses,
  re-checked on load.

## Changed

- Settings is organised in tabs: Company, General, GPS server, Users, Roles & permissions, Subscription,
  Audit log, Organizations, Plans, Appearance, My account.
- The first administrator becomes the Platform Super Admin.
- `FLEETPRO_TIME_ZONE` and `FLEETPRO_TIMEZONE` are now equivalent.
- `TRACCAR_*` environment variables apply only to the first company; other companies connect their own GPS
  server in Settings.

## Fixed

- Device status could stay stale after verification.
- A GPS Operator could create a vehicle through the device wizard (now refused).

## Known limitations

- Not yet tested with real GPS trackers or a real Traccar server (simulated server only). See the
  [real-device checklist](real-device-checklist.md).
- Performance measured with up to 1,000 simulated vehicles in one company on one CPU core; see the
  [performance report](performance.md). Not measured on Render itself, or with many companies polling
  different GPS servers at once.
- Geofences are evaluated by FleetPro, not by Traccar; events are detected at the next evaluation (default
  every 30 seconds).
- No payment gateway: subscription payments are recorded manually.
- E-mail needs an SMTP account you provide.
- Live positions refresh by polling every 15 seconds (no push).
