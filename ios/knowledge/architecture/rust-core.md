---
type: Architecture
title: "Shared Rust core"
description: "voltlink-core: pure Rust logic shared with Android through UniFFI, rolled out module by module in shadow mode."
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
XCFramework as a binary target; the generated Xcode project links it into the app
target only (the widget extension never sees it).

Call Rust through `RustCore` (`Core/OBD/CoreShadow.swift`): the generated free functions
share names with members such as `ISO15765Parser.hexBytes`, which would shadow them.

## Rollout

Modules move one at a time:

1. The case lives in `core/fixtures/*.json`; Rust, Swift and Kotlin tests all run it
   (`CoreParityTests` here asserts both Swift and Rust against the expected value).
2. Shadow mode: debug builds call Rust next to the Swift code through `CoreShadow` and
   log mismatches (`Logger` subsystem `voltlink`, category `core-shadow`). Swift stays
   authoritative; release builds never call Rust.
3. Cutover: once the corpus is green and real drives show no mismatches, the Swift
   wrapper delegates to Rust and the Swift implementation is deleted.

Every mismatch becomes a fixture before either side is fixed.

| Module | Status |
| --- | --- |
| ISO-TP reassembly (`ISO15765Parser`), `hexBytes`, `hexBytes(after:)` | Shadow |
| ABRP equation evaluator (`ABRPGenericVehicleProfile.evaluate`) | Shadow |
