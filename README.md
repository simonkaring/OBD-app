# VoltLink

Native OBD-II diagnostics and live EV telemetry for **iOS / Apple CarPlay** and
**Android / Android Auto**. VoltLink talks to a BLE adapter (Vgate iCar Pro 2S or any
ELM327-compatible dongle), decodes UDS/SAE J1979 telemetry for the
**Mercedes-Benz EQA 250 (2021)** and other EV profiles, and includes a
physics-based demo mode that needs no hardware.

## Repository layout

Each platform has its own app and tests. Both use the same Rust core.

```text
.
├── core/       # Shared Rust logic, UniFFI bindings and fixtures
├── ios/        # SwiftUI + CarPlay app, VoltLink.xcodeproj, SwiftPM tests, OKF knowledge bundle
└── android/    # Kotlin + Compose app, Gradle build, unit/UI tests, OKF knowledge bundle
```

| Project | Status | Entry point |
| --- | --- | --- |
| iOS / CarPlay | Shipping (Swift 6, iOS 17+, Xcode 16) | [`ios/README.md`](ios/README.md) |
| Android / Android Auto | Shipping (Kotlin + Compose, min SDK 29) | [`android/README.md`](android/README.md) |

## Quick start (iOS)

From the repository root on macOS, install full Xcode with an iOS Simulator
runtime and [Rust via rustup](https://rustup.rs/). No signing team is needed for Simulator.

```bash
./core/scripts/build-ios.sh
cd ios
xcodebuild -scheme VoltLink -destination 'generic/platform=iOS Simulator' \
  -derivedDataPath build/Simulator build
```

[Install and launch in Simulator](ios/README.md#quick-start) or open
`VoltLink.xcodeproj` and press **Cmd+R** with an iPhone simulator selected.
Choose Demo Mode to try it without a car.

## Quick start (Android)

From the repository root with JDK 17, Android SDK 36, NDK `28.2.13676358`
and [Rust via rustup](https://rustup.rs/):

```bash
rustup target add aarch64-linux-android armv7-linux-androideabi i686-linux-android x86_64-linux-android
cargo install cargo-ndk
cd android
./gradlew assembleDebug
```

The APK is at `app/build/outputs/apk/debug/app-debug.apk` inside `android/`.
Run `./gradlew installDebug` with an emulator or device connected, then open
VoltLink and choose Demo Mode. [Android setup](android/README.md#quick-start).

## Repository-wide files

- [`AGENTS.md`](AGENTS.md) — coding agents' guide for the whole repo (both projects).
- [`.gitignore`](.gitignore), [`LICENSE`](LICENSE).
- [`ios/knowledge/`](ios/knowledge/index.md) and [`android/knowledge/`](android/knowledge/index.md)
  — the two Open Knowledge Format bundles for the telemetry/diagnostics domain, one
  per project. They are generated from each project's own sources and are not shared.

<img src="ios/docs/assets/telemetry.png" width="240" alt="VoltLink live telemetry dashboard" />
