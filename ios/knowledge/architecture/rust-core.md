---
type: Architecture
title: "Shared Rust core"
description: "voltlink-core: pure Rust logic shared with Android through UniFFI, called by both apps after cutover."
---

# Shared Rust core (voltlink-core)

`../core/` is a Rust crate both apps call through UniFFI. It holds pure, I/O-free logic:
bytes and strings in, values out. CoreBluetooth, the polling loop, timers, SwiftData,
location, notifications, CarPlay, widgets and UI stay in Swift.

## Build

Run `../core/scripts/build-ios.sh` on a Mac before `swift test`, `make_xcodeproj.py` or
an Xcode build, and again after any change under `core/`. It builds a static
`Frameworks/VoltLinkCoreFFI.xcframework` (device, simulator and the macOS slice that
`swift test` links) and writes the bindings to `Core/RustCore/voltlink_core.swift`, which
compiles into the app module. Both outputs are gitignored. `Package.swift` links the
XCFramework as a binary target; the generated Xcode project links it into the app and
widget targets so `SharedDisplayUnits` converts units with the same core. The catalog asset and its JSON text stay platform-side; Rust parses, normalizes and sorts them with canonical lowercase ordering on both apps.

Call Rust through `RustCore` (`Core/OBD/RustCore.swift`): the generated free functions
share names with members such as `ISO15765Parser.hexBytes`, which would shadow them, and
use UniFFI's own value types.

## Trip energy

SwiftData stores `TripModel.energyComplete` from the trip integrator. Existing
recordings default to true because older stores did not record gaps. A completed
trip with missing power still counts toward monthly distance and trip count.
Rust marks that month's energy incomplete and the Log hides energy, efficiency
and estimated cost. The shared `trip_history_insights.json` cases cover this rule.

## Rollout

Modules move one at a time:

1. The case lives in `core/fixtures/*.json`; Rust, Swift and Kotlin tests all run it
   (`CoreParityTests` here runs the app-facing API, which delegates to Rust, and the
   Rust crate runs the same fixtures).
2. Shadow mode (only while a module is rolling out): debug builds call Rust next to the
   Swift code and log mismatches (`Logger` subsystem `voltlink`, category
   `core-shadow`). Swift stays authoritative; release builds never call Rust. The
   early comparator (`CoreShadow`) was removed after both cutovers; re-add one if a new
   module enters shadow mode.
3. Cutover: once the corpus is green and real drives show no mismatches, the Swift
   wrapper delegates to Rust and the Swift implementation is deleted.

Every mismatch becomes a fixture before either side is fixed.

| Module | Status |
| --- | --- |
| ELM response cleaning, ISO-TP reassembly (`ISO15765Parser`), `hexBytes`, `hexBytes(after:)` | Cutover |
| ABRP equation evaluator (`ABRPGenericVehicleProfile.evaluate`) | Cutover |
| Charging time projection (`ChargingTimeEstimator`) | Cutover |
| Telemetry plausibility bounds (`TelemetryPlausibility`) | Cutover |
| Charging-power SoC-slope estimate (`ChargingPowerEstimator`) | Cutover |
| Trip and charging exports (`TripExport`) | Cutover |
| Trip period summary (`TripHistoryInsights`) | Cutover |
| Freeze-frame decoding (`FreezeFrameSignal`) | Cutover |
| Trip interval math (`TripMath`) | Cutover |
| Service reminder decision (`ServiceReminderMonitor`) | Cutover |
| Charging average power (`ChargingSessionSummary` / `ChargingSessionMath`) | Cutover |
| Display-unit conversion (`UnitPreferences` / `SharedDisplayUnits`) | Cutover |
| Community contribution filename, failure filter, response cleaning and JSON (`CommunityPIDContribution`) | Cutover |
| Demo driving simulation tick (`MockDrivingSimulation`) | Cutover |
| Vehicle catalog parsing, defaults, year expansion, families, query matching, decoder options and ABRP alternatives (`VehicleCatalog`) | Cutover |
| Charging session rules: active-charging test, start confirmation, energy increment, curve sampling, trivial-session filter and plausible temperature/range fields (`ChargingTrackingManager`, `ChargingTracker`) | Cutover |
| Trip session rules: auto-start check, stationary test and countdown remaining (`TripTrackingManager`, `TripTracker`) | Cutover |
| DTC decoding: Mode 03/07 codes, UDS `0x19` fault-memory records, failure and status text (`DTCScannerService`, `UDSDiagnostics`) | Cutover |
| Vehicle profile response decoding (`GenericOBD2Profile`, `MercedesEQA250Profile`, `MercedesEQAOBDbProfile`, `VolkswagenMEBProfile`, `HyundaiKiaEGMPProfile`, `NissanLeafZE1Profile`) | Cutover |
| Battery health trend (`BatteryHealthTrend`) | Cutover |
