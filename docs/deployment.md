# Deploying FleetPro

FleetPro is one Docker image (Spring Boot, Java 21) plus a PostgreSQL database. It serves the web app and the
REST API from the same address. These steps use Render, where it already runs; any Docker host with
PostgreSQL 14+ works the same way.

> Nothing in this guide is done automatically. Merging, deploying, upgrading an instance or buying a plan
> is always your decision.

---

## 1. Steps only you can do (release setup)

Do these in the Render dashboard (or your host's equivalent). Never put real values in the repository.

| # | Step | Required? |
|---|------|-----------|
| 1 | **Back up the production database** before deploying this release ([backup guide](backup-and-recovery.md)). The upgrade (schema V2 → V6) adds tables and columns and deletes no rows, but rolling back to the previous version needs this backup (section 5). | **Required** |
| 2 | Check the environment variables in section 3 are set: `DATABASE_URL`, `FLEETPRO_ENCRYPTION_KEY`, and (first start only) `FLEETPRO_API_USERNAME` / `FLEETPRO_API_PASSWORD`. | Required |
| 3 | Set **`FLEETPRO_PUBLIC_URL`** to the address users open, e.g. `https://master-dj90.onrender.com/`. Without it invitation and reset links are shown in the app for an administrator to copy, but not e-mailed. | Recommended |
| 4 | To e-mail invitations, password-reset links and alerts: an SMTP account (`SPRING_MAIL_HOST`, `SPRING_MAIL_PORT`, `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD`, plus the two `SPRING_MAIL_PROPERTIES_*` lines for STARTTLS) and **`FLEETPRO_ALERT_MAIL_FROM`**. Choose a provider yourself; FleetPro does not include one. | Optional |
| 5 | Set the **Health Check Path** to `/api/health` (liveness). `/api/health/ready` also checks the database and can be used by an external uptime monitor. | Recommended |
| 6 | Merge the pull request and deploy (manually, or with Auto-Deploy). Watch the log for `Started FleetProApplication` and `Successfully applied … migrations`. | Required |
| 7 | Sign in as the platform super admin. **Settings → Plans**: create the subscription plans you want to sell, with your own prices and limits (none are built in). **Settings → Organizations**: assign plans and subscription dates. Payments are recorded manually; no payment gateway is integrated. | When you start selling |
| 8 | Each company's admin connects their GPS server in **Settings → GPS server**. | Per company |
| 9 | Run the [real-device checklist](real-device-checklist.md) with at least one real tracker and one phone. | Before go-live |
| 10 | Decide the instance size using the [performance report](performance.md). The free instance sleeps after inactivity and has very little CPU. | Before go-live |

---

## 2. Render setup

### PostgreSQL

Create a Render **PostgreSQL** database in the same region as the web service and copy its **Internal Database
URL** into the web service's `DATABASE_URL`. Flyway creates and upgrades the tables at start-up. Render's free
PostgreSQL plan expires after a limited period (check Render's current terms); production data needs a paid
database or another PostgreSQL provider with backups.

### Web service

| Setting | Value |
|---------|-------|
| Language | Docker |
| Branch | `main` |
| Root Directory | `backend` |
| Dockerfile Path | `./Dockerfile` |
| Docker Build Context Directory | `.` |
| Docker Command / Pre-Deploy Command | leave empty |
| Health Check Path | `/api/health` |
| Auto-Deploy | your choice |

Do **not** set `PORT`; Render provides it.

---

## 3. Environment variables

| Variable | Required | Default | Purpose |
|----------|----------|---------|---------|
| `DATABASE_URL` | **yes** | — | `postgresql://user:pass@host:5432/db`. `SPRING_DATASOURCE_URL` / `_USERNAME` / `_PASSWORD` also work. |
| `FLEETPRO_ENCRYPTION_KEY` | **yes** | — | ≥ 32 random characters. Encrypts saved GPS-server passwords. Keep it stable; if it changes, admins must re-enter their GPS password. |
| `FLEETPRO_API_USERNAME`, `FLEETPRO_API_PASSWORD` | first start | — | Creates the first platform super admin when there are no users (password ≥ 10 characters). |
| `FLEETPRO_RESET_ADMIN_PASSWORD` | no | — | Recovery only: `true` resets that admin's password at start-up. Remove afterwards. |
| `FLEETPRO_PUBLIC_URL` | recommended | — | Public `https://` address, used for links in e-mails. Links are never built from request headers. |
| `SPRING_MAIL_HOST`, `_PORT`, `_USERNAME`, `_PASSWORD`, `SPRING_MAIL_PROPERTIES_MAIL_SMTP_AUTH`, `SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_ENABLE` | no | — | SMTP server for e-mail. |
| `FLEETPRO_ALERT_MAIL_FROM` | no | — | Sender address for all e-mails. E-mail is sent only when this and the SMTP host are set. |
| `FLEETPRO_ALERT_MAIL_PER_HOUR` | no | `60` | Cap on alert e-mails per hour. |
| `FLEETPRO_TIME_ZONE` | no | `Asia/Kolkata` | Business time zone ("today", reports, CSV, alert messages). `FLEETPRO_TIMEZONE` also works. |
| `FLEETPRO_SESSION_TIMEOUT` | no | `8h` | Idle sign-in timeout. |
| `DB_POOL_SIZE` | no | `5` | Database connections. |
| `SERVER_TOMCAT_THREADS_MAX` | no | `20` | Request threads. |
| `JAVA_OPTS` | no | see Dockerfile | JVM flags; the default caps the heap at 60 % of the container memory. |
| `TRACCAR_URL`, `TRACCAR_EMAIL`, `TRACCAR_PASSWORD` | no | — | GPS server for the **first** company only (`FLEETPRO_TRACCAR_ENVIRONMENT_ORGANIZATION`, default 1), used when none is saved in Settings. |
| `TRACCAR_CONNECT_TIMEOUT`, `TRACCAR_READ_TIMEOUT` | no | `5s`, `10s` | GPS server timeouts. |
| `FLEETPRO_TRACCAR_ALLOW_PRIVATE_HOSTS` | no | `false` | Allow GPS server URLs on private networks (self-hosted Traccar beside FleetPro). |
| `GPS_DEVICE_HOST`, `GPS_CLIENT_URL`, `GPS_PROTOCOL_PORTS`, `GPS_SHARE_USER_IDS` | no | — | Device connection defaults (Settings takes precedence). |
| `GPS_AUTO_SYNC`, `GPS_SYNC_INTERVAL`, `GPS_STALE_AFTER` | no | `true`, `2m`, `30m` | Device synchronisation and stale-fix threshold. |
| `FLEETPRO_ALERTS_ENABLED`, `FLEETPRO_ALERTS_INTERVAL` | no | `true`, `30s` | Alert and geofence evaluation. |
| `FLEETPRO_ALERTS_RETENTION_DAYS` | no | `365` | Alerts older than this are deleted (minimum 30). |
| `FLEETPRO_DEVICE_EVENT_RETENTION_DAYS` | no | `365` | GPS device event history kept (minimum 30). |
| `FLEETPRO_AUDIT_RETENTION_DAYS` | no | `0` | `0` keeps the audit log for ever; otherwise at least 90. |
| `FLEETPRO_HISTORY_MAX_DAYS`, `FLEETPRO_HISTORY_MAX_MAP_POINTS` | no | `7`, `3000` | Route-history limits per request. |
| `FLEETPRO_DOCUMENT_MAX_BYTES` | no | `5242880` | Largest document upload (stored in PostgreSQL). |

`backend/.env.example` lists them with placeholders.

---

## 4. After deploying

```bash
curl https://<your-service>.onrender.com/api/health
```

```bash
curl https://<your-service>.onrender.com/api/health/ready
```

Both should answer `"status":"UP"`. Then sign in, open **Settings → Subscription** and **Settings → GPS
server → Test connection**, and walk through the [release checklist](release-checklist.md).

## 5. Rolling back

This release upgrades the database from schema V2 (the version now in production) to V6. The upgrade only adds
tables, columns and constraints and copies the old settings table (which is kept, not dropped). It does not
delete rows. However, the first administrator becomes a *Platform Super Admin* and users get new roles, which
the previous version does not understand.

To roll back:

1. Redeploy the previous commit in Render (*Manual Deploy → Deploy a specific commit*).
2. Restore the backup taken before the release (see the [backup guide](backup-and-recovery.md)). Data entered
   after the release is then lost, so export it first if needed (**Settings → Company → Export company data**).

**Upgrade rehearsal** (local PostgreSQL 16): the previous release (schema V2) was used to create vehicles, drivers,
trips, fuel, expenses, maintenance, a GPS device, users and saved settings; this release then started on the same
database, applied V3–V6, and every row count, the saved settings, the GPS-server connection and the existing
users' sign-ins and roles were unchanged.

**GPS server on a private address**: this release refuses saved GPS-server URLs that resolve to private or
internal addresses. If your saved URL is a public address (the usual case) nothing changes. If it is private
(for example Traccar on the same private network), set `FLEETPRO_TRACCAR_ALLOW_PRIVATE_HOSTS=true`, or Live
Tracking shows *GPS unavailable* and Settings explains why.

Test the upgrade on a copy of the production database first if possible (restore the backup into a new Render
database, point a temporary service at it, and sign in).

## 6. Running locally

```bash
docker run -d --name fleetpro-db -e POSTGRES_USER=fleetpro -e POSTGRES_PASSWORD=change-me -e POSTGRES_DB=fleetpro -p 5432:5432 postgres:17-alpine
```

```bash
cd backend && cp .env.example .env
```

Edit `.env`, then:

```bash
set -a; source .env; set +a; mvn spring-boot:run
```

Open <http://localhost:8080/>. Tests (`mvn clean verify`) need nothing external: they use an in-memory H2
database in PostgreSQL mode and a simulated Traccar server.
