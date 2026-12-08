# FleetPro

FleetPro is a fleet management system, sized initially for **80 trucks** and designed to grow.
It has two parts:

| Part | Location | Status |
|------|----------|--------|
| Dashboard (HTML/CSS/JS, Leaflet + OpenStreetMap) | `index.html` | Static demo data, unchanged |
| REST API (Java 21, Spring Boot 4, Maven) | `backend/` | Phase 1: Traccar GPS integration |

> Phase 1 does **not** change the frontend. Wiring `index.html` to the API is planned for a later
> phase, pending approval.

---

## Architecture

```
 ┌──────────────┐  HTTPS + Basic auth   ┌──────────────────────────────┐  HTTPS + Basic auth  ┌──────────────┐
 │  Dashboard   │ ────────────────────▶ │  FleetPro backend (Spring)   │ ───────────────────▶ │   Traccar    │
 │  index.html  │   /api/vehicles ...   │                              │  /api/devices        │  GPS server  │
 │  Leaflet/OSM │ ◀──────────────────── │  SecurityConfig  (auth/CORS) │  /api/positions      │              │
 └──────────────┘        JSON           │  VehicleController           │ ◀─────────────────── └──────────────┘
                                        │  VehicleService  (mapping)   │        JSON
                                        │  TraccarClient   (HTTP)      │
                                        │  GlobalExceptionHandler      │
                                        └──────────────────────────────┘
                                                 (PostgreSQL: future)
```

### Backend layout (`backend/src/main/java/com/fleetpro`)

| Package / class | Responsibility |
|-----------------|----------------|
| `FleetProApplication` | Spring Boot entry point |
| `config.TraccarProperties` | Binds and validates `TRACCAR_*` settings; `toString()` masks secrets |
| `config.TraccarClientConfig` | Builds the JDK `HttpClient`-backed `RestClient` with timeouts and Basic auth |
| `config.ApiSecurityProperties` / `config.SecurityConfig` | API credentials, stateless HTTP Basic auth, CORS |
| `config.ApiSecretPasswordEncoder` | Cheap, constant-time check of the API secret on each request (see Security notes) |
| `traccar.TraccarClient` | Calls Traccar `GET /api/devices` and `GET /api/positions`; maps failures to `TraccarException` |
| `traccar.dto.*` | Traccar `Device` / `Position` models (unknown fields ignored) |
| `vehicle.VehicleService` | Joins devices with latest positions, converts knots → km/h, derives status |
| `vehicle.VehicleController` | Authenticated vehicle and position endpoints |
| `health.HealthController` | Public liveness endpoint |
| `web.GlobalExceptionHandler` | Consistent JSON errors that never expose internals |

### Vehicle status rules

The dashboard's Moving / Parked / Offline cards map to `status`:

1. `OFFLINE`: the device is disabled, or Traccar reports it as not `online`.
2. `UNKNOWN`: online but no position has been reported yet.
3. `MOVING` / `PARKED`: uses Traccar's `motion` attribute when present, otherwise speed ≥ 5 km/h.

---

## API

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| GET | `/api/health` | Public | Liveness plus whether Traccar is configured (Traccar is not called) |
| GET | `/api/vehicles` | Required | All vehicles with derived status and latest position |
| GET | `/api/vehicles/{id}` | Required | One vehicle (404 if unknown) |
| GET | `/api/vehicles/{id}/position` | Required | Latest position of one vehicle (204 if none yet) |
| GET | `/api/positions` | Required | Latest position of every vehicle |

All other paths are denied. Authentication is **HTTP Basic** with the credentials from
`FLEETPRO_API_USERNAME` / `FLEETPRO_API_PASSWORD`. If those are not set, every protected endpoint
returns 401, so GPS data is never exposed by accident.

Example `GET /api/vehicles` item:

```json
{
  "id": 1,
  "name": "TN 01 AB 1234",
  "uniqueId": "860000000000001",
  "category": "truck",
  "model": "Tata Ultra",
  "disabled": false,
  "connection": "online",
  "status": "MOVING",
  "lastUpdate": "2026-12-08T09:15:30Z",
  "position": {
    "vehicleId": 1, "latitude": 13.0827, "longitude": 80.2707, "speedKmh": 65.0,
    "course": 182.0, "altitude": 6.0, "address": "Chennai, Tamil Nadu", "valid": true,
    "fixTime": "2026-12-08T09:15:30Z", "serverTime": "2026-12-08T09:15:31Z"
  }
}
```

### Errors

Errors share one JSON shape: `{timestamp, status, error, message, path}`. Messages are generic and
never include credentials, Traccar URLs, upstream response bodies or stack traces.

| Situation | HTTP status |
|-----------|-------------|
| Missing or wrong API credentials | 401 |
| Invalid id (non-numeric or ≤ 0) | 400 |
| Unknown vehicle | 404 |
| Traccar not configured | 503 |
| Traccar timed out | 504 |
| Traccar unreachable, rejected our credentials, or returned an error or invalid JSON | 502 |
| Anything unexpected | 500 (details only in server log) |

---

## Configuration

All configuration comes from **environment variables**. No credentials are stored in the
repository. `backend/.env.example` lists every variable with placeholder values.

| Variable | Required | Default | Purpose |
|----------|----------|---------|---------|
| `TRACCAR_URL` | yes* | — | Traccar base URL, e.g. `https://gps.example.com` (http/https only, no credentials in the URL) |
| `TRACCAR_EMAIL` | yes* | — | Traccar user email (use a dedicated read-only user) |
| `TRACCAR_PASSWORD` | yes* | — | Traccar user password |
| `TRACCAR_CONNECT_TIMEOUT` | no | `5s` | TCP connect timeout |
| `TRACCAR_READ_TIMEOUT` | no | `10s` | Response timeout |
| `FLEETPRO_API_USERNAME` | yes | — | Username API clients must send |
| `FLEETPRO_API_PASSWORD` | yes | — | Password API clients must send (≥ 12 characters recommended) |
| `FLEETPRO_CORS_ALLOWED_ORIGINS` | no | none | Comma-separated origins allowed to call the API from a browser |
| `PORT` | no | `8080` | HTTP port. Render sets it automatically (`10000`); do not set it yourself |
| `SERVER_TOMCAT_THREADS_MAX` | no | `20` | Maximum request threads (kept small for 512 MB instances) |
| `JAVA_OPTS` | no | see `backend/Dockerfile` | JVM options for the Docker image; the default is tuned for 512 MB |

\* Without the Traccar settings the app still starts: `/api/health` reports
`"traccarConfigured": false` and GPS endpoints return 503.

### Security notes

- Never commit `.env` files; `backend/.gitignore` excludes them.
- Logs record endpoint, HTTP status, duration and exception type only, never credentials,
  headers or response bodies. `TraccarProperties` and `ApiSecurityProperties` mask secrets in `toString()`.
- HTTP Basic sends credentials with every request, so serve the API over **HTTPS** in any
  non-local environment (for example behind a TLS-terminating reverse proxy).
- Give the Traccar account the least access it needs (a read-only user limited to fleet devices).
- The API secret is checked with a salted SHA-256 digest and a constant-time comparison
  (`ApiSecretPasswordEncoder`), not BCrypt. HTTP Basic checks the password on every request; on a
  0.1-CPU instance BCrypt would slow every call and let anyone exhaust the CPU by sending random
  passwords. The secret exists only in process memory (no stored hash to leak), so use a **long random
  value** (for example `openssl rand -base64 32`).
- Behind Render's TLS proxy the app trusts `X-Forwarded-Proto` only from private-network proxies
  (`server.forward-headers-strategy: native`), so it knows requests arrived over HTTPS and sends
  `Strict-Transport-Security`.
- The Docker image runs as a non-root user, contains no credentials, and `.dockerignore` keeps
  `.env` files and keys out of the build context.

---

## Running locally

Prerequisites: **Java 21** and **Maven 3.9+**.

```bash
cd backend
```

Build and run all tests:

```bash
mvn clean verify
```

Run the API (replace the placeholder values; or `cp .env.example .env`, edit it, then `set -a; source .env; set +a`):

```bash
export TRACCAR_URL=https://your-traccar-host
export TRACCAR_EMAIL=api-user@example.com
export TRACCAR_PASSWORD='your-traccar-password'
export FLEETPRO_API_USERNAME=fleetpro-admin
export FLEETPRO_API_PASSWORD='a-long-random-secret'
mvn spring-boot:run
```

Or run the packaged jar:

```bash
java -jar target/fleetpro-backend-0.1.0-SNAPSHOT.jar
```

Try it:

```bash
curl http://localhost:8080/api/health
```

```bash
curl -u "$FLEETPRO_API_USERNAME:$FLEETPRO_API_PASSWORD" http://localhost:8080/api/vehicles
```

```bash
curl -u "$FLEETPRO_API_USERNAME:$FLEETPRO_API_PASSWORD" http://localhost:8080/api/positions
```

The dashboard is still a static file: open `index.html` in a browser as before.

---

## Deploying to Render (Docker)

The backend ships with `backend/Dockerfile` (multi-stage: Maven + JDK 21 build, JRE 21 Alpine
runtime) and `backend/.dockerignore`. The earlier deploy error
`failed to read dockerfile: open Dockerfile: no such file or directory` happened because the
repository had no Dockerfile.

Create a **Web Service** from this repository with these exact values:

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
Docker Build Context Directory `./backend` instead. Both setups build the same image.

**Environment variables** (Render → service → Environment). Enter real values only in Render, never in the repository:

| Key | Value |
|-----|-------|
| `TRACCAR_URL` | Your Traccar base URL, e.g. `https://gps.example.com` |
| `TRACCAR_EMAIL` | Email of a dedicated read-only Traccar user |
| `TRACCAR_PASSWORD` | That user's password |
| `FLEETPRO_API_USERNAME` | Username for API clients, e.g. `fleetpro-admin` |
| `FLEETPRO_API_PASSWORD` | Long random secret (≥ 12 characters; e.g. `openssl rand -base64 32`) |
| `FLEETPRO_CORS_ALLOWED_ORIGINS` | Origin(s) of the dashboard, e.g. `https://your-dashboard.example.com` (optional) |

Do **not** set `PORT`; Render injects it and the app reads it (`server.port: ${PORT:8080}`).
`JAVA_OPTS` and `SERVER_TOMCAT_THREADS_MAX` are optional overrides.

### Free instance (512 MB) tuning

- JVM: heap capped at 60% of the container (≈ 300 MB), Serial GC, C1-only JIT, metaspace 128 MB,
  code cache 48 MB, 512 KB thread stacks, and exit on `OutOfMemoryError` so Render restarts the
  instance. Override with `JAVA_OPTS`.
- Tomcat: at most 20 request threads; JMX disabled; graceful shutdown (20 s).
- Measured locally with `docker run --memory 512m --cpus 0.1`: ready in ~50 s, ~135 MB memory in use when idle.
- Free instances sleep after about 15 minutes without traffic; the first request after that waits for
  a cold start (about a minute).

After deploying, check:

```bash
curl https://<your-service>.onrender.com/api/health
```

```bash
curl -u "$FLEETPRO_API_USERNAME:$FLEETPRO_API_PASSWORD" https://<your-service>.onrender.com/api/vehicles
```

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

`mvn clean verify` runs 53 tests. None of them contact a real Traccar server.

| Test | Covers |
|------|--------|
| `TraccarClientTest` | Mocked Traccar responses (`MockRestServiceServer`): parsing, Basic auth header, 401/403/500, malformed JSON, timeouts, connection errors, no secrets in logs or messages |
| `TraccarClientTimeoutTest` | The real JDK HTTP client against a local fake server: read timeout fires, closed port maps to unavailable |
| `TraccarPropertiesTest` | URL validation, credential masking, defaults |
| `ApiSecretPasswordEncoderTest` | Secret matching, salting, malformed values never match |
| `RenderPortConfigTest` | Production config reads `PORT` (default 8080) and honours proxy headers |
| `VehicleServiceTest` | Device/position join, status rules, knots → km/h |
| `VehicleControllerTest` | Endpoints, authentication, CORS, error-to-status mapping |
| `FleetProApplicationTests` | Full app starts without Traccar config and returns 503 safely |

---

## Roadmap

- Phase 2: connect `index.html` to the API (live map markers, status cards, vehicle table). Needs approval.
- PostgreSQL for drivers, trips, fuel, expenses and maintenance.
- Token-based auth (for example OAuth2/OIDC) and roles, replacing the single Basic-auth user.
- Short-lived caching of Traccar responses, or Traccar WebSocket push, as the fleet grows beyond 80 vehicles.
