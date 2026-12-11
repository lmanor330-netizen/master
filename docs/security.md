# FleetPro security configuration and review

This document describes FleetPro's security controls and the results of the release security review. It contains
no credentials or infrastructure details.

## 1. Controls

### Sign-in and sessions

- Username and password; passwords hashed with BCrypt; at least 10 characters (at most 72 bytes, BCrypt's limit).
- Session cookie `HttpOnly`, `SameSite=Lax`, `Secure` when served over HTTPS (Render). HTTP Basic is disabled.
- Idle timeout `FLEETPRO_SESSION_TIMEOUT` (default 8 h). The session id changes at sign-in (fixation protection).
- Brute-force protection: 5 failures for one account from one address, or 20 from one address, lock further
  attempts for 15 minutes (HTTP 429). Wrong password, unknown user and disabled user get the same answer.
  The counters are kept in memory, so they apply per running instance.
- Disabling a user, changing their role or password, or resetting it ends their open sessions on the next request.

### Invitations and password resets

- One-time links carry a 256-bit random token; only its SHA-256 hash is stored. Validity: invitation 7 days,
  administrator-created reset 24 hours, self-service reset 1 hour. A new link invalidates the previous one; a
  used link cannot be reused; completing it ends the user's other sessions.
- The token is removed from the browser's address bar as soon as the page opens.
- Links are built only from `FLEETPRO_PUBLIC_URL`, never from request headers, so a forged `Host` cannot
  redirect a reset link.
- *Forgot password* always answers the same way whether or not the account exists, and is limited to 5 requests
  per 15 minutes per address.

### Authorization and multi-company isolation

- Six roles map to permissions (`FLEET_VIEW/EDIT`, `FINANCE_VIEW/EDIT`, `GPS_VIEW/MANAGE`, `REPORTS_VIEW`,
  `USERS_MANAGE`, `SETTINGS_MANAGE`, `AUDIT_VIEW`, `PLATFORM_ADMIN`). Every API path is mapped to a permission
  in one place (`SecurityConfig`); unmapped paths are denied.
- The organization of a request always comes from the signed-in account (re-checked on every request), never
  from a value the browser sends. Only a platform super admin can switch organization, and the switch is audited.
- Data access is filtered by organization in two layers: Hibernate tenant filtering for entities and an explicit
  `organization_id = ?` condition in every SQL query (reports, search, export, analytics).
- Money (costs, revenue, profit) is removed from shared pages and reports for roles without `FINANCE_VIEW`.
- Plan limits are enforced on the server when vehicles, users and GPS devices are added.
- Suspending a company blocks its users from signing in; data is kept.

### GPS server credentials and SSRF protection

- GPS server (Traccar) passwords entered in Settings are encrypted with AES-256-GCM using
  `FLEETPRO_ENCRYPTION_KEY` and are never returned by the API, written to logs or sent to the browser.
- Changing the GPS server URL requires re-entering the password, so a stored password cannot be sent elsewhere.
- Only organization admins (`SETTINGS_MANAGE`) can change the GPS server.
- The URL must be `http`/`https` without embedded credentials, and every address its host name resolves to must be
  public: loopback, private, link-local (including cloud metadata), carrier-grade NAT, multicast and reserved
  ranges are refused. Saved URLs are checked again when they are loaded. Redirects from the GPS server are not
  followed. Self-hosted servers on a private network need `FLEETPRO_TRACCAR_ALLOW_PRIVATE_HOSTS=true`.

### Browser protections (HTTP headers)

| Header | Value |
|--------|-------|
| Content-Security-Policy | `default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data: https://tile.openstreetmap.org; connect-src 'self'; font-src 'self'; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'` (no inline scripts or styles) |
| Strict-Transport-Security | `max-age=31536000; includeSubDomains` on HTTPS requests |
| X-Frame-Options | `DENY` |
| X-Content-Type-Options | `nosniff` |
| Referrer-Policy | `strict-origin-when-cross-origin` (OpenStreetMap tiles require a referrer) |
| Permissions-Policy | camera, microphone, geolocation, payment, USB, serial, Bluetooth, MIDI and motion sensors disabled |
| Cross-Origin-Opener-Policy | `same-origin` |

- CSRF: every state-changing request needs the `X-XSRF-TOKEN` header matching the `XSRF-TOKEN` cookie.
- CORS: none needed (same origin). Optional read-only origins can be allowed; cookies are never sent cross-origin.

### Files, exports and errors

- Document uploads: PDF, JPEG, PNG and WebP only, checked by file content (not by name), at most 5 MB; stored in
  PostgreSQL. Images are shown inline, everything else is downloaded (`Content-Disposition: attachment`).
- CSV exports neutralise spreadsheet formulas (cells starting with `=`, `+`, `-`, `@`, tab or carriage return).
- Report CSVs are limited to 50,000 rows and sent with `Cache-Control: no-store`.
- The company data export excludes password hashes, tokens, encrypted settings and file contents, and is audited.
- Error responses never include stack traces, SQL, credentials or upstream response bodies.

### Audit log

Sign-ins, user and role changes, settings changes, GPS device registration and linking, company switches,
exports and record changes are written to the audit log with user, time, address and a summary of changes.
Organization admins see their own company's log; the platform super admin sees all.

## 2. Release review (December 2026)

| Area | Result |
|------|--------|
| Credentials in the repository | None found. `.env` files are ignored by git and Docker. `.env.example` has placeholders only. |
| Credentials in API responses and logs | GPS passwords are masked in `toString` and never returned (`passwordSet: true` only). Tests check that no credential appears in responses. |
| Organization isolation | Integration tests check that a second company sees none of the first company's vehicles, reports, search results, geofence events or exports. |
| Permission bypass found and fixed | The GPS device wizard could create a vehicle for a GPS Operator, who has no fleet-edit permission. The server now refuses it (403) and the option is hidden; covered by a test. |
| SSRF | Private-address guard verified by unit tests; it is now also applied when saved settings are loaded. |
| Headers | `Permissions-Policy` and `Cross-Origin-Opener-Policy` added; CSP unchanged (not weakened). |
| Health endpoints | `/api/health` and `/api/health/ready` are public and return only status, database reachability and whether a GPS server is configured. |
| Destructive migrations | Migration V3 dropped the old settings table after copying it. It was changed to keep the table, so no production data is removed. |
| Dependency vulnerability scan | **Not run**: the vulnerability databases (OSV, NVD) are not reachable from the build environment. Dependencies are the versions managed by Spring Boot 4.2.0. Run a scan (for example GitHub Dependabot, or OWASP dependency-check) in CI. |
| Penetration test | **Not done.** Recommended before handling customer data at scale. |

## 3. Residual risks and recommendations

- **DNS rebinding**: the GPS-server guard checks addresses when a URL is saved and loaded. A host name that
  changes to a private address between the check and a later request is not detected. Restricting outbound
  traffic at the network level would close this completely.
- **In-memory rate limits** reset on restart and do not cover several instances. Use a shared store if you run
  more than one instance.
- **E-mail** is optional. Without it, administrators must hand invitation and reset links to users through a
  trusted channel.
- **Platform super admin** accounts can reach every company. Keep them few, with long unique passwords.
- **Backups** are the responsibility of the database host. See the [backup guide](backup-and-recovery.md).
