---
type: Architecture
title: "Shared Rust core"
description: "voltlink-core: pure Rust logic shared with iOS through UniFFI, called by both apps after cutover."
---

# Shared Rust core (voltlink-core)

`../core/` is a Rust crate both apps call through UniFFI. It holds pure, I/O-free logic:
bytes and strings in, values out. BLE, the polling loop, timers, persistence, location,
notifications and UI stay in Kotlin.

## Build

`:app:buildRustCore` runs `core/scripts/build-android.sh` before compilation. It builds
`libvoltlink_core.so` for `arm64-v8a`, `armeabi-v7a`, `x86_64` and `x86` with cargo-ndk, generates the Kotlin
bindings (package `uniffi.voltlink_core`) and a host library for JVM unit tests, which
load it through JNA (`jna.library.path`). Prerequisites: Rust, the Android targets and
`cargo install cargo-ndk`. Release builds keep JNA and the bindings in R8.

## Trip energy

SQLite schema 3 stores `TripRecord.energyComplete` from the trip integrator.
Older rows default to true because earlier versions did not record gaps. A
completed trip with missing power still counts toward monthly distance and trip
count. Rust marks that month's energy incomplete and the Log hides energy,
efficiency and estimated cost. See `trip_history_insights.json` for examples.

## Rollout

Modules move one at a time:

1. The case lives in `core/fixtures/*.json`; Rust, Swift and Kotlin tests all run it
   (`CoreParityTest` here runs the app-facing API, which delegates to Rust, and the
   Rust crate runs the same fixtures).
2. Shadow mode (only while a module is rolling out): debug builds call Rust next to the
   Kotlin code and print mismatches to stderr (`adb logcat | grep CoreShadow`). Kotlin
   stays authoritative; release builds never call Rust. The early comparator
   (`CoreShadow`) was removed after both cutovers; re-add one if a new module enters
   shadow mode.
3. Cutover: once the corpus is green and real drives show no mismatches, the Kotlin
   wrapper delegates to Rust and the Kotlin implementation is deleted.

Every mismatch becomes a fixture before either side is fixed.

| Module | Status |
| --- | --- |
| ELM response cleaning, ISO-TP reassembly (`IsoTp`), `hexBytes`, `hexBytesAfter` | Cutover |
| ABRP equation evaluator (`AbrpExpression`) | Cutover |
| Charging time projection (`ChargingTimeEstimator`) | Cutover |
| Telemetry plausibility bounds (`TelemetryPlausibility`) | Cutover |
| Charging-power SoC-slope estimate (`ChargingPowerEstimator`) | Cutover |
| Trip and charging exports (`TripExport`) | Cutover |
| Trip period summary (`TripHistoryInsights`) | Cutover |
| Freeze-frame decoding (`FreezeFrameSignal`) | Cutover |
| Trip interval math (`TripMath`) | Cutover |
| Service reminder decision (`ServiceReminderMonitor`) | Cutover |
| Charging average power (`ChargingSessionSummary` / `ChargingSessionMath`) | Cutover |
| Display-unit conversion (`UnitPrefs` / `UnitFormatter`) | Cutover |
| Community contribution filename, failure filter, response cleaning and JSON (`CommunityPidContribution`) | Cutover |
| Demo driving simulation tick (`MockDrivingSimulation`) | Cutover |
| Vehicle catalog parsing, defaults, year expansion, families, query matching, decoder options and ABRP alternatives (`VehicleCatalog`) | Cutover |
| Charging session rules: active-charging test, start confirmation, energy increment, curve sampling, trivial-session filter and plausible temperature/range fields (`ChargingSessionMath`, `ChargingTracker`) | Cutover |
| Trip session rules: auto-start check, stationary test and countdown remaining (`TripMath`, `TripTracker`) | Cutover |
| DTC decoding: Mode 03/07 codes, UDS `0x19` fault-memory records, failure and status text (`DtcDecoding`, `UdsDiagnostics`) | Cutover |
| Vehicle profile response decoding (`GenericObd2Profile`, `MercedesEqa250Profile`, `MercedesEqaObdbProfile`, `VolkswagenMebProfile`, `HyundaiKiaEgmpProfile`, `NissanLeafZe1Profile`) | Cutover |
| Charging period summary (`ChargingHistoryInsights`) | Cutover |
