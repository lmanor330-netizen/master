# Acceptance checklist: production release

Status of each acceptance criterion at the time of the pull request (December 2026).

- **Passed**: checked and working.
- **Failed**: checked and not working.
- **Not Tested**: not checked.
- **Blocked**: cannot be checked without the owner, equipment or access we do not have.

"Simulated GPS" means a local simulation of the Traccar API, not real trackers.

## 1. User interface and navigation

| Criterion | Status | Evidence |
|-----------|--------|----------|
| Premium UI, blue primary colour, light and dark themes | Passed | Playwright sweep: every page in light and dark, desktop and phone, with no console errors or CSP violations |
| Sidebar: Overview, GPS & Telematics, Fleet Operations, Finance, Analytics, Administration (Settings with tabs) | Passed | Sweep; 11 settings tabs render |
| Items without permission hidden; direct URL redirected | Passed | Role sweep (Manager, Accountant, GPS Operator, Viewer, Admin): no 403s; GPS Operator has no Finance pages |
| Dashboard with real data and clickable cards | Passed | Figures come from the API; cards link to the filtered pages |
| Global search | Passed | Integration test and Playwright |
| Mobile layout | Passed | iPhone 13 emulation in both themes: no horizontal overflow on 41 screens; menu works |
| Mobile layout on real phones | Not Tested | Emulation only |

## 2. GPS and telematics

| Criterion | Status | Evidence |
|-----------|--------|----------|
| Live tracking (moving, idling, parked, offline, no GPS; stale fixes labelled) | Passed (simulated GPS) | Tests and screenshots |
| GPS devices: 3-step onboarding with verification only after a valid, recent fix | Passed (simulated GPS) | `GpsDeviceIntegrationTest`, Playwright |
| Route history with playback and CSV | Passed (simulated GPS) | Tests, screenshots |
| Geofences with entry and exit events | Passed (simulated GPS) | Tests; geofence events produced in demo data |
| Alerts and rules; in-app notifications | Passed (simulated GPS) | Tests |
| Alert, invitation and reset e-mails | Blocked | Needs the owner's SMTP account; code paths covered by tests without sending |
| Real trackers and phones, real Traccar server | Blocked | Needs hardware; see [real-device checklist](real-device-checklist.md) |
| GPS server URL restricted to trusted administrators; internal addresses refused | Passed | Unit and integration tests; re-checked on load |
| No invented positions, sensor values, SMS commands; no fuel-theft claims | Passed | Review of UI texts and docs |

## 3. Fleet operations and finance

| Criterion | Status | Evidence |
|-----------|--------|----------|
| Vehicles, drivers, trips, fuel, expenses, maintenance, documents | Passed | Integration tests; sweep |
| Trip profitability per trip and vehicle | Passed | Tests; demo screenshots |

## 4. Reports

| Criterion | Status | Evidence |
|-----------|--------|----------|
| Fleet utilization, trip history, distance, fuel, mileage, expenses, maintenance | Passed | Utilization, Trips, Fuel & expenses, Maintenance reports |
| Vehicle status, driver activity | Passed | New reports, tested on H2 and PostgreSQL |
| Route history | Passed | Route History page with CSV export |
| Profitability, revenue and profit | Passed | Trip Profitability page; revenue in utilization and driver activity |
| GPS device availability, geofence events, alerts, document expiry | Passed | New reports; integration test |
| Date, vehicle, driver/status filters; pagination; CSV | Passed | Integration test; Playwright |
| Print | Passed (button and print stylesheet) | Printed output layout not reviewed on paper |
| Money hidden from roles without finance access | Passed | Integration test |

## 5. Platform (multi-company SaaS)

| Criterion | Status | Evidence |
|-----------|--------|----------|
| Company data isolation; organization never taken from the browser | Passed | `MultiCompanyIsolationTest`, `SaasIntegrationTest` (reports, search, export) |
| Six roles with permissions | Passed | Tests, role sweep |
| GPS Operator cannot create vehicles via device wizard | Passed | Found during review and fixed; test |
| Subscriptions and plan limits, no hardcoded pricing, no payment gateway | Passed | Tests; plans are created by the owner |
| Audit log | Passed | Tests |
| Invitations, password reset | Passed | Tests and Playwright |
| Company data export | Passed | Tests (content, exclusions, isolation) |

## 6. Performance and resources

| Criterion | Status | Evidence |
|-----------|--------|----------|
| Measured at 10, 80, 100, 500 and 1,000 vehicles (CPU, heap, RSS, DB connections, latency, GPS sync, errors, memory growth) | Passed (simulated GPS, local) | [Performance report](performance.md) |
| Works within 512 MB | Passed (local) | Heap ≈ 45 MB after GC, RSS ≤ 381 MB, 0 errors at 1,000 vehicles |
| 2 GB evaluated | Passed (local) | Little gain; CPU is the limit |
| Measured on Render | Blocked | Needs deployment approval and the owner's instance |
| Many companies polling GPS servers at once | Not Tested | |
| Support for thousands of vehicles | Not claimed | Largest tested fleet: 1,000 |

## 7. Security and reliability

| Criterion | Status | Evidence |
|-----------|--------|----------|
| Security review | Passed | [Security](security.md): one permission bug fixed, headers added, guard hardened |
| No secrets in code, responses, logs or docs | Passed | Review and tests |
| Dependency vulnerability scan | Blocked | Vulnerability databases not reachable from the build environment; run in CI |
| Penetration test | Not Tested | |
| Health and readiness checks | Passed | `/api/health`, `/api/health/ready` (test) |
| Backup and restore procedure | Passed (local drill) | `pg_dump`/`pg_restore`, all 26 tables identical, app started on copy |
| Production backups enabled | Blocked | Owner's Render database plan |
| Upgrade from the current production schema (V2 → V6) with data | Passed (local rehearsal) | Row counts, settings, GPS connection and user sign-ins unchanged |
| No destructive migrations | Passed | V3 changed to keep the old settings table; no DROP or DELETE in V3–V6 |
| Data retention | Passed | Retention job with test |

## 8. Tests, documentation, brochure

| Criterion | Status | Evidence |
|-----------|--------|----------|
| Automated tests | Passed | `mvn package`: 169 tests, 0 failures |
| Playwright in both themes and on phones | Passed | 122 page renders, 5 roles, no errors |
| Documentation set | Passed | `docs/` |
| Real-device checklist | Passed (written) | Execution: Blocked (hardware) |
| Brochure from real screenshots | Passed | `FleetPro-Brochure.pdf`, labelled demo data. Maps appear without street tiles (tile server not reachable from the capture environment). |

## 9. Release blockers needing the owner

1. Approve and merge the pull request; approve deployment.
2. Take a production database backup before deploying (required for rollback).
3. Set `FLEETPRO_PUBLIC_URL`; optionally SMTP and `FLEETPRO_ALERT_MAIL_FROM`.
4. Choose an instance size with enough CPU for the intended fleet size, and a database plan with backups.
5. Run the real-device checklist with real trackers and phones.
6. Create subscription plans and prices.
