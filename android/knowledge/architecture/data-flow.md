---
type: Architecture
title: "Data flow"
description: "How adapter bytes become a published telemetry snapshot, from BLE through ISO-TP and a vehicle profile to Compose, the companion preview and the widget."
tags: [architecture, telemetry, obd]
status: stable
sources:
- id: manager
  resource: ../app/src/main/java/com/simonkaring/voltlink/services/VehicleDataManager.kt
  title: VehicleDataManager
- id: loop
  resource: ../app/src/main/java/com/simonkaring/voltlink/services/TelemetryPollingLoop.kt
  title: Polling loop
- id: isotp
  resource: ../app/src/main/java/com/simonkaring/voltlink/core/obd/IsoTp.kt
  title: ISO-TP reassembly
---

# The chain

1. **Connection** — `services/BleObdConnection` drives the adapter: writes a command, collects
   ELM327 notifications until its terminator, and reports the raw text. `VehicleDataManager`
   retries the adapter address saved in Settings in the background every 10 s while
   disconnected, on any screen, unless the "Reconnect to last adapter" setting is off;
   retries start at launch, when the setting or demo mode turns on/off, and after a dropped
   link or failed setup. A manual scan or disconnect stops them until the user connects
   again or the app restarts. Initialization commands
   (`AT Z`, `AT E0`, `AT S1`, protocol and header setup) come from the profile and are verified
   with one retry, because a single dropped notification is common right after the link comes up.
   If a route command fails, polling skips dependent reads until a valid route is set.
   A failed read counts once toward the three consecutive misses that invalidate its metrics.
2. **Reassembly** — `core/obd/IsoTp` joins multi-frame CAN responses (flow-control / consecutive
   frames) into one payload before anything is decoded. Never parse adapter text directly in a
   screen or a view model.
3. **Decoding** — the active `VehicleProfile` turns `(command, rawResponse)` into
   `TelemetryUpdate` values. A profile may emit several updates per reply
   (`parseResponses`), e.g. pack power plus 12 V aux from one PID.
4. **Reduction** — `services/TelemetryReducer` folds updates into a `TelemetrySnapshot`,
   stamps per-field freshness and tracks which metrics are live this cycle.
5. **Publishing** — `services/VehicleDataManager` is the single façade. It exposes
   `StateFlow`s: `telemetry`, `liveMetrics`, `connectionState` and `isDemoMode`.
6. **Rendering** — Compose screens collect the flows with `collectAsStateWithLifecycle()`;
   the Android Auto session, the home-screen widget and notifications read the same manager.

# Car screen

The phone app ships no car app of its own: the release manifest registers none, and the old
`car` package (templates, dials, bitmap dashboard) was removed instead of being left to
compile unused. The debug build still registers the separate IoT experiment; its shared
read-only projection, standalone preview and category-review caveats are in
[Automotive companion preview](/architecture/companion.md).

Nothing flows backwards: a screen never writes to a profile or to the adapter. User actions go
through the manager (`setDemoMode`, `selectProfile`, `selectVehicle`) or a tracker, and the new
state comes back out of the flows.

# Freshness

A metric counts as live only while it arrived in the current poll cycle. `TelemetrySnapshot
.updatedAt(metric)` exposes the domain stamp the reducer writes for each timestamped value —
speed, power, SoC, SOH, pack voltage/current, range, every temperature field (battery, coolant,
intake, ambient, oil) and each community metric — and `TelemetryMetric.isAvailable` drops any
stamped reading older than 15 s, along with derived values (instant efficiency, regen power)
whose inputs went stale. Fields without a domain stamp (aux voltage, rpm, torque) are still
covered by the live-metric set alone. Tiles render `--` rather than a stale number, and a value
that is unknown is never rendered as a plausible zero.

# Threading

`VehicleDataManager`, the reducer and the trackers run on the main dispatcher; BLE callbacks
are posted to it. Assets (the ABRP PID files, the DTC tables, the vehicle catalog) are parsed
off the main thread on first use.

# Demo mode

Demo mode swaps step 1–3 for `core/demo/MockDrivingSimulation`, which publishes synthetic
snapshots through the same flows. The trip and charging trackers still update their live state,
but simulated rows never reach the history database. See [Demo mode](/architecture/demo-mode.md).

# Recording and privacy

- Launcher shortcuts request a specific action. Starting or stopping a trip and scanning
  for faults require confirmation in the app. Recreating the activity must not run a
  handled request again.
- During a real trip, a recent, accurate GPS fix can supply speed when the adapter
  has no fresh speed. The trip screen requests coarse and fine location together.
  Recording can continue without GPS if Android denies the permission or service start.
- Charging sessions report `averagePowerKW` as delivered energy over elapsed time
  (`ChargingSessionMath`), not the mean of telemetry samples, so a DC taper cannot pull
  the figure below what the charger itself displays. The helper returns `null` until
  enough time has passed, and the last stored value stands.
- `ChargingTracker` captures the session's start and end battery temperature and vehicle
  range, decides the AC/DC class at close from the session's peak power against the
  estimator's DC threshold, and records a last-known position at start when location was
  already granted. That lookup never prompts or starts location updates; without a recent
  fix the session has no coordinates and the CSV leaves them blank. Like iOS, it starts a
  session only after 60 s of continuous charging (backdated to the first observation),
  drops a short session that delivered less than 0.5 kWh, and caps the stored curve at 720
  points. Confirmed charges save under the same ID every 30 seconds, with an end time
  at the last measured reading. A disconnect closes the session. After process loss
  the last successful save appears in history, and a new charge records separately.
- Target-reached alerts are emitted only after the charging confirmation window and once
  per confirmed session. Charging history deletes are refused while a session is active,
  being saved or retained for retry.
- `TripTracker.stop` clears the live trip before the asynchronous save, so a new start or
  auto-start is not blocked while history is still writing. Deletes are refused while the
  selected trip is active, checkpointing or awaiting a retry, so a queued write cannot restore
  a row the user just removed. Failed final writes stay in memory for retry on the trip or
  charging screen until the process exits.
- `TripTracker` integrates distance and energy through `core/telemetry/TripMath`, which
  prioritizes fresh vehicle speed over GPS, uses cumulative GPS distance only as a connected
  fallback, and marks distance incomplete when no source covers an interval. Disconnected
  GPS cannot auto-start or extend a trip. A vehicle-speed estimate overlapping a recovered GPS
  segment is subtracted before adding the uncovered remainder. The auto-start, stationary and
  countdown rules also live in the Rust core (`trip_session`): an unarmed countdown does not
  start on a stale speed reading, while an armed one keeps running and closes the trip. The
  auto-trip preference is loaded from Settings before telemetry observation begins; trips with
  incomplete power or distance coverage retain those flags and do not display efficiency.
- The `distance_complete` trip field distinguishes complete trips from gaps and defaults old
  rows to incomplete during the additive SQLite migration. It is persisted with progress/final
  saves and history backups; the history/detail views warn on incomplete distance.
- Trip rows are written when the recording stops; while it runs, a save every 30 s appends
  only the samples recorded since the previous one (`HistoryStore.saveTripProgress`). Past
  four hours the in-memory route is thinned by half so the export keeps the whole drive, and
  `HistoryStore` reloads only the table it just wrote instead of the whole database.
- `HistoryStore` loads each archived session's curve together with its row, so the history
  card and the detail sheet draw the same scrubbable chart the live session uses. The
  monthly summary (`ChargingHistoryInsights`) sums completed sessions in the local month
  and prices them with the settings' electricity rate.
- The battery-health chart uses only the selected vehicle's samples.
  `HistoryStore` keeps one battery-health reading per vehicle per **local** calendar
  day. The query window and the backup `dayKey` both come from `ZoneId.systemDefault()`;
  a UTC bucket merged two local days west of UTC and split one east of it.
- `TripLocationService` records only between an explicit start and stop action. The
  intent is mapped by `TripLocationCommand`, which answers `IGNORE` for anything else —
  including the null intent a sticky restart would deliver — and the service returns
  `START_NOT_STICKY`, because the trip lives in `TripTracker` and does not survive the
  process. A phantom restart would otherwise keep the GPS and the foreground
  notification running for a trip that no longer exists.
- Recorded history stays on the device: the manifest sets
  `android:allowBackup="false"`, so Android Auto Backup cannot copy the SQLite database
  and its GPS samples off-device. The only way history leaves is the opt-in folder
  mirror, which streams a consistent database snapshot into 4 MiB `HistoryBackup` JSON
  parts and publishes a completion marker only after the whole set is written. Partial
  sets are deleted on failure and ignored on restore. The newest complete set is validated
  before one incremental SQLite transaction applies its parts; any read or row failure
  rolls the whole restore back. Legacy single-file and earlier split backups remain
  readable. Providers without modification times use the filename timestamp, with the
  filename as a tie-break. Replacing or disabling the destination releases its folder
  grant, and grant failures are shown in Settings. Restore checks existing rows
  inside a single database transaction, inserts only missing records, and refreshes
  the history lists once after the transaction succeeds.

Related: [Vehicle profiles](/architecture/vehicle-profiles.md), [Testing](/architecture/testing.md).
