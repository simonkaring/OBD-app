---
type: Architecture
title: "Shared Rust core"
description: "voltlink-core: pure Rust logic shared with iOS through UniFFI, rolled out module by module in shadow mode."
---

# Shared Rust core (voltlink-core)

`../core/` is a Rust crate both apps call through UniFFI. It holds pure, I/O-free logic:
bytes and strings in, values out. BLE, the polling loop, timers, persistence, location,
notifications and UI stay in Kotlin.

## Build

`:app:buildRustCore` runs `core/scripts/build-android.sh` before compilation. It builds
`libvoltlink_core.so` for `arm64-v8a` and `x86_64` with cargo-ndk, generates the Kotlin
bindings (package `uniffi.voltlink_core`) and a host library for JVM unit tests, which
load it through JNA (`jna.library.path`). Prerequisites: Rust, the Android targets and
`cargo install cargo-ndk`. Release builds keep JNA and the bindings in R8.

## Rollout

Modules move one at a time:

1. The case lives in `core/fixtures/*.json`; Rust, Swift and Kotlin tests all run it
   (`CoreParityTest` here asserts both Kotlin and Rust against the expected value).
2. Shadow mode: debug builds call Rust next to the Kotlin code through `CoreShadow` and
   print mismatches to stderr (`adb logcat | grep CoreShadow`). Kotlin stays
   authoritative; release builds never call Rust.
3. Cutover: once the corpus is green and real drives show no mismatches, the Kotlin
   wrapper delegates to Rust and the Kotlin implementation is deleted.

Every mismatch becomes a fixture before either side is fixed.

| Module | Status |
| --- | --- |
| ISO-TP reassembly (`IsoTp`), `hexBytes`, `hexBytesAfter` | Shadow |
| ABRP equation evaluator (`AbrpExpression`) | Shadow |
