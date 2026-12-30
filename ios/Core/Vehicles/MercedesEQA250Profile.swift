import Foundation

public struct MercedesEQA250Profile: VehicleProfile {
    public let vehicleName = "Mercedes-Benz EQA 250 (2021)"
    public let isElectricVehicle = true
    private var configuration: VehicleProfileConfiguration { RustCore.builtInConfiguration(.mercedesEqa250) }
    public var batteryUsableCapacityKWh: Double { configuration.batteryUsableCapacityKwh }
    public var grossCapacityKWh: Double { configuration.batteryGrossCapacityKwh ?? 0 }
    public var estimatedFullRangeKm: Double? { configuration.estimatedFullRangeKm }
    public var retainUnverifiedPollingCommands: Bool { configuration.retainUnverifiedPollingCommands }
    public var initializationCommands: [String] { configuration.initializationCommands }
    public var pollingCommands: [String] { configuration.pollingCommands }
    public var supportedMetrics: Set<TelemetryMetric> {
        Set(configuration.supportedMetrics.compactMap(TelemetryMetric.init(rawValue:)))
    }

    public init() {}

    public func parseResponse(command: String, rawResponse: String) -> TelemetryUpdate? {
        RustCore.profilePrimaryReading(.mercedesEqa250, command: command, rawResponse: rawResponse)?.telemetryUpdate
    }
}
