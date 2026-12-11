# FleetPro REST API

The web app uses this API; it can also be used by scripts on behalf of a signed-in user. All paths start with
`/api`. Responses are JSON unless stated.

## Conventions

- **Sign-in**: `GET /api/auth/csrf` (sets the `XSRF-TOKEN` cookie), then `POST /api/auth/login` as a form
  (`username`, `password`) with header `X-XSRF-TOKEN`. The session cookie authenticates later calls.
- **CSRF**: every `POST`, `PUT` and `DELETE` needs `X-XSRF-TOKEN` equal to the `XSRF-TOKEN` cookie.
- **Organization**: always taken from the signed-in account; it is never a request parameter.
- **Lists** take `q`, filters, `page` (from 0), `size` (≤ 200) and `sort=field,asc|desc` (whitelisted per list;
  an unknown field is a 400) and return `{items, total, page, size}`.
- **Errors**: `{timestamp, status, error, message, path}` plus `fields` for validation errors. 401 = not signed
  in, 403 = no permission, 404 = not found in your organization, 409 = conflict (duplicate, plan limit, record
  in use), 429 = too many attempts.
- **Dates** are ISO-8601 (`2026-12-11`); times are UTC instants. CSV downloads use the business time zone.

Permission names are listed in the [user guide](user-guide.md#2-roles).

## Endpoints

### Public

| Method | Path | Notes |
|--------|------|-------|
| GET | `/health` | Liveness: `{status, service, traccarConfigured, timestamp}` |
| GET | `/health/ready` | Readiness: 200 with `database: true`, or 503 |
| GET | `/auth/csrf` | CSRF cookie |
| POST | `/auth/login` (form), `/auth/logout` | Sign in / out |
| POST | `/auth/link/inspect`, `/auth/link/complete` | Invitation or reset link: check, then set password `{token, password}` |
| POST | `/auth/forgot` | `{username}` (username or e-mail); always 202 |

### Signed-in user

| Method | Path | Notes |
|--------|------|-------|
| GET | `/auth/me`, `/auth/roles` | Current user with permissions; role list |
| POST | `/account/password` | Change own password |
| POST | `/account/organization` | Platform super admin: switch organization `{organizationId}` |
| GET | `/account/preferences`, `/config` | Preferences; currency, company name, accent |
| GET | `/search?q=` | 2–80 characters; results grouped by type, limited to what you may open |
| GET | `/notifications`; POST `/notifications/read`, `/notifications/read-all` | Bell menu |
| GET | `/organization/subscription` | Plan, status, usage and limits |

### Fleet (`FLEET_VIEW` to read, `FLEET_EDIT` to change)

| Method | Path | Notes |
|--------|------|-------|
| GET, POST; GET, PUT, DELETE `/{id}` | `/vehicles`, `/drivers`, `/trips`, `/maintenance`, `/documents` | CRUD |
| POST | `/vehicles/{id}/archive`, `/vehicles/{id}/restore` | Archive / restore |
| GET | `/vehicles/options`, `/drivers/options` | Dropdown lists |
| GET | `/vehicles/{id}/assignments`, `/drivers/{id}/assignments` | Driver assignment history |
| GET | `/maintenance/upcoming?days=30` | Due and overdue services |
| GET | `/documents/types`, `/documents/expiring`, `/documents/{id}/history` | Document helpers |
| GET, POST | `/documents/{id}/file` | Download (`inline=true` for images) / replace file (multipart) |
| POST | `/documents/{id}/renew` | New version (multipart) |
| GET | `/dashboard/summary`, `/analytics/summary`, `/analytics/activity`, `/analytics/alerts` | Dashboard figures (money removed without `FINANCE_VIEW`) |

### Finance (`FINANCE_VIEW` to read, `FINANCE_EDIT` to change)

| Method | Path | Notes |
|--------|------|-------|
| GET, POST; GET, PUT, DELETE `/{id}` | `/fuel`, `/expenses` | CRUD |
| GET | `/profitability` | Per trip and per vehicle |
| GET | `/analytics/trends?months=6` | Monthly trends |

### GPS (`GPS_VIEW` to read, `GPS_MANAGE` to change)

| Method | Path | Notes |
|--------|------|-------|
| GET | `/live` | Live snapshot: `source`, `counts`, `vehicles[]` |
| GET | `/gps/devices`, `/gps/devices/{id}`, `/gps/devices/{id}/position`, `/gps/positions` | Raw GPS-server data |
| GET, POST | `/gps-devices` | List with summary; register (idempotent per `requestKey`) |
| GET, PUT, DELETE | `/gps-devices/{id}` | Details; edit; delete |
| GET | `/gps-devices/{id}/connection` | Live verification and troubleshooting hints |
| POST | `/gps-devices/{id}/register`, `/gps-devices/{id}/import`, `/gps-devices/import-discovered` | Retry registration; import from the GPS server |
| POST, DELETE | `/gps-devices/{id}/vehicle` | Link `{vehicleId, replaceExisting}` / unlink |
| POST, GET | `/gps-devices/sync`, `/gps-devices/sync-history` | Synchronise now; history |
| POST, GET | `/gps-devices/bulk`, `/gps-devices/bulk/template` | CSV import (`validateOnly`); template |
| GET | `/gps-devices/options`, `/gps-devices/catalog` | Dropdowns; device types, protocols and ports |
| GET | `/history?vehicleId=&from=&to=`, `/history/points`, `/history/export.csv` | Route history (≤ 7 days) |
| GET, POST; GET, PUT, DELETE `/{id}` | `/geofences` | Geofences |
| GET | `/alerts`; POST `/alerts/evaluate` | Alerts; evaluate now |
| GET; PUT, DELETE `/{type}`; PUT, DELETE `/{type}/vehicles/{vehicleId}` | `/alert-rules` | Rules and per-vehicle overrides |

### Reports (`REPORTS_VIEW`)

| Method | Path | Notes |
|--------|------|-------|
| GET | `/reports/utilization[.csv]`, `/reports/trips[.csv]`, `/reports/fuel-expenses[.csv]` | `from`, `to` (≤ 366 days), `vehicleId`, `status` |
| GET | `/reports/ops/{kind}[.csv]` | `kind` = `alerts`, `geofence-events`, `devices` (these three need `GPS_VIEW`), `vehicle-status`, `driver-activity`, `maintenance`, `documents`. Parameters `from`, `to`, `vehicleId`, `status`, `page`, `size`. Returns `{kind, title, from, to, columns[{key,label,type}], rows, total, page, size, summary}`; CSV ≤ 50,000 rows. |

### Administration

| Permission | Method | Path | Notes |
|------------|--------|------|-------|
| `USERS_MANAGE` | GET, POST; PUT, DELETE `/{id}` | `/users` | Blank password on create = invitation (response includes the one-time link) |
| `USERS_MANAGE` | POST | `/users/{id}/link` | New invitation or reset link |
| `AUDIT_VIEW` | GET | `/audit` | Filters `action`, `entityType`, `username`; paged |
| `SETTINGS_MANAGE` | GET, PUT | `/organization` | Company profile |
| `SETTINGS_MANAGE` | GET | `/organization/export` | ZIP of CSV files |
| `SETTINGS_MANAGE` | GET; POST `/dismiss` | `/organization/onboarding` | Getting-started checklist |
| `SETTINGS_MANAGE` | GET, PUT | `/settings/general`, `/settings/gps` | General and device-connection settings |
| `SETTINGS_MANAGE` | GET, PUT, DELETE; POST `/test` | `/settings/traccar` | GPS server (password never returned) |
| `SETTINGS_MANAGE` | POST | `/settings/gps/permissions` | Check GPS-server account rights |
| `PLATFORM_ADMIN` | GET, POST; PUT `/{id}` | `/platform/organizations` | Companies with usage; create (with invited admin); status, plan, subscription |
| `PLATFORM_ADMIN` | GET, POST; PUT, DELETE `/{id}` | `/platform/plans` | Subscription plans |
