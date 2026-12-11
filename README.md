# FleetPro

**Track. Manage. Optimize.** FleetPro is a multi-company fleet management platform: GPS tracking (through a
Traccar server), vehicles, drivers, trips, fuel, expenses, maintenance, documents, profitability, alerts and
reports, with six roles, subscription plans and an audit log. One Spring Boot service (Java 21, PostgreSQL)
serves both the REST API and the web app (plain HTML, CSS and JavaScript; Leaflet with OpenStreetMap).

## Documentation

| Document | For |
|----------|-----|
| [User and administrator guide](docs/user-guide.md) | Everyone using FleetPro |
| [GPS guide](docs/gps-guide.md) | Connecting the GPS server and devices, live tracking, history, geofences, alerts |
| [Deployment](docs/deployment.md) | Render setup, environment variables, **steps only the owner can do**, rollback |
| [Backup, recovery and retention](docs/backup-and-recovery.md) | Backups, restore, data export, retention |
| [Security](docs/security.md) | Security controls and the release security review |
| [API](docs/api.md) | REST endpoints and permissions |
| [Performance report](docs/performance.md) | Measured resource use from 10 to 1,000 vehicles |
| [Release notes](docs/release-notes.md), [release checklist](docs/release-checklist.md), [acceptance checklist](docs/acceptance-checklist.md) | Releasing |
| [Real-device checklist](docs/real-device-checklist.md) | Testing with real trackers and phones |

The sections below are the developer reference. Where they differ from the documents above, the documents
are current.

---

## Architecture

```
 Browser ──HTTPS (session cookie + CSRF token)──▶ FleetPro (Spring Boot, one Render web service)
                                                    ├─ static/          web app (plain ES modules; Leaflet 1.9.4, Inter and Lucide icons vendored)
                                                    ├─ auth/            sign-in, users, roles, lockout
                                                    ├─ fleet/*          vehicles, drivers, trips, fuel, expenses, maintenance
                                                    ├─ gps/             live snapshot = vehicles ⨝ Traccar devices (10 s cache)
                                                    ├─ gps/device/      GPS device registry, connect wizard, Traccar registration, sync, CSV import
                                                    ├─ report/          reports + CSV
                                                    ├─ analytics/       monthly trends, page summaries, alerts, activity feed
                                                    ├─ settings/        Traccar settings (AES-GCM encrypted password)
                                                    │        │
                                                    ▼        └──HTTPS + Basic auth──▶ Traccar /api/devices, /api/positions,
                                                                                   /api/session, /api/server, /api/permissions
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

Six roles (Platform Super Admin, Organization Admin, Fleet Manager, Accountant, GPS Operator, Viewer) map to
permissions; see the [user guide](docs/user-guide.md#2-roles). Every company's data is isolated by
`organization_id`, which always comes from the signed-in account.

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
  map tiles only from `tile.openstreetmap.org`), `X-Frame-Options: DENY`, `nosniff`, `Referrer-Policy`,
  `Permissions-Policy`, `Cross-Origin-Opener-Policy`, HSTS on HTTPS. Full details: [docs/security.md](docs/security.md).
- **Errors** never include stack traces, SQL, credentials or upstream response bodies.
- **CSV exports** neutralise spreadsheet formulas (`=`, `+`, `-`, `@` prefixes).
- No credentials are in the repository; `.env` files are git- and docker-ignored.

---

## API

See [docs/api.md](docs/api.md) for every endpoint and the permission it needs.

---

## Configuration

See [docs/deployment.md](docs/deployment.md#3-environment-variables) for all environment variables; `backend/.env.example` lists them with placeholders.

---

## GPS devices and Traccar

See the [GPS guide](docs/gps-guide.md): connecting the GPS server, the 3-step device wizard, statuses, synchronisation, live tracking, route history, geofences, alerts and troubleshooting.

### Limitations

- Tests use a **simulated Traccar server**, not a real Traccar instance or real trackers. Real devices
  and a real Traccar server still need to be checked after deployment.
- Performance was measured with up to **1,000 simulated vehicles** on one CPU core; see
  [docs/performance.md](docs/performance.md).
- No SMS or device-command sending; protocol, port and setup values come from Traccar's documented defaults
  or your overrides.
- Positions are polled every 15 s (no WebSocket push).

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

`mvn clean verify` runs the full test suite (169 tests at this release). None of them contact a real Traccar server or database.

| Test | Covers |
|------|--------|
| `AuthSecurityIntegrationTest` | Bootstrap admin, identical login failures, CSRF, lockout (429), logout, roles, session revocation, user admin rules, password change, security headers, Basic auth refused |
| `BrowserFlowHttpTest` | Real HTTP: cookie flags (`HttpOnly`, `SameSite`), `XSRF-TOKEN` cookie → `X-XSRF-TOKEN` header flow |
| `FleetIntegrationTest` | CRUD, validation, search/filters, driver assignment, trip distance and odometer, fuel mileage, maintenance due, reports and CSV, dashboard |
| `TraccarSettingsIntegrationTest` | Connection test, encrypted storage, password never returned or sent to another URL, live merge of vehicles and devices, demo labelling, Traccar outage |
| `GpsControllerTest`, `GpsServiceTest` | Raw GPS endpoints, status rules, knots → km/h |
| `TraccarClientTest`, `TraccarClientTimeoutTest`, `TraccarPropertiesTest` | Traccar HTTP client, errors, timeouts, secret masking |
| `GpsDeviceIntegrationTest` (22) | Against `SimulatedTraccar` (a stateful **simulation** of Traccar's API): registration and idempotency, duplicates, invalid IMEI, read-only account → pending → retry, permission check, lost responses recovered by sync, outages, wrong credentials, timeouts, link / replace / unlink, delete rules, live verification (invalid / 0,0 / stale / valid fix), discovery / import / missing, bulk CSV, role and CSRF checks, no credentials in responses |
| `GpsDeviceMigrationTest` | Flyway V1 → V2 on existing data: device ids on vehicles become device records and links |
| `SecretCipherTest`, `CsvTest`, `LoginAttemptServiceTest`, `DemoGpsGeneratorTest` | Encryption, CSV formula escaping, lockout rules, demo data |
| `AnalyticsIntegrationTest` | Trends, summaries, alerts and activity from stored records only (zeros for an empty fleet), sort whitelist, appearance settings validation and permissions |
| `DatabaseUrlEnvironmentPostProcessorTest`, `RenderPortConfigTest`, `FleetProApplicationTests` | Render `DATABASE_URL` and `PORT`, startup |

The Docker image was also checked end to end: run with `--memory 512m` against PostgreSQL 17 using a
Render-style `DATABASE_URL` and a local fake Traccar server, and driven in Chromium through sign-in,
every menu page, all create/edit flows, the live map, reports with CSV download, the mobile menu and
sign-out, with no Content-Security-Policy violations or script errors.

GPS device management was additionally checked with the packaged jar (`-Xmx512m`) on PostgreSQL 16 and
a **simulated** Traccar server, in Chromium in light and dark themes: connect wizard (phone and
hardware tracker, verification only succeeding after a valid simulated fix), pending registration and
retry with a read-only account, details and troubleshooting, linking from Vehicles, discovered-device
import, bulk CSV, delete rules and the live map, with no CSP violations or script errors.

Simulated performance (85 devices, local machine, not a production measurement): first sync of 80 new
devices 245 ms, import of all 66 ms, steady-state sync 85 ms; `/api/live` p95 14 ms; `/api/gps-devices`
p95 10 ms; live page rendered 80 vehicles in 68 ms; Java process 410 MB RSS with `-Xmx512m` (heap in use ≈ 72 MB).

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

- Traccar WebSocket push instead of 15-second polling as fleets grow.
- Testing with real trackers and a real Traccar server (see the real-device checklist).
- Online payments for subscriptions (only with the owner's approval of a provider).
- Sending device commands where Traccar documents them for the protocol.
