# FleetPro user and administrator guide

FleetPro is a web application for running a commercial vehicle fleet: GPS tracking, vehicles, drivers, trips,
fuel, expenses, maintenance, documents, profitability and reports. Each company (organization) sees only its
own data.

Open the address your administrator gave you and sign in with your username and password.

---

## 1. Finding your way around

| Area | What is there |
|------|---------------|
| **Sidebar** | Pages grouped as *Overview*, *GPS & Telematics*, *Fleet Operations*, *Finance*, *Analytics* and *Administration*. You only see the pages your role allows. On a phone, open it with the ☰ button. |
| **Header** | Page title and breadcrumbs, **Search** (Ctrl K / ⌘ K, or press `/`), GPS connection status, notifications (bell), light/dark theme, and your user menu (account, appearance, sign out). |
| **Banner** | A notice at the top when something needs attention, for example a subscription that is about to end, or when a platform administrator is working inside another company. |

**Search** finds pages, vehicles (registration number, name), drivers (name, phone, licence), GPS devices
(name, identifier), trips and geofences. Use the arrow keys and Enter to open a result.

**Themes**: the moon/sun button switches between light and dark. *Settings → Appearance* also offers
*System* (follows your device) and is saved per browser.

---

## 2. Roles

| Role | Can do |
|------|--------|
| **Platform Super Admin** | Everything, in every company: create companies, subscription plans, switch into a company to help it. |
| **Organization Admin** | Everything inside their own company, including users, company profile, GPS server, subscription view and audit log. |
| **Fleet Manager** | Fleet records, finance records, GPS devices, live tracking, geofences, alerts and reports. No user or company settings. |
| **Accountant** | Fuel, expenses and profitability (create and edit); reads fleet records, GPS pages and reports. |
| **GPS Operator** | GPS devices, live tracking, route history, geofences and alerts; reads fleet records and reports. **No money**: costs, revenue and profit are hidden. |
| **Viewer** | Reads everything their company has; changes nothing. |

The exact permissions of each role are listed in *Settings → Roles & permissions*. A page or button you do not
have permission for is not shown; if you open its address directly you are returned to the dashboard.

---

## 3. Dashboard

Real figures from your own records and GPS server; nothing on it is invented. Cards are clickable and open the
matching page with the right filter, for example *Offline* opens Live Tracking showing offline vehicles.

- **Fleet status**: total vehicles, moving, parked, offline (from GPS), and vehicles without a GPS device.
- **Watch list**: idling vehicles, vehicles without GPS, open alerts, documents expiring within 30 days.
- **Trips, drivers, maintenance**: ongoing and planned trips, active drivers, services due.
- **Money** (roles with finance access only): operating cost this month and trends.
- **Getting started** checklist for new companies: company profile, GPS server, first vehicle, first device,
  first driver, optional team members and geofence. It disappears when complete or dismissed.

---

## 4. GPS & Telematics

| Page | Use it to |
|------|-----------|
| **Live Tracking** | See every vehicle on the map and in a list: moving, idling, parked, offline, unknown, no GPS. The *connection* (online/offline) and the *age of the last GPS fix* are shown separately; an old fix is labelled stale. Refreshes every 15 seconds. |
| **GPS Devices** | Add, connect, link and troubleshoot trackers and phones. See the [GPS guide](gps-guide.md). |
| **Route History** | Choose a vehicle and a period (up to 7 days per request): the route on the map, playback, stops, speed and ignition from stored GPS positions. Export as CSV. |
| **Geofences** | Draw circles or polygons for warehouses, customer sites, parking or restricted areas, and choose which vehicles they apply to. Entry and exit create alerts. |
| **Alerts** | Open and past alerts, and the *Rules* tab to switch each alert type on or off, set thresholds and per-vehicle overrides. |

**Alert types**: overspeed, geofence entry and exit, device offline, movement outside working hours, idling,
long stop, ignition on/off, low device battery, low fuel level (only from a fuel sensor the device reports),
maintenance due and document expiring. Alerts appear in the bell menu; they are emailed only when the server
operator has configured email (see [deployment](deployment.md)).

FleetPro never invents positions, sensor values or addresses. A value the device does not report is shown as
“—” or not shown at all.

---

## 5. Fleet Operations

| Page | Main actions |
|------|--------------|
| **Vehicles** | Add, edit, archive and restore vehicles; registration, insurance and permit details; link a GPS device; assign a driver. Click a vehicle for its detail page (live position, trips, costs, documents, history). |
| **Drivers** | Driver records, licence number, class and expiry (warnings before expiry), contact and emergency contact, assignment history. |
| **Trips** | Plan, start and complete trips: source, destination, customer, cargo, odometer, distance, revenue and trip costs. |
| **Maintenance** | Scheduled and completed services, parts and labour cost, workshop, downtime; upcoming and overdue services by date or km. |
| **Documents** | RC, insurance, fitness, PUC, permits, road tax and driver licences with files (PDF or image, up to 5 MB) and expiry reminders. *Renew* keeps the previous version in the history. |

Lists can be searched, filtered, sorted and paged. Deleting a vehicle or driver that has history is refused;
archive it or mark it inactive instead.

---

## 6. Finance

| Page | Use it to |
|------|-----------|
| **Fuel** | Record fill-ups; mileage (km/L) is calculated from the previous full fill-up. |
| **Expenses** | Tolls, repairs, insurance, permits, salaries and other costs by category and vehicle. |
| **Trip Profitability** | Revenue, costs and profit per trip and per vehicle, from trips, fuel, expenses and maintenance. |

---

## 7. Reports

*Analytics → Reports* has these reports. Each has a period (presets or dates), filters where they make sense
(vehicle, status), paging, **Export CSV** and **Print**.

| Report | Shows |
|--------|-------|
| Vehicle utilization | Trips, distance, active days, utilization %, fuel and costs per vehicle; revenue against cost. |
| Trips | Trip history with status, distance and revenue. |
| Fuel & expenses | Fuel litres and cost, average mileage, expenses by category, maintenance cost, cost per month. |
| Alerts | Alerts in the period by type and severity, with start and end time. |
| Geofence events | Entries and exits per vehicle and geofence. |
| GPS device availability | Each device's connection, last communication and last fix; devices silent for more than 24 h. |
| Vehicle status | Every vehicle's status, driver, GPS device and last GPS contact. |
| Driver activity | Trips, completed trips, distance (and revenue, with finance access) per driver. |
| Maintenance | Services in the period with workshop, odometer, downtime (and cost, with finance access). |
| Document expiry | Expired documents and those expiring in the chosen window. |

Route history (with CSV) is on the *Route History* page and profit per trip on *Trip Profitability*.
CSV files open in Excel; cells that look like formulas are made safe automatically.

---

## 8. Administration (Settings)

| Tab | Who | What |
|-----|-----|------|
| Company | Admin | Company name, GSTIN, contacts, address. **Export company data** downloads a ZIP with one CSV per record type (no passwords, tokens or uploaded file contents). |
| General | Admin | Currency, demo mode, company display name. |
| GPS server | Admin | Traccar server URL and account, connection test, device connection details. |
| Users | Admin | Invite users (they choose their own password through a one-time link), change role, disable, delete, create a password-reset link. |
| Roles & permissions | Admin | What each role can do. |
| Subscription | Admin | Your plan, status, renewal date and usage against plan limits. |
| Audit log | Admin | Who changed what and when, with filters and details. |
| Organizations, Plans | Platform Super Admin | Create companies (with an invited first administrator), suspend or reactivate them, assign plans; create and edit subscription plans. |
| Appearance | Everyone | Light, dark or system theme. |
| My account | Everyone | Change your own password. |

**Inviting a user**: *Users → Invite user*, enter username, name, e-mail and role. Leave the password empty to
send an invitation; FleetPro shows a one-time link valid for 7 days (and emails it if email is configured).
The person opens the link and chooses a password of at least 10 characters.

**Forgotten password**: *Forgot password?* on the sign-in page sends a reset link (valid 1 hour) to the
account's e-mail address when email is configured. Otherwise an administrator creates a reset link
(valid 24 hours) in *Users*.

**Plan limits**: when a company reaches its plan's vehicle, user or GPS-device limit, adding another is refused
with a clear message. Existing data is never removed.

**Platform administrators working inside a company**: the header's company switcher opens another company;
a banner shows whose data you are changing, and every change is audited.
