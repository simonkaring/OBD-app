import Foundation

/// Adapted from OBDb/Mercedes-Benz-EQA contributors, signalsets/v3/default.json
/// (retrieved 2026-09-13). This adaptation is licensed CC BY-SA 4.0:
/// https://creativecommons.org/licenses/by-sa/4.0/
/// Source: https://github.com/OBDb/Mercedes-Benz-EQA/blob/main/signalsets/v3/default.json
/// Provided as-is, without warranties; see Section 5 of the license.
/// Changes: Swift decoding of a telemetry subset, explicit ELM routing, current-sign
/// normalization and SOC validation. Other physical bounds are enforced by the telemetry
/// manager instead of upstream display maxima (which cap HV voltage at 100 V).
/// Upstream marks these commands dbg:true. The 2026-09-13 EQA drive capture confirms
/// negative ECU current during discharge; VoltLink uses negative for energy entering the pack.
///
/// Drive-unit temperatures and machine rpm/torque come from the sibling EQB signalset
/// (`OBDb/Mercedes-Benz-EQB`, signalsets/v3/default.json, CC BY-SA 4.0) on the same ECUs.
/// They are community definitions not yet confirmed on an EQA: a DID the car does not
/// answer simply never becomes a live metric, and implausible values are discarded by
/// `TelemetryPlausibility`. Verify each against the vehicle before treating it as measured.
public struct MercedesEQAOBDbProfile: VehicleProfile {
    public let vehicleName = "Mercedes-Benz EQA 250 (OBDb community)"
    public let isElectricVehicle = true
    public let batteryUsableCapacityKWh = 66.5
    public let estimatedFullRangeKm: Double? = 426.0

    public static let sourceURL = URL(string: "https://github.com/OBDb/Mercedes-Benz-EQA/blob/main/signalsets/v3/default.json")!
    public static let licenseURL = URL(string: "https://creativecommons.org/licenses/by-sa/4.0/")!

    public init() {}

    public var initializationCommands: [String] {
        [
            "AT Z", "AT E0", "AT L0", "AT S1", "AT H1", "AT CAF 1",
            "AT SP 6", "AT ST FF", "AT CFC 1", "AT FCSM 0",
            "AT CRA 7ED", "AT SH 7E5",
        ]
    }

    /// The community signalset addresses these three modules for telemetry, so their
    /// fault memories are read with UDS `19 02` on the same physical header pairs.
    /// Unverified on a 2021 EQA: a module that does not answer is skipped and named in
    /// `DTCScannerService.moduleScanNotice`, never reported as fault-free.
    public var diagnosticModules: [DiagnosticModule] {
        [
            DiagnosticModule(name: "High-voltage battery", requestHeader: "7E5", responseHeader: "7ED"),
            DiagnosticModule(name: "Chassis / vehicle dynamics", requestHeader: "7E2", responseHeader: "7EA"),
            DiagnosticModule(name: "Drive unit", requestHeader: "624", responseHeader: "5A4"),
        ]
    }

    public var pollingCommands: [String] {
        // Poll wheel speed first so pack-current charging inference has a stationary reading.
        [
            "AT CRA 7EA", "AT SH 7E2", "222001", "222002",
            "AT CRA 7ED", "AT SH 7E5", "226050", "226075", "226053", "222005", "222526", "226502", "226071", "226504",
            "222525",  // Drive-unit (power electric unit) temperature; EQB community definition
            "AT CRA 5A4", "AT SH 624", "220201",
            "220200", "220205", "220207",  // Electric machine temperatures, rpm and torque; EQB community definitions
        ]
    }

    public var supportedMetrics: Set<TelemetryMetric> {
        Set([.soc, .packVoltage, .packCurrent, .power, .speed, .aux12V, .coolantTemp, .vehicleRange, .motorRpm, .motorTorque])
            .union(TelemetryMetric.eqaCommunityMetrics)
    }

    public func parseResponse(command: String, rawResponse: String) -> TelemetryUpdate? {
        RustCore.profilePrimaryReading(.mercedesEqaObdb, command: command, rawResponse: rawResponse)?.telemetryUpdate
    }

    public func parseResponses(command: String, rawResponse: String) -> [TelemetryUpdate] {
        RustCore.profileReadings(.mercedesEqaObdb, command: command, rawResponse: rawResponse)
            .compactMap(\.telemetryUpdate)
    }
}
