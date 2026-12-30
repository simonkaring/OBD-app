import Foundation

/// Community OBD profile for 2022–2024 Hyundai IONIQ 5 and Kia EV6.
/// Commands and byte formulas are from iternio/ev-obd-pids (Apache-2.0),
/// hkmc/Ioniq5.json. Validate against the connected vehicle before treating
/// this as a dealer-grade diagnostic profile.
public struct HyundaiKiaEGMPProfile: VehicleProfile {
    public let vehicleName = "Hyundai/Kia E-GMP"
    public let isElectricVehicle = true
    private var configuration: VehicleProfileConfiguration { RustCore.builtInConfiguration(.hyundaiKiaEgmp) }
    public var batteryUsableCapacityKWh: Double { configuration.batteryUsableCapacityKwh }
    public var estimatedFullRangeKm: Double? { configuration.estimatedFullRangeKm }
    public var initializationCommands: [String] { configuration.initializationCommands }
    public var pollingCommands: [String] { configuration.pollingCommands }
    public var supportedMetrics: Set<TelemetryMetric> {
        Set(configuration.supportedMetrics.compactMap(TelemetryMetric.init(rawValue:)))
    }

    public init() {}

    public func parseResponse(command: String, rawResponse: String) -> TelemetryUpdate? {
        RustCore.profilePrimaryReading(.hyundaiKiaEgmp, command: command, rawResponse: rawResponse)?.telemetryUpdate
    }

    public func parseResponses(command: String, rawResponse: String) -> [TelemetryUpdate] {
        RustCore.profileReadings(.hyundaiKiaEgmp, command: command, rawResponse: rawResponse)
            .compactMap(\.telemetryUpdate)
    }
}
