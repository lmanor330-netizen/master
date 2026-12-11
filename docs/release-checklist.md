# Release checklist

Tick each item before and after deploying. Items marked **You** need the account owner.

## Before merging

- [ ] **You**: review the pull request and the [acceptance checklist](acceptance-checklist.md).
- [ ] `mvn clean verify` passes (all tests green).
- [ ] No credentials in the diff (`.env` not committed; `.env.example` placeholders only).
- [ ] [Release notes](release-notes.md) up to date.

## Before deploying

- [ ] **You**: manual backup of the production database ([backup guide](backup-and-recovery.md#3-manual-backup-before-every-release)); confirm the file lists tables.
- [ ] **You**: `FLEETPRO_ENCRYPTION_KEY` value saved in your password manager.
- [ ] **You**: environment variables checked ([deployment](deployment.md#3-environment-variables)); `FLEETPRO_PUBLIC_URL` set; e-mail variables set if wanted.
- [ ] **You**: Health Check Path `/api/health`.
- [ ] Optional: upgrade rehearsed on a restored copy of the production database.

## Deploy

- [ ] **You**: merge, then deploy (manual or Auto-Deploy).
- [ ] Log shows `Successfully applied 4 migrations` (V3–V6) and `Started FleetProApplication`.

## After deploying (about 15 minutes)

- [ ] `GET /api/health` and `GET /api/health/ready` answer `UP`.
- [ ] Sign in as the first administrator: role shows *Platform Super Admin*.
- [ ] Dashboard figures match the data from before the release (vehicle and driver counts).
- [ ] Live Tracking shows the same vehicles and GPS status as before.
- [ ] Settings → GPS server → Test connection succeeds (the GPS server settings were carried over).
- [ ] Open each sidebar page once; no error messages.
- [ ] Reports: run each report for this month; export one CSV.
- [ ] Settings → Users: invite a test user, open the link in a private window, set a password, sign in, then delete the test user.
- [ ] Switch theme (light/dark) and check on a phone.
- [ ] **You**: create subscription plans and assign them (Settings → Plans, Organizations) when ready to sell.
- [ ] Watch Render metrics (memory, CPU) for the first day.

## If something is wrong

Follow [rolling back](deployment.md#5-rolling-back): redeploy the previous commit and restore the pre-release
backup.
