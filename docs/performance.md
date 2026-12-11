# FleetPro performance report

Measured December 2026 on the code in this release. **These are local measurements with a simulated GPS server,
not measurements on Render and not with real trackers.** They show how FleetPro's own resource use grows with
fleet size and where the limits are.

## Summary

- **Memory is not the limit.** With the production 512 MB settings, the Java heap in use after garbage collection
  stayed at about **45 MB** from 10 to 1,000 vehicles. Process memory (RSS) grew from 314 MB to 375–381 MB,
  inside a 512 MB container with room to spare. No out-of-memory errors; no memory growth during the soak test.
- **CPU is the limit.** On one CPU core, with 10 simultaneous users, p95 response time is under 100 ms up to 100
  vehicles, 175 ms at 500 and 437 ms at 1,000 vehicles. With 25 simultaneous users at 1,000 vehicles, p95 reaches
  about 1 s. The live map (`/api/live`, all vehicles in one response) is the most expensive request.
- **2 GB does not help much.** The same test with a 1.2 GB heap gave similar latency (the test is CPU-bound) and
  used about the same memory. More CPU does help: with four cores, 1,000 vehicles and 10 users gave p95 278 ms.
- **No errors** in any stage: 0 failed requests out of more than 15,000.
- **Database connections** stayed at the configured pool size of 5.

### What this means for hosting (decisions for the owner)

| Fleet size | Indication from these measurements |
|------------|-------------------------------------|
| Up to about 100 vehicles, a handful of users | Runs within 512 MB. Render's free instance (0.1 CPU) has far less CPU than tested and sleeps when idle, so expect slower pages and a cold start of about a minute. A paid 512 MB instance with more CPU is the minimum for daily operations. |
| About 500 vehicles | Memory is still fine at 512 MB; CPU decides responsiveness. Plan for at least one full CPU. |
| About 1,000 vehicles | Works without errors at 512 MB, but with several users at once responses slow to about 0.5–1 s on one core. Plan for more CPU (2 cores) rather than more memory, and measure on the real host first. |

FleetPro has **not** been shown to support thousands of vehicles. The largest fleet tested is 1,000 vehicles in one
company. Several companies each polling their own GPS server at the same time were not tested.

## Method

- **App**: the release jar with the Dockerfile's JVM flags for 512 MB (`-Xmx307m` = 60 % of 512 MB, Serial GC,
  C1 JIT only, metaspace 128 MB, code cache 48 MB, 512 KB thread stacks, exit on out-of-memory). The comparison run
  used `-Xmx1228m` (60 % of 2 GB). Tomcat had 20 threads and a database pool of 5. The app was pinned to **one CPU
  core** (`taskset`), which is more CPU than Render's 512 MB instance types offer.
- **Database**: PostgreSQL 16 on the same machine, with a fresh database for each run.
- **GPS server**: a local **simulated** Traccar API on the same machine, reporting moving and parked devices.
  Real GPS-server latency over the internet is not included; it would add to the uncached `/api/live` times and to
  synchronisation.
- **Fleet**: grown in stages to 10, 80, 100, 500 and 1,000 vehicles, each with a linked GPS device. Devices were
  created on the simulator, then synchronised, imported and linked through the API.
- **At each stage**: synchronisation and import time; `/api/live` uncached and cached; one alert and geofence
  evaluation; each of 10 common requests 10 times on its own; then 10 users × 40 requests and 25 users × 20
  requests in parallel, mixing those 10 requests. Measured: CPU time of the Java process, RSS from the operating
  system, heap used after a forced garbage collection (`jcmd`), and database connections from `pg_stat_activity`.
- **Soak**: 8 users for 5 minutes at 1,000 vehicles (3 minutes for 2 GB), sampling memory every 30 s.
- The 10-vehicle stage runs first, before the JIT compiler has warmed up, so its numbers are higher than at 80.

## Results

### A. 512 MB settings, one CPU core

| Vehicles | RSS (MB) | Heap after GC (MB) | DB connections | `/api/live` uncached / cached (ms) | Alert + geofence evaluation (ms) | GPS sync / import (s) | 10 users: p50 / p95 / p99 (ms), req/s | 25 users: p50 / p95 / p99 (ms), req/s | Errors |
|---:|---:|---:|---:|---:|---:|---:|---|---|---:|
| 10 | 314 | 46 | 5 (peak 5) | 99 / 33 | 179 | 0.26 / 0.09 | 52 / 99 / 236, 147 | 91 / 242 / 329, 198 | 0 |
| 80 | 316 | 47 | 5 (peak 5) | 19 / 13 | 30 | 0.21 / 0.11 | 42 / 82 / 103, 197 | 81 / 245 / 333, 210 | 0 |
| 100 | 317 | 47 | 5 (peak 5) | 32 / 17 | 67 | 0.15 / 0.05 | 44 / 74 / 90, 195 | 76 / 222 / 394, 210 | 0 |
| 500 | 334 | 46 | 5 (peak 5) | 57 / 27 | 220 | 0.33 / 0.21 | 79 / 175 / 226, 107 | 135 / 599 / 892, 105 | 0 |
| 1,000 | 375 | 43 | 5 (peak 5) | 87 / 38 | 248 | 0.48 / 0.28 | 133 / 437 / 546, 60 | 236 / 1006 / 1393, 65 | 0 |

Single requests (no other load), p95 in ms:

| Vehicles | `/api/live` | `/api/vehicles` | `/api/gps-devices` | `/api/analytics/summary` | `/api/notifications` | `/api/alerts` | `/api/search` | `/api/reports/ops/devices` | `/api/drivers` | `/api/trips` |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 10 | 31 | 160 | 29 | 36 | 31 | 15 | 16 | 27 | 11 | 9 |
| 80 | 19 | 13 | 14 | 10 | 16 | 7 | 5 | 6 | 5 | 4 |
| 100 | 13 | 13 | 12 | 10 | 10 | 9 | 7 | 6 | 6 | 4 |
| 500 | 30 | 25 | 25 | 17 | 13 | 8 | 5 | 6 | 5 | 6 |
| 1,000 | 80 | 35 | 34 | 21 | 9 | 11 | 8 | 7 | 3 | 3 |

Soak at 1,000 vehicles: 300 s, 8 users, 4,566 requests, 0 errors, p50 58 ms, p95 227 ms, CPU 39 % of one core; heap after GC 43 → 47 MB; RSS 375 → 381 MB. Idle after start-up: RSS 282 MB, heap after GC 46 MB.

### B. 2 GB settings, one CPU core

| Vehicles | RSS (MB) | Heap after GC (MB) | 10 users: p50 / p95 (ms), req/s | 25 users: p50 / p95 (ms), req/s | Errors |
|---:|---:|---:|---|---|---:|
| 100 | 360 | 47 | 60 / 135, 131 | 89 / 290, 183 | 0 |
| 1,000 | 389 | 56 | 108 / 269, 80 | 185 / 889, 74 | 0 |

Soak at 1,000 vehicles: 180 s, 8 users, 2,796 requests, 0 errors, p95 192 ms; heap after GC 56 → 42 MB; RSS 389 → 427 MB.

### C. 512 MB settings, four CPU cores (first run)

| Vehicles | 10 users: p50 / p95 (ms), req/s | 25 users: p50 / p95 (ms), req/s | RSS (MB) | Errors |
|---:|---|---|---:|---:|
| 10 | 20 / 46, 372 | 35 / 68, 456 | 318 | 0 |
| 80 | 16 / 28, 570 | 37 / 66, 461 | 317 | 0 |
| 100 | 17 / 28, 385 | 38 / 67, 468 | 317 | 0 |
| 500 | 32 / 67, 232 | 84 / 156, 241 | 351 | 0 |
| 1,000 | 61 / 278, 106 | 225 / 530, 88 | 377 | 0 |


## Earlier measurements

The previous release measured 85 simulated devices on four cores: `/api/live` p95 14 ms, `/api/gps-devices` p95
10 ms, and RSS 410 MB with `-Xmx512m`.

## Not measured

- Render itself (instance CPU, network to the GPS server, PostgreSQL over the network).
- Real trackers and a real Traccar server.
- Many companies at once, each with its own GPS server.
- Browser rendering time of the live map with 1,000 markers on low-end phones (markers are clustered).
