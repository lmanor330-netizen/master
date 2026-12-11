# Real-device test checklist

FleetPro has been tested only with a **simulated** GPS server. Before relying on it with customers, run this
checklist with real equipment and record the results (date, device, firmware/app version, result, notes).

**You need**: a Traccar server you control (or a Traccar service account), at least one hardware tracker with
an active data SIM, one Android phone and, if possible, one iPhone with the free *Traccar Client* app, and a
vehicle or a car you can drive.

## A. GPS server connection

| # | Check | Expected | Result |
|---|-------|----------|--------|
| A1 | Settings → GPS server → Test connection | Connected; server version shown | |
| A2 | Check device permissions | All rights present, or the missing right named | |
| A3 | Wrong password, then correct password | Clear error, then success; password never shown again | |
| A4 | Stop or block the GPS server briefly | Live map shows *GPS unavailable*; other pages work; recovers by itself | |

## B. Hardware tracker

| # | Check | Expected | Result |
|---|-------|----------|--------|
| B1 | Connect device wizard, tracker, real IMEI | IMEI accepted; device registered in Traccar | |
| B2 | Configure the tracker with the host, port and protocol shown (using the manufacturer's manual/tool) | Device page changes to *Connected* | |
| B3 | Tracker indoors without GPS fix | Verification waits; does not report success | |
| B4 | Tracker outdoors | Valid fix; verification succeeds; position correct on the map | |
| B5 | Drive 10+ minutes | Live map follows; status *Moving*, then *Parked* | |
| B6 | Ignition on/off (if wired) | Ignition shown; idling and ignition alerts when enabled | |
| B7 | Power off the tracker | *Offline* after the threshold; offline alert | |
| B8 | Route History for the drive | Route, stops and speeds match the drive; CSV export | |

## C. Phones

| # | Check | Expected | Result |
|---|-------|----------|--------|
| C1 | Android: wizard → Traccar Client, enter server URL and identifier shown | Connected, valid position | |
| C2 | Android in background / screen off for 30 min | Positions continue (check battery optimisation) | |
| C3 | iPhone: same as C1 | Connected, valid position | |
| C4 | iPhone in background | Positions continue (location permission *Always*) | |

## D. Geofences and alerts

| # | Check | Expected | Result |
|---|-------|----------|--------|
| D1 | Create a geofence around a known place, drive in and out | Entry and exit alerts within about a minute; geofence events report | |
| D2 | Overspeed with a low test threshold | Overspeed alert with speed and place | |
| D3 | Alert e-mail (if e-mail is configured) | E-mail received by opted-in users only | |
| D4 | Low battery / fuel sensor (only if the device reports them) | Values shown; alerts when below threshold. Not shown at all when not reported. | |

## E. Operations

| # | Check | Expected | Result |
|---|-------|----------|--------|
| E1 | Unlink and relink the device to another vehicle | History stays with the right vehicle per time period | |
| E2 | Delete the device in Traccar | FleetPro shows *Missing on server* after sync | |
| E3 | Leave the system running for 24 hours with all devices | No errors in the log; memory stable (Render metrics) | |
| E4 | Phone browser (Android and iPhone): dashboard, live map, device page | Readable, usable, no horizontal scrolling | |

Record any device whose protocol or port differs from Traccar's defaults, and set it under **Settings → GPS
server → Device connection → port overrides**.
