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
    private var configuration: VehicleProfileConfiguration { RustCore.builtInConfiguration(.mercedesEqaObdb) }
    public var batteryUsableCapacityKWh: Double { configuration.batteryUsableCapacityKwh }
    public var estimatedFullRangeKm: Double? { configuration.estimatedFullRangeKm }

    public static let sourceURL = URL(string: "https://github.com/OBDb/Mercedes-Benz-EQA/blob/main/signalsets/v3/default.json")!
    public static let licenseURL = URL(string: "https://creativecommons.org/licenses/by-sa/4.0/")!

    public init() {}

    /// The community signalset addresses these three modules for telemetry, so their
    /// fault memories are read with UDS `19 02` on the same physical header pairs.
    /// Unverified on a 2021 EQA: a module that does not answer is skipped and named in
    /// `DTCScannerService.moduleScanNotice`, never reported as fault-free.
    public var diagnosticModules: [DiagnosticModule] {
        configuration.diagnosticModules.map {
            DiagnosticModule(name: $0.name, requestHeader: $0.requestHeader, responseHeader: $0.responseHeader)
        }
    }

    public var initializationCommands: [String] { configuration.initializationCommands }
    public var pollingCommands: [String] { configuration.pollingCommands }
    public var supportedMetrics: Set<TelemetryMetric> {
        Set(configuration.supportedMetrics.compactMap(TelemetryMetric.init(rawValue:)))
    }

    public func parseResponse(command: String, rawResponse: String) -> TelemetryUpdate? {
        RustCore.profilePrimaryReading(.mercedesEqaObdb, command: command, rawResponse: rawResponse)?.telemetryUpdate
    }

    public func parseResponses(command: String, rawResponse: String) -> [TelemetryUpdate] {
        RustCore.profileReadings(.mercedesEqaObdb, command: command, rawResponse: rawResponse)
            .compactMap(\.telemetryUpdate)
    }
}
