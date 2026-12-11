# Backup, recovery and data retention

All FleetPro data is in PostgreSQL, including uploaded documents. The application server keeps nothing that
needs backing up: it can be replaced at any time. GPS positions stay on the GPS (Traccar) server and are
backed up there, by whoever runs it.

## 1. What to back up

| Data | Where | Backup |
|------|-------|--------|
| Companies, users, vehicles, drivers, trips, fuel, expenses, maintenance, documents and files, GPS device registry, geofences, alerts, audit log | PostgreSQL | Database backups (below) |
| `FLEETPRO_ENCRYPTION_KEY` | Render environment | Store a copy in your password manager. Without it, saved GPS-server passwords cannot be decrypted (admins would re-enter them). |
| Other environment variables | Render environment | Keep a private record of names and values. |
| GPS positions and history | Traccar server | Traccar's own database backups |

## 2. Automatic backups

Use the database provider's automatic backups. Render's paid PostgreSQL plans include daily backups and
point-in-time recovery for a number of days that depends on the plan; free databases have no backups and expire.
Check Render's current documentation for the plan you choose. Choosing or upgrading a plan is your decision.

## 3. Manual backup (before every release)

From a computer with the PostgreSQL client tools (version ≥ the server's) and the database's **External
Database URL** (Render → database → Connect). Keep the URL private; do not paste it into tickets or chat.

```bash
pg_dump --format=custom --no-owner --no-privileges --file=fleetpro-$(date +%Y%m%d-%H%M).dump "$DATABASE_URL"
```

Check that the file is complete (it lists the tables):

```bash
pg_restore --list fleetpro-YYYYMMDD-HHMM.dump | head
```

Store the file somewhere private and encrypted; it contains all customer data and password hashes.

## 4. Restore

Restore into a **new, empty** database first (a new Render PostgreSQL instance, or a local one), never directly
over production:

```bash
pg_restore --no-owner --no-privileges --dbname="$NEW_DATABASE_URL" fleetpro-YYYYMMDD-HHMM.dump
```

Then point a FleetPro service at it (`DATABASE_URL`, same `FLEETPRO_ENCRYPTION_KEY`), sign in and check the data.
To make it the production database, change the production service's `DATABASE_URL` to the restored database and
redeploy. FleetPro's start-up migration (Flyway) recognises the restored schema version and only applies newer
migrations.

**Tested** (local PostgreSQL 16, December 2026): `pg_dump --format=custom` of an upgraded database, `pg_restore`
into a new empty database, row counts identical in all 26 tables, and FleetPro started against the restored copy
(“Schema is up to date”, sign-in, records, settings and GPS-server connection all present). It has not been run
against your Render database; do that once as a drill.

## 5. Exporting one company's data

**Settings → Company → Export company data** (Organization Admin) downloads a ZIP with one CSV file per record
type for that company only: vehicles, drivers, assignments, trips, fuel, expenses, maintenance, documents (file
names and checksums, not the files), GPS devices and their history, geofences, alert rules, alerts, users and
the audit log. Passwords, sign-in tokens and encrypted settings are not included. The export is recorded in the
audit log. It is a data copy for the customer, not a backup that can be restored automatically.

## 6. Retention

| Data | Kept | Setting |
|------|------|---------|
| Fleet, finance and document records | Until a user deletes them | — |
| Alerts and their read receipts | 365 days | `FLEETPRO_ALERTS_RETENTION_DAYS` (min. 30) |
| GPS device event history | 365 days | `FLEETPRO_DEVICE_EVENT_RETENTION_DAYS` (min. 30) |
| Invitation and reset tokens | 30 days after expiry | — |
| Audit log | For ever | `FLEETPRO_AUDIT_RETENTION_DAYS` (0 = for ever, otherwise min. 90) |
| GPS positions | On the Traccar server | Traccar's settings |

Clean-up runs daily at 03:17 (alerts) and 03:37 (the rest), server time.

Suspending a company keeps all its data. Deleting a company is not offered in the app; if a customer asks for
deletion, export their data first and delete with SQL under your own procedure.

## 7. Disaster scenarios

| Situation | What to do |
|-----------|------------|
| Application instance fails | Render restarts it; `/api/health` is the health check. No data is lost. |
| Bad release | Redeploy the previous commit; restore the pre-release backup if the database was upgraded (see [deployment](deployment.md#5-rolling-back)). |
| Database lost or corrupted | Restore the latest backup into a new database and point `DATABASE_URL` at it. Data since the backup is lost. |
| `FLEETPRO_ENCRYPTION_KEY` lost | Set a new key; each company admin re-enters their GPS-server password in Settings. |
| Administrator password lost | Another admin creates a reset link; or set `FLEETPRO_RESET_ADMIN_PASSWORD=true` with `FLEETPRO_API_USERNAME`/`FLEETPRO_API_PASSWORD` for one start, then remove it. |
| GPS server down | Live tracking shows *GPS unavailable*; everything else keeps working. Positions sent during the outage are lost unless the devices buffer them. |
