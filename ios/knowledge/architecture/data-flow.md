---
type: Architecture
title: "One-way data flow"
description: "How adapter bytes become published telemetry, from BLE through ISO-TP and a vehicle profile to SwiftUI and CarPlay."
tags: [architecture, data-flow, obd]
status: stable
sources:
- id: agents
  resource: ../../AGENTS.md
  title: VoltLink agent guide
- id: manager
  resource: ../Services/VehicleDataManager.swift
  title: VehicleDataManager
---

# Pipeline

VoltLink keeps data moving in one direction:

```
BLE adapter -> ISO-TP parser -> vehicle profile -> VehicleDataManager -> SwiftUI / CarPlay
```

1. `Core/Bluetooth/BluetoothManager` owns the CoreBluetooth/ELM327 connection.
   It remembers the last adapter and tries it again in the background every 10 s on
   any screen while disconnected (unless the "Reconnect to Last Adapter" pref is
   off). Retries start on launch, when Bluetooth powers on, after a dropped link,
   and after a failed profile setup; a manual scan or disconnect stops them until
   the user connects again or the app restarts.
2. `Services/TelemetryPollingLoop` sends profile polling commands in round-robin
   order, awaiting each reply, and keeps a short settling delay. It is a
   `@MainActor` class whose work runs in a cancellable `Task`; `stopPolling()`
   cancels it. A failed read counts once toward the three-miss limit. An `AT`
   command is retried once. If a route still fails, the loop skips its dependent
   reads until a valid route is set. `VehicleDataManager.adapterNotice` names the command and
   the adapter's reply. Profile initialisation also retries once and stays
   fatal, naming the command and its raw reply.
3. `Core/OBD/ISO15765Parser` reassembles multi-frame UDS/OBD responses. Never parse
   raw multi-line adapter text directly. Payload extraction (`hexBytes(after:)`)
   matches a DID echo only on byte boundaries, so a marker that happens to appear
   half a byte into the payload cannot shift a decoder by one byte.
4. `Core/Vehicles/<Profile>` decodes a reassembled payload into `TelemetryUpdate`
   values (`soc`, `packVoltage`, `chargingStats`, `genericPid`, ...).
5. `VehicleDataManager.applyUpdates` merges updates into `TelemetrySnapshot` and
   republishes `latestTelemetry`, `liveMetrics`, and `chargingSession`. It delegates
   the stateless pieces to `TelemetryPlausibility`, `ChargingPowerEstimator`, and
   `SOCReferenceStore`.
6. Views observe the manager through iOS 17 Observation (`@Observable`), so a view
   that reads one property is not invalidated by unrelated telemetry. Side-effect
   consumers (`AppEnvironment` recorders, CarPlay) also subscribe to
   `telemetryPublisher`, a `PassthroughSubject` emitted once per published snapshot.
7. `AppEnvironment` is the composition root that wires the manager, trip tracking,
   charging tracking, and DTC scanning together. It also mirrors telemetry into
   three side outputs (throttled to one write every two seconds):
   - `SharedTelemetryStore` writes a compact snapshot into the
     `group.com.simonkaring.voltlink` app group for the widget extension. The
     snapshot stays SI and carries the user's display units, because the
     extension cannot read `UnitPreferences`; it also carries `updatedAt`, and
     the widget renders its placeholder once a snapshot is older than two
     minutes instead of showing stale values as live.
   - `SharedWidgetRefresher` asks WidgetKit for a new timeline at most once a
     minute, and only when a value the widget draws (round-SoC, charge power,
     range, speed, last-trip consumption, state flags, units) actually changed.
     The widget's own timeline policy schedules a single refresh for the moment
     the snapshot expires, so a killed app degrades to the placeholder instead
     of freezing the last reading. The large Home Screen size also shows the
     last completed trip's consumption, distance, and duration; the app caches
     them when a trip finishes (`TripTrackingManager.onTripFinished`) because
     the extension cannot read SwiftData, and reads the seeded demo trip
     instead while demo mode is on.
   - `LiveActivityCoordinator` starts/updates/ends the single trip-or-charging
     Live Activity (charging wins when both are active). Its content carries a
     `staleDate` of one snapshot TTL, so an activity the app can no longer
     update dims instead of showing frozen values. The state also carries the
     estimated range, the trip average consumption, and the recorder's start
     time (`activeSessionStartedAt`), so the Lock Screen card and Dynamic Island
     show range, consumption, and an elapsed clock that survives an app relaunch
     mid-trip. The elapsed clock renders with `Text(timerInterval:)`, so it
     ticks without spending activity updates; power, speed, and consumption use
     the coordinator's five-second update floor.

   Unit changes are preferences, not telemetry, so the one-second sweep also
   republishes the app-group snapshot when `UnitPreferences` differs from what
   the last snapshot recorded; without it a widget stays in the old units while
   the adapter is idle. Demo sessions mark the snapshot so both widget surfaces
   show a `DEMO` badge.

   The app group carries only that compact snapshot. `AppEnvironment` pins the
   SwiftData history store to the app's own Application Support directory so
   adding (or changing) an app group cannot make SwiftData open a new, empty
   store and orphan trips recorded by an earlier version.

   iCloud sync is opt-in (`CloudSyncPreference`, off by default). Local and
   in-memory stores explicitly set `cloudKitDatabase: .none`. When enabled,
   sync opens the same store with the app's private CloudKit container. If it
   cannot start — a build without the iCloud entitlement, for example — the app
   falls back to the identical local store and reports `syncWarning` in Settings
   instead of dropping to in-memory history. Models must stay CloudKit-shaped:
   every attribute needs a declaration default or optionality, and every
   relationship must be optional with an inverse (`CloudSyncSchemaTests`).
   Active trip and charge IDs are also checkpointed in device-local
   `UserDefaults`. Launch recovery closes only those rows at the last stored
   reading. Interrupted trips are marked energy-incomplete, and their consumption
   is omitted from the widget.
8. Side effects that persist across launches also hang off the telemetry stream:
   - `BatteryHealthRecorder` stores at most one state-of-health sample per
     vehicle per day (see [Charging and sessions](/architecture/charging.md)).
   - `ServiceReminderMonitor` remembers the last `serviceDistance` per vehicle
     and raises a weekly reminder when it drops below the Settings threshold.
   Both are throttled so they never fetch or save on every 1 Hz snapshot.
9. Local notifications are edge-triggered from their owners:
   `ChargingTrackingManager` (session finished, charge target reached),
   `VehicleDataManager` via `onUnexpectedDisconnect` (adapter lost while a trip
   is recording), `DTCScannerService` (fault codes found), and
   `ServiceReminderMonitor` (service due). `NotificationService` gates each on
   its opt-in Settings preference: a key with no stored value reads as off, so the
   toggles start off and permission is requested only when one is enabled.

# Fault scans

Diagnostics follow the same parser path but not the polling loop.
`DTCScannerService` takes exclusive ownership of the adapter for the duration of
a scan (stored codes via Mode 03, pending via Mode 07), then reads Mode 02
freeze frames through `FreezeFrameSignal` before restoring the profile's
addressing. Each signal is requested individually and skipped when the ECU
answers `NO DATA` or a negative response, so an unsupported PID never turns a
successful scan into an error. The decoded values are attached to every code as
`DTCCode.freezeFrameData` and rendered under "Conditions at fault".

Between the pending scan and the freeze frames it reads every
`VehicleProfile.diagnosticModules` fault memory with UDS `19 02`, one physical
`AT CRA`/`AT SH` pair per module (`1902FF`, retried as `190208` when a module
rejects the full status mask). Each record is rendered as the 3-byte UDS
identifier in SAE notation (`B1833-01`) with its failure-type text, reporting
module and ISO 14229 status bits. Descriptions come from
`Data/Seed/mercedes_module_dtcs.json` and the Wal33D tables; a code with no
bundled description keeps its exact identifier instead of a guessed one. A
module that does not answer is named in `DTCScannerService.moduleScanNotice`
and contributes no codes, so silence is never reported as "no faults". Mode 02
frames stay on emission codes because a module fault has none. Users can add
their own descriptions with a JSON code pack
(`DTCLocalDatabase.importPack(from:)`), which overlays the bundled lookup for
that base code without redistributing manufacturer data. Imported pack
definitions are scoped to their declared manufacturer (with explicit generic
packs available as cross-brand fallback). A successful Mode 04 clear removes
emission codes but keeps UDS module fault-memory records, which Mode 04 does
not clear.

# Freshness and availability

- `TelemetrySnapshot` carries per-value timestamps (`socUpdatedAt`,
  `powerUpdatedAt`, `speedUpdatedAt`, ...). Consumers treat readings older than
  about 15 seconds as stale instead of showing a frozen value.
- `liveMetrics` records which metrics have decoded from the connected car.
  `TelemetryMetric.isAvailable` combines that set with freshness checks.
- `TelemetryMetric.includingDerivedMetrics` adds `instantEfficiency` and
  `regenPower` only while both `speed` and `power` are available.
- `VehicleDataManager.telemetryForDisplay` applies the optional dashboard SOC
  reference offset at presentation time only. Recordings, charging estimates,
  and `displayedSOC(fromRaw:)` derive from the same raw readings.

# Trip display

Real trips prefer fresh vehicle speed over GPS distance, including when a GPS
fix reports a stationary speed. GPS distance is the fallback while connected;
overlapping distance is removed when GPS recovers after a vehicle-speed gap.
Disconnected GPS cannot start or extend trips, which prevents walking from
becoming vehicle distance. Intervals without a trustworthy source and gaps of
five minutes or more mark distance incomplete. Migrated trip rows default to
incomplete because older recordings did not persist source coverage. Demo trips
use simulated speed.
GPS fixes must be no more than 15 seconds old and cannot be future-dated.

`TripDetailView` reduces stored `TelemetryPointModel` samples for rendering and
never mutates or deletes recorded telemetry. `displaySamples(_:limit:extremaOf:)`
always keeps both endpoints; given a metric it also keeps each bucket's lowest
and highest sample, so a brief top speed or regen-power spike survives the
downsample instead of falling between two kept points. The speed and power
charts each pass their own series metric (500 points); without a metric the
samples are spaced evenly, which is what the route polyline needs for an even
map path (2,000 points).

# Extending the flow

- New decoder output: add a `TelemetryUpdate` case, decode it in the profile,
  map it in `metrics(for:)` and `TelemetryPlausibility.isPlausible(_:)`, then
  surface it through a `TelemetryMetric`.
- New UI value: read `manager.displayedTelemetry` or `manager.latestTelemetry`
  and gate on `TelemetryMetric.isAvailable`, never on a zero sentinel. Render
  through `UnitPreferences` so metric/imperial choices apply.
- New widget field: extend `SharedTelemetrySnapshot` with a defaulted or
  `decodeIfPresent` field, then fill it in `AppEnvironment.publishSharedState`.
  Never read SwiftData or CoreBluetooth from the extension.
- New non-UI consumer: subscribe to `manager.telemetryPublisher` instead of
  polling `latestTelemetry`, so it runs once per applied snapshot on the main
  actor.
- Keep the graph acyclic: views read managers; managers do not import views.
  Device writes go through `BluetoothManager` / `OBDConnectionProtocol`.

Related: [Vehicle profiles](/architecture/vehicle-profiles.md),
[Concurrency rules](/architecture/concurrency.md).
