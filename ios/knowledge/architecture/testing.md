---
type: Architecture
title: "Testing and verification"
description: "Which commands to run, what each suite covers, and the OKF knowledge-bundle drift test."
tags: [architecture, testing, okf]
status: stable
sources:
- id: package
  resource: ../Package.swift
  title: Swift package manifest
- id: agents
  resource: ../../AGENTS.md
  title: VoltLink agent guide
---

# Commands

```bash
swift test                                                                    # engine + UI logic on macOS
xcodebuild -scheme VoltLink -destination 'platform=iOS Simulator,name=iPhone 17' build
xcodebuild test -scheme VoltLink \
  -destination 'platform=iOS Simulator,name=iPhone 17' \
  -only-testing:VoltLinkUITests                                               # demo-mode smoke test
swift run VoltLinkCLI okf export                                              # regenerate knowledge/
swift run VoltLinkCLI okf check                                               # validate knowledge/
swift format lint --strict --recursive --configuration .swift-format \
  Package.swift App CarPlay Core Data Services UI Widgets Tests UITests Tools        # formatting gate
```

Run `swift test` after changing PID decoders, ISO-TP parsing, SwiftData models,
charging/trip tracking, or the knowledge bundle. Build the Xcode scheme for
iOS-only code (`UI`, `CarPlay`, `App`).

# Suite map (Tests/)

| Suite | Covers |
| --- | --- |
| `OBDParserTests` | ISO-TP reassembly, ELM cleaning, Mode 01/22 payloads |
| `MercedesEQAOBDbProfileTests`, `VolkswagenMEBProfileTests` | Profile decoders and plausible ranges |
| `GenericOBD2ProfileTests` | SAE J1979 fallback |
| `TripAndTelemetryTests` | Snapshot state machine, charging estimates, sessions |
| `TripPersistenceTests` | SwiftData trip/charge persistence, curve samples, save failures |
| `FreezeFrameTests` | Mode 02 PID scaling, frame-number and negative-response rejection |
| `CoreParityTests` | Shared `core/fixtures` corpus through the app-facing Rust-backed APIs, including charging-time projection, telemetry plausibility bounds, charging-power estimation, trip exports, trip period summaries, freeze-frame signals, trip interval math, service reminder decisions and charging average power |
| `BatteryHealthTests` | Daily SOH dedupe/update, recorded distance, trend and annualization |
| `ServiceReminderTests` | Per-vehicle snapshots, threshold, weekly cooldown, bad readings |
| `CommunityContributionTests` | Profile decoding, aggregation, JSON round trip, filename safety |
| `CloudSyncSchemaTests` | CloudKit attribute defaults, optional relationships with inverses, V3 entities |
| `VehicleProfileCalibrationTests` | Initialization, calibration, SOC reference |
| `ConsumptionTelemetryTests` | Efficiency and demo simulation |
| `TripExportTests` | Trip GPX/CSV and charging CSV export formats |
| `UnitPreferencesTests` | Distance/speed/temperature/power conversion and persistence |
| `TripHistoryInsightsTests` | Monthly distance, net energy, weighted efficiency, cost |
| `SharedTelemetryStoreTests` | App-group snapshot round trip, display units, freshness expiry, legacy decoding |
| `SharedWidgetRefresherTests` | Widget reload throttle, render-relevant change detection |
| `KnowledgeBundleTests` | OKF conformance and drift against generated concepts |
| `ABRPProfileLoaderTests` | ABRP profile loading and byte-equation evaluation |
| `OBDCaptureTests` | Diagnostic capture file, header/records, write failure, restart and reopen |
| `DashboardLayoutTests`, `BluetoothManagerTests` | Layout, connection handling |
| `UITests/VoltLinkSmokeUITests` | First-run demo mode, dashboard header, Diagnostics tab |

# Conventions

- Use `XCTest`. Every test class is `@MainActor`; the managers and adapter
  contracts are main-actor isolated.
- Inject a scripted `OBDConnectionProtocol` double (`CalibrationMockAdapter`,
  `ScriptedConnection`) instead of the real `BluetoothManager`.
- Prefer timestamped `applyUpdates(...)` calls over sleeps to make time-based
  behavior deterministic.
- `telemetryPublisher` is a `PassthroughSubject`; do not add `.dropFirst()` to
  subscriptions that expect the first applied snapshot.
- Assert on absence (`hasChargePower == false`) rather than on zero-valued
  sentinels when a value is unknown.
- When a test reproduces a bug, keep it: the suite encodes behavior contracts.

# Widget extension

The widget/Live Activity target is built by the Xcode scheme, not by
`swift test`; widget sources are excluded from `VoltLinkEngine` so their
`@main` bundle cannot conflict with the app. Live Activity updates and app-group
sharing therefore need a manual simulator run (or the UI test scheme build) to
verify. App-group data sharing requires the group to be provisioned for signed
builds.

# iCloud sync

`CloudSyncSchemaTests` validates the two CloudKit model rules without an iCloud
account: every attribute has a declaration default (or is optional), and every
relationship is optional and has an inverse. Actual mirroring cannot be tested
from `swift test` — the container needs the iCloud entitlement and a signed-in
account — so enabling Settings → iCloud Sync and checking a second device is a
manual, device-build step. `AppEnvironment` treats a failed CloudKit container
as a warning and keeps the local store running.

# Verification gates

There is no hosted CI today, so these gates are run locally and their results
belong in the change description: `swift test`,
`swift run VoltLinkCLI okf check`, and the swift-format lint, followed by an
Xcode build of the regenerated project and the UI smoke test on a simulator.
The Xcode project is generated by `ios/scratch/make_xcodeproj.py`; regenerate it
after adding files or targets.

# Knowledge bundle drift

`KnowledgeBundleTests` compares `knowledge/` with `KnowledgeBundle.conceptFiles()`
and `KnowledgeBundle.indexFiles(in:)`. Any change to `VehicleProfileID`,
`TelemetryMetric`, profile commands, or `Data/Seed/dtc_definitions.json` without
re-running `okf export` fails `swift test`. Hand-authored
[architecture](/architecture/data-flow.md) concepts are indexed automatically;
add or edit them directly.

Related: [One-way data flow](/architecture/data-flow.md).
