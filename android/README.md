# VoltLink Android — Kotlin & Jetpack Compose OBD-II App

> **Automotive companion status:** Debug builds register an experimental Android Auto **IoT**
> service with native Drive, Charging and Vehicle tabs for DHU testing. Release registration
> remains disabled; IoT has OBD-app precedent but VoltLink has not received Play approval.
> See [COMPANION.md](COMPANION.md) for DHU and standalone-preview instructions.
> Drive and Charging use native grids with thick, needle-free dial images; Vehicle uses a pane.
> Older car-dashboard and configurable car-layout descriptions below refer to unregistered legacy code.

Native Android companion to [VoltLink iOS](../ios/README.md). Same telemetry pipeline,
same vehicle profiles, same dark glass design language — implemented with Kotlin, Jetpack
Compose and the Android Bluetooth LE stack, with no shared build tooling with `ios/`.

- **Min SDK 29** (Android 10), **target/compile SDK 36**, Kotlin + Compose (Material 3).
- **BLE adapters**: Vgate iCar Pro 2S (18F0 / E781…), HM-10 (FFE0), generic UART (FFF0),
  Nordic UART, ISSC, plus a first-writable/notify fallback for clones.
- **Profiles**: Mercedes-Benz EQA 250 (29-bit UDS), EQA 250 OBDb community set, Volkswagen
  MEB, Hyundai/Kia E-GMP and Nissan Leaf (OVMS) hand-written decoders, 18 ABRP-backed
  community profiles read from `assets/abrp_pids/`, generic SAE J1979 OBD-II and generic EV.
- **Giving back**: the OBD terminal exports a community PID contribution JSON, and the trip log
  summarises the month (distance, net energy, efficiency, cost) from the saved electricity price.
- **Demo mode** with the same simulated driving/charging scenarios as the iOS app.
- **Exports, widget and shortcuts**: trip/charging CSV + GPX share sheets, a home-screen
  telemetry widget, launcher shortcuts for trip control and DTC scanning, and service
  reminders — the platform equivalents of the iOS share sheets, WidgetKit widget and
  App Intents.
- **Companion and sync**: experimental debug Android Auto IoT tabs plus a standalone preview, an opt-in
  history mirror to a user-chosen folder (Drive, OneDrive, local), a 69-brand / 599-model
  vehicle catalog, and an Android 16 Live Update charging card.
- **Trip GPS**: a foreground location recorder fills the route samples while a trip records,
  which enables the GPX export; the permission is requested from the Start Trip action only.
- **Customizable UI**: dashboard widgets persist their metric, style, width and order, the
  car dashboard has its own persisted dial layout, and Settings lists which profile metrics are
  live. Charging sessions plot speed over time with a scrubbable readout.
- **Localized copy**: every user-visible string lives in `res/values/strings.xml`, so a
  translation only needs another `values-<lang>` folder.

## Quick start

Install JDK 17, [Rust via rustup](https://rustup.rs/), and Android SDK 36
with NDK `28.2.13676358` in Android Studio's SDK Manager. Set `ANDROID_HOME`
to the SDK directory or set `sdk.dir` in `android/local.properties`.
From `android/`, run the first two commands once. Gradle builds the Rust core.

```bash
rustup target add aarch64-linux-android armv7-linux-androideabi i686-linux-android x86_64-linux-android
cargo install cargo-ndk
./gradlew assembleDebug
```

Find the APK at `app/build/outputs/apk/debug/app-debug.apk`. To try the app,
start an Android 10+ emulator or connect a phone with USB debugging enabled,
run `./gradlew installDebug`, then open VoltLink and choose Demo Mode.

### Tests and release builds

```bash
./gradlew testDebugUnitTest             # engine unit tests (ISO-TP, profiles, telemetry, layouts)
./gradlew connectedDebugAndroidTest     # Compose UI tests (needs an emulator/device)
./gradlew lintDebug                     # Android lint
./gradlew assembleRelease               # R8 + resource shrinking (3.3 MB)

# Screenshot tests: dashboard, trips, charging, diagnostics (+ an expanded DTC),
# demo controls sheet, settings and HUD → app/build/screenshots
./gradlew recordScreenshots \
  -Pandroid.testInstrumentationRunnerArguments.class=com.simonkaring.voltlink.ScreenshotTest

# Widget and shortcuts are wired through the manifest:
#   .core.widget.TelemetryWidgetProvider  (Add widget from Settings)
#   .core.shortcuts.AppShortcuts          (long-press the launcher icon)
#   .companion.CompanionPreviewActivity  (debug-only standalone preview)
#   .companion.CompanionCarService       (debug-only Android Auto IoT experiment)
#   .services.TripLocationService         (foreground GPS while a trip records)
```

### Run it

```bash
./gradlew installDebug                        # build + install on the attached device

adb shell am start -n com.simonkaring.voltlink/.companion.CompanionPreviewActivity
```

The preview is a standalone debug activity, not a DHU app. See [COMPANION.md](COMPANION.md)
for 800×480 / 1280×720 bench testing and the local DHU experiment's approval caveats.

Run `./scripts/car-emulator.sh -s <serial>` for the debug IoT service. Enable Android Auto
developer settings → Unknown sources for the sideloaded app, then reconnect the DHU.
Local discovery does not establish Play category approval.

`connectedDebugAndroidTest` uninstalls the app when it finishes, and demo mode is in memory only,
so reinstall and toggle **Settings → Demo / Simulation mode** again if you were testing.

`ScreenshotTest` records the dashboard, trip log, charging, diagnostics (including an expanded
fault-code entry after injecting the demo fault scenario), the demo control sheet, settings and
HUD screens as PNGs under `app/build/screenshots/` (the test copies them to
`/sdcard/Download/voltlink-screenshots` through the instrumentation shell so they survive the
post-test uninstall). The HUD capture is mirrored on both axes, exactly as it appears in the
windshield. The assertions cover a rendered, non-blank frame of the expected size rather than
a pixel baseline: exact pixels depend on device density, fonts and API level, so compare runs
across devices by eye.

`local.properties` points Gradle at the local SDK (`sdk.dir=…`). AGP 9 supplies Kotlin
support directly, so there is no `org.jetbrains.kotlin.android` plugin. `androidx.core` is
pinned to 1.18.0 because `NotificationCompat.ProgressStyle` and `setRequestPromotedOngoing`
(the Android 16 Live Update API) arrive there, while 1.19 would require AGP 9.1.

Release signing is injected, never committed: set `VOLTLINK_KEYSTORE`, `VOLTLINK_KEYSTORE_PASSWORD`,
`VOLTLINK_KEY_ALIAS` and `VOLTLINK_KEY_PASSWORD` (environment or `~/.gradle/gradle.properties`)
and `assembleRelease` produces a signed APK; without them it stays unsigned. CI runs
`.github/workflows/android.yml` (unit tests, lint, debug + test APKs, R8 release).

Runtime permissions: `BLUETOOTH_SCAN` and `BLUETOOTH_CONNECT` on first launch (Android 12+),
`ACCESS_FINE_LOCATION` below that for scanning, `POST_NOTIFICATIONS` only when alerts are
enabled in Settings. Starting a real trip can request `ACCESS_COARSE_LOCATION` and
`ACCESS_FINE_LOCATION` together. The route recorder requires precise access.

## Feature parity with iOS

Implemented in this pass:

| Area | Notes |
| --- | --- |
| Live telemetry dashboard | Widget layout is user configurable (metric, dial/bar/number style, half/full width, order) and persisted; default is speed + power dials, SoC bar, 12 V and average consumption tiles, rolling chart |
| Profile metric status | Settings sheet listing every metric the active profile supports as Live, No data or Not connected, with the OBDb provenance notice |
| Companion preview | Debug-only standalone landscape Drive, Charging and Vehicle screens read the existing manager and trackers at 1 Hz; unavailable/stale signals are hidden, estimates require real inputs, and simulation uses the existing mock adapter. Not an Android Auto app. |
| Scrubbable charge chart | Charge power against elapsed time with a drag readout of time, speed and SoC, for live and recorded sessions |
| BLE ELM327 transport | Scan/connect/discover, command queue, 4 s timeout, stale-response drain, routing-failure recovery, OBD terminal log |
| ISO-TP / UDS decoding | Same multi-ECU bucket parser, 11- and 29-bit headers, plausibility bounds |
| Vehicle profiles | EQA 250, EQA OBDb community, VW MEB, Hyundai/Kia E-GMP, Nissan Leaf 62 kWh (OVMS), 18 ABRP-backed community profiles (Mach-E, Kona / Niro, e-Golf, e-Up!, Mini SE, Zoe ZE50/ZE40, ZS EV, I-Pace, Bolt, e:Ny1, U5, Atto 3, i3, S05), generic OBD-II, generic EV |
| ABRP PID import | `AbrpProfileLoader` reads `assets/abrp_pids/*.json`; equations are evaluated by a byte-math parser (`Signed()`, `{token:bit}`, `INT16(hi:lo)`, `<<n`, spreadsheet-column byte tokens) after ISO-TP reassembly, with per-ECU bucket pinning |
| Demo mode | City / highway / DC charging / fault injection, manual speed, throttle and regen overrides |
| HUD mode | Mirrored speed/power/SoC overlay |
| Diagnostics | Mode 03/07 scan across ECUs, curated + Wal33D definitions, Mode 02 freeze frames, Mode 04 clearing, severity detail |
| Persistence | SQLite (trips, trip samples, charging sessions, charging curves, battery health) |
| Trip log | Auto/manual recording, energy + distance integration, efficiency, SOC delta, recorded trace chart, and a this-month summary (distance, net energy, weighted efficiency, cost from the electricity price) |
| Charging | Live session with elapsed time, average power, estimates to target and 100%, usable capacity, pack voltage/current/temperature; taper-aware time-to-target, monthly charging summary, session detail with charge curve, delete and battery-health trend. Sessions record a last-known position (filled into the CSV coordinate columns), battery temperature, vehicle range and AC/DC class |
| Units & settings | km/mi, °C/°F, kW/hp, charge target, electricity price per kWh, profile picker, adapter pairing |
| Alerts | Charging finished, charge target reached, fault codes, adapter loss, ongoing charging notification |
| Export | Trip CSV, charging CSV and trip GPX via `FileProvider` + the system share sheet (same headers and GPX layout as iOS), plus a community PID contribution JSON (`schemaVersion` 1, pretty-printed, sorted keys) built from the OBD terminal log |
| Home-screen widget | SoC, power, speed and charging state, refreshed from the live snapshot every 5 s; pin it from Settings |
| Launcher shortcuts | Confirm a trip start, trip stop or fault scan in the app, or open Charging directly |
| Service reminder | Last vehicle-reported distance to service with 500/1000/2000/5000 km thresholds and a weekly alert |
| Vehicle catalog | `assets/vehicle_catalog.json` (69 brands, 599 models) browsed brand → model family → model year → variant, with an EV/All filter and one search field that matches brand, model, family or model year. The picked row selects its profile and remembers the model name for trips, the widget and reminders |
| Android Auto | Debug-only IoT experiment: native Drive GridTemplate (six tiles), Charging GridTemplate (six tiles, leading with the same battery and range as Drive, with separate ETA and elapsed-session tiles) and a Vehicle ListTemplate listing every metric the selected profile advertises, all from shared companion state. Drive power/speed and charging power use thick, needle-free dial images with exact values in native text; the battery tiles use eight discrete level icons. Grid titles are single short words because the library has no title variant and the host ellipsizes longer labels. Release registration stays disabled pending review; the old phone-app `car/` package was removed rather than left compiling unused. |
| Cloud backup | Opt-in mirror of trips, charging sessions and battery health to a folder picked with the system picker; restore merges the newest file by id and never deletes local rows |
| Live Update | Charging notification promoted (`setRequestPromotedOngoing`) with a `ProgressStyle` bar, target point and short critical SoC text on Android 16+ |
| Trip GPS | Foreground location service (`foregroundServiceType="location"`) during recordings, stale/imprecise fixes rejected, coordinates written into the trip samples |

Deliberate differences:

- Demo mode polls its own simulated PID set (generic J1979 + EQA BMS DIDs) so the dashboard
  shows power, SoC and speed even when the selected profile (e.g. EQA 250) publishes only
  pack voltage.
- Demo mode is switched on per session and never persisted; iOS keeps demo trips and charging
  sessions in memory, Android drops them when the recording ends so the history database only
  ever holds measured data.
- Trip distance is integrated from speed. During real trips the location service supplies
  route coordinates and a speed fallback when the adapter has no fresh speed reading.
  Demo mode skips location access.
- Rows that map to the generic OBD-II or generic EV profile (the “Vehicle Not Listed” entry)
  stay on the standard J1979 decoder and say so in the picker instead of pretending to decode
  pack data.
- An ABRP equation that is not arithmetic after substitution (e.g. `(A==6)||(A==8)`) yields no
  value, exactly like the iOS evaluator, so a definition relying on comparisons contributes
  nothing until the grammar grows.
- Each folder backup is one file, limited to 32 MiB. Restore adds missing records from
  the newest readable backup and keeps existing local rows.
- The car pane draws the state-of-charge bar and the speed and power dials into one square
  picture and turns every other tile into a row. A host shows a pane's image in a small fixed
  square slot, grid and row images are icon-sized and sectioned templates are not allowed in
  tabs, so that picture is the only large canvas; the host also silently stops at four rows, so the
  trip row plus three tiles is all the telemetry tab shows.
- The service reminder reads the `226504` service-distance metric, which only the EQA OBDb
  profile publishes; other profiles show the empty state.

## Knowledge bundle (OKF)

`knowledge/` is an Open Knowledge Format v0.2 bundle: plain markdown with YAML frontmatter that
records the vehicle profiles, telemetry metrics and curated DTCs for humans and AI agents. It is
the Android counterpart of `ios/knowledge/` and is generated from the same Kotlin types the app
runs, so it cannot silently describe stale behavior.

```bash
./gradlew testDebugUnitTest --tests '*KnowledgeBundleTest' -Pokf.export=true   # regenerate
./gradlew testDebugUnitTest                                                   # validate
```

- `knowledge/architecture/` is hand-authored; `vehicles/`, `telemetry/`, `diagnostics/` and the
  `index.md` files are generated by `KnowledgeBundle` in the unit-test source set. It installs an
  `AbrpProfileLoader` asset reader, so the generated pages list the real commands of the bundled
  ABRP profiles rather than a placeholder.
- Regenerate after changing `VehicleProfileId`, any profile's commands or `supportedMetrics`,
  `core/telemetry/TelemetryMetric.kt`, `assets/dtc_definitions.json`, or
  `assets/vehicle_catalog.json`.
- `testDebugUnitTest` fails when the checked-in bundle drifts from those sources. Never
  hand-edit generated concepts or an `index.md`; edit the Kotlin or the JSON and re-export.
- Add or edit `knowledge/architecture/*.md` directly — hand-authored concepts keep their own
  content and are indexed automatically by the next export.

## Architecture

```text
app/src/main/java/com/simonkaring/voltlink/
├── MainActivity.kt              # 5-tab Compose shell (Telemetry, Log, Charging, Diagnostics, Settings)
├── VoltLinkApplication.kt       # composition root + telemetry fan-out to trackers
├── core/
│   ├── bluetooth/BleConstants.kt      # GATT profiles per adapter family
│   ├── demo/                          # MockDrivingSimulation, MockObdAdapter, DemoProfile
│   ├── backup/                        # portable history document, merge plan, SAF folder mirror
│   ├── notifications/                 # opt-in alerts + promoted (Live Update) charging card
│   ├── export/                        # Trip/charging CSV + GPX and the share-sheet bridge
│   ├── history/                       # TripHistoryInsights period arithmetic
│   ├── obd/                           # IsoTp parser, connection contract, DTCs, freeze frames
│   ├── shortcuts/                     # Launcher shortcuts + command intents
│   ├── telemetry/                     # TelemetryMetric, snapshot, plausibility, estimators
│   ├── vehicles/                      # VehicleProfile interface, hand-written + ABRP profiles
│   │                                  # (AbrpExpression/AbrpProfile), catalog, community
│   │                                  # PID contribution, reminders
│   └── widget/                        # Home-screen widget provider and snapshot store
├── companion/                   # projection; native IoT service + standalone preview in src/debug
├── data/                        # SQLite history store, DTC database, settings, reminder prefs
├── services/                    # BLE transport, polling loop, telemetry reducer/manager,
│                                # DTC scanner, trip tracker, charging tracker, trip GPS service
└── ui/                          # theme, gauges, dashboard, trips, charging, diagnostics, settings
```

The data flow is one-way and mirrors iOS: **BLE adapter → ISO-TP parser → vehicle profile →
`TelemetryReducer` → `VehicleDataManager` state → Compose / trackers**.

`TelemetryReducer` is a pure Kotlin state machine (no Android imports) so the decode and
charging-inference rules are unit-tested on the JVM:
`./gradlew testDebugUnitTest`.

## Attribution

- EQA OBDb signal definitions adapted from
  [OBDb/Mercedes-Benz-EQA](https://github.com/OBDb/Mercedes-Benz-EQA) (CC BY-SA 4.0),
  as adapted by the iOS app.
- VW MEB formulas and the bundled `assets/abrp_pids/*.json` documents adapted from
  [iternio/ev-obd-pids](https://github.com/iternio/ev-obd-pids).
- Vehicle catalog data from the OpenEV data dataset, as in the iOS app.
- DTC descriptions from [Wal33D/dtc-database](https://github.com/Wal33D/dtc-database) (MIT).
