---
type: Architecture
title: "Testing and verification"
description: "Gradle commands, phone and emulator testing, companion preview limitations, screenshots, and the OKF drift gate."
tags: [architecture, testing, okf]
status: stable
sources:
- id: readme
  resource: ../README.md
  title: Android README
- id: build
  resource: ../app/build.gradle.kts
  title: App module build script (screenshot and OKF wiring)
- id: agents
  resource: ../../AGENTS.md
  title: VoltLink agent guide
---

# Commands

Run from `android/`:

```bash
./gradlew assembleDebug                      # debug APK
./gradlew installDebug                       # install on the attached phone/emulator
./gradlew testDebugUnitTest                  # JVM tests, including the OKF drift gate
./gradlew connectedDebugAndroidTest          # instrumentation tests on every attached device
./gradlew recordScreenshots                  # run the screenshot tests and pull the PNGs
./gradlew assembleRelease                    # unsigned unless the VOLTLINK_* signing env vars are set
```

Run the unit tests after changing a PID decoder, the ISO-TP parser, metrics, or any of the
OKF source files. Instrumentation tests need a device; `recordScreenshots` writes
`app/build/screenshots/*.png`.

# Running it

**Companion:** debug builds register an experimental IoT `CompanionCarService` for the DHU;
`CompanionPreviewActivity` remains a separate standalone preview. Follow
`android/COMPANION.md`. Release registration stays disabled pending category review.
Standalone tests do not certify host templates, rotary input or driving restrictions.

```bash
./gradlew installDebug                        # build + install on the attached device
adb -s R5CWA0093XN install -r app/build/outputs/apk/debug/app-debug.apk   # several devices attached
export ANDROID_SERIAL=R5CWA0093XN             # or target every Gradle and adb call this way

./scripts/car-emulator.sh                     # phone over USB: head unit server + DHU
./scripts/car-emulator.sh -s R5CWA0093XN      # choose among several attached devices
./scripts/car-emulator.sh -a VoltLinkAuto34   # boot or reuse that AVD
./scripts/car-emulator.sh -c default_720p.ini # another head unit display
```

`car-emulator.sh` resolves exactly one device — `-s`, the AVD named with `-a`, or the only one
attached — and fails with a one-line hint instead of guessing when several are attached. It then
refuses a device without `com.google.android.projection.gearhead`, because emulator images have no
Android Auto and Play cannot install it there. `adb forward tcp:5277` and the Desktop Head Unit
launch (`sdkmanager "extras;google;auto"`, configs in `config/`) are automatic; the server is the
one thing the script cannot always do alone, because `DeveloperHeadUnitNetworkService` is
unexported and both retail phones and Play images refuse `adb root`, so when the port is closed it
tries the shell start, opens Android Auto's settings and prints the toggle to tap instead of
driving the UI with uiautomator. The DHU must run in a real terminal, since a piped stdin ends the
session as soon as it connects. Its console takes `help`, `screenshot /tmp/car.png` and Ctrl-C.

Reinstalling kills the app process, so the head unit drops the car session; the next launch builds
a fresh `TabTemplate` from whatever the managers publish. Demo mode, the trip and the charging
session live in memory, so a reinstall resets them too.

`connectedDebugAndroidTest` uninstalls both APKs, and demo mode lives in memory, so a device that
was just verified loses the app and the simulation: reinstall and toggle **Settings → Demo /
Simulation mode** again.

# Suites

| Location | Covers |
| --- | --- |
| `app/src/test/.../core/obd` | ISO-TP reassembly and ELM framing |
| `app/src/test/.../core/vehicles` | Profile decoders, ABRP parsing, catalog search matching |
| `app/src/test/.../core/telemetry` | Metric semantics, charging estimates, session average power |
| `app/src/test/.../services` | Trip location start-command policy, fix filtering, reducer state machine |
| `app/src/test/.../core/{backup,export,history}` | Backup merge, GPX/CSV export, monthly insights |
| `app/src/test/.../okf` | OKF conformance and drift for `android/knowledge` |
| `app/src/test/.../companion` | Honest availability, range prerequisites, charging, cost and stale signals |
| `app/src/androidTest/.../companion` | Native grid/pane stability, API sizing fallback, cached dial frames and packaged-image equality; standalone navigation, themes, disconnection and shared demo charging |
| `app/src/androidTest/.../ScreenshotTest` | Captures every screen (dashboard, trips, charging, diagnostics, DTC detail, demo sheet, settings, HUD) |
| `app/src/androidTest/.../ui` | Sheet and picker flows driven through the real activity |
| `app/src/androidTest/.../DemoDashboardSmokeTest` | Boots disconnected, switches demo on, checks the tab shell |
| `app/src/androidTest/.../DemoModeLifecycleTest` | Demo off/on resumes polling; simulated trips leave GPS idle and simulated recordings stay out of history |
| `app/src/androidTest/.../data/HistoryStoreDatabaseTest` | SQLite restore preserves local rows, groups route samples and recovers interrupted charging checkpoints |
| `app/src/androidTest/.../ShortcutConfirmationTest` | A cancelled launcher request stays cancelled after activity recreation |

# Font-scale resilience

Phones often run a system font scale above 1.0 (1.15 is common) and a higher density than an
emulator, which leaves text roughly a quarter less room per row. Reproduce that before
declaring a layout done:

```bash
adb shell wm density 450
adb shell settings put system font_scale 1.15
# ... capture, then restore
adb shell wm density reset
adb shell settings put system font_scale 1.0
```

Layouts must honour the user's scale — never clamp `sp` — but nav labels stay single-line and
sheets scroll.

# OKF bundle

`android/knowledge` is an Open Knowledge Format v0.2 bundle, the Android counterpart of
`ios/knowledge`. `knowledge/architecture/` is hand-authored; `vehicles/`, `telemetry/` and
`diagnostics/` plus every `index.md` are generated by `KnowledgeBundle` (in the unit-test source
set, so it reads the live profiles through `AbrpProfileLoader.install`).

```bash
./gradlew testDebugUnitTest --tests '*KnowledgeBundleTest' \
  -Pokf.export=true                          # regenerate android/knowledge
./gradlew testDebugUnitTest                  # validate (fails on drift)
```

Regenerate after changing `VehicleProfileId`, any profile's commands or `supportedMetrics`,
`core/telemetry/TelemetryMetric.kt`, `assets/dtc_definitions.json`, or
`assets/vehicle_catalog.json`. Never hand-edit generated concepts or an `index.md`; edit the
Kotlin or the JSON and re-export.

The iOS bundle is separate and is regenerated from `ios/` with
`swift run VoltLinkCLI okf export` (validated by `swift test`).

# Verification gates

There is no hosted CI, so these run locally and belong in the change description:
`./gradlew testDebugUnitTest` (includes the OKF check), the instrumentation suite on a device,
and — for UI work — a fresh `recordScreenshots` inspected at the default *and* a raised font
scale.

Related: [Android app structure](/architecture/overview.md), [Vehicle profiles](/architecture/vehicle-profiles.md).
