# FleetPro

FleetPro is a fleet management application for a fleet of about **80 trucks**, designed to grow.
It is one Spring Boot service (Java 21, PostgreSQL) that serves both the REST API and the web app:

| Feature | Where |
|---------|-------|
| Dashboard: total / moving / parked / offline counts, drivers, trips, services due, monthly costs, live mini-map (auto-refresh 15 s) | `#/dashboard` |
| Live tracking: Leaflet map + list with name, driver, speed, status, address and last update (refresh 15 s) | `#/live` |
| Vehicles: add / edit / view / delete, link a Traccar GPS device, assign a driver, search and filters | `#/vehicles` |
| Drivers: licence (number, class, expiry with expired / expiring-soon warnings), phone, email, address, status, vehicle assignment | `#/drivers` |
| Trips: source, destination, times, odometer, distance (calculated), cargo, revenue, status workflow | `#/trips` |
| Fuel: litres, cost, price/L, odometer, **mileage (km/L) calculated from the previous full fill-up** | `#/fuel` |
| Expenses by category (toll, repair, insurance, permit, …) | `#/expenses` |
| Maintenance: service history, scheduled services, **upcoming / overdue by date or km**, costs | `#/maintenance` |
| Reports: utilization, trips, fuel & expenses per vehicle, any date range, **CSV export** | `#/reports` |
| Settings: Traccar connection (encrypted, with connection test), currency, demo mode, users, own password | `#/settings` |

The original visual design (`index.html` dashboard look: dark sidebar, white cards, status colours) is
kept; the app is now served by the backend from `backend/src/main/resources/static/`. The root
`index.html` is only a pointer page.

---

## Architecture

```
 Browser ──HTTPS (session cookie + CSRF token)──▶ FleetPro (Spring Boot, one Render web service)
                                                    ├─ static/          web app (plain ES modules; Leaflet 1.9.4, Inter and Lucide icons vendored)
                                                    ├─ auth/            sign-in, users, roles, lockout
                                                    ├─ fleet/*          vehicles, drivers, trips, fuel, expenses, maintenance
                                                    ├─ gps/             live snapshot = vehicles ⨝ Traccar devices (10 s cache)
                                                    ├─ report/          reports + CSV
                                                    ├─ analytics/       monthly trends, page summaries, alerts, activity feed
                                                    ├─ settings/        Traccar settings (AES-GCM encrypted password)
                                                    │        │
                                                    ▼        └──HTTPS + Basic auth──▶ Traccar /api/devices, /api/positions
                                                 PostgreSQL (Flyway migrations in db/migration)
```

- **No separate frontend host and no CORS**: the browser only talks to FleetPro, and the Traccar
  credentials never reach the browser.
- **GPS data source** is shown on every map page: `LIVE GPS · Traccar` (green), `DEMO DATA – not real GPS`
  (amber, only when demo mode is switched on in Settings and Traccar is not configured), or
  `GPS unavailable` (red). Demo vehicles are also flagged `"demo": true` in the API.
- **Vehicle status**: `MOVING` / `PARKED` from Traccar's `motion` attribute (or speed ≥ 5 km/h),
  `OFFLINE` when the device is offline or disabled, `UNKNOWN` without a position, `NO_GPS` for
  vehicles without a linked device. Traccar devices not yet registered as vehicles are still shown.
- **Time**: stored in UTC; the server's business time zone (for "today", "this month" and reports) is
  `FLEETPRO_TIME_ZONE` (default `Asia/Kolkata`). The browser shows times in the user's local zone.

### Roles

| Role | Can |
|------|-----|
| `VIEWER` | See all fleet data, live tracking and reports; change own password |
| `MANAGER` | Viewer + create, edit and delete fleet records |
| `ADMIN` | Manager + Traccar settings, general settings and user administration |

---

## Security

- **Sign-in**: username + password (BCrypt) → `HttpOnly`, `SameSite=Lax` session cookie, marked `Secure`
  behind Render's HTTPS. Sessions expire after `FLEETPRO_SESSION_TIMEOUT` (default 8 h). HTTP Basic is disabled.
- **CSRF**: every state-changing request needs the `X-XSRF-TOKEN` header matching the `XSRF-TOKEN` cookie.
- **Brute force**: 5 failed attempts per account+IP or 20 per IP → locked for 15 minutes (HTTP 429).
  Wrong password, unknown user and disabled user get the same answer.
- **Sessions follow the user record**: disabling a user, changing their role or resetting their
  password ends their open sessions on the next request.
- **Traccar password**: entered only in Settings (admin), stored encrypted with AES-256-GCM using
  `FLEETPRO_ENCRYPTION_KEY`, never returned by the API (only `passwordSet: true`). Changing the
  Traccar URL requires re-entering the password, so a saved password can never be sent to another server.
- **Headers**: strict Content-Security-Policy (`script-src 'self'`, no inline scripts or styles,
  map tiles only from `tile.openstreetmap.org`), `X-Frame-Options: DENY`, `nosniff`, `Referrer-Policy`, HSTS on HTTPS.
- **Errors** never include stack traces, SQL, credentials or upstream response bodies.
- **CSV exports** neutralise spreadsheet formulas (`=`, `+`, `-`, `@` prefixes).
- No credentials are in the repository; `.env` files are git- and docker-ignored.

---

## API

All endpoints except `/api/health` and `/api/auth/csrf` require a signed-in session. List endpoints
take `q`, filters, `page`, `size` (≤ 200) and an optional `sort=field,asc|desc` (whitelisted per list; an
unknown field returns 400), and return `{items, page, size, total}`.

| Path | Methods | Notes |
|------|---------|-------|
| `/api/auth/login` | POST (form) | `username`, `password`; returns the current user |
| `/api/auth/logout` | POST | 204 |
| `/api/auth/me`, `/api/auth/csrf` | GET | Current user / CSRF cookie |
| `/api/account/password` | POST | Change own password (needs the current one) |
| `/api/dashboard/summary`, `/api/config` | GET | Dashboard figures; currency, demo mode, company name, accent colour |
| `/api/analytics/trends?months=6` | GET | Monthly trips, distance, utilization, fuel, mileage and costs (1–12 months; the current month is `partial`) |
| `/api/analytics/summary` | GET | Counts for the Vehicles, Drivers, Trips and Maintenance pages |
| `/api/analytics/alerts` | GET | Header notifications: overdue / due services, expired / expiring licences |
| `/api/analytics/activity?limit=10` | GET | Latest trips, fuel, expenses and services |
| `/api/live` | GET | Live snapshot: `source`, `counts`, `vehicles[]` |
| `/api/vehicles`, `/api/drivers`, `/api/trips`, `/api/fuel`, `/api/expenses`, `/api/maintenance` | GET, POST; `/{id}` GET, PUT, DELETE | CRUD |
| `/api/vehicles/options`, `/api/drivers/options` | GET | Lightweight lists for dropdowns |
| `/api/maintenance/upcoming?days=30` | GET | Due and overdue services |
| `/api/reports/{utilization,trips,fuel-expenses}[.csv]?from=&to=` | GET | JSON or CSV (max 366 days) |
| `/api/gps/devices`, `/api/gps/devices/{id}`, `/api/gps/devices/{id}/position`, `/api/gps/positions` | GET | Raw Traccar data (moved from `/api/vehicles`) |
| `/api/settings/traccar` | GET, PUT, DELETE (admin) | Never returns the password |
| `/api/settings/traccar/test` | POST (admin) | Tests the given or saved settings |
| `/api/settings/general` | GET, PUT (admin) | Currency, demo mode, `companyName` (≤ 60), `accentColor` (`#RRGGBB`) |
| `/api/users`, `/api/users/{id}` | GET, POST, PUT, DELETE (admin) | Cannot delete/disable yourself or the last admin |
| `/api/health` | GET (public) | Liveness for Render |

Errors share one JSON shape: `{timestamp, status, error, message, path}` (plus `fields` for validation
errors). Deleting a vehicle or driver that has history returns 409; mark it inactive instead.

---

## Configuration

| Variable | Required | Default | Purpose |
|----------|----------|---------|---------|
| `DATABASE_URL` | **yes** | — | `postgresql://user:pass@host:5432/db` (Render's Internal Database URL). `SPRING_DATASOURCE_URL` / `_USERNAME` / `_PASSWORD` also work |
| `FLEETPRO_API_USERNAME` | **yes (first start)** | — | Username of the first administrator, created only when there are no users |
| `FLEETPRO_API_PASSWORD` | **yes (first start)** | — | That administrator's initial password (≥ 10 characters) |
| `FLEETPRO_ENCRYPTION_KEY` | **yes** to save Traccar settings in the UI | — | ≥ 32 random characters; keep it stable |
| `FLEETPRO_RESET_ADMIN_PASSWORD` | no | — | Recovery: resets (and re-enables) the `FLEETPRO_API_USERNAME` admin at startup. Remove after use |
| `FLEETPRO_TIME_ZONE` | no | `Asia/Kolkata` | Business time zone for "today", "this month" and reports |
| `FLEETPRO_SESSION_TIMEOUT` | no | `8h` | Idle session timeout |
| `DB_POOL_SIZE` | no | `5` | Database connections |
| `TRACCAR_URL`, `TRACCAR_EMAIL`, `TRACCAR_PASSWORD` | no | — | Fallback Traccar connection, used only when none is saved in Settings |
| `TRACCAR_CONNECT_TIMEOUT` / `TRACCAR_READ_TIMEOUT` | no | `5s` / `10s` | Traccar timeouts |
| `PORT` | no | `8080` | Set by Render automatically; do not set it yourself |
| `SERVER_TOMCAT_THREADS_MAX`, `JAVA_OPTS` | no | `20`, see Dockerfile | Tuning for 512 MB instances |

`backend/.env.example` lists them with placeholder values.

---

## Running locally

Prerequisites: **Java 21**, **Maven 3.9+** and a PostgreSQL database (or Docker).

```bash
docker run -d --name fleetpro-db -e POSTGRES_USER=fleetpro -e POSTGRES_PASSWORD=change-me -e POSTGRES_DB=fleetpro -p 5432:5432 postgres:17-alpine
```

```bash
cd backend
```

```bash
cp .env.example .env
```

Edit `.env`, then:

```bash
set -a; source .env; set +a; mvn spring-boot:run
```

Open <http://localhost:8080/> and sign in with `FLEETPRO_API_USERNAME` / `FLEETPRO_API_PASSWORD`.
Without a Traccar server you can switch on **Settings → General → Demo mode** to see simulated
(clearly labelled) positions.

Run all tests (an in-memory H2 database in PostgreSQL mode and a local fake Traccar server are used,
so nothing external is needed):

```bash
mvn clean verify
```

---

## Deploying to Render (Docker)

The service is deployed exactly as before (`backend/Dockerfile`, Root Directory `backend`); it now
additionally needs a PostgreSQL database.

### 1. PostgreSQL

Create a Render **PostgreSQL** database in the same region as the web service. Copy its
**Internal Database URL** into the web service's `DATABASE_URL`. Flyway creates the tables on first
start. Note: Render's free PostgreSQL plan expires after a limited period (30 days at the time of
writing; check Render's current terms) and a paid plan, or another PostgreSQL provider, is needed to keep data.

### 2. Web service

| Render setting | Value |
|----------------|-------|
| Language | `Docker` |
| Branch | `main` |
| Root Directory | `backend` |
| Dockerfile Path | `./Dockerfile` (relative to the Root Directory, i.e. `backend/Dockerfile`) |
| Docker Build Context Directory | `.` (i.e. `backend/`) |
| Docker Command | *(leave empty; the image's entrypoint starts the app)* |
| Pre-Deploy Command | *(leave empty)* |
| Instance Type | `Free` (512 MB RAM, 0.1 CPU) |
| Health Check Path | `/api/health` |
| Auto-Deploy | Your choice; `Off` means you deploy each commit manually |

If you prefer to leave **Root Directory empty**, use Dockerfile Path `./backend/Dockerfile` and
Docker Build Context Directory `./backend` instead.

**Environment variables** (Render → service → Environment). Enter real values only in Render, never in the repository:

| Key | Value |
|-----|-------|
| `DATABASE_URL` | Internal Database URL of the Render PostgreSQL database |
| `FLEETPRO_API_USERNAME` | First admin username, e.g. `fleetpro-admin` |
| `FLEETPRO_API_PASSWORD` | Strong initial password (e.g. `openssl rand -base64 24`); change it after the first sign-in |
| `FLEETPRO_ENCRYPTION_KEY` | 32+ random characters (e.g. `openssl rand -base64 48`); keep it, do not rotate casually |
| `FLEETPRO_TIME_ZONE` | Optional, e.g. `Asia/Kolkata` |

Traccar is then configured in the app under **Settings → Traccar** (recommended), or with the
`TRACCAR_URL` / `TRACCAR_EMAIL` / `TRACCAR_PASSWORD` variables. The earlier variable
`FLEETPRO_CORS_ALLOWED_ORIGINS` is no longer needed.

Do **not** set `PORT`; Render injects it and the app reads it (`server.port: ${PORT:8080}`).

### Free instance (512 MB) tuning

- JVM: heap capped at 60% of the container (≈ 300 MB), Serial GC, C1-only JIT, metaspace 128 MB,
  code cache 48 MB, 512 KB thread stacks, and exit on `OutOfMemoryError` so Render restarts the
  instance. Override with `JAVA_OPTS`.
- Tomcat: at most 20 request threads; JMX disabled; graceful shutdown (20 s).
- Measured locally with `docker run --memory 512m` against PostgreSQL 17: ~256 MB in use after a full
  walkthrough of every page; earlier measurement with `--cpus 0.1`: ready in ~50 s.
- Free instances sleep after about 15 minutes without traffic; the first request after that waits for
  a cold start (about a minute).

After deploying, check:

```bash
curl https://<your-service>.onrender.com/api/health
```

Then open `https://<your-service>.onrender.com/` and sign in.

### Building the image locally

```bash
cd backend
```

```bash
docker build -t fleetpro-backend .
```

```bash
docker run --rm -p 8080:8080 --memory 512m --env-file .env fleetpro-backend
```

The image build skips tests to keep Render builds short; run `mvn clean verify` before merging.

---

## Tests

`mvn clean verify` runs 100 tests. None of them contact a real Traccar server or database.

| Test | Covers |
|------|--------|
| `AuthSecurityIntegrationTest` | Bootstrap admin, identical login failures, CSRF, lockout (429), logout, roles, session revocation, user admin rules, password change, security headers, Basic auth refused |
| `BrowserFlowHttpTest` | Real HTTP: cookie flags (`HttpOnly`, `SameSite`), `XSRF-TOKEN` cookie → `X-XSRF-TOKEN` header flow |
| `FleetIntegrationTest` | CRUD, validation, search/filters, driver assignment, trip distance and odometer, fuel mileage, maintenance due, reports and CSV, dashboard |
| `TraccarSettingsIntegrationTest` | Connection test, encrypted storage, password never returned or sent to another URL, live merge of vehicles and devices, demo labelling, Traccar outage |
| `GpsControllerTest`, `GpsServiceTest` | Raw GPS endpoints, status rules, knots → km/h |
| `TraccarClientTest`, `TraccarClientTimeoutTest`, `TraccarPropertiesTest` | Traccar HTTP client, errors, timeouts, secret masking |
| `SecretCipherTest`, `CsvTest`, `LoginAttemptServiceTest`, `DemoGpsGeneratorTest` | Encryption, CSV formula escaping, lockout rules, demo data |
| `AnalyticsIntegrationTest` | Trends, summaries, alerts and activity from stored records only (zeros for an empty fleet), sort whitelist, appearance settings validation and permissions |
| `DatabaseUrlEnvironmentPostProcessorTest`, `RenderPortConfigTest`, `FleetProApplicationTests` | Render `DATABASE_URL` and `PORT`, startup |

The Docker image was also checked end to end: run with `--memory 512m` against PostgreSQL 17 using a
Render-style `DATABASE_URL` and a local fake Traccar server, and driven in Chromium through sign-in,
every menu page, all create/edit flows, the live map, reports with CSV download, the mobile menu and
sign-out, with no Content-Security-Policy violations or script errors.

## Customising the UI

The web app is plain HTML, CSS and ES modules in `backend/src/main/resources/static/` (no build step).

| To change | Edit |
|-----------|------|
| Colours, fonts, spacing, radii, shadows, sidebar and chart colours (light and dark) | `css/tokens.css`: every component reads these variables |
| Product name, tagline, refresh intervals, page sizes, trend months | `APP` in `js/config.js` |
| Sidebar groups, page order, labels, icons, page titles and subtitles | `NAVIGATION` in `js/config.js` |
| Status colours / labels, accent presets offered in Settings | `STATUS_TONES`, `STATUS_LABELS`, `ACCENT_PRESETS` in `js/config.js` |
| Company name and brand colour, without code | **Settings → General / Appearance** (admin; saved on the server, applies to every user) |
| Light / dark / system theme | Header toggle or **Settings → Appearance** (saved per browser) |
| Icons | Add an SVG body from [Lucide](https://lucide.dev) (ISC licence) to `ICONS` in `js/icons.js`, then use it by name |
| Map start position | `DEFAULT_VIEW` in `js/map.js` |

To add a page: create `js/pages/<name>.js` exporting `render(container, { meta, params })` (optionally
returning a cleanup function), register it in `ROUTES` in `js/app.js`, and add it to `NAVIGATION`.
List pages are built with `crudPage()` in `js/crud.js` (columns, filters, sorting, form fields, details panel).

The strict Content-Security-Policy still applies: no inline scripts or `style=""` attributes; charts are
SVG drawn by `js/charts.js` and all assets (Inter, icons, Leaflet) are served from the app itself.

---

## Roadmap

- Traccar WebSocket push instead of 15-second polling as the fleet grows.
- Geofences and alerts (overspeed, idle time) from Traccar events.
- Document uploads (insurance, permits) and reminders by email.
