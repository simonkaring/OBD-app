---
type: Architecture
title: "Vehicle profiles"
description: "The VehicleProfile contract, registry IDs, ABRP profiles, EQA UDS decoding, and how to add a car."
tags: [architecture, vehicles, obd, uds]
status: stable
sources:
- id: profile
  resource: ../Core/Vehicles/VehicleProfile.swift
  title: VehicleProfile protocol
- id: registry
  resource: ../Core/Vehicles/VehicleProfileRegistry.swift
  title: VehicleProfileID registry
- id: catalog
  resource: ../Data/Seed/vehicle_catalog.json
  title: Bundled vehicle catalog
---

# Contract

`Core/Vehicles/VehicleProfile.swift` defines the protocol every car implements:

- `vehicleName`, `isElectricVehicle`, `batteryUsableCapacityKWh`
- `initializationCommands` — AT/ELM setup plus any diagnostic session entry
- `pollingCommands` — commands polled round-robin while connected
- `supportedMetrics` — the `TelemetryMetric` set this profile can decode
- `parseResponse(command:rawResponse:)` / `parseResponses(...)` — return
  `TelemetryUpdate` values from a reassembled payload

`parseResponses` exists because one CAN reply can carry several values (for
example SOC, pack current, and a charging-status bit). The default
implementation wraps the single-result `parseResponse`.

The six compiled-in decoder kinds share their initialization/polling command
order, supported metric IDs, battery capacity/range, diagnostic module headers,
and raw-capture retention flag from `voltlink-core`'s UniFFI profile
configuration. Each app snapshots that configuration once; decoding, BLE
execution, and calibration remain native. The raw EQA profile deliberately
keeps unverified polling DIDs for capture, while OBDb and other profiles use
the normal calibration filter. Generic EV keeps the generic SAE decoder with
its native EV identity; ABRP definitions remain data-driven and dynamic.

# Registry and catalog

- `VehicleProfileID` (`Core/Vehicles/VehicleProfileRegistry.swift`) is the
  stable, `Codable` identity used by settings and SwiftData. `makeProfile()`
  returns the concrete profile; some IDs share one implementation or one
  ABRP JSON file.
- `Core/Vehicles/VehicleCatalog.swift` loads `Data/Seed/vehicle_catalog.json`
  and maps catalog rows to profile IDs. A row without a registered profile
  falls back to generic telemetry. Catalog rows carry the community PID file
  name (`volkswagen_MEB`, `hkmc_Ioniq5`); `VehicleProfileID`'s decoder maps those
  names to the car's compiled-in decoder, so a row keeps that decoder by default.
- A car can have more than one decoder. `VehicleCatalog.profileOptions` returns
  the catalog rows for the selected car's family, and
  `VehicleCatalog.profileAlternatives` returns the ABRP tables
  that decode a car with no row of their own (`volkswagenMEBABRP`,
  `hyundaiKiaEGMPABRP`). Settings lists them for comparison, and picking one
  re-initialises the adapter. New installs start on the EQA OBDb community
  decoder. The picker excludes the raw EQA profile. Saved `mb-eqa-250`
  selections migrate to `mb-eqa-250-obdb` and retain a valid model year.
- `ABRPProfileLoader` reads `Data/Seed/abrp_pids/*.json` (iternio
  EV-OBD-PIDs) and evaluates byte equations.
- `MercedesEQA250Profile` remains available for capture tools and decoder tests.
  `MercedesEQAOBDbProfile` is the experimental 11-bit community profile.
- `DTCScannerService` and `GenericOBD2Profile` cover SAE J1979 Mode 03/04/07
  scan and clear.

# Adding or changing a car

1. Implement or extend a `VehicleProfile`; keep it `Sendable` and immutable.
2. Register the ID in `VehicleProfileID` and `makeProfile()`.
3. Add or update catalog rows in `Data/Seed/vehicle_catalog.json`, including
   usable battery capacity, model years, and telemetry support level.
4. Extend the unit tests for decoders (see [Testing](/architecture/testing.md)).
5. Regenerate this knowledge bundle:
   `swift run voltlink-cli okf export`. Profile concepts under
   `/vehicles/` are produced from the registry, so stale docs fail `swift test`.

# Ground rules

- Validate decoded values in `VehicleDataManager.isPlausible`; a wrong scaling
  factor should surface as missing data, not garbage.
- Charge power must come from pack current/power when available. SOC-slope
  estimates are a fallback and are labelled `chargePowerSource == .socEstimate`.
- Do not remove generic OBD-II or demo support when changing one vehicle.

Related: [One-way data flow](/architecture/data-flow.md),
[Charging](/architecture/charging.md).
